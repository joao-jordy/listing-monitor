resource "google_artifact_registry_repository" "apps" {
  repository_id = "apps"
  location      = var.region
  format        = "DOCKER"
  depends_on    = [google_project_service.apis]
}

resource "google_service_account" "run" {
  account_id   = "${local.name}-run"
  display_name = "Listing monitor runtime (${var.environment})"
}

# Least privilege: only what the service touches.
resource "google_project_iam_member" "run_roles" {
  for_each = toset([
    "roles/pubsub.publisher",
    "roles/pubsub.subscriber",
    "roles/datastore.user", # Firestore
    "roles/monitoring.metricWriter",
    "roles/cloudtrace.agent",
  ])
  project = var.project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.run.email}"
}

resource "google_secret_manager_secret_iam_member" "run_db_password" {
  secret_id = google_secret_manager_secret.db_password.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.run.email}"
}

resource "google_secret_manager_secret_iam_member" "run_llm" {
  for_each  = google_secret_manager_secret.llm
  secret_id = each.value.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.run.email}"
}

resource "google_cloud_run_v2_service" "app" {
  name                = local.name
  location            = var.region
  ingress             = "INGRESS_TRAFFIC_ALL"
  deletion_protection = var.environment == "production"

  template {
    service_account = google_service_account.run.email

    # The Lucene index lives in memory and background consumers (Pub/Sub pull, outbox relay) must keep running:
    # one instance with CPU always allocated. Scale-out needs a shared read model first (see docs/adr/0005).
    scaling {
      min_instance_count = 1
      max_instance_count = 1
    }

    vpc_access {
      egress = "PRIVATE_RANGES_ONLY"
      network_interfaces {
        network    = google_compute_network.main.id
        subnetwork = google_compute_subnetwork.run.id
      }
    }

    containers {
      image = var.image

      resources {
        cpu_idle = false
        limits = {
          cpu    = "2"
          memory = "1Gi"
        }
      }

      ports {
        container_port = 8080
      }

      env {
        name  = "STREAM_ADAPTER"
        value = "gcp"
      }
      env {
        name  = "STORE_ADAPTER"
        value = "gcp"
      }
      env {
        name  = "QUEUE_ADAPTER"
        value = "gcp"
      }
      env {
        name  = "CATALOG_ADAPTER"
        value = "sql"
      }
      env {
        name  = "GCP_PROJECT"
        value = var.project_id
      }
      env {
        name  = "JDBC_URL"
        value = "jdbc:postgresql://${google_sql_database_instance.catalog.private_ip_address}:5432/catalog?sslmode=require"
      }
      env {
        name  = "JDBC_USER"
        value = google_sql_user.app.name
      }
      env {
        name = "JDBC_PASSWORD"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.db_password.secret_id
            version = "latest"
          }
        }
      }

      dynamic "env" {
        for_each = google_secret_manager_secret.llm
        content {
          name = env.key == "anthropic-api-key" ? "ANTHROPIC_API_KEY" : "GEMINI_API_KEY"
          value_source {
            secret_key_ref {
              secret  = env.value.secret_id
              version = "latest"
            }
          }
        }
      }

      startup_probe {
        http_get {
          path = "/health"
        }
        period_seconds    = 3
        failure_threshold = 20
      }

      liveness_probe {
        http_get {
          path = "/health"
        }
        period_seconds = 15
      }
    }
  }

  depends_on = [
    google_project_iam_member.run_roles,
    google_secret_manager_secret_version.db_password,
    google_firestore_database.main,
    google_pubsub_subscription.listing_monitor,
    google_pubsub_subscription.alert_dispatcher,
  ]
}

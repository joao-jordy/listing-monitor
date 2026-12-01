# ---- CQRS write side: Cloud SQL (Postgres) ---------------------------------------------------
resource "random_password" "db" {
  length  = 32
  special = false
}

resource "google_sql_database_instance" "catalog" {
  name                = "${local.name}-catalog"
  region              = var.region
  database_version    = "POSTGRES_17"
  deletion_protection = var.environment == "production"

  settings {
    tier              = var.db_tier
    availability_type = var.environment == "production" ? "REGIONAL" : "ZONAL"
    disk_autoresize   = true

    ip_configuration {
      ipv4_enabled    = false
      ssl_mode        = "ENCRYPTED_ONLY"
      private_network = google_compute_network.main.id
    }

    backup_configuration {
      enabled                        = true
      point_in_time_recovery_enabled = true
    }
  }

  depends_on = [google_service_networking_connection.private_services]
}

resource "google_sql_database" "catalog" {
  name     = "catalog"
  instance = google_sql_database_instance.catalog.name
}

resource "google_sql_user" "app" {
  name     = "app"
  instance = google_sql_database_instance.catalog.name
  password = random_password.db.result
}

resource "google_secret_manager_secret" "db_password" {
  secret_id = "${local.name}-db-password"
  replication {
    auto {}
  }
  depends_on = [google_project_service.apis]
}

resource "google_secret_manager_secret_version" "db_password" {
  secret      = google_secret_manager_secret.db_password.id
  secret_data = random_password.db.result
}

# ---- Event transport: Pub/Sub (outbox relay publishes, projector subscribes) ----------------
resource "google_pubsub_topic" "listing_events" {
  name       = "listing-events"
  depends_on = [google_project_service.apis]
}

resource "google_pubsub_topic" "listing_events_dead" {
  name = "listing-events-dead-letter"
}

resource "google_pubsub_subscription" "listing_monitor" {
  name                 = "listing-monitor"
  topic                = google_pubsub_topic.listing_events.id
  ack_deadline_seconds = 20

  retry_policy {
    minimum_backoff = "1s"
    maximum_backoff = "60s"
  }

  dead_letter_policy {
    dead_letter_topic     = google_pubsub_topic.listing_events_dead.id
    max_delivery_attempts = 10
  }
}

# ---- Alert queue: matching publishes, the notification dispatcher consumes (spec 002) -------
resource "google_pubsub_topic" "alert_notifications" {
  name       = "alert-notifications"
  depends_on = [google_project_service.apis]
}

resource "google_pubsub_topic" "alert_notifications_dead" {
  name = "alert-notifications-dlq"
}

resource "google_pubsub_subscription" "alert_dispatcher" {
  name                 = "alert-dispatcher"
  topic                = google_pubsub_topic.alert_notifications.id
  ack_deadline_seconds = 10

  retry_policy {
    minimum_backoff = "1s"
    maximum_backoff = "60s"
  }

  dead_letter_policy {
    dead_letter_topic     = google_pubsub_topic.alert_notifications_dead.id
    max_delivery_attempts = 5
  }
}

# The app counts dead letters (notifications.dead) by reading this subscription.
resource "google_pubsub_subscription" "alert_dlq_monitor" {
  name                 = "alert-dlq-monitor"
  topic                = google_pubsub_topic.alert_notifications_dead.id
  ack_deadline_seconds = 10
}

# ---- Read side: Firestore (saved searches) ---------------------------------------------------
resource "google_firestore_database" "main" {
  name                    = "(default)"
  location_id             = var.region
  type                    = "FIRESTORE_NATIVE"
  delete_protection_state = var.environment == "production" ? "DELETE_PROTECTION_ENABLED" : "DELETE_PROTECTION_DISABLED"
  depends_on              = [google_project_service.apis]
}

# Optional LLM provider keys: containers only, values are added out of band (never in Terraform state).
resource "google_secret_manager_secret" "llm" {
  for_each  = var.enable_llm_parser ? toset(["anthropic-api-key", "gemini-api-key"]) : toset([])
  secret_id = "${local.name}-${each.value}"
  replication {
    auto {}
  }
  depends_on = [google_project_service.apis]
}

resource "google_monitoring_notification_channel" "email" {
  count        = var.alert_email == "" ? 0 : 1
  display_name = "Listing monitor alerts"
  type         = "email"
  labels       = { email_address = var.alert_email }
}

# Cloud Run request latency p95 above 2 s for 5 minutes. The business SLO (post-to-alert p95 under 60 s) is a
# Prometheus metric in the prototype; in production export it with Managed Service for Prometheus and alert on it here.
resource "google_monitoring_alert_policy" "latency" {
  display_name = "${local.name}: p95 request latency high"
  combiner     = "OR"

  conditions {
    display_name = "p95 latency > 2s"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND resource.labels.service_name = \"${google_cloud_run_v2_service.app.name}\" AND metric.type = \"run.googleapis.com/request_latencies\""
      comparison      = "COMPARISON_GT"
      threshold_value = 2000
      duration        = "300s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_PERCENTILE_95"
        cross_series_reducer = "REDUCE_MAX"
      }
    }
  }

  notification_channels = google_monitoring_notification_channel.email[*].id
  depends_on            = [google_project_service.apis]
}

resource "google_monitoring_alert_policy" "dead_letters" {
  display_name = "${local.name}: listing events landing in dead-letter topic"
  combiner     = "OR"

  conditions {
    display_name = "dead-letter publishes > 0"
    condition_threshold {
      filter          = "resource.type = \"pubsub_topic\" AND resource.labels.topic_id = \"${google_pubsub_topic.listing_events_dead.name}\" AND metric.type = \"pubsub.googleapis.com/topic/send_message_operation_count\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_RATE"
      }
    }
  }

  notification_channels = google_monitoring_notification_channel.email[*].id
}

resource "google_monitoring_alert_policy" "notification_dead_letters" {
  display_name = "${local.name}: alert notifications landing in dead-letter topic"
  combiner     = "OR"

  conditions {
    display_name = "alert dead-letter publishes > 0"
    condition_threshold {
      filter          = "resource.type = \"pubsub_topic\" AND resource.labels.topic_id = \"${google_pubsub_topic.alert_notifications_dead.name}\" AND metric.type = \"pubsub.googleapis.com/topic/send_message_operation_count\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_RATE"
      }
    }
  }

  notification_channels = google_monitoring_notification_channel.email[*].id
}

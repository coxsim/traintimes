terraform {
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.30"
    }
  }
}
variable "project" {
  default = "traintimes-dev"
}
variable "region" {
  default = "europe-west2"
}
variable "image" {
  type    = string
  default = ""
}
variable "firebase_key" {
  default = ""
}
variable "firebase_app_id" {
  default = ""
}
variable "allowed_emails" {
  type    = list(string)
  default = []
}
variable "refresh_token" {
  default = false
}
provider "google" {
  project = var.project
  region  = var.region
}
resource "google_project_service" "api" {
  for_each           = toset(["run", "firestore", "secretmanager", "artifactregistry", "iam", "firebase", "identitytoolkit", "cloudbuild", "monitoring", "logging"])
  service            = "${each.value}.googleapis.com"
  disable_on_destroy = false
}
resource "google_artifact_registry_repository" "app" {
  location      = var.region
  repository_id = "commute"
  format        = "DOCKER"
  depends_on    = [google_project_service.api]
}
resource "google_service_account" "app" {
  account_id = "commute-runtime"
  depends_on = [google_project_service.api]
}
resource "google_firestore_database" "db" {
  name            = "(default)"
  location_id     = var.region
  type            = "FIRESTORE_NATIVE"
  deletion_policy = "ABANDON"
  depends_on      = [google_project_service.api]
}
resource "google_firestore_field" "ttl" {
  project    = var.project
  database   = google_firestore_database.db.name
  collection = "snapshots"
  field      = "expires"
  ttl_config {}
  index_config {}
}
resource "google_secret_manager_secret" "rtt" {
  secret_id = "rtt-token"
  replication {
    auto {}
  }
  depends_on = [google_project_service.api]
}
resource "google_secret_manager_secret_iam_member" "read" {
  secret_id = google_secret_manager_secret.rtt.id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.app.email}"
}
resource "google_project_iam_member" "data" {
  project = var.project
  role    = "roles/datastore.user"
  member  = "serviceAccount:${google_service_account.app.email}"
}
resource "google_cloud_run_v2_service" "app" {
  count               = var.image == "" ? 0 : 1
  name                = "commute"
  location            = var.region
  deletion_protection = false
  lifecycle {
    precondition {
      condition     = length(var.allowed_emails) > 0 && var.firebase_key != "" && var.firebase_app_id != ""
      error_message = "Configure Firebase web credentials and the account allowlist before deploying."
    }
  }
  template {
    service_account = google_service_account.app.email
    scaling {
      min_instance_count = 0
      max_instance_count = 2
    }
    containers {
      image = var.image
      resources { limits = { cpu = "1", memory = "1Gi" } }
      dynamic "env" {
        for_each = { PROJECT_ID = var.project, FIREBASE_KEY = var.firebase_key, FIREBASE_APP_ID = var.firebase_app_id, ALLOWED_EMAILS = join(",", var.allowed_emails), RTT_REFRESH = tostring(var.refresh_token) }
        content {
          name  = env.key
          value = env.value
        }
      }
      env {
        name = "RTT_TOKEN"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.rtt.secret_id
            version = "latest"
          }
        }
      }
    }
  }
  depends_on = [google_project_iam_member.data, google_secret_manager_secret_iam_member.read, google_firestore_field.ttl]
}
resource "google_cloud_run_v2_service_iam_member" "web" {
  count    = length(google_cloud_run_v2_service.app)
  location = var.region
  name     = google_cloud_run_v2_service.app[0].name
  role     = "roles/run.invoker"
  member   = "allUsers"
}
resource "google_logging_metric" "rail" {
  for_each   = toset(["rail_fetch_failed", "rail_refresh", "board stale=true", "cached=true", "request_failed"])
  name       = "commute/${replace(replace(each.value, " ", "_"), "=", "_")}"
  filter     = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"commute\" AND (textPayload:\"${each.value}\" OR jsonPayload.event=\"${each.value}\")"
  depends_on = [google_project_service.api]
}
output "url" { value = try(google_cloud_run_v2_service.app[0].uri, null) }

resource "google_firestore_field" "payload" {
  project    = var.project
  database   = google_firestore_database.db.name
  collection = "snapshots"
  field      = "payload"
  index_config {}
}

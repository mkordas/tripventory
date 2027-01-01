terraform {
  required_version = ">= 1.9.0, < 2.0.0"

  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "6.32.0"
    }
    google-beta = {
      source  = "hashicorp/google-beta"
      version = "6.32.0"
    }
  }
}

provider "google" {
  project = var.project_id
  region  = var.region
}

provider "google-beta" {
  project = var.project_id
  region  = var.region
}

resource "google_compute_network" "private" {
  name                    = "${var.resource_prefix}-network"
  auto_create_subnetworks = false

  depends_on = [google_project_service.required_apis]
}

resource "google_compute_subnetwork" "private" {
  name                     = "${var.resource_prefix}-subnet"
  region                   = var.region
  network                  = google_compute_network.private.id
  ip_cidr_range            = var.subnet_cidr
  private_ip_google_access = true

  depends_on = [google_project_service.required_apis]
}

resource "google_compute_global_address" "private_services" {
  provider      = google-beta
  name          = "${var.resource_prefix}-private-services"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  prefix_length = 16
  network       = google_compute_network.private.id

  depends_on = [google_project_service.required_apis]
}

resource "google_service_networking_connection" "private_services" {
  provider                = google-beta
  network                 = google_compute_network.private.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.private_services.name]

  depends_on = [google_project_service.required_apis]
}

resource "google_project_service" "required_apis" {
  for_each = toset([
    "artifactregistry.googleapis.com",
    "billingbudgets.googleapis.com",
    "cloudresourcemanager.googleapis.com",
    "compute.googleapis.com",
    "iam.googleapis.com",
    "run.googleapis.com",
    "secretmanager.googleapis.com",
    "servicenetworking.googleapis.com",
    "sqladmin.googleapis.com",
  ])

  project            = var.project_id
  service            = each.value
  disable_on_destroy = false
}

resource "google_artifact_registry_repository" "backend_images" {
  location      = var.region
  repository_id = var.artifact_registry_name
  description   = "Tripventory backend container images for TV-275 cutover"
  format        = "DOCKER"

  depends_on = [google_project_service.required_apis]
}

resource "google_service_account" "backend_runtime" {
  account_id   = var.runtime_service_account_id
  display_name = "Tripventory Cloud Run runtime"
  description  = "Runs only the Tripventory backend service"

  depends_on = [google_project_service.required_apis]
}

resource "google_project_iam_member" "backend_cloud_sql_client" {
  project = var.project_id
  role    = "roles/cloudsql.client"
  member  = "serviceAccount:${google_service_account.backend_runtime.email}"
}

resource "google_artifact_registry_repository_iam_member" "cloud_run_image_reader" {
  provider   = google-beta
  project    = var.project_id
  location   = google_artifact_registry_repository.backend_images.location
  repository = google_artifact_registry_repository.backend_images.name
  role       = "roles/artifactregistry.reader"
  member     = var.cloud_run_service_agent
}

resource "google_secret_manager_secret" "database_password" {
  secret_id = var.database_password_secret_id

  replication {
    auto {}
  }

  depends_on = [google_project_service.required_apis]
}

resource "google_secret_manager_secret_iam_member" "database_password_reader" {
  secret_id = google_secret_manager_secret.database_password.secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.backend_runtime.email}"
}

resource "google_sql_database_instance" "postgresql" {
  provider            = google-beta
  name                = var.database_instance_name
  database_version    = "POSTGRES_17"
  region              = var.region
  deletion_protection = true

  settings {
    tier              = var.database_tier
    availability_type = var.database_availability_type
    disk_size         = var.database_storage_gb
    disk_autoresize   = false

    backup_configuration {
      enabled                        = true
      point_in_time_recovery_enabled = true
      start_time                     = "03:00"
      transaction_log_retention_days = var.transaction_log_retention_days

      backup_retention_settings {
        retention_unit   = "COUNT"
        retained_backups = var.backup_retention_count
      }
    }

    ip_configuration {
      ipv4_enabled                                  = false
      private_network                               = google_compute_network.private.self_link
      enable_private_path_for_google_cloud_services = true
    }

    deletion_protection_enabled = true
  }

  depends_on = [
    google_project_service.required_apis,
    google_service_networking_connection.private_services,
  ]
}

resource "google_sql_database" "tripventory" {
  provider = google-beta
  name     = var.database_name
  instance = google_sql_database_instance.postgresql.name
}

resource "google_cloud_run_v2_service" "backend" {
  name                = var.service_name
  location            = var.region
  ingress             = "INGRESS_TRAFFIC_ALL"
  deletion_protection = true

  template {
    service_account = google_service_account.backend_runtime.email
    timeout         = "${var.service_timeout_seconds}s"

    scaling {
      min_instance_count = var.min_instances
      max_instance_count = var.max_instances
    }

    containers {
      image = var.container_image

      ports {
        container_port = var.container_port
      }

      resources {
        limits = {
          cpu    = var.container_resources.cpu
          memory = var.container_resources.memory
        }
      }

      env {
        name  = "DB_URL"
        value = "jdbc:postgresql://${google_sql_database_instance.postgresql.private_ip_address}:5432/${var.database_name}"
      }
      env {
        name  = "DB_USERNAME"
        value = var.database_username
      }
      env {
        name = "DB_PASSWORD"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.database_password.secret_id
            version = var.database_password_secret_version
          }
        }
      }
      env {
        name  = "GOOGLE_OAUTH_CLIENT_IDS"
        value = join(",", var.google_oauth_client_ids)
      }
      env {
        name  = "GOOGLE_OAUTH_ISSUERS"
        value = join(",", var.google_oauth_issuers)
      }
      env {
        name  = "GOOGLE_OAUTH_JWKS_URI"
        value = var.google_oauth_jwks_uri
      }
      env {
        name  = "TRIPVENTORY_WEB_ALLOWED_ORIGINS"
        value = join(",", var.allowed_web_origins)
      }
      env {
        name  = "TRIPVENTORY_CONNECT_ENABLED"
        value = tostring(var.chatgpt_redirect_uri != "" && contains(var.allowed_web_origins, "https://tripventory.app"))
      }
      env {
        name  = "TRIPVENTORY_CONNECT_CHATGPT_REDIRECT_URI"
        value = var.chatgpt_redirect_uri
      }
      env {
        name  = "TRIPVENTORY_CONNECT_WEB_BASE_URL"
        value = "https://tripventory.app"
      }
      env {
        name  = "TRIPVENTORY_CONNECT_ISSUER_URL"
        value = "https://tripventory.app"
      }
      env {
        name  = "TRIPVENTORY_CONNECT_RESOURCE_URL"
        value = "https://tripventory.app/mcp"
      }
    }

    vpc_access {
      egress = "PRIVATE_RANGES_ONLY"
      network_interfaces {
        network    = google_compute_network.private.id
        subnetwork = google_compute_subnetwork.private.id
      }
    }
  }

  traffic {
    type    = "TRAFFIC_TARGET_ALLOCATION_TYPE_LATEST"
    percent = 100
  }

  depends_on = [
    google_project_service.required_apis,
    google_artifact_registry_repository_iam_member.cloud_run_image_reader,
    google_secret_manager_secret_iam_member.database_password_reader,
  ]
}

resource "google_cloud_run_v2_service_iam_member" "public_invoker" {
  location = google_cloud_run_v2_service.backend.location
  name     = google_cloud_run_v2_service.backend.name
  role     = "roles/run.invoker"
  member   = "allUsers"
}

resource "google_billing_budget" "zero_spend" {
  billing_account = var.billing_account_id
  display_name    = "${var.resource_prefix}-zero-spend"

  budget_filter {
    projects = ["projects/${var.project_number}"]
  }

  amount {
    specified_amount {
      currency_code = "EUR"
      units         = tostring(var.budget_amount_eur)
    }
  }

  threshold_rules {
    threshold_percent = 1.0
    spend_basis       = "CURRENT_SPEND"
  }
  threshold_rules {
    threshold_percent = 2.0
    spend_basis       = "FORECASTED_SPEND"
  }

  depends_on = [google_project_service.required_apis]
}

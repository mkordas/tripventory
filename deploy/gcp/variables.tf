variable "project_id" {
  type = string
  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{5,29}$", var.project_id))
    error_message = "project_id must be a valid, lowercase GCP project ID."
  }
}

variable "project_number" {
  type = number
  validation {
    condition     = var.project_number > 0
    error_message = "project_number must be the numeric GCP project number."
  }
}

variable "billing_account_id" {
  type = string
  validation {
    condition     = can(regex("^[0-9A-Fa-f]{6}-[0-9A-Fa-f]{6}-[0-9A-Fa-f]{6}$", var.billing_account_id))
    error_message = "billing_account_id must be an owner-supplied GCP billing-account ID."
  }
}

variable "budget_amount_eur" {
  type    = number
  default = 0

  validation {
    condition     = var.budget_amount_eur == 0
    error_message = "The currently approved GCP budget is EUR 0. Owner approval is required to change it."
  }
}

variable "region" {
  type    = string
  default = "europe-west1"

  validation {
    condition     = var.region == "europe-west1"
    error_message = "The dated cost dossier models europe-west1; regenerate it before approving another region."
  }
}

variable "resource_prefix" {
  type    = string
  default = "tripventory"

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{2,28}$", var.resource_prefix))
    error_message = "resource_prefix must be lowercase, start with a letter, and use hyphens only."
  }
}

variable "service_name" {
  type    = string
  default = "tripventory-backend"
}

variable "runtime_service_account_id" {
  type    = string
  default = "tv-backend-runtime"

  validation {
    condition     = can(regex("^[a-z][a-z0-9-]{5,28}$", var.runtime_service_account_id))
    error_message = "runtime_service_account_id must be a valid GCP service-account ID."
  }
}

variable "cloud_run_service_agent" {
  type = string
  validation {
    condition     = can(regex("^serviceAccount:service-[0-9]+@serverless-robot-prod\\.iam\\.gserviceaccount\\.com$", var.cloud_run_service_agent))
    error_message = "cloud_run_service_agent must be the project's dedicated Cloud Run service agent."
  }
}

variable "artifact_registry_name" {
  type    = string
  default = "tripventory-backend"
}

variable "container_image" {
  type = string
  validation {
    condition     = can(regex("^europe-docker\\.pkg\\.dev/[^/]+/[^/]+/[^:]+:[0-9a-f]{7,40}$", var.container_image))
    error_message = "container_image must be a digest-or-commit-tagged Artifact Registry image in the modeled region."
  }
}

variable "container_port" {
  type    = number
  default = 8081

  validation {
    condition     = var.container_port == 8081
    error_message = "Tripventory's backend currently listens on port 8081."
  }
}

variable "container_resources" {
  type = object({
    cpu    = string
    memory = string
  })
  default = {
    cpu    = "1"
    memory = "1024Mi"
  }

  validation {
    condition = contains([
      { cpu = "1", memory = "512Mi" },
      { cpu = "1", memory = "1024Mi" },
      { cpu = "2", memory = "1024Mi" },
      { cpu = "2", memory = "2048Mi" },
    ], var.container_resources)
    error_message = "container_resources must use one of the exact CPU/memory pairs priced by the committed cost dossier."
  }
}

variable "min_instances" {
  type    = number
  default = 0

  validation {
    condition     = var.min_instances == 0
    error_message = "The zero-cost plan requires scale-to-zero Cloud Run instances."
  }
}

variable "max_instances" {
  type    = number
  default = 10

  validation {
    condition     = var.max_instances > 0 && var.max_instances <= 50
    error_message = "max_instances must be positive and bounded to avoid uncontrolled spend."
  }
}

variable "service_timeout_seconds" {
  type    = number
  default = 60

  validation {
    condition     = var.service_timeout_seconds >= 30 && var.service_timeout_seconds <= 300
    error_message = "service_timeout_seconds must be between 30 and 300."
  }
}

variable "subnet_cidr" {
  type    = string
  default = "10.20.0.0/20"
}

variable "database_instance_name" {
  type    = string
  default = "tripventory-postgres"
}

variable "database_name" {
  type    = string
  default = "tripventory"
}

variable "database_username" {
  type    = string
  default = "tripventory"

  validation {
    condition     = can(regex("^[a-z_][a-z0-9_]{0,62}$", var.database_username))
    error_message = "database_username must be a valid PostgreSQL role name."
  }
}

variable "database_tier" {
  type    = string
  default = "db-custom-1-3840MB"

  validation {
    condition = contains([
      "db-custom-1-3840MB",
      "db-custom-2-7680MB",
      "db-custom-4-15360MB",
    ], var.database_tier)
    error_message = "database_tier must be one of the tiers priced by the committed cost dossier."
  }
}

variable "database_availability_type" {
  type    = string
  default = "ZONAL"

  validation {
    condition     = contains(["ZONAL", "REGIONAL"], var.database_availability_type)
    error_message = "database_availability_type must be ZONAL or REGIONAL."
  }
}

variable "database_storage_gb" {
  type    = number
  default = 10

  validation {
    condition     = var.database_storage_gb >= 10 && var.database_storage_gb <= 1024
    error_message = "database_storage_gb must be between 10 and 1024."
  }
}

variable "backup_retention_count" {
  type    = number
  default = 7

  validation {
    condition     = var.backup_retention_count == 7
    error_message = "The committed cost model and recovery plan price exactly seven daily backups."
  }
}

variable "transaction_log_retention_days" {
  type    = number
  default = 7

  validation {
    condition     = var.transaction_log_retention_days >= 1 && var.transaction_log_retention_days <= 7
    error_message = "transaction_log_retention_days must be between 1 and 7."
  }
}

variable "database_password_secret_id" {
  type    = string
  default = "tripventory-database-password"
}

variable "database_password_secret_version" {
  type = string
  validation {
    condition     = can(regex("^[1-9][0-9]*$", var.database_password_secret_version))
    error_message = "Pin an exact Secret Manager version; latest is not reproducible."
  }
}

variable "google_oauth_client_ids" {
  type = list(string)

  validation {
    condition     = length(var.google_oauth_client_ids) > 0
    error_message = "At least one Google OAuth client ID is required by TV-275."
  }
}

variable "google_oauth_issuers" {
  type    = list(string)
  default = ["https://accounts.google.com", "accounts.google.com"]
}

variable "google_oauth_jwks_uri" {
  type    = string
  default = "https://www.googleapis.com/oauth2/v3/certs"

  validation {
    condition     = can(regex("^https://", var.google_oauth_jwks_uri))
    error_message = "google_oauth_jwks_uri must use HTTPS."
  }
}

variable "allowed_web_origins" {
  type = list(string)

  validation {
    condition     = length(var.allowed_web_origins) > 0
    error_message = "At least one HTTPS web origin is required."
  }

  validation {
    condition = alltrue([
      for origin in var.allowed_web_origins : can(regex("^https://", origin))
    ])
    error_message = "allowed_web_origins must use HTTPS."
  }
}

variable "chatgpt_redirect_uri" {
  type        = string
  default     = ""
  description = "Exact ChatGPT callback. Empty disables Connect. Requires production Web and API on the same origin."

  validation {
    condition     = var.chatgpt_redirect_uri == "" || can(regex("^https://chatgpt[.]com/connector(_platform_oauth_redirect|/oauth/[A-Za-z0-9_-]+)$", var.chatgpt_redirect_uri))
    error_message = "Use the exact ChatGPT HTTPS callback from the MCP settings."
  }
}

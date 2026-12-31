# Optional standalone module. No parent stack imports it. Target an existing private
# Cloud Run Job using the backend image with TRIPVENTORY_PULSE_RUNONCE=true.
variable "scheduler" {
  type = object({
    project_id      = string
    region          = string
    job_name        = string
    invoker_email   = string
  })
  default = null
}

resource "google_cloud_scheduler_job" "flight_pulse" {
  count     = var.scheduler == null ? 0 : 1
  project   = var.scheduler.project_id
  region    = var.scheduler.region
  name      = "flight-pulse"
  schedule  = "* * * * *"
  time_zone = "Etc/UTC"
  paused    = true
  retry_config {
    retry_count = 0
  }
  http_target {
    http_method = "POST"
    uri         = "https://run.googleapis.com/v2/projects/${var.scheduler.project_id}/locations/${var.scheduler.region}/jobs/${var.scheduler.job_name}:run"
    oauth_token {
      service_account_email = var.scheduler.invoker_email
      scope                 = "https://www.googleapis.com/auth/cloud-platform"
    }
  }
}

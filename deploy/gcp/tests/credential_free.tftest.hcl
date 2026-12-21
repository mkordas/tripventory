mock_provider "google" {}
mock_provider "google-beta" {}

run "credential_free_static_plan" {
  command = plan

  assert {
    condition     = google_cloud_run_v2_service.backend.template[0].scaling[0].min_instance_count == 0
    error_message = "Cloud Run must scale to zero."
  }

  assert {
    condition     = google_cloud_run_v2_service.backend.template[0].scaling[0].max_instance_count == var.max_instances
    error_message = "Cloud Run must use the configured instance cap."
  }

  assert {
    condition     = google_sql_database_instance.postgresql.settings[0].ip_configuration[0].ipv4_enabled == false
    error_message = "Cloud SQL must not get a public IPv4 address."
  }

  assert {
    condition     = tonumber(google_billing_budget.zero_spend.amount[0].specified_amount[0].units) == 0
    error_message = "No positive launch budget has been approved."
  }
}

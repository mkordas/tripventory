output "backend_url" {
  value = google_cloud_run_v2_service.backend.uri
}

output "backend_service_account" {
  value = google_service_account.backend_runtime.email
}

output "database_private_ip" {
  value = google_sql_database_instance.postgresql.private_ip_address
}

output "database_connection_name" {
  value = google_sql_database_instance.postgresql.connection_name
}

output "artifact_registry_repository" {
  value = google_artifact_registry_repository.backend_images.name
}

output "database_password_secret" {
  value = google_secret_manager_secret.database_password.secret_id
}

output "approved_budget_eur" {
  value = google_billing_budget.zero_spend.amount[0].specified_amount[0].units
}

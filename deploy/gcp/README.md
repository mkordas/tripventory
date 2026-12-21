# TV-714 GCP deployment IaC

This directory prepares Cloud Run and Cloud SQL PostgreSQL/PostGIS infrastructure for the later TV-275 cutover. It is **dry-run only**: TV-714 performs no GCP login, provisioning, billing-account access, or resource mutation.

## Validation

The dedicated `GCP IaC checks` workflow runs:

```bash
bash scripts/test-gcp-iac.sh
bash scripts/validate-gcp-iac.sh
```

`sample.tfvars` contains non-secret dummy values. The workflow validates the real pinned provider schemas, then runs a local Terraform plan test with both providers mocked. It makes no cloud API calls, uses no account credentials, and provisions nothing. This checks configuration and the stated assertions only; a real provider plan is TV-275 work.

## Contract

- **Cloud Run:** scale-to-zero backend service, bounded max instances, public invoker only on the service, private VPC egress for database traffic.
- **Cloud SQL:** PostgreSQL 17 in `europe-west1`, private IP only, Google-managed encryption, on-demand encrypted backups, point-in-time recovery, seven daily backups, and deletion protection.
- **IAM:** one runtime service account with only Cloud SQL client access, Secret Manager accessor access to the database-password secret, and repository-scoped image-reader access for the Cloud Run service agent.
- **Secrets:** Terraform creates the database-password secret container only. TV-275 creates the matching database role and pins its exact secret version; no secret value is committed or stored in Terraform state.
- **Budget:** `budget_amount_eur` is locked to `0`, matching OP-06. The [Google Cloud billing budget](https://docs.cloud.google.com/billing/docs/how-to/budgets) is an alert, not a spending cap. Do not use this package to provision paid infrastructure; TV-275 needs an explicit owner decision and real cost verification.
- **Costs:** regenerate and check `COST_DOSSIER.md` from `cost-inputs.json`; it models development and production at 1k/10k/100k MAU, fixed and variable costs, free tiers, storage, network, backups, logs, signing, providers, and uncertainty.
- **Rollback:** Cloud Run retains immutable revisions; TV-275 can split traffic to a prior revision before updating the latest template. Database rollback uses the configured encrypted backups and PITR. The actual recovery procedure and rehearsal remain TV-275 evidence.

TV-275 must still supply the real project, billing account, Cloud Run service agent, OAuth client IDs, secret version, container image, DNS/origin policy, production provider decisions, and cutover approval.

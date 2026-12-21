# TV-714 GCP monthly cost dossier

- Date: 2026-12-20
- Currency: EUR
- Region: europe-west1
- Price basis: Owner-reviewable modeled GCP list prices in EUR; not a live Google quotation.
- Exchange basis: Prices were already selected in EUR; no USD conversion is performed.
- Provisioning: none. TV-275 owns project creation, credential activation, signing, provisioning and cutover.
- Motion worker: None. TV-714 deliberately creates no motion render worker.

## Reproduction

Run `python3 scripts/generate-gcp-cost-dossier.py --check`. Inputs are committed in `deploy/gcp/cost-inputs.json`; no cloud API is queried.

## Scenario totals

| Scenario | Gross EUR | Billable EUR | Planning ceiling EUR |
|---|---:|---:|---:|
| Development · 1k MAU | 30.14 | 28.91 | 36.14 |
| Development · 10k MAU | 71.42 | 64.80 | 81.00 |
| Development · 100k MAU | 216.76 | 186.30 | 232.87 |
| Production · 1k MAU | 57.15 | 55.92 | 69.90 |
| Production · 10k MAU | 125.44 | 118.82 | 148.52 |
| Production · 100k MAU | 325.34 | 294.45 | 368.06 |

## Detailed scenarios

### Development · 1k MAU

- Environment: Development
- MAU: 1,000
- Modeled monthly total: **EUR 28.91**
- Gross before free tier: EUR 30.14
- 25% uncertainty reserve: EUR 7.23
- Planning ceiling with uncertainty: EUR 36.14

| Category | Kind | Assumptions | Gross EUR | Free-tier reduction EUR | Billable EUR |
|---|---|---|---:|---:|---:|
| Cloud SQL instance | fixed | 1 × db-custom-1-3840MB, ZONAL, 730 hours | 27.01 | 0.00 | 27.01 |
| Cloud SQL storage | variable | 10 GB | 1.70 | 0.00 | 1.70 |
| Cloud SQL backups/PITR | variable | 2 GB, 7 daily backups | 0.20 | 0.00 | 0.20 |
| Cloud Run requests | variable | 6,000 requests | 0.00 | 0.00 | 0.00 |
| Cloud Run vCPU | variable | 900 vCPU-seconds | 0.02 | 0.02 | 0.00 |
| Cloud Run memory | variable | 450 GB-seconds | 0.00 | 0.00 | 0.00 |
| Network egress | variable | 1 GB | 0.12 | 0.12 | 0.00 |
| Cloud Logging | variable | 2 GB | 1.00 | 1.00 | 0.00 |
| Secret Manager | fixed | 1 active version | 0.06 | 0.06 | 0.00 |
| Artifact Registry storage | fixed | 0.25 GB | 0.03 | 0.03 | 0.00 |
| App/web signing | fixed | Google OAuth plus owner-controlled app/web signing remain external TV-275 approvals; this IaC creates no paid signing resource | 0.00 | 0.00 | 0.00 |
| External providers | fixed | AeroDataBox uses the existing free development plan and Gemini stays disabled; no paid production plan is selected | 0.00 | 0.00 | 0.00 |
### Development · 10k MAU

- Environment: Development
- MAU: 10,000
- Modeled monthly total: **EUR 64.80**
- Gross before free tier: EUR 71.42
- 25% uncertainty reserve: EUR 16.20
- Planning ceiling with uncertainty: EUR 81.00

| Category | Kind | Assumptions | Gross EUR | Free-tier reduction EUR | Billable EUR |
|---|---|---|---:|---:|---:|
| Cloud SQL instance | fixed | 1 × db-custom-2-7680MB, ZONAL, 730 hours | 54.02 | 0.00 | 54.02 |
| Cloud SQL storage | variable | 50 GB | 8.50 | 0.00 | 8.50 |
| Cloud SQL backups/PITR | variable | 12 GB, 7 daily backups | 1.20 | 0.00 | 1.20 |
| Cloud Run requests | variable | 80,000 requests | 0.03 | 0.03 | 0.00 |
| Cloud Run vCPU | variable | 14,400 vCPU-seconds | 0.35 | 0.35 | 0.00 |
| Cloud Run memory | variable | 14,400 GB-seconds | 0.04 | 0.04 | 0.00 |
| Network egress | variable | 10 GB | 1.20 | 0.12 | 1.08 |
| Cloud Logging | variable | 12 GB | 6.00 | 6.00 | 0.00 |
| Secret Manager | fixed | 1 active version | 0.06 | 0.06 | 0.00 |
| Artifact Registry storage | fixed | 0.25 GB | 0.03 | 0.03 | 0.00 |
| App/web signing | fixed | Google OAuth plus owner-controlled app/web signing remain external TV-275 approvals; this IaC creates no paid signing resource | 0.00 | 0.00 | 0.00 |
| External providers | fixed | AeroDataBox uses the existing free development plan and Gemini stays disabled; no paid production plan is selected | 0.00 | 0.00 | 0.00 |
### Development · 100k MAU

- Environment: Development
- MAU: 100,000
- Modeled monthly total: **EUR 186.30**
- Gross before free tier: EUR 216.76
- 25% uncertainty reserve: EUR 46.57
- Planning ceiling with uncertainty: EUR 232.87

| Category | Kind | Assumptions | Gross EUR | Free-tier reduction EUR | Billable EUR |
|---|---|---|---:|---:|---:|
| Cloud SQL instance | fixed | 1 × db-custom-4-15360MB, ZONAL, 730 hours | 108.04 | 0.00 | 108.04 |
| Cloud SQL storage | variable | 250 GB | 42.50 | 0.00 | 42.50 |
| Cloud SQL backups/PITR | variable | 60 GB, 7 daily backups | 6.00 | 0.00 | 6.00 |
| Cloud Run requests | variable | 1,000,000 requests | 0.40 | 0.40 | 0.00 |
| Cloud Run vCPU | variable | 400,000 vCPU-seconds | 9.60 | 4.32 | 5.28 |
| Cloud Run memory | variable | 200,000 GB-seconds | 0.54 | 0.54 | 0.00 |
| Network egress | variable | 80 GB | 9.60 | 0.12 | 9.48 |
| Cloud Logging | variable | 80 GB | 40.00 | 25.00 | 15.00 |
| Secret Manager | fixed | 1 active version | 0.06 | 0.06 | 0.00 |
| Artifact Registry storage | fixed | 0.25 GB | 0.03 | 0.03 | 0.00 |
| App/web signing | fixed | Google OAuth plus owner-controlled app/web signing remain external TV-275 approvals; this IaC creates no paid signing resource | 0.00 | 0.00 | 0.00 |
| External providers | fixed | AeroDataBox uses the existing free development plan and Gemini stays disabled; no paid production plan is selected | 0.00 | 0.00 | 0.00 |
### Production · 1k MAU

- Environment: Production
- MAU: 1,000
- Modeled monthly total: **EUR 55.92**
- Gross before free tier: EUR 57.15
- 25% uncertainty reserve: EUR 13.98
- Planning ceiling with uncertainty: EUR 69.90

| Category | Kind | Assumptions | Gross EUR | Free-tier reduction EUR | Billable EUR |
|---|---|---|---:|---:|---:|
| Cloud SQL instance | fixed | 1 × db-custom-1-3840MB, REGIONAL, 730 hours | 54.02 | 0.00 | 54.02 |
| Cloud SQL storage | variable | 10 GB | 1.70 | 0.00 | 1.70 |
| Cloud SQL backups/PITR | variable | 2 GB, 7 daily backups | 0.20 | 0.00 | 0.20 |
| Cloud Run requests | variable | 6,000 requests | 0.00 | 0.00 | 0.00 |
| Cloud Run vCPU | variable | 900 vCPU-seconds | 0.02 | 0.02 | 0.00 |
| Cloud Run memory | variable | 450 GB-seconds | 0.00 | 0.00 | 0.00 |
| Network egress | variable | 1 GB | 0.12 | 0.12 | 0.00 |
| Cloud Logging | variable | 2 GB | 1.00 | 1.00 | 0.00 |
| Secret Manager | fixed | 1 active version | 0.06 | 0.06 | 0.00 |
| Artifact Registry storage | fixed | 0.25 GB | 0.03 | 0.03 | 0.00 |
| App/web signing | fixed | Google OAuth plus owner-controlled app/web signing remain external TV-275 approvals; this IaC creates no paid signing resource | 0.00 | 0.00 | 0.00 |
| External providers | fixed | AeroDataBox uses the existing free development plan and Gemini stays disabled; no paid production plan is selected | 0.00 | 0.00 | 0.00 |
### Production · 10k MAU

- Environment: Production
- MAU: 10,000
- Modeled monthly total: **EUR 118.82**
- Gross before free tier: EUR 125.44
- 25% uncertainty reserve: EUR 29.70
- Planning ceiling with uncertainty: EUR 148.52

| Category | Kind | Assumptions | Gross EUR | Free-tier reduction EUR | Billable EUR |
|---|---|---|---:|---:|---:|
| Cloud SQL instance | fixed | 1 × db-custom-2-7680MB, REGIONAL, 730 hours | 108.04 | 0.00 | 108.04 |
| Cloud SQL storage | variable | 50 GB | 8.50 | 0.00 | 8.50 |
| Cloud SQL backups/PITR | variable | 12 GB, 7 daily backups | 1.20 | 0.00 | 1.20 |
| Cloud Run requests | variable | 80,000 requests | 0.03 | 0.03 | 0.00 |
| Cloud Run vCPU | variable | 14,400 vCPU-seconds | 0.35 | 0.35 | 0.00 |
| Cloud Run memory | variable | 14,400 GB-seconds | 0.04 | 0.04 | 0.00 |
| Network egress | variable | 10 GB | 1.20 | 0.12 | 1.08 |
| Cloud Logging | variable | 12 GB | 6.00 | 6.00 | 0.00 |
| Secret Manager | fixed | 1 active version | 0.06 | 0.06 | 0.00 |
| Artifact Registry storage | fixed | 0.25 GB | 0.03 | 0.03 | 0.00 |
| App/web signing | fixed | Google OAuth plus owner-controlled app/web signing remain external TV-275 approvals; this IaC creates no paid signing resource | 0.00 | 0.00 | 0.00 |
| External providers | fixed | AeroDataBox uses the existing free development plan and Gemini stays disabled; no paid production plan is selected | 0.00 | 0.00 | 0.00 |
### Production · 100k MAU

- Environment: Production
- MAU: 100,000
- Modeled monthly total: **EUR 294.45**
- Gross before free tier: EUR 325.34
- 25% uncertainty reserve: EUR 73.61
- Planning ceiling with uncertainty: EUR 368.06

| Category | Kind | Assumptions | Gross EUR | Free-tier reduction EUR | Billable EUR |
|---|---|---|---:|---:|---:|
| Cloud SQL instance | fixed | 1 × db-custom-4-15360MB, REGIONAL, 730 hours | 216.08 | 0.00 | 216.08 |
| Cloud SQL storage | variable | 250 GB | 42.50 | 0.00 | 42.50 |
| Cloud SQL backups/PITR | variable | 60 GB, 7 daily backups | 6.00 | 0.00 | 6.00 |
| Cloud Run requests | variable | 1,000,000 requests | 0.40 | 0.40 | 0.00 |
| Cloud Run vCPU | variable | 400,000 vCPU-seconds | 9.60 | 4.32 | 5.28 |
| Cloud Run memory | variable | 400,000 GB-seconds | 1.08 | 0.97 | 0.11 |
| Network egress | variable | 80 GB | 9.60 | 0.12 | 9.48 |
| Cloud Logging | variable | 80 GB | 40.00 | 25.00 | 15.00 |
| Secret Manager | fixed | 1 active version | 0.06 | 0.06 | 0.00 |
| Artifact Registry storage | fixed | 0.25 GB | 0.03 | 0.03 | 0.00 |
| App/web signing | fixed | Google OAuth plus owner-controlled app/web signing remain external TV-275 approvals; this IaC creates no paid signing resource | 0.00 | 0.00 | 0.00 |
| External providers | fixed | AeroDataBox uses the existing free development plan and Gemini stays disabled; no paid production plan is selected | 0.00 | 0.00 | 0.00 |

## Free-tier limits and assumptions

- Cloud Run: 2,000,000 requests, 180,000 vCPU-seconds, and 360,000 GB-seconds per month.
- Cloud Logging: 50 GB per month.
- Artifact Registry: 0.5 GB storage per month.
- Secret Manager: first 6 versions are not billed in this model.
- Cloud SQL instance, storage, and backups have no applicable free tier in this dossier.
- Cloud Run scale-to-zero is mandatory; the database remains always-on and therefore produces fixed cost.
- Backups use Google-managed encryption and a seven-day on-demand/PITR plan. CMEK is not modeled.
- Direct VPC egress is limited to private ranges; internet egress remains in the modeled network line.

## Uncertainty

- The planning ceiling adds 25% for usage variance, storage growth, request-duration variance, and price-list drift.
- Prices are reviewable model inputs, not a live Google quotation or contractual offer.
- TV-275 must refresh prices and rerun this dossier against the actual project, signing, production provider plans, and observed traffic before any approval or cutover.
- The current owner-approved budget remains **EUR 0**, so every positive scenario remains non-launchable without a new budget decision.

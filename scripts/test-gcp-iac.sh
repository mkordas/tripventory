#!/usr/bin/env bash
# Static fail-closed contract for the TV-714 GCP dry-run.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
iac_dir="$repo_root/deploy/gcp"

bash -n "$repo_root/scripts/validate-gcp-iac.sh"
python3 "$repo_root/scripts/generate-gcp-cost-dossier.py" --check
grep -Fxq 'budget_amount_eur = 0' "$iac_dir/sample.tfvars"
grep -Fxq '  contents: read' "$repo_root/.github/workflows/gcp-iac-check.yml"
grep -Fxq '          persist-credentials: false' "$repo_root/.github/workflows/gcp-iac-check.yml"
! grep -Eq '^[[:space:]]+permissions:' "$repo_root/.github/workflows/gcp-iac-check.yml"
! grep -RInE 'secret_data|service_account_key|GOOGLE_CREDENTIALS|private_key' \
  "$iac_dir"/*.tf "$iac_dir/sample.tfvars" "$repo_root/scripts/validate-gcp-iac.sh" \
  "$repo_root/.github/workflows/gcp-iac-check.yml"
! grep -RInE 'terraform[[:space:]]+apply|gcloud[[:space:]]+(services|run|sql)|provisioners' \
  "$iac_dir"/*.tf "$repo_root/scripts/validate-gcp-iac.sh" "$repo_root/.github/workflows/gcp-iac-check.yml"
! grep -RIniE '(resource|jobs?)[^\n]*worker|motion[^\n]*(service|job)' \
  "$iac_dir"/*.tf "$repo_root/.github/workflows/gcp-iac-check.yml"
test -f "$iac_dir/COST_DOSSIER.md"
printf '%s\n' 'PASS: zero-budget, credential-free, no-provisioning, no-worker IaC contract held.'

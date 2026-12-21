#!/usr/bin/env bash
# Credential-free TV-714 validation: format, provider init, validate, and dry-run plan.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
iac_dir="$repo_root/deploy/gcp"

command -v terraform >/dev/null
terraform -chdir="$iac_dir" fmt -check -recursive
python3 "$repo_root/scripts/generate-gcp-cost-dossier.py" --check
terraform -chdir="$iac_dir" init -backend=false -input=false
terraform -chdir="$iac_dir" validate
test -f "$iac_dir/tests/credential_free.tftest.hcl"
terraform -chdir="$iac_dir" test -filter=tests/credential_free.tftest.hcl -var-file="$iac_dir/sample.tfvars"
printf '%s\n' \
  'PASS: GCP IaC format, provider init, validate, and provider-mocked configuration plan completed.' \
  'The pinned provider schemas were validated. No cloud API calls or provisioning were performed.'

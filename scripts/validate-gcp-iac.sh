#!/usr/bin/env bash
# Credential-free TV-714 validation: format, provider init, validate, and dry-run plan.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
iac_dir="$repo_root/deploy/gcp"
plan_file="$(mktemp)"
trap 'rm -f "$plan_file"' EXIT

command -v terraform >/dev/null
terraform -chdir="$iac_dir" fmt -check -recursive
python3 "$repo_root/scripts/generate-gcp-cost-dossier.py" --check
terraform -chdir="$iac_dir" init -backend=false -input=false
terraform -chdir="$iac_dir" validate
terraform -chdir="$iac_dir" plan \
  -refresh=false \
  -input=false \
  -lock=false \
  -var-file="$iac_dir/sample.tfvars" \
  -out="$plan_file"
printf '%s\n' \
  'PASS: GCP IaC format, provider init, validate, and credential-free dry-run plan completed.' \
  'No cloud account was accessed and no resource was provisioned.'

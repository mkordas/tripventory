#!/usr/bin/env bash
# Static fail-closed contract for the TV-714 GCP dry-run.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
iac_dir="$repo_root/deploy/gcp"

bash -n "$repo_root/scripts/validate-gcp-iac.sh"
python3 "$repo_root/scripts/generate-gcp-cost-dossier.py" --check
reject_matches() {
  local reason="$1" rc
  shift
  if grep "$@"; then
    printf 'FAIL: %s\n' "$reason" >&2
    return 1
  else
    rc=$?
    if [[ "$rc" -ne 1 ]]; then
      printf 'FAIL: could not check %s (grep exit %s)\n' "$reason" "$rc" >&2
      return "$rc"
    fi
  fi
}

grep -Eq '^budget_amount_eur[[:space:]]*=[[:space:]]*0[[:space:]]*$' "$iac_dir/sample.tfvars"
grep -Fxq '  contents: read' "$repo_root/.github/workflows/gcp-iac-check.yml"
grep -Fxq '          persist-credentials: false' "$repo_root/.github/workflows/gcp-iac-check.yml"
reject_matches 'nested workflow permissions' -Eq '^[[:space:]]+permissions:' "$repo_root/.github/workflows/gcp-iac-check.yml"
reject_matches 'credential-bearing fields' -RInE 'secret_data|service_account_key|GOOGLE_CREDENTIALS|private_key' \
  "$iac_dir"/*.tf "$iac_dir/sample.tfvars" "$repo_root/scripts/validate-gcp-iac.sh" \
  "$repo_root/.github/workflows/gcp-iac-check.yml"
reject_matches 'provisioning commands or blocks' -RInE 'terraform[[:space:]]+apply|gcloud[[:space:]]+(services|run|sql)|(^|[^[:alnum:]_])provisioners?([^[:alnum:]_]|$)' \
  "$iac_dir"/*.tf "$repo_root/scripts/validate-gcp-iac.sh" "$repo_root/.github/workflows/gcp-iac-check.yml"
reject_matches 'worker or motion resources' -RIniE '(resource|jobs?).*worker|motion.*(service|job)' \
  "$iac_dir"/*.tf "$repo_root/.github/workflows/gcp-iac-check.yml"
test -f "$iac_dir/COST_DOSSIER.md"
printf '%s\n' 'PASS: static zero-budget, credentials, provisioning and worker checks.'

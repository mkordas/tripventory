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
python3 - "$repo_root/.github/workflows/gcp-iac-check.yml" <<'PY'
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import textwrap

workflow = Path(sys.argv[1]).read_text()
scope = workflow.split("        id: receipt-scope\n", 1)[1]
shell = textwrap.dedent(scope.split("        run: |\n", 1)[1].split("      - ", 1)[0])
assert workflow.count("if: steps.receipt-scope.outputs.receipt_only != 'true'") == 2
assert "Verify fail-closed IaC contract\n        run:" in workflow

with tempfile.TemporaryDirectory() as work:
    root = Path(work)
    receipt = root / "docs/implementation/status/TV-714.md"
    receipt.parent.mkdir(parents=True)
    receipt.write_text("before\n")

    def git(*args):
        return subprocess.check_output(
            ["git", "-C", root, *args], text=True, stderr=subprocess.PIPE,
        ).strip()

    git("init", "--quiet", "-b", "base")
    git("config", "user.name", "IaC routing fixture")
    git("config", "user.email", "fixture@example.test")
    git("config", "commit.gpgsign", "false")
    git("config", "core.filemode", "true")
    git("add", ".")
    git("commit", "-qm", "base")
    base = git("rev-parse", "HEAD")
    git("switch", "-qc", "candidate")
    receipt.write_text("after\n")
    git("commit", "-qam", "receipt")
    head = git("rev-parse", "HEAD")

    def check(event, expected, before=base, head_hint=head):
        output = root / "output"
        output.write_text("")
        subprocess.run(["bash", "-ec", shell], cwd=root, check=True, capture_output=True,
                       env=dict(os.environ, GITHUB_EVENT_NAME=event, GITHUB_SHA=git("rev-parse", "HEAD"),
                                GITHUB_OUTPUT=str(output), PUSH_BEFORE=before, PR_HEAD=head_hint))
        assert output.read_text() == f"receipt_only={str(expected).lower()}\n", event
        output.unlink()

    check("push", True)
    check("push", False, before="0" * 40)
    sibling = git("commit-tree", git("rev-parse", "HEAD^{tree}"), "-p", base, "-m", "unrelated tip")
    check("push", False, before=sibling)
    check("pull_request", False)  # No synthetic merge.
    git("switch", "-q", "base")
    git("merge", "--no-ff", "-qm", "synthetic merge", "candidate")
    check("pull_request", True)
    check("pull_request", False, head_hint=base)
    check("workflow_dispatch", False)
    (root / "unknown").write_text("mixed path\n")
    git("add", "unknown")
    git("commit", "-qm", "unknown mixed change")
    check("push", False)
    git("switch", "-q", "candidate")
    git("update-index", "--chmod=+x", str(receipt.relative_to(root)))
    git("commit", "-qm", "receipt mode change")
    check("push", False)
    git("rm", "-qf", str(receipt.relative_to(root)))
    git("commit", "-qm", "receipt deletion")
    deleted = git("rev-parse", "HEAD")
    check("push", False, before=git("rev-parse", "HEAD^"))
    receipt.parent.mkdir(parents=True, exist_ok=True)
    receipt.write_text("new receipt\n")
    git("add", ".")
    git("commit", "-qm", "receipt addition")
    check("push", False, before=deleted)
PY
printf '%s\n' 'PASS: static zero-budget, credentials, provisioning and worker checks.'

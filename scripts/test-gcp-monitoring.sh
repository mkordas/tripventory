#!/usr/bin/env bash
# Validate the TV-1071 monitoring policy source and its runbook actions.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
policy_path="$repo_root/deploy/gcp/monitoring/alert-policies.yaml"
runbook_path="$repo_root/docs/ops/PRODUCTION_RUNBOOK.md"

[[ -f "$policy_path" && -f "$runbook_path" ]] || {
  printf 'FAIL: monitoring policy or runbook is missing\n' >&2
  exit 1
}

python3 - "$policy_path" "$runbook_path" <<'PY'
import json
import re
import sys
from pathlib import Path

policy_path, runbook_path = map(Path, sys.argv[1:])
document = json.loads(policy_path.read_text(encoding="utf-8"))
runbook = runbook_path.read_text(encoding="utf-8")

assert document["schemaVersion"] == 1
assert document["format"] == "tripventory-google-cloud-monitoring-policy-source"
assert document["provisioned"] is False

policies = document["policies"]
assert isinstance(policies, list) and len(policies) == 8
by_id = {policy["id"]: policy for policy in policies}
assert len(by_id) == len(policies)

expected_ids = {
    "uptime-health-endpoint",
    "http-5xx-rate",
    "p95-request-latency",
    "cloud-sql-cpu-80",
    "cloud-sql-storage-80",
    "budget-50-percent",
    "budget-90-percent",
    "budget-100-percent",
}
assert set(by_id) == expected_ids

for policy_id in sorted(expected_ids):
    policy = by_id[policy_id]
    assert re.fullmatch(r"[a-z0-9-]+", policy_id)
    assert re.fullmatch(r"[^\n]{1,120}", policy["displayName"])
    assert policy["severity"] in {"page", "ticket"}
    assert re.fullmatch(r"[a-z0-9-]+", policy["action"]["runbookAnchor"])
    assert re.fullmatch(r"[^\n]{1,240}", policy["action"]["summary"])
    anchor = policy["action"]["runbookAnchor"]
    assert f'<a id="{anchor}"></a>' in runbook, f"missing runbook anchor: {anchor}"

uptime = by_id["uptime-health-endpoint"]["condition"]
assert uptime == {
    "type": "uptime",
    "path": "/actuator/health",
    "successStatus": 200,
    "period": "60s",
}

error_rate = by_id["http-5xx-rate"]["condition"]
assert error_rate["type"] == "request-error-rate"
assert error_rate["threshold"] == 0.02
assert error_rate["window"] == "300s"
assert error_rate["numeratorStatusClass"] == "5xx"

latency = by_id["p95-request-latency"]["condition"]
assert latency["type"] == "latency-percentile"
assert latency["percentile"] == 95
assert latency["threshold"] == "1.5s"
assert latency["window"] == "300s"
assert latency["alignment"] == "ALIGN_PERCENTILE_95"

for policy_id in ("cloud-sql-cpu-80", "cloud-sql-storage-80"):
    condition = by_id[policy_id]["condition"]
    assert condition["type"] == "database-utilization"
    assert condition["threshold"] == 0.8
    assert condition["window"] == "300s"
    assert condition["alignment"] == "ALIGN_MEAN"
assert by_id["cloud-sql-cpu-80"]["condition"]["metric"].endswith("/database/cpu/utilization")
assert by_id["cloud-sql-storage-80"]["condition"]["metric"].endswith("/database/disk/utilization")

budgets = [by_id[f"budget-{percent}-percent"] for percent in (50, 90, 100)]
for policy in budgets:
    condition = policy["condition"]
    assert condition["type"] == "budget"
    assert condition["spendBasis"] == "CURRENT_SPEND"
assert [policy["condition"]["thresholdPercent"] for policy in budgets] == [50, 90, 100]

serialized = json.dumps(document)
for forbidden in ("service_account_key", "private_key", "credentials", "token", "password"):
    assert forbidden not in serialized.lower(), f"forbidden policy field/value: {forbidden}"

required_runbook_sections = (
    "## Deploy",
    "## Rollback",
    "## Restore",
    "## Incident response",
    "### Revoke all live links",
    "### OAuth credentials and identifiers",
    "### VAPID key pair",
    "### Share-token pepper",
    "## On-call checklist",
)
for heading in required_runbook_sections:
    assert heading in runbook, f"missing runbook section: {heading}"
assert "Recovery point objective (RPO) | 24 hours" in runbook
assert "Recovery time objective (RTO) | 4 hours" in runbook
assert "TRIPVENTORY_VAPID_PUBLIC_KEY" in runbook
assert "TRIPVENTORY_VAPID_PRIVATE_KEY" in runbook
assert "TRIPVENTORY_SHARE_TOKEN_PEPPER" in runbook
assert "UPDATE live_link" in runbook
assert "redacted_share_snapshot" in runbook
PY

printf '%s\n' 'PASS: all monitoring policies have a valid schema and runbook action.'

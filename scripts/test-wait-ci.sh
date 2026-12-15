#!/usr/bin/env bash
# Offline unit tests for scripts/wait-ci.sh workflow deduplication and verdict logic.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
fail=0

run_eval() { # name expected_rc extra_flag json_payload
  local name="$1" expected="$2" extra="$3" payload="$4" file rc
  file="$tmp/${name//[^a-zA-Z0-9]/_}.json"
  printf '%s' "$payload" > "$file"
  set +e
  if [ -n "$extra" ]; then
    bash "$root/scripts/wait-ci.sh" --evaluate-json "$file" "$extra" >/dev/null 2>&1
    rc=$?
  else
    bash "$root/scripts/wait-ci.sh" --evaluate-json "$file" >/dev/null 2>&1
    rc=$?
  fi
  set -e
  if [ "$rc" = "$expected" ]; then
    echo "ok   $name"
  else
    echo "FAIL $name: expected exit $expected, got $rc"
    fail=1
  fi
}

run_eval "empty runs -> pending" 2 "" '{"workflow_runs":[]}'

run_eval "superseded cancelled + newest green -> pass" 0 "" '{
  "workflow_runs": [
    {"id": 100, "workflow_id": 1, "name": "Tripventory CI", "status": "completed", "conclusion": "cancelled", "created_at": "2026-12-15T10:00:00Z"},
    {"id": 101, "workflow_id": 1, "name": "Tripventory CI", "status": "completed", "conclusion": "success", "created_at": "2026-12-15T10:00:10Z"},
    {"id": 102, "workflow_id": 2, "name": "PR body", "status": "completed", "conclusion": "success", "created_at": "2026-12-15T10:00:10Z"}
  ]
}'

run_eval "in_progress + green -> pending" 2 "" '{
  "workflow_runs": [
    {"id": 101, "workflow_id": 1, "name": "Tripventory CI", "status": "in_progress", "conclusion": null, "created_at": "2026-12-15T10:00:10Z"},
    {"id": 102, "workflow_id": 2, "name": "PR body", "status": "completed", "conclusion": "success", "created_at": "2026-12-15T10:00:10Z"}
  ]
}'

run_eval "failure while other pending -> fail fast" 1 "" '{
  "workflow_runs": [
    {"id": 101, "workflow_id": 1, "name": "Tripventory CI", "status": "in_progress", "conclusion": null, "created_at": "2026-12-15T10:00:10Z"},
    {"id": 102, "workflow_id": 2, "name": "PR body", "status": "completed", "conclusion": "failure", "created_at": "2026-12-15T10:00:10Z"}
  ]
}'

run_eval "failure with --no-fail-fast while other pending -> still pending" 2 "--no-fail-fast" '{
  "workflow_runs": [
    {"id": 101, "workflow_id": 1, "name": "Tripventory CI", "status": "in_progress", "conclusion": null, "created_at": "2026-12-15T10:00:10Z"},
    {"id": 102, "workflow_id": 2, "name": "PR body", "status": "completed", "conclusion": "failure", "created_at": "2026-12-15T10:00:10Z"}
  ]
}'

run_eval "latest run manually cancelled -> fail" 1 "" '{
  "workflow_runs": [
    {"id": 105, "workflow_id": 1, "name": "Tripventory CI", "status": "completed", "conclusion": "cancelled", "created_at": "2026-12-15T10:00:10Z"}
  ]
}'

[ "$fail" -eq 0 ] && echo "all wait-ci cases passed" || { echo "wait-ci tests FAILED" >&2; exit 1; }

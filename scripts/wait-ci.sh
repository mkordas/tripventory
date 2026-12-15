#!/usr/bin/env bash
# Quiet, token-efficient GitHub Actions CI waiter for a PR (zero polling spam).
# Deduplicates workflow runs by workflow_id (keeping only the latest run per workflow) so superseded
# draft/synchronize cancellations never produce false failures. On completion or failure, prints one
# concise table plus compact `scripts/ci-failures.sh` output for failed runs.
#
# Usage:
#   scripts/wait-ci.sh <pr-number> [--timeout <sec>] [--interval <sec>] [--no-fail-fast]
#   scripts/wait-ci.sh --evaluate-json <runs.json> [--no-fail-fast]   # offline unit-test mode
set -euo pipefail
cd "$(dirname "$0")/.."

usage() {
  sed -n '2,9p' "$0" | sed 's/^# \{0,1\}//'
  exit 2
}

pr=""
eval_json=""
timeout_s=1800
interval_s=20
fail_fast=1

while [ "$#" -gt 0 ]; do
  case "$1" in
    --evaluate-json)
      eval_json="${2:-}"; [ -n "$eval_json" ] || usage; shift 2 ;;
    --timeout)
      timeout_s="${2:-}"; [ -n "$timeout_s" ] || usage; shift 2 ;;
    --interval)
      interval_s="${2:-}"; [ -n "$interval_s" ] || usage; shift 2 ;;
    --no-fail-fast)
      fail_fast=0; shift ;;
    -h|--help)
      usage ;;
    *)
      if [ -z "$pr" ] && [[ "$1" =~ ^[0-9]+$ ]]; then
        pr="$1"; shift
      else
        usage
      fi ;;
  esac
done

evaluate_runs_py() {
  python3 -I - "$1" "$2" <<'PY'
import json, sys

path = sys.argv[1]
fail_fast = sys.argv[2] == "1"

with open(path, encoding="utf-8") as fh:
    payload = json.load(fh)
runs = payload.get("workflow_runs", []) if isinstance(payload, dict) else payload

if not runs:
    print("STATUS PENDING")
    print("SUMMARY No workflow runs yet")
    sys.exit(2)

latest_by_wf = {}
for r in runs:
    wf_key = str(r.get("workflow_id") or r.get("name") or r.get("id"))
    sort_key = (r.get("created_at") or "", int(r.get("id") or 0))
    prev = latest_by_wf.get(wf_key)
    if prev is None or sort_key > prev[0]:
        latest_by_wf[wf_key] = (sort_key, r)

latest = [v[1] for v in latest_by_wf.values()]
latest.sort(key=lambda r: (r.get("name") or "", int(r.get("id") or 0)))

ok_conclusions = {"success", "neutral", "skipped"}
hard_fail = {"failure", "timed_out", "action_required", "startup_failure"}

failed_ids = []
lines = []
all_completed = True
for r in latest:
    status = r.get("status") or "unknown"
    conclusion = r.get("conclusion") or "-"
    name = r.get("name") or "workflow"
    rid = int(r.get("id") or 0)
    if status != "completed":
        all_completed = False
    if conclusion in hard_fail or (status == "completed" and conclusion not in ok_conclusions):
        failed_ids.append(str(rid))
    lines.append(f"  {status:11s} {conclusion:10s} {name} (run {rid})")

has_hard_fail = any((r.get("conclusion") or "") in hard_fail for r in latest)
if (fail_fast and has_hard_fail) or (all_completed and failed_ids):
    print("STATUS FAIL")
    print("FAILED_IDS " + " ".join(failed_ids))
    print("\n".join(lines))
    sys.exit(1)

if not all_completed:
    print("STATUS PENDING")
    print("\n".join(lines))
    sys.exit(2)

print("STATUS PASS")
print(f"SUMMARY {len(latest)} workflow(s) green")
print("\n".join(lines))
sys.exit(0)
PY
}

if [ -n "$eval_json" ]; then
  set +e
  out="$(evaluate_runs_py "$eval_json" "$fail_fast")"
  rc=$?
  set -e
  printf '%s\n' "$out"
  exit "$rc"
fi

[ -n "$pr" ] || usage

repo="${GITHUB_REPOSITORY:-$(git remote get-url origin | sed -E 's#^.*github\.com[:/]##; s#\.git$##')}"
pr_json="$(gh api "repos/$repo/pulls/$pr")"
head_sha="$(printf '%s' "$pr_json" | python3 -I -c 'import json,sys; print(json.load(sys.stdin)["head"]["sha"])')"

start_ts="$(date +%s)"
tmp_runs="$(mktemp)"
trap 'rm -f "$tmp_runs"' EXIT

while :; do
  gh api "repos/$repo/actions/runs?head_sha=$head_sha&per_page=100" > "$tmp_runs"
  set +e
  out="$(evaluate_runs_py "$tmp_runs" "$fail_fast")"
  rc=$?
  set -e

  if [ "$rc" -eq 0 ] || [ "$rc" -eq 1 ]; then
    merge_info="$(gh api "repos/$repo/pulls/$pr" --jq '"draft=\(.draft) mergeable=\(.mergeable) mergeable_state=\(.mergeable_state)"')"
    echo "PR #$pr (${head_sha:0:8}) $merge_info"
    printf '%s\n' "$out"
    if [ "$rc" -eq 1 ]; then
      failed_ids="$(printf '%s\n' "$out" | sed -n 's/^FAILED_IDS //p')"
      for rid in $failed_ids; do
        echo "--- scripts/ci-failures.sh $rid ---"
        bash scripts/ci-failures.sh "$rid" || true
      done
    fi
    exit "$rc"
  fi

  now_ts="$(date +%s)"
  elapsed=$((now_ts - start_ts))
  if [ "$elapsed" -ge "$timeout_s" ]; then
    merge_info="$(gh api "repos/$repo/pulls/$pr" --jq '"draft=\(.draft) mergeable=\(.mergeable) mergeable_state=\(.mergeable_state)"')"
    echo "PR #$pr (${head_sha:0:8}) TIMEOUT after ${elapsed}s ($merge_info)"
    printf '%s\n' "$out"
    exit 124
  fi

  sleep "$interval_s"
done

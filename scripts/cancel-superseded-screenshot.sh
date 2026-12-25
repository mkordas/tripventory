#!/usr/bin/env bash
# Caller holds the same per-PR write lock as the trusted publisher, and has
# already uploaded the replacement plan. Never cancel current, manual or CI runs.
set -euo pipefail
[[ "$OLD_RUN" =~ ^[1-9][0-9]*$ && "$OLD_RUN" != "$GITHUB_RUN_ID" && "$PR" =~ ^[1-9][0-9]*$ ]] || exit 0
repo="$GITHUB_REPOSITORY"
run="$(gh api --method GET "repos/$repo/actions/runs/$OLD_RUN")"
if ! jq -e --arg repo "$repo" --arg id "$OLD_RUN" '
  (.id | tostring) == $id and .repository.full_name == $repo and
  .path == ".github/workflows/pr-screenshots.yml" and .event == "pull_request_target" and
  (.status == "queued" or .status == "in_progress" or .status == "requested" or .status == "waiting" or .status == "pending")
' <<<"$run" >/dev/null; then exit 0; fi

# pull_request_target run metadata may not include a PR. Bind the prior trusted
# reservation to this PR using its immutable controller-uploaded plan artifact.
# Missing/expired/unreadable or invalid evidence fails closed. Never execute it.
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
# Bound the download on both macOS and Linux without GNU coreutils.
if ! python3 -I -c '
import subprocess
import sys

try:
    subprocess.run(sys.argv[1:], timeout=20, check=True)
except (OSError, subprocess.SubprocessError):
    sys.exit(1)
' gh run download "$OLD_RUN" --repo "$repo" --name pr-head-plan --dir "$work"; then
  echo "Prior screenshot plan unavailable; leaving run untouched."
  exit 0
fi
plan="$work/plan.json"
[[ -f "$plan" && ! -L "$plan" ]] || exit 0
[[ "$(wc -c < "$plan")" -le 8388608 ]] || exit 0
if ! jq -e --arg pr "$PR" '
  (.pr | tostring) == $pr and (.head | type) == "string" and
  (.head | test("^[0-9a-f]{40}$")) and .revision == .head and
  (.key | type) == "string" and (.key | test("^[0-9a-f]{16}$"))
' "$plan" >/dev/null; then exit 0; fi
# No mutation retries. A terminal race is harmless, and replacement stays valid.
gh api --method POST "repos/$repo/actions/runs/$OLD_RUN/cancel" >/dev/null
echo "Canceled superseded screenshot run $OLD_RUN for PR #$PR."

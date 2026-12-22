#!/usr/bin/env bash
# Caller holds the same per-PR write lock as the trusted publisher, and has
# already uploaded the replacement plan. Never cancel the current run or a CI run.
set -euo pipefail
[[ "$OLD_RUN" =~ ^[1-9][0-9]*$ && "$OLD_RUN" != "$GITHUB_RUN_ID" ]] || exit 0
repo="$GITHUB_REPOSITORY"
run="$(gh api --method GET "repos/$repo/actions/runs/$OLD_RUN")"
if jq -e --arg repo "$repo" --arg id "$OLD_RUN" '
  (.id | tostring) == $id and .repository.full_name == $repo and
  .path == ".github/workflows/pr-screenshots.yml" and
  (.status == "queued" or .status == "in_progress" or .status == "requested" or .status == "waiting" or .status == "pending")
' <<<"$run" >/dev/null; then
  # No mutation retries. A terminal race is harmless, and replacement stays valid.
  gh api --method POST "repos/$repo/actions/runs/$OLD_RUN/cancel" >/dev/null
  echo "Canceled superseded screenshot run $OLD_RUN."
fi

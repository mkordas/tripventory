#!/usr/bin/env bash
# Opportunistic only: a miss never changes the original HEAD plan or environment.
set -euo pipefail
engine="$(cd "$(dirname "$0")" && pwd)"
original="$RUNNER_TEMP/pr-screenshots"
late="$RUNNER_TEMP/pr-screenshots-late"
rc=0
candidate="$(timeout 340s python3 "$engine/pr-screenshots.py" late-merge-plan \
  --repo "$GITHUB_REPOSITORY" --pr "$PR" --head "$HEAD_SHA" \
  --dir "$original" --digest "$PLAN_DIGEST" --out "$late" \
  --wait-seconds 300 --reservation "$GITHUB_RUN_ID")" || rc=$?
if [[ "$rc" == 3 ]]; then
  echo "obsolete=true" >> "$GITHUB_OUTPUT"
  exit 0
fi
if [[ "$rc" != 0 || -z "$candidate" ]]; then
  echo "No late exact merge bundle; continuing with HEAD."
  exit 0
fi
revision="$(jq -er .revision <<<"$candidate")"
base="$(jq -er .base <<<"$candidate")"
run="$(jq -er .run <<<"$candidate")"
digest="$(sha256sum "$late/plan.json" | cut -d' ' -f1)"
bundle_env="$(mktemp "$RUNNER_TEMP/late-bundle-env.XXXXXX")"
trap 'rm -f "$bundle_env"' EXIT
if ! SCREENSHOT_PLAN_DIR="$late" SCREENSHOT_BUNDLE_ENV="$bundle_env" \
    BUNDLE_RUN="$run" REVISION="$revision" PLAN_DIGEST="$digest" \
    timeout 90s bash "$engine/reuse-screenshot-bundle.sh"; then
  echo "Late bundle failed identity or download verification; continuing with HEAD."
  exit 0
fi
# Only a fully verified download changes the selected source. No PR code has run.
cat "$bundle_env" >> "$GITHUB_ENV"
printf 'REVISION=%s\nBASE_SHA=%s\nBUNDLE_RUN=%s\nSOURCE_MODE=merge\nPLAN_DIGEST=%s\nTRIPVENTORY_SCREENSHOT_DIR=%s\n' \
  "$revision" "$base" "$run" "$digest" "$late" >> "$GITHUB_ENV"
printf 'selected=true\nrevision=%s\ndigest=%s\n' "$revision" "$digest" >> "$GITHUB_OUTPUT"

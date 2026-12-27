#!/usr/bin/env bash
# The trusted request reserved one already-available CI run. Any miss fails
# this optional attempt, never starts a merge build, and triggers HEAD fallback.
set -euo pipefail
[[ "$BUNDLE_RUN" =~ ^[1-9][0-9]*$ && "$REVISION" =~ ^[0-9a-f]{40}$ ]]
repo="$GITHUB_REPOSITORY"
verify_bundle() {
  python3 "$(dirname "$0")/pr-screenshots.py" verify-merge-bundle \
    --repo "$repo" --pr "$PR" --head "$HEAD_SHA" --run "$BUNDLE_RUN" --revision "$REVISION" \
    --dir "${SCREENSHOT_PLAN_DIR:-$RUNNER_TEMP/pr-screenshots}" --digest "$PLAN_DIGEST"
}
verify_bundle
root="$(mktemp -d "$RUNNER_TEMP/screenshot-bundle.XXXXXX")"
gh run download "$BUNDLE_RUN" --repo "$repo" --name web-e2e-revision --dir "$root/identity"
[[ -f "$root/identity/web-e2e-revision.txt" && "$(cat "$root/identity/web-e2e-revision.txt")" == "$REVISION" ]] || {
  echo "Retained bundle belongs to a different revision; falling back to HEAD."
  exit 1
}
# With multiple named artifacts gh extracts each into its own named directory.
gh run download "$BUNDLE_RUN" --repo "$repo" \
  --name web-e2e-backend-jar --name web-e2e-wasm-dist --dir "$root"
backend="$root/web-e2e-backend-jar"
web="$root/web-e2e-wasm-dist"
mapfile -t jars < <(find "$backend" -maxdepth 1 -name 'backend-*.jar' ! -name '*-plain.jar' -type f)
[[ "${#jars[@]}" == 1 && -s "${jars[0]}" && -f "$web/index.html" && -f "$web/preview-web-mode.txt" && "$(cat "$web/preview-web-mode.txt")" == production-v1 ]] || {
  echo "Incomplete or incompatible production bundle; falling back to HEAD."
  exit 1
}
verify_bundle
printf 'TRIPVENTORY_BACKEND_JAR=%s\nTRIPVENTORY_WEB_DIST_DIR=%s\n' "${jars[0]}" "$web" >> "${SCREENSHOT_BUNDLE_ENV:-$GITHUB_ENV}"
echo "Reusing exact merge bundle from run $BUNDLE_RUN."

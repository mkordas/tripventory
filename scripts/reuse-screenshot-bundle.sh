#!/usr/bin/env bash
# A bundle without an exact revision manifest is a cache miss, not proof.
set -euo pipefail
root="$(mktemp -d "$RUNNER_TEMP/screenshot-bundle.XXXXXX")"
repo="$GITHUB_REPOSITORY"
runs="$(gh api --paginate --slurp "repos/$repo/actions/workflows/ci.yml/runs?event=pull_request&head_sha=$HEAD_SHA&per_page=100" | jq -r --argjson pr "$PR" '[.[] .workflow_runs[] | select(any(.pull_requests[]?; .number == $pr))][0:5][] .id')"
while IFS= read -r run; do
  [[ "$run" =~ ^[0-9]+$ ]] || continue
  dir="$root/$run"
  mkdir -p "$dir"
  if ! gh run download "$run" --repo "$repo" --name web-e2e-revision --dir "$dir/identity"; then continue; fi
  [[ -f "$dir/identity/web-e2e-revision.txt" && "$(cat "$dir/identity/web-e2e-revision.txt")" == "$REVISION" ]] || continue
  if ! gh run download "$run" --repo "$repo" --name web-e2e-backend-jar --dir "$dir/backend"; then continue; fi
  if ! gh run download "$run" --repo "$repo" --name web-e2e-wasm-dist --dir "$dir/web"; then continue; fi
  jar="$(find "$dir/backend" -maxdepth 1 -name 'backend-*.jar' ! -name '*-plain.jar' | head -n 1)"
  [[ -f "$jar" && -f "$dir/web/index.html" ]] || continue
  printf 'TRIPVENTORY_BACKEND_JAR=%s\nTRIPVENTORY_WEB_DIST_DIR=%s\n' "$jar" "$dir/web" >> "$GITHUB_ENV"
  echo "Reusing exact merge bundle from run $run."
  exit 0
done <<< "$runs"
echo "No matching retained bundle; build the current revision."

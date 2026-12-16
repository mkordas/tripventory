#!/usr/bin/env bash
# Exact HEAD production bundle cache. Unprivileged renderer only.
set -euo pipefail
[[ "$HEAD_SHA" =~ ^[0-9a-f]{40}$ && "$REVISION" == "$HEAD_SHA" ]]
[[ "$PR" =~ ^[1-9][0-9]*$ ]]
name="screenshot-head-v1-$PR-$HEAD_SHA"
root="$RUNNER_TEMP/head-screenshot-bundle"
validate() {
  [[ -f "$root/revision.txt" && "$(cat "$root/revision.txt")" == "$HEAD_SHA" &&
     -s "$root/backend.jar" && -f "$root/web/index.html" &&
     -f "$root/web/preview-web-mode.txt" && "$(cat "$root/web/preview-web-mode.txt")" == production-v1 ]]
}
export_bundle() {
  validate
  printf 'TRIPVENTORY_BACKEND_JAR=%s\nTRIPVENTORY_WEB_DIST_DIR=%s\n' "$root/backend.jar" "$root/web" >> "$GITHUB_ENV"
}
case "$1" in
  restore)
    # Probe only retained artifacts. Limit the search and never poll another run.
    listing="$(gh api "repos/$GITHUB_REPOSITORY/actions/artifacts?name=$name&per_page=5")"
    mapfile -t runs < <(jq -r --arg name "$name" --arg current "$GITHUB_RUN_ID" '.artifacts[] | select(.name == $name and .expired == false and .size_in_bytes > 0) | .workflow_run.id | tostring | select(. != $current)' <<<"$listing")
    for run in "${runs[@]}"; do
      [[ "$run" =~ ^[1-9][0-9]*$ ]] || continue
      metadata="$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$run")" || continue
      jq -e --arg repo "$GITHUB_REPOSITORY" '.repository.full_name == $repo and (.path | split("@")[0]) == ".github/workflows/pr-screenshots.yml" and (.event == "pull_request_target" or .event == "issue_comment" or .event == "workflow_dispatch")' <<<"$metadata" >/dev/null || continue
      rm -rf "$root"
      mkdir -p "$root"
      if gh run download "$run" --repo "$GITHUB_REPOSITORY" --name "$name" --dir "$root" && validate; then
        export_bundle
        echo "Reused exact HEAD production bundle from run $run."
        exit 0
      fi
    done
    echo "No usable exact HEAD bundle; build HEAD."
    exit 1
    ;;
  save)
    [[ "$(git rev-parse HEAD)" == "$HEAD_SHA" ]]
    rm -rf "$root"
    mkdir -p "$root/web"
    mapfile -t jars < <(find backend/build/libs -maxdepth 1 -name 'backend-*.jar' ! -name '*-plain.jar' -type f)
    [[ "${#jars[@]}" == 1 && -s "${jars[0]}" ]]
    cp "${jars[0]}" "$root/backend.jar"
    cp -a composeApp/build/dist/wasmJs/productionExecutable/. "$root/web/"
    printf '%s\n' "$HEAD_SHA" > "$root/revision.txt"
    printf '%s\n' production-v1 > "$root/web/preview-web-mode.txt"
    export_bundle
    ;;
  *) exit 2 ;;
esac

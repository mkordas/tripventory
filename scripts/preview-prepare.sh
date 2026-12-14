#!/usr/bin/env bash
# Resolve immutable source metadata, reuse exact artifacts where possible, and pack only what the runtime needs.
set -euo pipefail
mode=${1:?resolve or pack}; shift
repo=${GITHUB_REPOSITORY:?}
tmp=${RUNNER_TEMP:?}
archive="$tmp/preview.tar.gz"
pack() {
  local jars="$1" web="$2" sha="$3" key="$4" stage
  local found=()
  mapfile -t found < <(find "$jars" -maxdepth 1 -type f -name 'backend-*.jar' ! -name '*-plain.jar')
  [[ ${#found[@]} == 1 && -f "$web/index.html" && -f "$web/composeApp.js" ]] || {
    echo "Expected exactly one boot JAR and a complete Wasm distribution." >&2; return 1;
  }
  stage="$(mktemp -d "$tmp/preview-pack.XXXXXX")" || return 1
  # pack also runs as a conditional, where Bash errexit is disabled. Publish only a complete archive.
  if cp "${found[0]}" "$stage/app.jar" &&
     cp -R "$web" "$stage/web" &&
     printf '%s\n' "$sha" >"$stage/head" &&
     printf '%s\n' "$key" >"$stage/backend-key" &&
     tar -I 'gzip -1' -cf "$archive.tmp" -C "$stage" . &&
     mv "$archive.tmp" "$archive"; then
    rm -rf "$stage"
    return 0
  fi
  rm -rf "$stage"
  rm -f "$archive.tmp"
  return 1
}
if [[ "$mode" == pack ]]; then pack "$@"; exit; fi
[[ "$mode" == resolve ]] || exit 2
sha=${PREVIEW_SHA:?}
[[ "$sha" =~ ^[a-f0-9]{40}$ ]] || exit 2
tree="$(gh api "repos/$repo/git/commits/$sha" --jq .tree.sha)"
[[ "$tree" =~ ^[a-f0-9]{40}$ ]] || exit 1
# Backend and shared source, Gradle/toolchain inputs only. UI-only edits preserve the demo database.
key="$(gh api "repos/$repo/git/trees/$tree" |
  jq -er '[.tree[] | select(.path == "backend" or .path == "shared" or .path == "gradle" or
    .path == "build.gradle.kts" or .path == "settings.gradle.kts" or .path == "gradle.properties" or .path == "gradlew")]
    | sort_by(.path) | if length == 7 then .[] | "\(.path):\(.sha)" else error("missing build inputs") end' |
  sha256sum | cut -d' ' -f1)"
gh api --silent "repos/$repo/contents/backend/src/main/resources/catalogue/local-demo/preview-flights.tsv?ref=$sha" ||
  { echo "This PR predates Preview Lite. Merge current main into it and request preview again." >&2; exit 1; }
rm -f "$archive"
source=compile
reuse="$tmp/preview-reuse"
mkdir -p "$reuse"
# Repeated explicit requests for the exact SHA: use our own previous retained bundle.
while IFS= read -r run; do
  [[ "$run" =~ ^[0-9]+$ ]] || continue
  if ! gh api "repos/$repo/actions/runs/$run" |
    jq -e --arg owner "$GITHUB_REPOSITORY_OWNER" '
      .event == "pull_request_target" and .actor.login == $owner and
      (.path | startswith(".github/workflows/pr-preview.yml"))' >/dev/null; then continue; fi
  rm -rf "$reuse/bundle"
  if gh run download "$run" -R "$repo" -n "preview-$sha" -D "$reuse/bundle" &&
     [[ "$(tar -xOzf "$reuse/bundle/preview.tar.gz" ./head)" == "$sha" &&
        "$(tar -xOzf "$reuse/bundle/preview.tar.gz" ./backend-key)" == "$key" ]]; then
    mv "$reuse/bundle/preview.tar.gz" "$archive"
    source=retained-preview
    break
  fi
done < <(gh api "repos/$repo/actions/artifacts?name=preview-$sha&per_page=30" |
  jq -r '.artifacts[] | select(.expired == false) | .workflow_run.id' || true)
# Normal CI builds the merge ref; only reuse it if its actual source tree equals this requested head.
if [[ ! -f "$archive" ]]; then
  while IFS= read -r run; do
    [[ "$run" =~ ^[0-9]+$ ]] || continue
    rm -rf "$reuse/ci"
    if gh run download "$run" -R "$repo" -n web-e2e-preview-tree -D "$reuse/ci/tree" &&
       [[ "$(cat "$reuse/ci/tree/preview-tree.txt")" == "$tree" ]] &&
       gh run download "$run" -R "$repo" -n web-e2e-backend-jar -D "$reuse/ci/backend" &&
       gh run download "$run" -R "$repo" -n web-e2e-wasm-dist -D "$reuse/ci/web" &&
       pack "$reuse/ci/backend" "$reuse/ci/web" "$sha" "$key"; then
      source=normal-ci
      break
    fi
  done < <(gh api "repos/$repo/actions/workflows/ci.yml/runs?event=pull_request&head_sha=$sha&per_page=20" |
    jq -r --arg repo "$repo" '.workflow_runs[] | select(.head_repository.full_name == $repo) | .id' || true)
fi
cached=false
[[ ! -f "$archive" ]] || cached=true
printf 'backend_key=%s\ncached=%s\nsource=%s\n' "$key" "$cached" "$source" >>"$GITHUB_OUTPUT"
echo "Preview artifact source: $source"

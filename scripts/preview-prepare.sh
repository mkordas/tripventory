#!/usr/bin/env bash
# Resolve immutable source metadata, reuse exact artifacts where possible, and pack only what the runtime needs.
set -euo pipefail
mode=${1:?resolve or pack}; shift
repo=${GITHUB_REPOSITORY:?}
tmp=${RUNNER_TEMP:?}
archive="$tmp/preview.tar.gz"
production_web() {
  [[ -f "$1/index.html" && -f "$1/composeApp.js" &&
     "$(cat "$1/preview-web-mode.txt" 2>/dev/null)" == production-v1 ]]
}
pack() {
  local jars="$1" web="$2" sha="$3" key="$4" stage
  local found=()
  mapfile -t found < <(find "$jars" -maxdepth 1 -type f -name 'backend-*.jar' ! -name '*-plain.jar')
  [[ ${#found[@]} == 1 ]] && production_web "$web" || {
    echo "Expected exactly one boot JAR and a marked production Wasm distribution." >&2; return 1;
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

metadata() {
  local requested="${PREVIEW_SHA:?}" effective merge parents pr_json
  [[ "$requested" =~ ^[a-f0-9]{40}$ ]] || return 1
  effective="$requested"
  # Prefer GitHub's immutable test merge of this exact PR head and trusted default-branch SHA. This also supports
  # branches created before the preview infrastructure, without pushing/merging their branch.
  if [[ -n "${PREVIEW_PR:-}" && -n "${PREVIEW_BASE_SHA:-}" ]]; then
    pr_json="$(gh api "repos/$repo/pulls/$PREVIEW_PR")"
    merge="$(jq -r --arg head "$requested" --arg base "$PREVIEW_BASE_SHA" \
      'select(.head.sha == $head and .base.sha == $base and .mergeable == true) | .merge_commit_sha // empty' <<<"$pr_json")"
    if [[ "$merge" =~ ^[a-f0-9]{40}$ ]]; then
      parents="$(gh api "repos/$repo/git/commits/$merge" --jq '[.parents[].sha] | join(":")')"
      if [[ "$parents" == "$PREVIEW_BASE_SHA:$requested" ]]; then effective="$merge"; fi
    fi
  fi
  gh api --silent "repos/$repo/contents/.devcontainer/preview/contract-v2?ref=$effective" ||
    { echo "No compatible preview source. Resolve merge conflicts or update the PR and request again." >&2; return 1; }
  tree="$(gh api "repos/$repo/git/commits/$effective" --jq .tree.sha)"
  [[ "$tree" =~ ^[a-f0-9]{40}$ ]] || return 1
  root="$(gh api "repos/$repo/git/trees/$tree")"
  # Include build inputs conservatively; frontend-only edits do not invalidate backend data.
  common='["shared","gradle","build.gradle.kts","settings.gradle.kts","gradle.properties","gradlew",".gitattributes","catalogue-art"]'
  component_key() {
    local module="$1"
    jq -er --arg module "$module" --argjson common "$common" '
      [.tree[] | select(.path as $p | (($common | index($p)) != null or $p == $module or
        ($module == "composeApp" and $p == "kotlin-js-store")))] | sort_by(.path) |
      if any(.[]; .path == $module) then .[] | "\(.path):\(.sha)" else error("missing module") end
    ' <<<"$root" | sha256sum | cut -d' ' -f1
  }
  key="$(component_key backend)"
  # Development and optimized production components must never share a cache key.
  web_key="$(printf 'production-v1:%s\n' "$(component_key composeApp)" | sha256sum | cut -d' ' -f1)"
  sha="$effective"
  printf 'sha=%s\ntree=%s\nbackend_key=%s\nweb_key=%s\n' "$sha" "$tree" "$key" "$web_key" >>"$GITHUB_OUTPUT"
}
if [[ "$mode" == metadata ]]; then metadata; exit; fi
[[ "$mode" == resolve || "$mode" == components ]] || exit 2
sha=${PREVIEW_EFFECTIVE_SHA:?}
tree=${PREVIEW_SOURCE_TREE:?}
key=${PREVIEW_BACKEND_KEY:?}
web_key=${PREVIEW_WEB_KEY:?}
[[ "$sha" =~ ^[a-f0-9]{40}$ && "$tree" =~ ^[a-f0-9]{40}$ && "$key" =~ ^[a-f0-9]{64}$ && "$web_key" =~ ^[a-f0-9]{64}$ ]] || exit 2
trusted_run() {
  gh api "repos/$repo/actions/runs/$1" |
    jq -e --arg owner "$GITHUB_REPOSITORY_OWNER" '
      .event == "pull_request_target" and .actor.login == $owner and
      (.path | startswith(".github/workflows/pr-preview.yml")) and
      (.display_title | startswith("TV preview request preview "))' >/dev/null
}
component() {
  local name="$1" destination="$2" run
  while IFS= read -r run; do
    [[ "$run" =~ ^[0-9]+$ ]] && trusted_run "$run" || continue
    rm -rf "$destination"
    if gh run download "$run" -R "$repo" -n "$name" -D "$destination"; then
      if [[ "$name" == preview-backend-* ]]; then
        [[ "$(find "$destination" -maxdepth 1 -type f -name 'backend-*.jar' ! -name '*-plain.jar' | wc -l)" -eq 1 ]] && return 0
      else
        production_web "$destination" && return 0
      fi
    fi
  done < <(gh api "repos/$repo/actions/artifacts?name=$name&per_page=30" |
    jq -r '.artifacts[] | select(.expired == false) | .workflow_run.id' || true)
  rm -rf "$destination"
  return 1
}
if [[ "$mode" == components ]]; then
  backend=false; web=false
  if component "preview-backend-$key" "$tmp/preview-components/backend"; then backend=true; fi
  if component "preview-web-$web_key" "$tmp/preview-components/web"; then web=true; fi
  printf 'backend=%s\nweb=%s\n' "$backend" "$web" >>"$GITHUB_OUTPUT"
  exit 0
fi
rm -f "$archive"
source=compile
reuse="$tmp/preview-reuse"
mkdir -p "$reuse"
# Repeated explicit requests for the exact SHA: use our own previous retained bundle.
while IFS= read -r run; do
  [[ "$run" =~ ^[0-9]+$ ]] || continue
  if ! trusted_run "$run"; then continue; fi
  rm -rf "$reuse/bundle"
  if gh run download "$run" -R "$repo" -n "preview-prod-$sha" -D "$reuse/bundle" &&
     [[ "$(tar -xOzf "$reuse/bundle/preview.tar.gz" ./head)" == "$sha" &&
        "$(tar -xOzf "$reuse/bundle/preview.tar.gz" ./backend-key)" == "$key" &&
        "$(tar -xOzf "$reuse/bundle/preview.tar.gz" ./web/preview-web-mode.txt)" == production-v1 ]]; then
    mv "$reuse/bundle/preview.tar.gz" "$archive"
    source=retained-preview
    break
  fi
done < <(gh api "repos/$repo/actions/artifacts?name=preview-prod-$sha&per_page=30" |
  jq -r '.artifacts[] | select(.expired == false) | .workflow_run.id' || true)
# Normal CI builds the merge ref. A revision manifest is uploaded only after the
# production build step succeeds. Its exact source tree is still the reuse gate.
ci_revision_matches() {
  local run="$1" revision
  rm -rf "$reuse/ci"
  gh run download "$run" -R "$repo" -n web-e2e-revision -D "$reuse/ci/identity" &&
    revision="$(cat "$reuse/ci/identity/web-e2e-revision.txt")" &&
    [[ "$revision" =~ ^[a-f0-9]{40}$ ]] &&
    [[ "$(gh api "repos/$repo/git/commits/$revision" --jq .tree.sha)" == "$tree" ]]
}

ci_download_bundle() {
  local run="$1"
  rm -rf "$reuse/ci/backend" "$reuse/ci/web"
  gh run download "$run" -R "$repo" -n web-e2e-backend-jar -D "$reuse/ci/backend" &&
    gh run download "$run" -R "$repo" -n web-e2e-wasm-dist -D "$reuse/ci/web"
}

ci_bundle_publishing() {
  local run="$1" limit="$2"
  timeout "$limit" gh api "repos/$repo/actions/runs/$run/jobs?filter=latest&per_page=100" |
    jq -e 'any(.jobs[]; .name == "Build web E2E bundle" and .status == "in_progress" and
      all(.steps[]?; .conclusion != "failure" and .conclusion != "cancelled") and
      any(.steps[]?; .name == "Build backend JAR and production Compose Wasm distribution" and
        .status == "completed" and .conclusion == "success"))' >/dev/null
}

ci_bundle_advertised() {
  local run="$1" limit="$2"
  timeout "$limit" gh api "repos/$repo/actions/runs/$run/artifacts?per_page=100" |
    jq -e '[.artifacts[] | select(.expired == false) | .name] |
      (index("web-e2e-backend-jar") != null and index("web-e2e-wasm-dist") != null)' >/dev/null
}

wait_for_ci_bundle() {
  local run="$1" deadline=$((SECONDS + 60)) remaining attempt
  echo "Exact source found in CI run $run; allowing up to 60s for its built bundle to publish."
  for attempt in 1 2 3 4 5 6; do
    remaining=$((deadline - SECONDS))
    (( remaining > 0 )) || break
    sleep "$((remaining < 10 ? remaining : 10))"
    remaining=$((deadline - SECONDS))
    (( remaining > 0 )) || break
    if ci_bundle_advertised "$run" "$((remaining < 5 ? remaining : 5))"; then
      # Re-read the manifest before reuse (CI artifacts may be replaced by a retry).
      ci_revision_matches "$run" && ci_download_bundle "$run" &&
        pack "$reuse/ci/backend" "$reuse/ci/web" "$sha" "$key"
      return "$?"
    fi
    remaining=$((deadline - SECONDS))
    (( remaining > 0 )) || break
    ci_bundle_publishing "$run" "$((remaining < 5 ? remaining : 5))" || break
  done
  echo "Exact CI bundle did not finish publishing in the preview wait window."
  return 1
}

if [[ ! -f "$archive" ]]; then
  wait_run=
  while IFS= read -r run; do
    [[ "$run" =~ ^[0-9]+$ ]] || continue
    ci_revision_matches "$run" || continue
    if ci_download_bundle "$run"; then
      # Invalid/development bundles must not qualify for the optional wait.
      if pack "$reuse/ci/backend" "$reuse/ci/web" "$sha" "$key"; then
        source=normal-ci
        break
      fi
    elif [[ "${PREVIEW_SKIP_CI_WAIT:-false}" != true && -z "$wait_run" ]] && ci_bundle_publishing "$run" 5; then
      wait_run="$run"
    fi
  done < <(gh api "repos/$repo/actions/workflows/ci.yml/runs?event=pull_request&head_sha=${PREVIEW_SHA:?}&per_page=20" |
    jq -r --arg repo "$repo" '.workflow_runs[] | select(.head_repository.full_name == $repo) | .id' || true)
  if [[ ! -f "$archive" && -n "$wait_run" ]] && wait_for_ci_bundle "$wait_run"; then
    source=normal-ci
  fi
fi
cached=false
[[ ! -f "$archive" ]] || cached=true
printf 'cached=%s\nsource=%s\n' "$cached" "$source" >>"$GITHUB_OUTPUT"
echo "Preview artifact source: $source"

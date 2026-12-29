#!/usr/bin/env bash
# Stage the exact Ready bundle away from the build. Only the next step installs it.
set -euo pipefail
[[ "$SOURCE_RUN" =~ ^[1-9][0-9]*$ && "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ ]]
root=$(mktemp -d "$RUNNER_TEMP/ready-bundle.XXXXXX")
download() {
  gh run download "$SOURCE_RUN" --repo "$GITHUB_REPOSITORY" --name "$1" --dir "$root/$1"
}
download web-e2e-revision
identity=$root/web-e2e-revision
[[ "$(cat "$identity/web-e2e-revision.txt")" == "$GITHUB_SHA" ]]
[[ "$(cat "$identity/ci-wasm-cache-key.txt")" == "${EXPECTED_KEY:?}" ]]
if [[ "$WASM_REUSE" != true ]]; then
  download web-e2e-wasm-dist
  dist=$root/web-e2e-wasm-dist
  [[ "$(cat "$dist/preview-web-mode.txt")" == production-v1 ]]
  # The workflow adds the preview marker after verifying production bytes.
  rm "$dist/preview-web-mode.txt"
else
  dist=composeApp/build/dist/wasmJs/productionExecutable
fi
python3 "$(dirname "$0")/ci-wasm-cache-key.py" --verify "$dist" "$identity/ci-wasm-manifest.json"
download web-e2e-backend-jar
shopt -s nullglob
jars=("$root"/web-e2e-backend-jar/backend-*.jar)
[[ ${#jars[@]} == 1 && -s "${jars[0]}" && ! -L "${jars[0]}" && "${jars[0]}" != *-plain.jar ]]
[[ "$(sha256sum < "${jars[0]}" | cut -d' ' -f1)" == "$(cat "$identity/backend.sha256")" ]]
unzip -tq "${jars[0]}"
[[ "$(gh api "repos/$GITHUB_REPOSITORY/actions/runs/$SOURCE_RUN" --jq .run_attempt)" == 1 ]]
printf 'root=%s\n' "$root" >> "$GITHUB_OUTPUT"

#!/usr/bin/env bash
# Package the two production outputs from one main CI run. Never invoke Gradle.
set -euo pipefail
src=${1:?CI artifact directory required}
out=${2:?empty output directory required}
deploy_sha=${DEPLOY_SHA:-${GITHUB_SHA:-}}
[[ "$deploy_sha" =~ ^[0-9a-f]{40}$ ]]
[[ "$CLIENT" =~ ^[0-9]+-[a-zA-Z0-9_-]+\.apps\.googleusercontent\.com$ ]]
[[ "$(cat "$src/web-e2e-revision/web-e2e-revision.txt")" == "$deploy_sha" ]]
web="$src/web-e2e-wasm-dist"
[[ "$(cat "$web/preview-web-mode.txt")" == production-v1 ]]
[[ -s "$web/composeApp.js" ]]
compgen -G "$web/*.wasm" >/dev/null
shopt -s nullglob
jars=("$src"/web-e2e-backend-jar/backend-*.jar)
[[ ${#jars[@]} == 1 && -s "${jars[0]}" && "${jars[0]}" != *-plain.jar ]]
grep -q 'name="google-signin-client_id" content=""' "$web/index.html"
mkdir "$out"
cp "$(dirname "$0")"/{Dockerfile,nginx.conf} "$out/"
cp "${jars[0]}" "$out/backend.jar"
cp -R "$web" "$out/web"
cp -R "$(dirname "$0")/../../server-assets/craft" "$out/craft"
sed "s/name=\"google-signin-client_id\" content=\"\"/name=\"google-signin-client_id\" content=\"$CLIENT\"/" "$web/index.html" > "$out/web/index.html"
echo "$deploy_sha" > "$out/web/revision.txt"

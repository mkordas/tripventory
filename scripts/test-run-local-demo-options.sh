#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/scripts/lib"
cp "$root/scripts/run-local-demo.sh" "$tmp/scripts/"
script="$tmp/scripts/run-local-demo.sh"

# Stop at the first possible provisioning boundary: no DB, Gradle or network.
cat > "$tmp/scripts/lib/local-postgis.sh" <<'STUB'
printf 'PROVISION cities=%s localized=%s\n' "$CITIES" "$CITY_NAMES"
exit 19
STUB

expect() {
  local expected_status="$1" needle="$2" status=0
  shift 2
  bash "$script" "$@" > "$tmp/output" 2>&1 || status=$?
  if [[ "$status" != "$expected_status" ]] || ! grep -Fq -- "$needle" "$tmp/output"; then
    printf 'Unexpected result (%s) for %s\n' "$status" "$*" >&2
    cat "$tmp/output" >&2
    exit 1
  fi
}

# Help must resolve the invoking file before changing to the repository root.
for flag in --help -h; do
  (cd "$tmp" && bash ./scripts/run-local-demo.sh "$flag") > "$tmp/help-root"
  (cd "$tmp/scripts" && bash ./run-local-demo.sh "$flag") > "$tmp/help-subdir"
  grep -Fq -- '--preview-lite' "$tmp/help-subdir"
  cmp "$tmp/help-root" "$tmp/help-subdir"
done

expect 2 'Cannot combine --no-cities' --no-cities --cities
expect 2 'Cannot combine --no-cities' --cities=cities15000 --no-cities
expect 2 'Cannot combine --no-cities' --city-names --no-cities
expect 2 'Cannot combine --no-cities' --no-cities --city-names
expect 2 'Cannot combine --no-cities' --no-cities --cities=cities5000
expect 19 'PROVISION cities=cities500 localized=true' --preview-lite
expect 19 'PROVISION cities=cities500 localized=false' --preview-lite --no-city-names
expect 19 'PROVISION cities= localized=false' --no-cities
expect 19 'PROVISION cities=cities15000 localized=true' --cities=cities15000 --city-names
expect 19 'PROVISION cities=cities500 localized=true'
expect 19 'PROVISION cities=cities500 localized=false' --no-city-names

# Exercise the exact backend argv assembly, bypassing provisioning and Java.
# macOS ships Bash 3.2, where "${empty_array[@]}" under nounset is an error.
sed -n '/^PREVIEW_ARGS=()/,/^stop_backend() {/p' "$script" | sed '$d' > "$tmp/backend-launch.sh"
grep -q '^start_backend()' "$tmp/backend-launch.sh"
launch_arguments() (
  set -euo pipefail
  PREVIEW="$1" PREVIEW_LITE="$2"
  BACKEND_PORT=8081
  BACKEND_CLASSPATH_ARGFILE="$tmp/classpath with space.args"
  ROOT_DIR="$tmp/repo checkout"
  WEB_DIST_DIR="$tmp/web assets"
  LAST_GIT_ID=$'main\t123456\tfalse'
  WATCH=false
  LOG_DIR="$tmp"
  java() { printf '%s\n' "$@"; }
  source "$tmp/backend-launch.sh"
  start_backend test-build
  wait "$BACKEND_PID"
)
printf '%s\n' \
  '-XX:TieredStopAtLevel=1' "@$tmp/classpath with space.args" \
  'io.tripventory.backend.TripventoryApplicationKt' '--spring.profiles.active=local' \
  "--tripventory.local.craft-root=$tmp/repo checkout/server-assets/craft" \
  '--tripventory.local.demo-data.enabled=true' '--tripventory.local.dev.branch=main' \
  '--tripventory.local.dev.revision=123456' '--tripventory.local.dev.dirty=false' \
  '--tripventory.local.dev.build-id=test-build' '--tripventory.local.dev.live-reload-enabled=false' \
  > "$tmp/expected"
launch_arguments false false
cmp "$tmp/expected" "$tmp/backend.log"
printf '%s\n' '--server.address=127.0.0.1' '--server.forward-headers-strategy=framework' \
  "--spring.web.resources.static-locations=file:$tmp/web assets/" \
  '--tripventory.local.preview-app-root=true' \
  '--spring.web.resources.cache.cachecontrol.no-store=true' >> "$tmp/expected"
launch_arguments true false
cmp "$tmp/expected" "$tmp/backend.log"
printf '%s\n' '--tripventory.local.demo-data.preview=true' '--server.compression.enabled=true' \
  '--server.compression.mime-types=application/wasm' >> "$tmp/expected"
launch_arguments true true
cmp "$tmp/expected" "$tmp/backend.log"


echo "Local demo option and backend argument tests passed."

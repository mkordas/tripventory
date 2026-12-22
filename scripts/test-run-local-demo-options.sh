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
echo "Local demo option tests passed."

#!/usr/bin/env bash
# Secretless proof only: the production launch and paid API are never exercised.
set -euo pipefail
archive=${1:?}; head=${2:?}; image_digest=${3:?}
[[ $# == 3 && "$head" =~ ^[a-f0-9]{40}$ && "$image_digest" =~ ^sha256:[a-f0-9]{64}$ ]]
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
fixture="$root/scripts/fixtures/preview-live/one-real-flight.json"
runtime="$root/scripts/preview-live-runtime.sh"
image="ghcr.io/mkordas/tripventory-preview@$image_digest"
digest="$(sha256sum <"$archive" | cut -d' ' -f1)"
bash "$root/scripts/preview-live-launch.sh" verify-bundle "$archive" "$digest" "$head"
bash "$root/scripts/preview-live-launch.sh" verify-fixture "$fixture"
jq -e '.manualFlight.flight.flightNumber == "FR4426" and .manualFlight.flight.destinationIata == "CAG"' "$fixture" >/dev/null
fixture_digest="$(sha256sum <"$fixture" | cut -d' ' -f1)"
stage="$(mktemp -d)"
trap 'rm -rf -- "$stage"' EXIT
chmod 755 "$stage"
install -m 644 -- "$archive" "$stage/preview.tar.gz"
install -m 644 -- "$fixture" "$stage/fixture.json"
install -m 644 -- "$runtime" "$stage/runtime.sh"
docker pull "$image"
runtime_image="$(docker image inspect --format '{{.Id}}' "$image")"
[[ "$runtime_image" =~ ^sha256:[a-f0-9]{64}$ ]]
printf 'Runtime image %s; exact bundle HEAD %s; bundle SHA256 %s; fixture SHA256 %s\n' \
  "$runtime_image" "$head" "$digest" "$fixture_digest"
# The image contains the same pinned Java/PostGIS/runtime marker as the private lane.
# No GitHub token, provider keys, host network, writable host filesystem or port mapping.
docker run --rm --network none --user dev --entrypoint bash \
  --mount "type=bind,source=$stage,target=/proof,readonly" "$runtime_image" \
  -euc '
    unset TRIPVENTORY_AERODATABOX_API_KEY TRIPVENTORY_OPENSKY_CLIENT_ID TRIPVENTORY_OPENSKY_CLIENT_SECRET
    [[ "$HOME" == /home/dev && "$(id -un)" == dev ]]
    proof_run=1
    cp /proof/runtime.sh "/tmp/tv-live-$proof_run.sh"
    cp /proof/preview.tar.gz "/tmp/tv-live-$proof_run.tar.gz"
    cp /proof/fixture.json "/tmp/tv-live-$proof_run.fixture.json"
    /usr/bin/env -i HOME=/home/dev LANG=C.UTF-8 PATH=/usr/lib/postgresql/18/bin:/usr/bin:/bin \
      bash "/tmp/tv-live-$proof_run.sh" prepare "$proof_run" "$(($(date +%s) + 360))" 1 "$1" "$2" \
      "/tmp/tv-live-$proof_run.tar.gz" "/tmp/tv-live-$proof_run.fixture.json"
    test -s "$HOME/.tripventory-live-$proof_run/seeded"
    printf "%s\n" "Secretless fixture verified: CAG resolved, one exact FR4426 leg and two date-only rows persisted."
  ' proof "$head" "$fixture_digest"

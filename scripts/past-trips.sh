#!/usr/bin/env bash
# Preview by default. Write only to the bearer token's account on explicit --commit.
set -euo pipefail
: "${TRIPVENTORY_URL:?Set the environment base URL}"
: "${TRIPVENTORY_TOKEN:?Set the test account bearer token}"
file=${1:?Usage: past-trips.sh FILE [--commit [--confirm-passenger]]}
base=${TRIPVENTORY_URL%/}
[[ "$base" =~ ^https://[a-zA-Z0-9.-]+(:[0-9]+)?$ || "$base" =~ ^http://(localhost|127\.0\.0\.1)(:[0-9]+)?$ ]] || exit 2
[[ "$TRIPVENTORY_TOKEN" =~ ^[a-zA-Z0-9._~+/-]+=*$ ]] || exit 2
[[ -f "$file" && $(wc -c < "$file") -le 8388608 ]] || exit 2
umask 077
dir=$(mktemp -d)
trap 'rm -f "$dir/auth" "$dir/preview" "$dir/request"; rmdir "$dir"' EXIT
printf 'Authorization: Bearer %s\n' "$TRIPVENTORY_TOKEN" > "$dir/auth"
unset TRIPVENTORY_TOKEN
post() {
    curl -fsS --header "@$dir/auth" --header 'Content-Type: application/json' --data-binary @- "$base/api/v1/stories/$1"
}
base64 < "$file" | tr -d '\n' | jq -Rs --arg name "$(basename "$file")" '{name:$name,base64:.}' |
    post exchange/preview > "$dir/preview"
jq '{journeys:(.journeys|length),visits:([.journeys[].visits[]]|length),
     unresolved:([.journeys[].visits[]|select(.needsResolution or (.geoEntityId|not))]|length),
     flights:([.journeys[].flights[]]|length)}' "$dir/preview"
[[ ${2:-} == --commit ]] || exit 0
jq -e --arg confirm "${3:-}" '
    if any(.journeys[].visits[]; .needsResolution or (.geoEntityId|not)) then error("Resolve places in the app first")
    elif any(.journeys[].flights[]; true) and $confirm != "--confirm-passenger" then error("Passenger confirmation required")
    else
      .journeys |= map(.visits |= map(.candidates = [])) |
      [.journeys[]|select(.clientKey|startswith("standalone-"))] as $single |
      {operationId, journeys:[.journeys[]|select(.clientKey|startswith("standalone-")|not)],
       standaloneVisits:[$single[].visits[]],standaloneFlights:[$single[].flights[]],
       passengerNameMatches:(if any(.journeys[].flights[]; true) then true else null end)}
    end' "$dir/preview" > "$dir/request"
post commit < "$dir/request" | jq '{replayed,journeysAdded,totalVisitsAdded,flightsAdded}'

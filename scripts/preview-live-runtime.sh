#!/usr/bin/env bash
# Installed by the trusted main controller on a fresh dedicated Codespace only.
set +x
set +a
set -euo pipefail
umask 077

action=${1:?}; run=${2:?}; expires=${3:?}; pr=${4:?}; head=${5:?}; fixture_sha=${6:?}
shift 6
[[ "$run" =~ ^[1-9][0-9]{0,15}$ && "$expires" =~ ^[1-9][0-9]{0,11}$ &&
   "$pr" =~ ^[1-9][0-9]{0,8}$ && "$head" =~ ^[a-f0-9]{40}$ && "$fixture_sha" =~ ^[a-f0-9]{64}$ ]] || exit 2
[[ "$(id -un)" == dev && "$(cat /opt/tripventory-preview-runtime-version)" == runtime-v3 ]] || exit 2
[[ "$HOME" == /home/dev && "$0" == "/tmp/tv-live-$run.sh" ]] || exit 2
check_time() { local now; now="$(date +%s)"; (( expires > now && expires - now <= 900 )); }
check_time
state="$HOME/.tripventory-live-$run"
[[ ! -L "$state" ]] || exit 2
bundle="$state/bundle"; fixture="$state/fixture.json"; pg="$state/pgdata"
identity="$run:$expires:$pr:$head:$fixture_sha"
check_bundle() {
  local key
  key="$(cat "$bundle/backend-key")"
  [[ "$key" =~ ^[a-f0-9]{64}$ && "$(cat "$bundle/head")" == "$head" &&
     "$(cat "$bundle/web/preview-web-mode.txt")" == production-v1 && -s "$bundle/app.jar" &&
     -s "$bundle/web/index.html" && -s "$bundle/web/composeApp.js" && -s "$fixture" &&
     "$(sha256sum <"$fixture" | cut -d' ' -f1)" == "$fixture_sha" ]]
}
# TERM first for orderly database/Java shutdown, with forced group termination
# before the absolute expiry even if normal cleanup stalls.
bounded_runtime() {
  local left
  left=$((expires - $(date +%s)))
  (( left > 8 && left <= 900 )) || return 1
  env -i HOME="$HOME" LANG=C.UTF-8 PATH=/usr/lib/postgresql/18/bin:/usr/bin:/bin \
    timeout --signal=TERM --kill-after=4 "$((left - 7))" bash "$0" "$@" "$run" "$expires" "$pr" "$head" "$fixture_sha"
}
case "$action" in
  prepare)
    incoming=${1:?}; incoming_fixture=${2:?}
    [[ "$incoming" == "/tmp/tv-live-$run.tar.gz" && -f "$incoming" && ! -L "$incoming" &&
       "$incoming_fixture" == "/tmp/tv-live-$run.fixture.json" && -f "$incoming_fixture" && ! -L "$incoming_fixture" ]] || exit 2
    # mkdir without -p enforces a completely fresh per-reservation home.
    mkdir -m 700 -- "$state"
    mkdir -m 700 -- "$bundle"
    tar -xzf "$incoming" -C "$bundle" --no-same-owner --no-same-permissions
    mv -T -- "$incoming_fixture" "$fixture"
    rm -f -- "$incoming"
    check_bundle
    printf '%s\n' "$identity" >"$state/admitted"
    # No key has reached this machine. Seed and verify with the provider disabled.
    if ! bounded_runtime seed </dev/null >/dev/null 2>&1; then
      echo "Private live preview fixture preparation failed; no key accepted." >&2; exit 1
    fi
    [[ -s "$state/seeded" ]]
    exit
    ;;
  seed|launch|serve)
    [[ "$(cat "$state/admitted")" == "$identity" ]] || exit 2
    check_bundle
    ;;
  *) exit 2 ;;
esac
unset live_key ai_key
if [[ "$action" != seed ]]; then
  [[ -s "$state/seeded" ]] || exit 2
  IFS= read -r live_key
  IFS= read -r ai_key
  [[ "$ai_key" == disabled || "$ai_key" =~ ^[A-Za-z0-9_-]{20,256}$ ]] || exit 2
  [[ "$live_key" =~ ^[A-Za-z0-9._~+/=-]{12,512}$ ]] || exit 2
  if IFS= read -r unexpected || [[ -n "${unexpected:-}" ]]; then exit 2; fi
fi
if [[ "$action" == launch ]]; then
  # Persist the single attempt before handing the key to any child. No restart or reissue.
  mkdir -m 700 -- "$state/launched"
  (
    trap '' HUP
    printf '%s\n' "$live_key" "$ai_key" | bounded_runtime serve
  ) </dev/null >/dev/null 2>&1 &
  child=$!
  disown "$child" 2>/dev/null || true
  unset live_key ai_key
  for _ in {1..150}; do
    check_time
    if [[ -s "$state/ready" ]]; then cat "$state/scope"; exit; fi
    kill -0 "$child" 2>/dev/null || { echo "Private live backend failed to start." >&2; exit 1; }
    sleep 1
  done
  echo "Private live backend did not become ready." >&2
  exit 1
fi

export PGHOST=127.0.0.1 PGPORT=54329 PGUSER=tripventory
pid=''
db_started=false
cleanup() {
  local rc=$?
  trap - EXIT INT TERM
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  if $db_started; then pg_ctl -D "$pg" -m fast -w stop >/dev/null 2>&1 || true; fi
  rm -f -- "$state/ready"
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
scope="/preview/p$pr-$head-$(tr -d '-' </proc/sys/kernel/random/uuid)"
url="http://127.0.0.1:8081$scope"
if [[ "$action" == seed ]]; then
  initdb -D "$pg" -U tripventory --auth=trust --encoding=UTF8 --no-locale >/dev/null
fi
pg_ctl -D "$pg" -w -o "-h 127.0.0.1 -p 54329 -c unix_socket_directories= -c shared_buffers=64MB -c max_connections=12" start >/dev/null
db_started=true
db() { psql -X -v ON_ERROR_STOP=1 -Atq -d tripventory "$@"; }
verify_seed() {
  local approved expected fixture_row departure arrival
  approved="$(cat "$state/seeded")"
  [[ "$approved" =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ ]] || return 1
  expected="$(jq -er .manualFlight.flight.flightNumber "$fixture")"
  [[ "$expected" =~ ^[A-Z0-9]{2,3}[0-9]{1,4}[A-Z]?$ ]] || return 1
  departure="$(date -d "$(jq -er .scheduledDepartureUtc "$fixture")" +%s)"
  arrival="$(date -d "$(jq -er .scheduledArrivalUtc "$fixture")" +%s)"
  fixture_row="$(db -c "SELECT concat_ws(':', activity_id::text, flight_number, extract(epoch FROM scheduled_departure_at)::bigint, extract(epoch FROM scheduled_arrival_at)::bigint) FROM flight_activity WHERE time_precision = 'EXACT_INSTANT' AND flight_status = 'PLANNED'")"
  [[ "$fixture_row" == "$approved:$expected:$departure:$arrival" &&
     "$(db -c "SELECT count(*) FROM flight_activity WHERE time_precision = 'DATE_ONLY' AND flight_number IS NULL")" == 2 &&
     "$(db -c "SELECT count(*) FROM flight_activity")" == 3 &&
     "$(db -c "SELECT count(DISTINCT script) FROM flyway_schema_history WHERE success AND script IN ('V1093_2__persist_aerodatabox_journey_budget.sql','V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql','V1093_4__isolate_live_tracking_by_provider.sql')")" == 3 ]]
}
if [[ "$action" == seed ]]; then
  createdb tripventory
  provider=false
else
  verify_seed
  provider=true
fi
check_time
(
  # No key in process arguments, files, parent environment, stdout or Java log sinks.
  ai_enabled=false
  unset TRIPVENTORY_GEMINI_API_KEY
  if [[ "$provider" == true ]]; then
    export TRIPVENTORY_AERODATABOX_API_KEY="$live_key"
    if [[ "$ai_key" != disabled ]]; then
      export TRIPVENTORY_GEMINI_API_KEY="$ai_key"
      ai_enabled=true
    fi
  fi
  unset live_key ai_key
  exec java -Xms64m -Xmx768m -XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 -jar "$bundle/app.jar" \
    --spring.profiles.active=local --server.address=127.0.0.1 --server.port=8081 \
    "--server.servlet.context-path=$scope" --server.forward-headers-strategy=framework \
    --spring.datasource.url=jdbc:postgresql://127.0.0.1:54329/tripventory \
    --spring.datasource.username=tripventory --spring.datasource.password=preview-local-only \
    --spring.datasource.hikari.maximum-pool-size=4 --spring.datasource.hikari.minimum-idle=0 \
    "--spring.web.resources.static-locations=file:$bundle/web/" \
    --tripventory.local.preview-app-root=true \
    "--tripventory.local.preview-static-root=file:$bundle/web/" \
    --spring.web.resources.cache.cachecontrol.no-store=true --management.endpoints.web.exposure.include=health \
    --tripventory.local.demo-data.enabled=false --tripventory.local.demo-data.preview=true \
    "--tripventory.local.dev.branch=PR #$pr" "--tripventory.local.dev.revision=$head" \
    --tripventory.local.dev.dirty=false --tripventory.local.dev.live-reload-enabled=false \
    "--tripventory.intelligence.gemini.enabled=$ai_enabled" \
    --tripventory.geonames.import.enabled=false --tripventory.ourairports.import.enabled=false \
    --tripventory.flight.opensky.enabled=false \
    "--tripventory.flight.aerodatabox.enabled=$provider" \
    --tripventory.flight.aerodatabox.rapid-api=true \
    --tripventory.flight.aerodatabox.base-url=https://aerodatabox.p.rapidapi.com \
    --tripventory.flight.aerodatabox.journey-only=true --tripventory.flight.aerodatabox.journey-budget-scope=preview \
    --tripventory.flight.aerodatabox.quota-requests=1 --tripventory.flight.aerodatabox.quota-window=PT15M \
    --tripventory.flight.aerodatabox.journey-daily-requests=1 --tripventory.flight.aerodatabox.journey-window-requests=1 \
    --tripventory.flight.aerodatabox.journey-automatic-refresh=false \
    --tripventory.flight.aerodatabox.min-request-interval=PT1S --tripventory.flight.aerodatabox.max-in-flight=1 \
    --tripventory.flight.aerodatabox.board-reserve-requests=0
) >/dev/null 2>&1 </dev/null &
pid=$!
unset live_key ai_key

# These built-in readiness endpoints do not invoke journey/provider operations.
for _ in {1..140}; do
  check_time
  if curl -q -fsS --max-time 2 "$url/actuator/health/readiness" >/dev/null 2>&1; then break; fi
  kill -0 "$pid" 2>/dev/null || exit 1
  sleep 1
done
curl -q -fsS --max-time 2 "$url/actuator/health/readiness" >/dev/null
curl -q -fsS --max-time 2 "$url/api/v1/dev/status" |
  jq -e --arg branch "PR #$pr" --arg revision "$head" '.branch == $branch and .revision == $revision' >/dev/null
if [[ "$action" == seed ]]; then
  # The ordinary demo seeder is off; register the disposable local owner explicitly.
  db -c "INSERT INTO app_user(id) VALUES ('11111111-1111-4111-8111-111111111111') ON CONFLICT (id) DO NOTHING"
  # The minimal local reference seed has KRK/FRA/CDG, but may lack CAG. Add
  # only this reviewed reference to the disposable private database.
  iata="$(jq -er .airportReference.iata "$fixture")"
  icao="$(jq -er .airportReference.icao "$fixture")"
  airport_name="$(jq -er .airportReference.name "$fixture")"
  timezone="$(jq -er .airportReference.timezone "$fixture")"
  country="$(jq -er .airportReference.countryAlpha2 "$fixture")"
  latitude="$(jq -er .airportReference.latitude "$fixture")"
  longitude="$(jq -er .airportReference.longitude "$fixture")"
  db -v iata="$iata" -v icao="$icao" -v airport_name="$airport_name" -v timezone="$timezone" \
      -v country="$country" -v latitude="$latitude" -v longitude="$longitude" <<'SQL'
BEGIN;
INSERT INTO geo_entity(id, entity_type, canonical_name)
SELECT 'e8170000-0000-4000-8000-000000000001', 'AIRPORT', :'airport_name'
 WHERE NOT EXISTS (SELECT 1 FROM airport_detail WHERE current_iata_code = :'iata' OR current_icao_code = :'icao')
ON CONFLICT (id) DO NOTHING;
INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, country_geo_entity_id, latitude, longitude, timezone_id)
SELECT e.id, :'iata', :'icao',
       (SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = :'country'),
       :'latitude'::double precision, :'longitude'::double precision, :'timezone'
  FROM geo_entity e
 WHERE e.id = 'e8170000-0000-4000-8000-000000000001' AND e.entity_type = 'AIRPORT'
   AND NOT EXISTS (SELECT 1 FROM airport_detail WHERE current_iata_code = :'iata' OR current_icao_code = :'icao')
ON CONFLICT DO NOTHING;
UPDATE airport_detail SET timezone_id = :'timezone'
 WHERE current_iata_code = :'iata' AND current_icao_code = :'icao' AND timezone_id IS NULL;
COMMIT;
SQL
  curl -q -fsS --max-time 5 "$url/api/v1/airports?query=$iata" |
    jq -e --arg iata "$iata" --arg icao "$icao" --arg timezone "$timezone" \
      '[.[] | select(.iataCode == $iata and .icaoCode == $icao and .timeZoneId == $timezone and .lifecycleStatus == "ACTIVE")] | length == 1' >/dev/null
  # Use only the static reviewed fixture payloads, with no paid provider in this process.
  submit_local() {
    curl -q -fsS --max-time 10 -H 'Content-Type: application/json' --data-binary @- "$url/api/v1/flights/manual"
  }
  created="$(jq -c .manualFlight "$fixture" | submit_local)"
  approved="$(jq -er --arg origin "$(jq -er .manualFlight.flight.originIata "$fixture")" \
    --arg destination "$(jq -er .manualFlight.flight.destinationIata "$fixture")" \
    'select(.flight.originIata == $origin and .flight.destinationIata == $destination) | .id' <<<"$created")"
  for index in 0 1; do
    jq -c ".syntheticFlights[$index]" "$fixture" | submit_local | jq -er .id >/dev/null
  done
  printf '%s\n' "$approved" >"$state/seeded"
  verify_seed
  exit
fi
printf '%s\n' "$scope" >"$state/scope"
printf '%s\n' "$pr:$head:$(cat "$bundle/backend-key"):production-v1" >"$state/ready"
wait "$pid"

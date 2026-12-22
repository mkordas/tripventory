#!/usr/bin/env bash
# Installed by the trusted main controller on a fresh dedicated Codespace only.
set +x
set +a
set -euo pipefail
umask 077

action=${1:?}; run=${2:?}; expires=${3:?}; pr=${4:?}; head=${5:?}; fixture_owner=${6:?}
flight=${7:?}; origin=${8:?}; destination=${9:?}; departure=${10:?}; arrival=${11:?}
shift 11
[[ "$run" =~ ^[1-9][0-9]{0,15}$ && "$expires" =~ ^[1-9][0-9]{0,11}$ &&
   "$pr" =~ ^[1-9][0-9]{0,8}$ && "$head" =~ ^[a-f0-9]{40}$ &&
   "$fixture_owner" =~ ^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$ &&
   "$flight" =~ ^[A-Z0-9]{2,8}$ && "$origin" =~ ^[A-Z]{3}$ && "$destination" =~ ^[A-Z]{3}$ &&
   "$origin" != "$destination" ]] || exit 2
iso='^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(:[0-9]{2})?(Z|[+-][0-9]{2}:[0-9]{2})$'
[[ "$departure" =~ $iso && "$arrival" =~ $iso ]] || exit 2
[[ "$(id -un)" == dev && "$(cat /opt/tripventory-preview-runtime-version)" == runtime-v3 ]] || exit 2
[[ "$HOME" == /home/dev && "$0" == "/tmp/tv-live-$run.sh" ]] || exit 2
check_time() { local now; now="$(date +%s)"; (( expires > now && expires - now <= 900 )); }
check_time
state="$HOME/.tripventory-live-$run"
[[ ! -L "$state" ]] || exit 2
bundle="$state/bundle"
pg="$state/pgdata"
identity="$run:$expires:$pr:$head:$fixture_owner:$flight:$origin:$destination:$departure:$arrival"
check_bundle() {
  local key
  key="$(cat "$bundle/backend-key")"
  [[ "$key" =~ ^[a-f0-9]{64}$ && "$(cat "$bundle/head")" == "$head" &&
     "$(cat "$bundle/web/preview-web-mode.txt")" == production-v1 && -s "$bundle/app.jar" &&
     -s "$bundle/web/index.html" && -s "$bundle/web/composeApp.js" ]]
}
case "$action" in
  prepare)
    incoming=${1:?}
    [[ "$incoming" == "/tmp/tv-live-$run.tar.gz" && -f "$incoming" && ! -L "$incoming" ]] || exit 2
    # mkdir without -p enforces a completely fresh per-reservation home.
    mkdir -m 700 -- "$state"
    mkdir -m 700 -- "$bundle"
    tar -xzf "$incoming" -C "$bundle" --no-same-owner --no-same-permissions
    rm -f -- "$incoming"
    check_bundle
    printf '%s\n' "$identity" >"$state/admitted"
    exit
    ;;
  launch|serve)
    [[ "$(cat "$state/admitted")" == "$identity" ]] || exit 2
    check_bundle
    ;;
  *) exit 2 ;;
esac
seconds=$((expires - $(date +%s)))
(( seconds > 5 && seconds <= 900 ))
unset live_key
IFS= read -r live_key
[[ "$live_key" =~ ^[A-Za-z0-9._~+/=-]{12,512}$ ]] || exit 2
if IFS= read -r unexpected || [[ -n "${unexpected:-}" ]]; then exit 2; fi
if [[ "$action" == launch ]]; then
  # Persist the single attempt before handing the key to any child. No restart or reissue.
  mkdir -m 700 -- "$state/launched"
  (
    trap '' HUP
    printf '%s\n' "$live_key" |
      env -i HOME="$HOME" LANG=C.UTF-8 PATH=/usr/lib/postgresql/18/bin:/usr/bin:/bin \
        timeout --signal=KILL "$((seconds - 3))" bash "$0" serve "$run" "$expires" "$pr" "$head" \
          "$fixture_owner" "$flight" "$origin" "$destination" "$departure" "$arrival"
  ) </dev/null >/dev/null 2>&1 &
  child=$!
  disown "$child" 2>/dev/null || true
  unset live_key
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
  rc=$?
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
initdb -D "$pg" -U tripventory --auth=trust --encoding=UTF8 --no-locale >/dev/null
pg_ctl -D "$pg" -w -o "-h 127.0.0.1 -p 54329 -c unix_socket_directories= -c shared_buffers=64MB -c max_connections=12" start >/dev/null
db_started=true
createdb tripventory
check_time
(
  # No key in process arguments, files, parent environment, stdout or Java log sinks.
  export TRIPVENTORY_AERODATABOX_API_KEY="$live_key"
  unset live_key
  export TRIPVENTORY_LIVE_PREVIEW_ENABLED=true TRIPVENTORY_LIVE_PREVIEW_OWNER_ID="$fixture_owner"
  export TRIPVENTORY_LIVE_PREVIEW_FLIGHT_NUMBER="$flight" TRIPVENTORY_LIVE_PREVIEW_ORIGIN_IATA="$origin"
  export TRIPVENTORY_LIVE_PREVIEW_DESTINATION_IATA="$destination" TRIPVENTORY_LIVE_PREVIEW_DEPARTURE="$departure"
  export TRIPVENTORY_LIVE_PREVIEW_ARRIVAL="$arrival"
  exec java -Xms64m -Xmx768m -XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 -jar "$bundle/app.jar" \
    --spring.profiles.active=local --server.address=127.0.0.1 --server.port=8081 \
    "--server.servlet.context-path=$scope" --server.forward-headers-strategy=framework \
    --spring.datasource.url=jdbc:postgresql://127.0.0.1:54329/tripventory \
    --spring.datasource.username=tripventory --spring.datasource.password=preview-local-only \
    --spring.datasource.hikari.maximum-pool-size=4 --spring.datasource.hikari.minimum-idle=0 \
    "--spring.web.resources.static-locations=file:$bundle/web/" \
    "--tripventory.local.preview-static-root=file:$bundle/web/" \
    --spring.web.resources.cache.cachecontrol.no-store=true \
    --tripventory.local.demo-data.enabled=true --tripventory.local.demo-data.preview=true \
    "--tripventory.local.user-id=$fixture_owner" --management.endpoints.web.exposure.include=health \
    "--tripventory.local.dev.branch=PR #$pr" "--tripventory.local.dev.revision=$head" \
    --tripventory.local.dev.dirty=false --tripventory.local.dev.live-reload-enabled=false \
    --tripventory.intelligence.gemini.enabled=false \
    --tripventory.geonames.import.enabled=false --tripventory.ourairports.import.enabled=false \
    --tripventory.flight.aerodatabox.enabled=true \
    --tripventory.flight.aerodatabox.journey-only=true --tripventory.flight.aerodatabox.journey-budget-scope=preview \
    --tripventory.flight.aerodatabox.quota-requests=1 --tripventory.flight.aerodatabox.quota-window=PT15M \
    --tripventory.flight.aerodatabox.journey-daily-requests=1 --tripventory.flight.aerodatabox.journey-window-requests=1 \
    --tripventory.flight.aerodatabox.journey-automatic-refresh=false \
    --tripventory.flight.aerodatabox.min-request-interval=PT1S --tripventory.flight.aerodatabox.max-in-flight=1 \
    --tripventory.flight.aerodatabox.board-reserve-requests=0
) >/dev/null 2>&1 </dev/null &
pid=$!
unset live_key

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
[[ "$(psql -d tripventory -Atqc "SELECT count(DISTINCT script) FROM flyway_schema_history WHERE success AND script IN ('V1093_2__persist_aerodatabox_journey_budget.sql','V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql','V1093_4__isolate_live_tracking_by_provider.sql')")" == 3 ]]
printf '%s\n' "$scope" >"$state/scope"
printf '%s\n' "$pr:$head:$(cat "$bundle/backend-key"):production-v1" >"$state/ready"
wait "$pid"

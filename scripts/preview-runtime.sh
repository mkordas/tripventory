#!/usr/bin/env bash
# Run only prebuilt web/API artifacts on a private, reusable Codespace. No build toolchain.
set -euo pipefail

command=${1:?run, deploy, check, cached, inspect, publish or verify-https}; shift
pr=${1:?PR number}; sha=${2:?head SHA}; key=${3:?backend fingerprint}; shift 3
[[ "$pr" =~ ^[0-9]+$ && "$sha" =~ ^[a-f0-9]{40}$ && "$key" =~ ^[a-f0-9]{64}$ ]] || exit 2
state=${TRIPVENTORY_PREVIEW_HOME:-"$HOME/.tripventory-preview"}
mkdir -p "$state"
chmod 700 "$state"
state="$(cd "$state" && pwd)"
identity="$pr:$sha:$key:production-v1"
bundle="$state/bundle"
origin=http://127.0.0.1:8081
pgdata="$state/pgdata"
export PGHOST=127.0.0.1 PGPORT=54329 PGUSER=tripventory

cached() {
  [[ -f "$bundle/app.jar" && -f "$bundle/web/index.html" && -f "$bundle/web/composeApp.js" &&
     "$(cat "$bundle/head" 2>/dev/null)" == "$sha" &&
     "$(cat "$bundle/backend-key" 2>/dev/null)" == "$key" &&
     "$(cat "$bundle/web/preview-web-mode.txt" 2>/dev/null)" == production-v1 ]]
}
ready() {
  local scope url
  scope="$(cat "$state/scope" 2>/dev/null)" || return 1
  [[ "$scope" =~ ^/preview/p$pr-$sha-[a-f0-9]{32}$ ]] || return 1
  url="$origin$scope"
  [[ "$(cat "$state/ready" 2>/dev/null)" == "$identity" ]] &&
    curl -fsS --max-time 2 "$url/actuator/health/readiness" >/dev/null &&
    curl -fsS --max-time 2 "$url/api/v1/dev/status" |
      jq -e --arg branch "PR #$pr" --arg revision "$sha" '.branch == $branch and .revision == $revision' >/dev/null
}
stop_current() {
  local pid
  pid="$(cat "$state/pid" 2>/dev/null || true)"
  if [[ "$pid" =~ ^[0-9]+$ ]] && kill -0 "$pid" 2>/dev/null; then
    # Never signal an unrelated process after PID reuse.
    if [[ "$(ps -p "$pid" -o args=)" == *"$state/runtime.sh run "* ]]; then
      kill -TERM "$pid"
      for _ in {1..100}; do
        kill -0 "$pid" 2>/dev/null || break
        sleep 0.2
      done
      if kill -0 "$pid" 2>/dev/null; then
        echo "Previous preview did not stop; refusing to replace its data." >&2
        return 1
      fi
    fi
  fi
  rm -f "$state/ready" "$state/pid"
}

case "$command" in
  cached) cached; exit ;;
  check) ready && cat "$state/scope"; exit ;;
  inspect)
    if ready; then cat "$state/scope"
    elif cached; then echo CACHED
    else echo MISS
    fi
    exit ;;
  verify-https)
    base=${1:?private HTTPS origin}
    [[ "$base" =~ ^https://[a-z0-9-]+-8081\.app\.github\.dev$ ]] || exit 2
    # GitHub's documented credential is the Codespace session GITHUB_TOKEN.
    # Bare OpenSSH may not inherit the agent's terminal environment. The
    # agent-managed file below is an implementation detail, not a public API.
    # If present, prefer its fresh token; never source the file or use a PAT.
    set +x
    set +a
    unset ambient_token session_token
    ambient_token="${GITHUB_TOKEN:-}"
    unset GITHUB_TOKEN
    session_env=/workspaces/.codespaces/shared/.env-secrets
    resolve_session_token() {
      local line encoded decoded found=false source=environment
      session_token=''
      if [[ -f "$session_env" && -r "$session_env" ]]; then
        # Split only at the first '='; Bash read with IFS='=' strips Base64 padding.
        while IFS= read -r line || [[ -n "$line" ]]; do
          [[ "$line" == GITHUB_TOKEN=* ]] || continue
          encoded="${line#GITHUB_TOKEN=}"
          if $found; then
            echo "Duplicate Codespace session token entry." >&2; return 1
          fi
          found=true
          # A sentinel preserves trailing newlines so validation rejects them.
          decoded="$(printf '%s' "$encoded" | base64 --decode 2>/dev/null && printf '.')" || {
            echo "Invalid Codespace session token encoding." >&2; return 1;
          }
          session_token="${decoded%.}"
        done <"$session_env" || return 1
        if $found; then source=agent-file; fi
      elif [[ -e "$session_env" ]]; then
        echo "Codespace agent environment is not a readable regular file." >&2
      fi
      if ! $found; then session_token="$ambient_token"; fi
      # Never substitute a personal access token or the Actions token.
      if [[ ! "$session_token" =~ ^ghu_[A-Za-z0-9_-]+$ ]]; then
        echo "Codespace session GITHUB_TOKEN is unavailable or invalid (source: $source); cannot verify private HTTPS." >&2
        return 1
      fi
      return 0
    }
    ready || exit 1
    verified_scope="$(cat "$state/scope")"
    body="$(mktemp "$state/https.XXXXXX")"
    trap 'rm -f -- "$body"' EXIT
    fetch_private() {
      local endpoint=$1 status rc=0
      # -q ignores curlrc; no redirects, no header/token in argv or logs.
      status="$(printf 'X-Github-Token: %s\n' "$session_token" |
        curl -q --silent --proto '=https' --connect-timeout 3 --max-time 5 --max-filesize 1048576 \
          --header @- --output "$body" --write-out '%{http_code}' "$base$verified_scope$endpoint")" || rc=$?
      if (( rc != 0 )); then
        echo "Private HTTPS $endpoint: transport failure (curl exit $rc)." >&2; return 1
      fi
      case "$status" in
        200) return 0 ;;
        401|403) echo "Private HTTPS $endpoint: HTTP $status (authentication/authorization)." >&2 ;;
        404) echo "Private HTTPS $endpoint: HTTP 404 (route not found)." >&2 ;;
        3[0-9][0-9]) echo "Private HTTPS $endpoint: HTTP $status (unexpected redirect; not followed)." >&2 ;;
        5[0-9][0-9]) echo "Private HTTPS $endpoint: HTTP $status (upstream/server error)." >&2 ;;
        [0-9][0-9][0-9]) echo "Private HTTPS $endpoint: HTTP $status (unexpected status)." >&2 ;;
        *) echo "Private HTTPS $endpoint: invalid HTTP status." >&2 ;;
      esac
      return 1
    }
    verify_private() {
      fetch_private / || return 1
      grep -q 'composeApp.js' "$body" || {
        echo "Private HTTPS: expected application page missing." >&2; return 1;
      }
      fetch_private /api/v1/dev/status || return 1
      jq -e --arg branch "PR #$pr" --arg revision "$sha" '.branch == $branch and .revision == $revision' "$body" >/dev/null 2>&1 || {
        echo "Private HTTPS: unexpected application revision." >&2; return 1;
      }
    }
    for attempt in 1 2 3; do
      # Re-read on every attempt: startup and credential updates can race.
      if resolve_session_token && verify_private; then
        printf '%s\n' "$verified_scope"
        exit 0
      fi
      unset session_token
      if (( attempt < 3 )); then sleep 3; fi
    done
    echo "Authenticated HTTPS did not return the expected app page and exact revision." >&2
    exit 1 ;;
  publish)
    # stdout is exclusively the verified path; startup logs remain in Actions.
    bash "$0" deploy "$pr" "$sha" "$key" "${1:--}" >&2
    ready && cat "$state/scope"
    exit ;;
  deploy)
    archive=${1:--}
    exec 8>"$state/deploy.lock"
    flock -n 8 || { echo "Another deployment is in progress." >&2; exit 1; }
    if ready; then
      [[ "$archive" == "-" ]] || rm -f "$archive"
      echo "Requested revision is already healthy; no restart."
      exit 0
    fi
    if [[ "$archive" != "-" ]]; then
      stage="$(mktemp -d "$state/stage.XXXXXX")"
      trap 'rm -rf "$stage"' EXIT
      tar -xzf "$archive" -C "$stage" --no-same-owner --no-same-permissions
      [[ -f "$stage/app.jar" && -f "$stage/web/index.html" && -f "$stage/web/composeApp.js" &&
        "$(cat "$stage/head")" == "$sha" && "$(cat "$stage/backend-key")" == "$key" &&
        "$(cat "$stage/web/preview-web-mode.txt" 2>/dev/null)" == production-v1 ]] ||
        { echo "Preview artifact does not match the requested revision." >&2; exit 1; }
      stop_current
      rm -rf "$bundle"
      mv "$stage" "$bundle"
      rm -f "$archive"
    else
      cached || { echo "No matching cached artifact." >&2; exit 1; }
      stop_current
    fi
    # Run an immutable local copy after the SSH session exits.
    cp "$0" "$state/runtime.next.sh"
    mv "$state/runtime.next.sh" "$state/runtime.sh"
    nohup bash "$state/runtime.sh" run "$pr" "$sha" "$key" "$bundle" \
      >"$state/runtime.log" 2>&1 </dev/null 8>&- &
    child=$!
    disown "$child" 2>/dev/null || true
    for _ in {1..360}; do
      if ready; then tail -n 4 "$state/runtime.log"; exit 0; fi
      kill -0 "$child" 2>/dev/null || break
      sleep 1
    done
    tail -n 60 "$state/runtime.log" >&2
    stop_current
    exit 1 ;;
  run)
    bundle=${1:?bundle directory}; smoke=${2:-}
    [[ "$(cat "$bundle/web/preview-web-mode.txt" 2>/dev/null)" == production-v1 ]] ||
      { echo "Expected a production Wasm bundle." >&2; exit 1; }
    ;;
  *) exit 2 ;;
esac

# Run in a dedicated local cluster; never point the preview at an existing app database.
exec 9>"$state/service.lock"
flock -n 9 || { echo "Preview service already running." >&2; exit 1; }
printf '%s\n' "$$" >"$state/pid"
rm -f "$state/ready"
# Every new process gets a fresh context path, even if its database/build were reused.
# Old tabs keep their old API base and cannot address the replacement application.
previous_scope="$(cat "$state/scope" 2>/dev/null || true)"
scope="/preview/p$pr-$sha-$(tr -d '-' </proc/sys/kernel/random/uuid)"
url="$origin$scope"
backend_pid=""
pg_started=false
cleanup() {
  local rc=$?
  trap - EXIT INT TERM ERR
  if [[ -n "${headers:-}" ]]; then rm -f -- "$headers"; fi
  if [[ -n "${root_html:-}" ]]; then rm -f -- "$root_html"; fi
  if [[ -n "$backend_pid" ]]; then
    kill "$backend_pid" 2>/dev/null || true
    wait "$backend_pid" 2>/dev/null || true
  fi
  if $pg_started; then pg_ctl -D "$pgdata" -m fast -w stop >/dev/null 2>&1 || true; fi
  rm -f "$state/ready" "$state/pid"
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
runtime_stage="database startup"
# Only report an allowlisted stage and exit status; never print BASH_COMMAND,
# response bodies, request credentials, or environment contents.
trap 'rc=$?; printf "Preview runtime failed during %s (exit %s).\n" "$runtime_stage" "$rc" >&2; exit "$rc"' ERR

started=$SECONDS
if [[ ! -f "$pgdata/PG_VERSION" ]]; then
  initdb -D "$pgdata" -U tripventory --auth=trust --encoding=UTF8 --no-locale >"$state/initdb.log" 2>&1
fi
if ! pg_ctl -D "$pgdata" status >/dev/null 2>&1; then
  pg_ctl -D "$pgdata" -l "$state/postgres.log" -w \
    -o "-h 127.0.0.1 -p 54329 -c unix_socket_directories= -c shared_buffers=64MB -c max_connections=16 -c maintenance_work_mem=32MB" start >/dev/null
fi
pg_started=true
db_key="$pr:$key"
fresh=false
if [[ "$(cat "$state/db-key" 2>/dev/null)" != "$db_key" ]] ||
   [[ "$(psql -d postgres -Atqc "SELECT 1 FROM pg_database WHERE datname='tripventory'")" != 1 ]]; then
  rm -f "$state/db-key" "$state/geonames-imported"
  dropdb --if-exists --force tripventory
  createdb tripventory
  fresh=true
fi

runtime_stage="GeoNames setup"
# One-time GeoNames import (cities500 + localized alternate names) cached under $state/geonames.
# Runs before LocalDemoDataSeeder (and backfills reused DBs lacking the marker) so demo routes
# resolve canonical entities and localized names.
if [[ "${TRIPVENTORY_PREVIEW_GEONAMES:-true}" != "false" ]] &&
   { $fresh || [[ "$(cat "$state/geonames-imported" 2>/dev/null)" != "$db_key" ]]; }; then
  gn_dir="${GEONAMES_DATA_DIR:-$state/geonames}"
  mkdir -p "$gn_dir"
  fetch_preview_gn() {
    local name="$1" target="$gn_dir/$1"
    if [[ -s "$target" ]]; then return 0; fi
    if curl -fsSL --connect-timeout 8 --max-time 60 --retry 3 --retry-delay 2 \
      "https://download.geonames.org/export/dump/$name" -o "$target.part"; then
      mv "$target.part" "$target"
    else
      rm -f "$target.part"
      return 1
    fi
  }
  if fetch_preview_gn cities500.zip &&
     fetch_preview_gn alternateNamesV2.zip &&
     fetch_preview_gn countryInfo.txt; then
    echo "Importing GeoNames cities500 and localized alternate names..."
    if env -i HOME="$HOME" PATH="$PATH" LANG=C.UTF-8 \
      java -Xms64m -Xmx768m -XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 \
      -jar "$bundle/app.jar" --spring.profiles.active=geonames-import --spring.main.web-application-type=none \
      --spring.datasource.url=jdbc:postgresql://127.0.0.1:54329/tripventory \
      --spring.datasource.username=tripventory --spring.datasource.password=preview-local-only \
      --tripventory.geonames.import.enabled=true \
      --tripventory.geonames.import.all-countries-path="$gn_dir/cities500.zip" \
      --tripventory.geonames.import.alternate-names-path="$gn_dir/alternateNamesV2.zip" \
      --tripventory.geonames.import.country-info-path="$gn_dir/countryInfo.txt" \
      --tripventory.ourairports.import.enabled=false \
      --logging.level.io.tripventory=INFO >"$state/geonames-import.log" 2>&1; then
      printf '%s\n' "$db_key" >"$state/geonames-imported"
      echo "GeoNames preview import complete."
    else
      echo "WARNING: GeoNames preview import failed; continuing with synthetic demo places." >&2
      tail -n 20 "$state/geonames-import.log" >&2 || true
    fi
  else
    echo "WARNING: GeoNames dumps unavailable; continuing with synthetic demo places." >&2
  fi
fi

runtime_stage="backend startup/readiness"
# Clear ambient credentials/configuration. Only synthetic history, no live providers.
env -i HOME="$HOME" PATH="$PATH" LANG=C.UTF-8 \
  java -Xms64m -Xmx768m -XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 \
  -jar "$bundle/app.jar" --spring.profiles.active=local \
  --server.address=127.0.0.1 --server.port=8081 --server.servlet.context-path="$scope" --server.forward-headers-strategy=framework \
  --spring.lifecycle.timeout-per-shutdown-phase=5s \
  --spring.datasource.url=jdbc:postgresql://127.0.0.1:54329/tripventory \
  --spring.datasource.username=tripventory --spring.datasource.password=preview-local-only \
  --spring.datasource.hikari.maximum-pool-size=4 --spring.datasource.hikari.minimum-idle=0 \
  "--spring.web.resources.static-locations=file:$bundle/web/" \
  --spring.web.resources.cache.cachecontrol.no-store=true \
  "--tripventory.local.preview-static-root=file:$bundle/web/" \
  --tripventory.local.preview-app-root=true \
  --server.compression.enabled=true --server.compression.min-response-size=1024 \
  --server.compression.mime-types=application/wasm,application/javascript,text/javascript,text/html,text/css,text/plain,application/json,application/xml,text/xml,image/svg+xml \
  --tripventory.local.demo-data.enabled="$fresh" --tripventory.local.demo-data.preview=true \
  --tripventory.local.dev.branch="PR #$pr" --tripventory.local.dev.revision="$sha" \
  --tripventory.local.dev.dirty=false --tripventory.local.dev.live-reload-enabled=false \
  --tripventory.intelligence.gemini.enabled=false --tripventory.flight.aerodatabox.enabled=false \
  --tripventory.geonames.import.enabled=false --tripventory.ourairports.import.enabled=false \
  --logging.level.io.tripventory=INFO >"$state/backend.log" 2>&1 &
backend_pid=$!
for _ in {1..150}; do
  if curl -fsS --max-time 2 "$url/actuator/health/readiness" >/dev/null 2>&1; then break; fi
  kill -0 "$backend_pid" 2>/dev/null || { tail -n 60 "$state/backend.log" >&2; exit 1; }
  sleep 1
done
if ! curl -fsS --max-time 2 "$url/actuator/health/readiness" >/dev/null; then
  echo "Preview smoke failed: backend readiness did not succeed." >&2
  exit 1
fi
runtime_stage="scoped app shell and static assets"
# Read the entire response before inspecting it: grep -q in a pipe can stop
# curl early under pipefail. Never dump a returned HTML body into CI logs.
root_html="$(mktemp "$state/root-html.XXXXXX")"
if ! curl -fsS --max-time 10 "$url/" -o "$root_html" || ! grep -q 'composeApp.js' "$root_html"; then
  echo "Preview smoke failed: scoped root did not serve the Compose application." >&2
  exit 1
fi
rm -f -- "$root_html"
root_html=""
if ! curl -fsS --max-time 10 -o /dev/null "$url/composeApp.js"; then
  echo "Preview smoke failed: scoped Compose JavaScript is unavailable." >&2
  exit 1
fi
runtime_stage="fixture persistence validation"
if $fresh; then
  # Exact persisted counts, not merely the fixture file lengths.
  flights="$(curl -fsS "$url/api/v1/flights" | jq -e 'if type == "array" then length else error("Expected array") end')"
  visits="$(curl -fsS "$url/api/v1/visits" | jq -e 'if type == "array" then length else error("Expected array") end')"
  trips="$(curl -fsS "$url/api/v1/road-trips" | jq -e 'if type == "array" then length else error("Expected array") end')"
  echo "Lite fixture counts: $flights flights, $visits visits, $trips road trips"
  if [[ "$flights/$visits/$trips" != "10/6/2" ]]; then tail -n 60 "$state/backend.log" >&2; exit 1; fi
  printf '%s\n' "$db_key" >"$state/db-key"
fi
runtime_stage="history wire contract"
# Exercise the real history wire contract before publishing the preview, including reused databases.
# Read-only requests: no fixture mutation and no dependence on today's anniversary count.
# Default-valued DTO fields may be omitted by kotlinx.serialization; the shared client
# supplies the same defaults. Reject present fields with the wrong type.
if ! curl -fsS "$url/api/v1/logbook?limit=30" | jq -e '
  (.entries | type == "array") and
  (if has("eras") then (.eras | type == "array") else true end) and
  all(.entries[]; (.occurredOn == null or (.occurredOn | type == "string")) and
                  (.endsOn == null or (.endsOn | type == "string")))' >/dev/null; then
  echo "Preview smoke failed: logbook HTTP response or wire contract" >&2
  tail -n 60 "$state/backend.log" >&2
  exit 1
fi
today="$(date -u +%F)"
if ! curl -fsS "$url/api/v1/logbook/on-this-day?date=$today&limit=8" | jq -e --arg today "$today" '
  .date == $today and
  (if has("entries") then (.entries | type == "array") else true end) and
  (if has("highlights") then (.highlights | type == "array") else true end) and
  all((.entries // [])[]; (.occurredOn | type == "string")) and
  all((.highlights // [])[]; (.occurredOn | type == "string"))' >/dev/null; then
  echo "Preview smoke failed: on-this-day HTTP response or wire contract" >&2
  tail -n 60 "$state/backend.log" >&2
  exit 1
fi
runtime_stage="context isolation"
# Assert the old API and unscoped API do not reach this application's database.
[[ "$(curl -sS -o /dev/null -w '%{http_code}' "$origin/api/v1/flights")" == 404 ]]
if [[ "$previous_scope" =~ ^/preview/p[0-9]+-[a-f0-9]{40}-[a-f0-9]{32}$ ]]; then
  [[ "$(curl -sS -o /dev/null -w '%{http_code}' "$origin$previous_scope/api/v1/flights")" == 404 ]]
  [[ "$(curl -sS -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' -d '{}' "$origin$previous_scope/api/v1/sync/mutations")" == 404 ]]
fi
printf '%s\n' "$scope" >"$state/scope"
printf '%s\n' "$identity" >"$state/ready"
echo "Preview ready in $((SECONDS-started))s (fresh database: $fresh)"
echo "Backend RSS: $(ps -o rss= -p "$backend_pid" | tr -d ' ') KiB; database disk: $(du -sh "$pgdata" | cut -f1)"
if [[ "$smoke" == "--smoke" ]]; then
  runtime_stage="scoped HTTP compression and cache contract"
  ready
  # The real preview server, not a local development static server, must gzip
  # Wasm and cache only scoped static Wasm, never HTML or the application API.
  headers="$(mktemp "$state/http-headers.XXXXXX")"
  mapfile -t modules < <(find "$bundle/web" -maxdepth 1 -type f -name '*.wasm' | sort)
  (( ${#modules[@]} > 0 ))
  for module in "${modules[@]}"; do
    asset="$url/${module##*/}"
    raw="$(curl -fsS -o /dev/null -w '%{size_download}' "$asset")"
    compressed="$(curl -fsS -H 'Accept-Encoding: gzip' -D "$headers" -o /dev/null -w '%{size_download}' "$asset")"
    grep -qi '^Content-Type: application/wasm' "$headers"
    grep -qi '^Content-Encoding: gzip' "$headers"
    grep -qi '^Cache-Control:.*private' "$headers"
    grep -qi '^Cache-Control:.*max-age=' "$headers"
    if grep -qi '^Cache-Control:.*no-store' "$headers"; then
      echo "Scoped Wasm unexpectedly disables caching." >&2; exit 1
    fi
    (( compressed < raw ))
    echo "Preview Wasm ${module##*/}: $raw bytes raw, $compressed bytes gzip"
  done
  for endpoint in / /composeApp.js /api/v1/dev/status; do
    curl -fsS -D "$headers" -o /dev/null "$url$endpoint"
    grep -qi '^Cache-Control:.*no-store' "$headers"
  done
  exit 0
fi
wait "$backend_pid"

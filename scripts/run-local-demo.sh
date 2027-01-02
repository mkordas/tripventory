#!/usr/bin/env bash
# One command to try the Tripventory web app with a large synthetic travel history, already signed in.
#
#   scripts/run-local-demo.sh            build (when inputs changed), start everything, and auto-reload on branch/code changes
#   scripts/run-local-demo.sh --codespace [action]  use the trusted Mac launcher for the existing owner Codespace
#       Defaults to start. Try --codespace --help for remote commands. Never mix with local build options.
#   scripts/run-local-demo.sh --no-watch disable automatic rebuild & browser live-reload when files or branches change
#   scripts/run-local-demo.sh --fresh    throw the demo database away and start from scratch
#   scripts/run-local-demo.sh --rebuild  force Gradle to run even when build inputs appear unchanged
#   scripts/run-local-demo.sh --clean    stop a leftover demo database, delete .local/demo and the demo build outputs, then exit
#   scripts/run-local-demo.sh --cities=SET  import another GeoNames list (cities15000|cities5000|cities1000|cities500) instead of the default cities500
#   scripts/run-local-demo.sh --no-cities  skip the one-time import of ~235,000 world cities; incompatible with --cities or --city-names
#   scripts/run-local-demo.sh --city-names  add localized names to the imported list (enabled by default)
#   scripts/run-local-demo.sh --no-city-names  skip localized alternateNamesV2.zip and keep canonical names only
#   scripts/run-local-demo.sh --no-airports skip the one-time import of commercial and scheduled-service airports (imported by default, after the cities)
#   scripts/run-local-demo.sh --preview-lite  small, isolated PR demo with GeoNames cities and localized names; no airport download or watcher
#   scripts/run-local-demo.sh --preview  serve web and API together on private loopback port 8081
#   scripts/run-local-demo.sh --smoke    start, check the services and the demo data, stop (for CI)
#
# Runs on macOS (Apple silicon and Intel) and Linux. It needs no Docker, Homebrew, sudo or global installs:
# everything it provisions lives in .local/demo/ inside the checkout (delete that folder to uninstall).
#   - micromamba (one ~10 MB static binary) installs a private PostgreSQL + PostGIS, and a JDK 21 only when the
#     machine has none. Anything already present is used as is.
#   - Gradle builds only what changed (-Ptripventory.webOnly=true for web/full demo, -Ptripventory.backendOnly=true for backend-only); Android, iOS, and tests are skipped.
#   - Auto-reload watches the checked-out Git branch and file edits, rebuilds changed components, and applies
#     pending Flyway migrations on backend startup before refreshing the browser.
# "Signed in": the backend's `local` profile uses one fixed development user, so the web app opens straight into it.
# This is for local testing only; never expose these ports.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# Dispatch before local cleanup, PostgreSQL, tool installation or Gradle.
if [[ "${1:-}" == --codespace ]]; then
  shift
  if [[ $# == 0 ]]; then set -- start; fi
  case "$1" in
    -h|--help|help) set -- help "${@:2}" ;;
    start|update|stop|resume|status|backup|rollback|public|unshare|logs|diagnose|repair) ;;
    *) echo "Unknown Codespace action (try --codespace --help)" >&2; exit 2 ;;
  esac
  exec /bin/sh "$ROOT_DIR/scripts/tripventory-bootstrap.sh" "$@"
fi

FRESH=false
CLEAN=false
REBUILD=false
SMOKE=false
PREVIEW=false
PREVIEW_LITE=false
WATCH=true
CITIES=""
NO_CITIES=false
CITY_NAMES=false
CITY_NAMES_SET=false
NO_AIRPORTS=false
for arg in "$@"; do
  case "$arg" in
    --fresh) FRESH=true ;;
    --clean) CLEAN=true ;;
    --rebuild) REBUILD=true ;;
    --smoke) SMOKE=true ;;
    --preview) PREVIEW=true ;;
    --preview-lite) PREVIEW=true; PREVIEW_LITE=true ;;
    --no-watch) WATCH=false ;;
    --cities) CITIES="cities500" ;;
    --no-cities) NO_CITIES=true ;;
    --cities=*) CITIES="${arg#--cities=}"
      case "$CITIES" in cities15000|cities5000|cities1000|cities500) ;; *) echo "Unknown city list: $CITIES (use cities15000, cities5000, cities1000 or cities500)" >&2; exit 2 ;; esac ;;
    --city-names) CITY_NAMES=true; CITY_NAMES_SET=true ;;
    --no-city-names) CITY_NAMES=false; CITY_NAMES_SET=true ;;
    --no-airports) NO_AIRPORTS=true ;;
    -h|--help) awk 'NR>1 && /^#/ {sub(/^# ?/,""); print; next} NR>1 {exit}' "$0"; exit 0 ;;
    *) echo "Unknown option: $arg (try --help)" >&2; exit 2 ;;
  esac
done
cd "$ROOT_DIR"
if $NO_CITIES && { [[ -n "$CITIES" ]] || $CITY_NAMES; }; then
  echo "Cannot combine --no-cities with --cities or --city-names. Choose whether to import the city catalogue." >&2
  exit 2
fi
DEMO_VARIANT=demo
if $PREVIEW_LITE; then
  # Never point the small isolated preview at an existing or remote database.
  if [[ -n "${DB_URL:-}" || -n "${SPRING_DATASOURCE_URL:-}" || -n "${SPRING_APPLICATION_JSON:-}" ]]; then
    echo "Lite preview requires its own local database; remove external Spring/database configuration." >&2
    exit 2
  fi
  unset SPRING_DATASOURCE_USERNAME SPRING_DATASOURCE_PASSWORD SPRING_CONFIG_LOCATION SPRING_CONFIG_ADDITIONAL_LOCATION
  unset TRIPVENTORY_GEMINI_API_KEY TRIPVENTORY_AERODATABOX_API_KEY
  export TRIPVENTORY_GEMINI_ENABLED=false TRIPVENTORY_AERODATABOX_ENABLED=false
  export TRIPVENTORY_GEONAMES_IMPORT_ENABLED=false TRIPVENTORY_OURAIRPORTS_IMPORT_ENABLED=false
  DEMO_VARIANT=preview
  WATCH=false; NO_AIRPORTS=true
fi
if $SMOKE; then WATCH=false; NO_AIRPORTS=true; fi
# Almost every city of the world is searchable by default (one-time import); the CI smoke check and --no-cities skip it.
if [[ -z "$CITIES" ]] && ! $SMOKE && ! $NO_CITIES; then CITIES="cities500"; fi
if [[ -n "$CITIES" ]] && ! $CITY_NAMES_SET; then CITY_NAMES=true; fi

if $CLEAN; then
  DEMO_HOME="$ROOT_DIR/.local/$DEMO_VARIANT"
  if [[ -f "$DEMO_HOME/pgdata/postmaster.pid" && -x "$DEMO_HOME/env/bin/pg_ctl" ]]; then
    echo "Stopping the leftover demo database"
    "$DEMO_HOME/env/bin/pg_ctl" -D "$DEMO_HOME/pgdata" -m fast stop >/dev/null 2>&1 || true
  fi
  echo "Removing $DEMO_HOME and the demo build outputs"
  rm -rf "$DEMO_HOME" "$ROOT_DIR/backend/build/local-demo" "$ROOT_DIR/composeApp/build/dist/wasmJs/developmentExecutable"
  echo "Clean. The next run re-provisions everything (first run is slow); Gradle caches in ~/.gradle are untouched."
  exit 0
fi

BACKEND_PORT=8081 # fixed: the web build calls http://127.0.0.1:8081
WEB_PORT=8080     # fixed: the local profile's CORS allows http://127.0.0.1:8080
WATCH_INTERVAL="${TRIPVENTORY_WATCH_INTERVAL:-2}"

# shellcheck source=lib/local-postgis.sh
source "$ROOT_DIR/scripts/lib/local-postgis.sh"
source "$ROOT_DIR/scripts/lib/geonames-offline.sh"
source "$ROOT_DIR/scripts/lib/ourairports-offline.sh"
local_postgis_init "$ROOT_DIR" "$DEMO_VARIANT"

# Never fail silently: name the line and command that stopped the script.
trap 'printf "\nERROR: line %s failed (exit %s): %s\n" "$LINENO" "$?" "$BASH_COMMAND" >&2' ERR
set -o errtrace

say() { printf '\n\033[1m==> %s\033[0m\n' "$*"; }
die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }

# ---------------------------------------------------------------- process management
BACKEND_PID=""
WEB_PID=""
cleanup() {
  local code=$?
  trap - EXIT INT TERM
  [[ -n "$WEB_PID" ]] && kill "$WEB_PID" 2>/dev/null && wait "$WEB_PID" 2>/dev/null || true
  [[ -n "$BACKEND_PID" ]] && kill "$BACKEND_PID" 2>/dev/null && wait "$BACKEND_PID" 2>/dev/null || true
  local_postgis_stop
  exit "$code"
}
trap cleanup EXIT INT TERM

port_free() { ! (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
ports=("$BACKEND_PORT")
if ! $PREVIEW; then ports+=("$WEB_PORT"); fi
for port in "${ports[@]}"; do
  port_free "$port" || die "Port $port is already in use. Stop whatever listens there (an earlier run of this script?) and retry."
done

# ---------------------------------------------------------------- toolchain (micromamba)
if [[ -n "${DB_URL:-}" ]]; then
  local_postgis_toolchain --java-only
else
  local_postgis_toolchain
fi

# ---------------------------------------------------------------- database
if $FRESH; then rm -f "$HOME_DIR"/geonames-*.done "$HOME_DIR"/ourairports-*.done; fi
if [[ -n "${DB_URL:-}" ]]; then
  say "Using the database from DB_URL"
  : "${DB_USERNAME:?DB_USERNAME is required with DB_URL}" "${DB_PASSWORD:?DB_PASSWORD is required with DB_URL}"
else
  if $FRESH; then local_postgis_start --fresh; else local_postgis_start; fi
fi

# ---------------------------------------------------------------- build & git helpers
BACKEND_CLASSPATH_ARGFILE="$ROOT_DIR/backend/build/local-demo/classpath.argfile"
WEB_DIST_DIR="$ROOT_DIR/composeApp/build/dist/wasmJs/developmentExecutable"
BACKEND_STAMP_FILE="$HOME_DIR/build-backend.stamp"
WEB_STAMP_FILE="$HOME_DIR/build-web.stamp"

COMMON_BUILD_PATHS=(gradlew gradle build.gradle.kts settings.gradle.kts gradle.properties shared/build.gradle.kts shared/src/commonMain)
BACKEND_BUILD_PATHS=(backend/build.gradle.kts backend/src/main shared/src/jvmMain "${COMMON_BUILD_PATHS[@]}")
WEB_BUILD_PATHS=(composeApp/build.gradle.kts composeApp/src/commonMain composeApp/src/wasmJsMain composeApp/src/webMain composeApp/webpack.config.d shared/src/wasmJsMain "${COMMON_BUILD_PATHS[@]}")

hash_stdin() {
  if have sha256sum; then sha256sum | awk '{print $1}'
  else shasum -a 256 | awk '{print $1}'; fi
}

git_dir_path() {
  git rev-parse --git-dir 2>/dev/null || printf '.git'
}

git_busy() {
  local gd
  gd="$(git_dir_path)"
  [[ -e "$gd/index.lock" ]]
}

git_branch() {
  git symbolic-ref --quiet --short HEAD 2>/dev/null || printf 'detached HEAD'
}

git_revision() {
  git rev-parse --short HEAD 2>/dev/null || printf 'dev'
}

git_dirty() {
  if [[ -n "$(git --no-optional-locks status --porcelain=v1 2>/dev/null || true)" ]]; then
    printf 'true'
  else
    printf 'false'
  fi
}

git_identity() {
  printf '%s\t%s\t%s' "$(git_branch)" "$(git_revision)" "$(git_dirty)"
}

git_label() {
  local b r d
  b="$(git_branch)"
  r="$(git_revision)"
  d="$(git_dirty)"
  if [[ "$d" == "true" ]]; then
    printf '%s @ %s*' "$b" "$r"
  else
    printf '%s @ %s' "$b" "$r"
  fi
}

json_escape() {
  local s="$1"
  s="${s//\\/\\\\}"
  s="${s//\"/\\\"}"
  s="${s//$'\n'/\\n}"
  s="${s//$'\r'/}"
  s="${s//$'\t'/\\t}"
  s="$(printf '%s' "$s" | LC_ALL=C tr -d '\000-\037')" # drop remaining control chars (ANSI escapes etc.) that are invalid in JSON
  printf '%s' "$s"
}

push_dev_status() { # state build_id [message]
  local state="$1"
  local build_id="$2"
  local message="${3:-}"
  local branch revision dirty live_reload msg_json
  IFS=$'\t' read -r branch revision dirty <<<"${NEW_GIT_ID:-$LAST_GIT_ID}"
  branch="$(json_escape "$branch")"
  revision="$(json_escape "$revision")"
  live_reload="$WATCH"
  if [[ -n "$message" ]]; then
    msg_json="\"$(json_escape "$message")\""
  else
    msg_json="null"
  fi
  curl -fsS --connect-timeout 2 -m 5 -X POST \
    -H "Content-Type: application/json" \
    -d "{\"branch\":\"$branch\",\"revision\":\"$revision\",\"dirty\":$dirty,\"status\":\"$state\",\"buildId\":\"$(json_escape "$build_id")\",\"liveReloadEnabled\":$live_reload,\"message\":$msg_json}" \
    "http://127.0.0.1:$BACKEND_PORT/api/v1/dev/status" >/dev/null
}

notify_backend_restarting() { # [message]
  local message="${1:-Restarting backend...}"
  curl -fsS --connect-timeout 2 -m 3 -X POST \
    -H "Content-Type: application/json" \
    -d "{\"message\":\"$(json_escape "$message")\"}" \
    "http://127.0.0.1:$BACKEND_PORT/api/v1/dev/restarting" >/dev/null 2>&1 || true
}

build_fingerprint() {
  have git && git rev-parse --is-inside-work-tree >/dev/null 2>&1 || return 1
  local paths=("$@")
  {
    printf 'java=%s\n' "${JAVA_HOME:-}"
    local p
    for p in "${paths[@]}"; do
      printf 'tree=%s:%s\n' "$p" "$(git rev-parse "HEAD:$p" 2>/dev/null || printf 'absent')"
    done
    local entry file
    while IFS= read -r -d '' entry; do
      file="${entry:3}"
      printf 'status=%s\0' "$entry"
      # In porcelain -z format, renamed/copied paths list the destination first.
      case "${entry:0:2}" in
        *R*|*C*) IFS= read -r -d '' entry ;;
      esac
      if [[ -f "$file" ]]; then hash_stdin < "$file"; fi
    done < <(git --no-optional-locks status --porcelain=v1 -z -uall -- "${paths[@]}")
  } | hash_stdin
}

run_gradle_build() { # need_backend need_web [log_file]
  local need_backend="$1"
  local need_web="$2"
  local log_file="${3:-}"
  local cmd=()
  if [[ "$need_backend" == "true" && "$need_web" == "true" ]]; then
    cmd=(./gradlew --console=plain -q -Ptripventory.webOnly=true :backend:writeLocalDemoClasspath :composeApp:wasmJsBrowserDevelopmentExecutableDistribution)
  elif [[ "$need_backend" == "true" ]]; then
    cmd=(./gradlew --console=plain -q -Ptripventory.backendOnly=true :backend:writeLocalDemoClasspath)
  elif [[ "$need_web" == "true" ]]; then
    cmd=(./gradlew --console=plain -q -Ptripventory.webOnly=true :composeApp:wasmJsBrowserDevelopmentExecutableDistribution)
  else
    return 0
  fi
  if [[ -n "$log_file" ]]; then
    "${cmd[@]}" >"$log_file" 2>&1
  else
    "${cmd[@]}"
  fi
}

NEED_BACKEND_BUILD=true
if ! $REBUILD && [[ -f "$BACKEND_CLASSPATH_ARGFILE" && -f "$BACKEND_STAMP_FILE" ]]; then
  if BACKEND_FINGERPRINT="$(build_fingerprint "${BACKEND_BUILD_PATHS[@]}")" && [[ "$BACKEND_FINGERPRINT" == "$(cat "$BACKEND_STAMP_FILE" 2>/dev/null || true)" ]]; then
    NEED_BACKEND_BUILD=false
  fi
fi

if ! $NEED_BACKEND_BUILD; then
  # The argfile holds absolute classpath entries (class dirs, Gradle-cache jars); rebuild if any is gone.
  while IFS= read -r entry; do
    [[ -e "$entry" ]] || { NEED_BACKEND_BUILD=true; break; }
  done < <(sed -n '2p' "$BACKEND_CLASSPATH_ARGFILE" | sed 's/^"//; s/"$//; s/\\\\/\\/g' | tr ':' '\n')
fi

NEED_WEB_BUILD=true
if ! $REBUILD && [[ -f "$WEB_DIST_DIR/index.html" && -f "$WEB_DIST_DIR/composeApp.js" && -f "$WEB_STAMP_FILE" ]]; then
  if WEB_FINGERPRINT="$(build_fingerprint "${WEB_BUILD_PATHS[@]}")" && [[ "$WEB_FINGERPRINT" == "$(cat "$WEB_STAMP_FILE" 2>/dev/null || true)" ]]; then
    NEED_WEB_BUILD=false
  fi
fi

# Snapshot BEFORE building so edits made during the build are noticed by the watcher instead of being stamped as built.
LAST_BACKEND_FP="$(build_fingerprint "${BACKEND_BUILD_PATHS[@]}" || true)"
LAST_WEB_FP="$(build_fingerprint "${WEB_BUILD_PATHS[@]}" || true)"
LAST_GIT_ID="$(git_identity)"

if $NEED_BACKEND_BUILD; then rm -f "$BACKEND_STAMP_FILE"; fi
if $NEED_WEB_BUILD; then rm -f "$WEB_STAMP_FILE"; fi

if $NEED_BACKEND_BUILD && $NEED_WEB_BUILD; then
  say "Building the backend and the web UI (first build takes a few minutes; subsequent runs are incremental)"
  run_gradle_build true true
elif $NEED_BACKEND_BUILD; then
  say "Building the backend (web UI is up to date; pass --rebuild to force both)"
  run_gradle_build true false
elif $NEED_WEB_BUILD; then
  say "Building the web UI (backend is up to date; pass --rebuild to force both)"
  run_gradle_build false true
else
  say "Build is up to date (skipping Gradle; pass --rebuild to force)"
fi

if $NEED_BACKEND_BUILD && [[ -n "$LAST_BACKEND_FP" ]]; then
  printf '%s\n' "$LAST_BACKEND_FP" >"$BACKEND_STAMP_FILE"
fi
if $NEED_WEB_BUILD && [[ -n "$LAST_WEB_FP" ]]; then
  printf '%s\n' "$LAST_WEB_FP" >"$WEB_STAMP_FILE"
fi

[[ -f "$BACKEND_CLASSPATH_ARGFILE" ]] || die "Backend classpath argfile not found at $BACKEND_CLASSPATH_ARGFILE."
[[ -d "$WEB_DIST_DIR" ]] || die "Web distribution not found at $WEB_DIST_DIR."

# ---------------------------------------------------------------- optional: GeoNames city list
elapsed() { local t=$((SECONDS - $1)); printf '%dm%02ds' $((t / 60)) $((t % 60)); }
if [[ -n "$CITIES" ]]; then
  GN_DIR="$HOME_DIR/geonames"
  NAMES_SUFFIX=""; if $CITY_NAMES; then NAMES_SUFFIX="-names"; fi
  MARK="$HOME_DIR/geonames-$CITIES$NAMES_SUFFIX.done"
  if [[ -f "$MARK" ]]; then
    say "City list $CITIES already imported (delete $MARK or use --fresh to redo)"
  else
    mkdir -p "$GN_DIR"
    fetch_gn() { # file
      if [[ -s "$GN_DIR/$1" ]]; then echo "Using downloaded $1"; return; fi
      echo "Downloading $1 from geonames.org ..."
      curl -fL --retry 3 --progress-bar -o "$GN_DIR/$1.part" "https://download.geonames.org/export/dump/$1" && mv "$GN_DIR/$1.part" "$GN_DIR/$1"
    }
    say "Importing the GeoNames city list $CITIES (one-time; logs in .local/demo/logs/geonames-import.log)"
    if [[ -s "$GN_DIR/$CITIES.zip" && -s "$GN_DIR/countryInfo.txt" ]]; then
      echo "Using downloaded $CITIES.zip"
    elif curl -fsI --connect-timeout 8 -m 20 "https://download.geonames.org/export/dump/countryInfo.txt" >/dev/null 2>&1; then
      fetch_gn "$CITIES.zip"
      fetch_gn countryInfo.txt
    elif [[ "$CITIES" == "cities500" ]]; then
      echo "download.geonames.org is not reachable; using the offline city list instead."
      geonames_offline_prepare "$GN_DIR"
      if $CITY_NAMES && [[ ! -s "$GN_DIR/alternateNamesV2.zip" ]]; then
        echo "WARNING: alternateNamesV2.zip is unavailable offline; continuing with canonical names only." >&2
        CITY_NAMES=false
      fi
    else
      die "download.geonames.org is not reachable. Use the default --cities=cities500 (offline copy) or rerun with --no-cities."
    fi
    if $CITY_NAMES; then
      if fetch_gn alternateNamesV2.zip; then
        ALT_ZIP="$GN_DIR/alternateNamesV2.zip"
      else
        rm -f "$GN_DIR/alternateNamesV2.zip.part"
        echo "WARNING: failed to download alternateNamesV2.zip; continuing with canonical names only." >&2
        CITY_NAMES=false
      fi
    fi
    if ! $CITY_NAMES; then
      # Canonical names only: an empty alternate-names file keeps the import to a minute or two.
      ALT_ZIP="$GN_DIR/alternateNames-empty.zip"
      if [[ ! -s "$ALT_ZIP" ]]; then
        have zip || die "The 'zip' tool is needed for the quick city import (or pass --city-names to use the full alternate names)."
        : >"$GN_DIR/alternateNamesV2.txt"
        (cd "$GN_DIR" && rm -f alternateNames-empty.zip && zip -q alternateNames-empty.zip alternateNamesV2.txt)
      fi
    fi
    java "@$BACKEND_CLASSPATH_ARGFILE" io.tripventory.backend.TripventoryApplicationKt --spring.profiles.active=geonames-import --spring.main.web-application-type=none \
      --tripventory.geonames.import.enabled=true \
      --tripventory.geonames.import.all-countries-path="$GN_DIR/$CITIES.zip" \
      --tripventory.geonames.import.alternate-names-path="$ALT_ZIP" \
      --tripventory.geonames.import.country-info-path="$GN_DIR/countryInfo.txt" >"$LOG_DIR/geonames-import.log" 2>&1 &
    IMPORT_PID=$!
    started=$SECONDS
    while kill -0 "$IMPORT_PID" 2>/dev/null; do
      sleep 5
      printf '   [%s] %s\n' "$(elapsed "$started")" "$(tail -n 1 "$LOG_DIR/geonames-import.log" 2>/dev/null | cut -c1-110)"
    done
    if wait "$IMPORT_PID"; then
      grep -i "GeoNames import completed" "$LOG_DIR/geonames-import.log" | tail -n 1 || true
      : >"$MARK"
    else
      tail -n 40 "$LOG_DIR/geonames-import.log" >&2
      die "The city import failed (log above). The demo still works without it: rerun without --cities."
    fi
  fi
fi

# ---------------------------------------------------------------- optional: commercial airports (after the cities, so they link to them)
if ! $NO_AIRPORTS; then
  OA_DIR="$HOME_DIR/ourairports"
  OA_MARK="$HOME_DIR/ourairports-$OURAIRPORTS_COMMIT.done"
  if [[ -f "$OA_MARK" ]]; then
    say "Airports already imported (delete $OA_MARK or use --fresh to redo)"
  elif ourairports_fetch "$OA_DIR"; then
    say "Importing the commercial and scheduled-service airports (one-time; logs in .local/demo/logs/ourairports-import.log)"
    if java "@$BACKEND_CLASSPATH_ARGFILE" io.tripventory.backend.TripventoryApplicationKt --spring.profiles.active=geonames-import --spring.main.web-application-type=none \
      --tripventory.ourairports.import.enabled=true \
      --tripventory.ourairports.import.airports-path="$OA_DIR/airports.csv" \
      --tripventory.ourairports.import.runways-path="$OA_DIR/runways.csv" >"$LOG_DIR/ourairports-import.log" 2>&1; then
      grep -i "OurAirports import completed" "$LOG_DIR/ourairports-import.log" | tail -n 1 || true
      : >"$OA_MARK"
    else
      tail -n 40 "$LOG_DIR/ourairports-import.log" >&2
      echo "WARNING: the airport import failed (log above); the demo continues without it and retries on the next start." >&2
    fi
  else
    echo "WARNING: OurAirports could not be fetched; the demo continues without the full airport list (rerun later, or use --no-airports)." >&2
  fi
fi

# ---------------------------------------------------------------- run
wait_for() { # url name pid log [other_pid other_log other_name]
  local i
  for i in $(seq 1 900); do # 900 x 0.2 s = 3 minutes
    curl -fsS --max-time 2 "$1" >/dev/null 2>&1 && return 0
    kill -0 "$3" 2>/dev/null || { tail -n 40 "$4" >&2; return 1; }
    if [[ -n "${5:-}" ]] && ! kill -0 "$5" 2>/dev/null; then tail -n 40 "$6" >&2; return 1; fi
    sleep 0.2
  done
  tail -n 40 "$4" >&2
  return 1
}

BUILD_SEQ=1
BUILD_SESSION="dev-$(date +%s)-$$"
CURRENT_BUILD_ID="$BUILD_SESSION-$BUILD_SEQ"
BACKEND_FAILED=false
BACKEND_READY_URL="http://127.0.0.1:$BACKEND_PORT/actuator/health/readiness"
PREVIEW_ARGS=()
if $PREVIEW; then
  # Only the GitHub-authenticated private forwarded port may reach the local demo.
  PREVIEW_ARGS=(--server.address=127.0.0.1 --server.forward-headers-strategy=framework
    "--spring.web.resources.static-locations=file:$WEB_DIST_DIR/"
    --tripventory.local.preview-app-root=true
    --spring.web.resources.cache.cachecontrol.no-store=true)
fi
if $PREVIEW_LITE; then
  # The private Codespaces preview serves large static Wasm files from Spring.
  # Restrict compression to Wasm; keep API responses and the existing no-store policy unchanged.
  PREVIEW_ARGS+=(--tripventory.local.demo-data.preview=true
    --server.compression.enabled=true --server.compression.mime-types=application/wasm)
fi

start_backend() { # build_id
  local build_id="$1" branch revision dirty
  IFS=$'\t' read -r branch revision dirty <<<"${NEW_GIT_ID:-$LAST_GIT_ID}"
  SERVER_PORT="$BACKEND_PORT" java -XX:TieredStopAtLevel=1 "@$BACKEND_CLASSPATH_ARGFILE" \
    io.tripventory.backend.TripventoryApplicationKt --spring.profiles.active=local \
    "--tripventory.local.craft-root=$ROOT_DIR/server-assets/craft" \
    --tripventory.local.demo-data.enabled=true \
    --tripventory.local.dev.branch="$branch" \
    --tripventory.local.dev.revision="$revision" \
    --tripventory.local.dev.dirty="$dirty" \
    --tripventory.local.dev.build-id="$build_id" \
    --tripventory.local.dev.live-reload-enabled="$WATCH" ${PREVIEW_ARGS[@]+"${PREVIEW_ARGS[@]}"} >"$LOG_DIR/backend.log" 2>&1 &
  BACKEND_PID=$!
}

stop_backend() {
  if [[ -n "$BACKEND_PID" ]] && kill -0 "$BACKEND_PID" 2>/dev/null; then
    notify_backend_restarting "Restarting backend..."
    kill "$BACKEND_PID" 2>/dev/null || true
    local i
    for i in $(seq 1 50); do
      kill -0 "$BACKEND_PID" 2>/dev/null || break
      sleep 0.2
    done
    kill -9 "$BACKEND_PID" 2>/dev/null || true
    wait "$BACKEND_PID" 2>/dev/null || true
  fi
  BACKEND_PID=""
  local j
  for j in $(seq 1 30); do
    port_free "$BACKEND_PORT" && break
    sleep 0.1
  done
}

start_web() {
  jwebserver -b 127.0.0.1 -p "$WEB_PORT" -d "$WEB_DIST_DIR" -o none >"$LOG_DIR/web.log" 2>&1 &
  WEB_PID=$!
}

say "Starting Tripventory ($(git_label))"
start_backend "$CURRENT_BUILD_ID"
if ! $PREVIEW; then
  start_web
  # Each wait also watches the other process so a crash is reported immediately.
  wait_for "http://127.0.0.1:$WEB_PORT/" "Web server" "$WEB_PID" "$LOG_DIR/web.log" "$BACKEND_PID" "$LOG_DIR/backend.log" "Backend" \
    || die "Web server was not ready (see $LOG_DIR/web.log)."
fi
wait_for "$BACKEND_READY_URL" "Backend" "$BACKEND_PID" "$LOG_DIR/backend.log" "$WEB_PID" "$LOG_DIR/web.log" "Web server" \
  || die "Backend was not ready (see $LOG_DIR/backend.log)."

FLIGHTS="$(curl -fsS "http://127.0.0.1:$BACKEND_PORT/api/v1/flights" | grep -o '"flightNumber"' | wc -l | tr -d ' ')"
VISITS="$(curl -fsS "http://127.0.0.1:$BACKEND_PORT/api/v1/visits" | grep -o '"geoEntityId"' | wc -l | tr -d ' ')"
grep -i "Local demo data ready" "$LOG_DIR/backend.log" | sed 's/^.*Local demo data ready/Demo data ready/' | tail -n 1 || true

if $PREVIEW; then
  # The exact port that will be forwarded must serve both the compiled frontend and API.
  curl -fsS "http://127.0.0.1:$BACKEND_PORT/" | grep -q 'composeApp.js' \
    || die "Preview root did not serve the web application."
  curl -fsS -o /dev/null "http://127.0.0.1:$BACKEND_PORT/composeApp.js" \
    || die "Preview web bundle was not served."
fi

if $SMOKE; then
  if $PREVIEW_LITE; then
    (( FLIGHTS == 10 && VISITS == 6 )) || die "Lite preview needs exactly 10 flights and 6 visits; got $FLIGHTS/$VISITS."
  else
    (( FLIGHTS >= 50 && VISITS >= 30 )) || die "Smoke check failed: only $FLIGHTS flights and $VISITS visits were loaded (see $LOG_DIR/backend.log)."
  fi
  DEV_STATUS_JSON="$(curl -fsS "http://127.0.0.1:$BACKEND_PORT/api/v1/dev/status")"
  grep -q '"branch"' <<<"$DEV_STATUS_JSON" || die "Smoke check failed: /api/v1/dev/status did not return branch metadata ($DEV_STATUS_JSON)."
  say "Smoke check passed: $FLIGHTS flights, $VISITS visits ($(git_label))"
  exit 0
fi

OPEN_PORT="$WEB_PORT"
if $PREVIEW; then OPEN_PORT="$BACKEND_PORT"; fi
WATCH_BANNER="Auto-reload: OFF (--no-watch)"
if $WATCH; then
  WATCH_BANNER="Auto-reload: ON (watching branch switches & code edits every ${WATCH_INTERVAL}s)"
fi

cat <<MSG

  ============================================================
    Tripventory is running with $FLIGHTS flights and $VISITS visits, signed in.

      Open:   http://127.0.0.1:$OPEN_PORT/
      Build:  $(git_label)
      $WATCH_BANNER

    Press Ctrl+C to stop everything. Logs: $LOG_DIR/
  ============================================================

MSG

if ! $WATCH || [[ -z "$LAST_BACKEND_FP" || -z "$LAST_WEB_FP" ]]; then
  wait "$BACKEND_PID"
  exit $?
fi

# ---------------------------------------------------------------- smart auto-reload loop
OBSERVED_BACKEND_FP="$LAST_BACKEND_FP"
OBSERVED_WEB_FP="$LAST_WEB_FP"
OBSERVED_GIT_ID="$LAST_GIT_ID"

while true; do
  sleep "$WATCH_INTERVAL"

  if ! $BACKEND_FAILED && [[ -n "$BACKEND_PID" ]] && ! kill -0 "$BACKEND_PID" 2>/dev/null; then
    tail -n 30 "$LOG_DIR/backend.log" >&2 || true
    die "Backend process stopped unexpectedly (see $LOG_DIR/backend.log)."
  fi
  if [[ -n "$WEB_PID" ]] && ! kill -0 "$WEB_PID" 2>/dev/null; then
    tail -n 30 "$LOG_DIR/web.log" >&2 || true
    die "Web server stopped unexpectedly (see $LOG_DIR/web.log)."
  fi

  git_busy && continue

  NEW_BACKEND_FP="$(build_fingerprint "${BACKEND_BUILD_PATHS[@]}" || true)"
  NEW_WEB_FP="$(build_fingerprint "${WEB_BUILD_PATHS[@]}" || true)"
  NEW_GIT_ID="$(git_identity)"

  if [[ "$NEW_BACKEND_FP" == "$OBSERVED_BACKEND_FP" && "$NEW_WEB_FP" == "$OBSERVED_WEB_FP" && "$NEW_GIT_ID" == "$OBSERVED_GIT_ID" ]]; then
    continue
  fi

  # Debounce multi-file edits or git checkout/merge bursts until two consecutive snapshots agree.
  for _ in 1 2 3 4 5; do
    sleep 1
    while git_busy; do sleep 0.5; done
    SETTLE_BACKEND_FP="$(build_fingerprint "${BACKEND_BUILD_PATHS[@]}" || true)"
    SETTLE_WEB_FP="$(build_fingerprint "${WEB_BUILD_PATHS[@]}" || true)"
    SETTLE_GIT_ID="$(git_identity)"
    if [[ "$SETTLE_BACKEND_FP" == "$NEW_BACKEND_FP" && "$SETTLE_WEB_FP" == "$NEW_WEB_FP" && "$SETTLE_GIT_ID" == "$NEW_GIT_ID" ]]; then
      break
    fi
    NEW_BACKEND_FP="$SETTLE_BACKEND_FP"
    NEW_WEB_FP="$SETTLE_WEB_FP"
    NEW_GIT_ID="$SETTLE_GIT_ID"
  done

  # Suppress repeat attempts for the same failed inputs, without treating them as built.
  OBSERVED_BACKEND_FP="$NEW_BACKEND_FP"
  OBSERVED_WEB_FP="$NEW_WEB_FP"
  OBSERVED_GIT_ID="$NEW_GIT_ID"

  REBUILD_BACKEND=false
  REBUILD_WEB=false
  [[ "$NEW_BACKEND_FP" != "$LAST_BACKEND_FP" ]] && REBUILD_BACKEND=true
  [[ "$NEW_WEB_FP" != "$LAST_WEB_FP" ]] && REBUILD_WEB=true
  if $BACKEND_FAILED; then REBUILD_BACKEND=true; fi

  if ! $REBUILD_BACKEND && ! $REBUILD_WEB; then
    # A branch switch can point to identical sources. Still refresh the page on the new branch.
    if [[ "${NEW_GIT_ID%%$'\t'*}" != "${LAST_GIT_ID%%$'\t'*}" ]]; then
      BUILD_SEQ=$((BUILD_SEQ + 1))
      CURRENT_BUILD_ID="$BUILD_SESSION-$BUILD_SEQ"
    fi
    LAST_GIT_ID="$NEW_GIT_ID"
    say "Branch/revision changed: $(git_label) (no rebuild needed)"
    push_dev_status READY "$CURRENT_BUILD_ID" || echo "Could not publish branch status to the browser." >&2
    continue
  fi

  if $REBUILD_BACKEND && $REBUILD_WEB; then
    REBUILD_DESC="backend & web UI"
  elif $REBUILD_BACKEND; then
    REBUILD_DESC="backend"
  else
    REBUILD_DESC="web UI"
  fi

  say "Detected changes in $REBUILD_DESC ($(git_label)) — rebuilding..."
  push_dev_status REBUILDING "$CURRENT_BUILD_ID" "Rebuilding $REBUILD_DESC..." || true
  REBUILD_LOG="$LOG_DIR/rebuild.log"
  STARTED_AT=$SECONDS
  # A failed Gradle run can still write partial outputs. Invalidate those builds before trying.
  if $REBUILD_BACKEND; then
    LAST_BACKEND_FP=""
    rm -f "$BACKEND_STAMP_FILE"
  fi
  if $REBUILD_WEB; then
    LAST_WEB_FP=""
    rm -f "$WEB_STAMP_FILE"
  fi
  if ! run_gradle_build "$REBUILD_BACKEND" "$REBUILD_WEB" "$REBUILD_LOG"; then
    ERR_SUMMARY="$(grep -E '(^e: |FAILURE:|What went wrong:|Execution failed)' "$REBUILD_LOG" 2>/dev/null | head -n 4 | tr '\n' ' ' | cut -c1-240 || true)"
    ERR_SUMMARY="${ERR_SUMMARY:-Gradle build failed (see .local/demo/logs/rebuild.log)}"
    echo "Rebuild failed after $(elapsed "$STARTED_AT"):" >&2
    tail -n 20 "$REBUILD_LOG" >&2 || true
    push_dev_status ERROR "$CURRENT_BUILD_ID" "$ERR_SUMMARY" || true
    continue
  fi

  if git_busy ||
    [[ "$NEW_BACKEND_FP" != "$(build_fingerprint "${BACKEND_BUILD_PATHS[@]}")" ||
       "$NEW_WEB_FP" != "$(build_fingerprint "${WEB_BUILD_PATHS[@]}")" ||
       "$NEW_GIT_ID" != "$(git_identity)" ]]; then
    # The next poll should retry even if the checkout settles back to the same snapshot.
    OBSERVED_GIT_ID=""
    say "Checkout changed during the build. Checking the updated sources before reloading."
    continue
  fi

  if $REBUILD_BACKEND; then
    stop_backend
    # Spring Boot validates and applies pending Flyway migrations on startup. Keep the old build ID
    # until readiness so a reconnecting browser does not reload during startup.
    start_backend "$CURRENT_BUILD_ID"
    if ! wait_for "$BACKEND_READY_URL" "Backend" "$BACKEND_PID" "$LOG_DIR/backend.log" "$WEB_PID" "$LOG_DIR/web.log" "Web server"; then
      stop_backend
      BACKEND_FAILED=true
      echo "Backend failed to start. Check Flyway and startup errors in $LOG_DIR/backend.log, then save an edit or switch branches to retry." >&2
      continue
    fi
    BACKEND_FAILED=false
    LAST_BACKEND_FP="$NEW_BACKEND_FP"
    printf '%s\n' "$LAST_BACKEND_FP" >"$BACKEND_STAMP_FILE"
  fi
  if $REBUILD_WEB; then
    # The static server reads from the distribution directory on each request.
    LAST_WEB_FP="$NEW_WEB_FP"
    printf '%s\n' "$LAST_WEB_FP" >"$WEB_STAMP_FILE"
  fi

  BUILD_SEQ=$((BUILD_SEQ + 1))
  CURRENT_BUILD_ID="$BUILD_SESSION-$BUILD_SEQ"
  LAST_GIT_ID="$NEW_GIT_ID"
  if push_dev_status READY "$CURRENT_BUILD_ID"; then
    say "Reloaded $REBUILD_DESC in $(elapsed "$STARTED_AT") — $(git_label) (browser will refresh automatically)"
  else
    echo "Reloaded $REBUILD_DESC, but could not notify the browser." >&2
  fi
done

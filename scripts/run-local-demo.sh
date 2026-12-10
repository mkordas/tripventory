#!/usr/bin/env bash
# One command to try the Tripventory web app with a large synthetic travel history, already signed in.
#
#   scripts/run-local-demo.sh            build (when inputs changed) and start everything, print the link
#   scripts/run-local-demo.sh --fresh    throw the demo database away and start from scratch
#   scripts/run-local-demo.sh --rebuild  force Gradle to run even when build inputs appear unchanged
#   scripts/run-local-demo.sh --clean    stop a leftover demo database, delete .local/demo and the demo build outputs, then exit
#   scripts/run-local-demo.sh --cities=SET  import another GeoNames list (cities15000|cities5000|cities1000|cities500) instead of the default cities500
#   scripts/run-local-demo.sh --no-cities  skip the one-time import of ~235,000 world cities (the default); --city-names adds localized names
#   scripts/run-local-demo.sh --smoke    start, check the services and the demo data, stop (for CI)
#
# Runs on macOS (Apple silicon and Intel) and Linux. It needs no Docker, Homebrew, sudo or global installs:
# everything it provisions lives in .local/demo/ inside the checkout (delete that folder to uninstall).
#   - micromamba (one ~10 MB static binary) installs a private PostgreSQL + PostGIS, and a JDK 21 only when the
#     machine has none. Anything already present is used as is.
#   - Gradle builds only what changed (-Ptripventory.webOnly=true for web/full demo, -Ptripventory.backendOnly=true for backend-only); Android, iOS, and tests are skipped.
# "Signed in": the backend's `local` profile uses one fixed development user, so the web app opens straight into it.
# This is for local testing only; never expose these ports.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

FRESH=false
CLEAN=false
REBUILD=false
SMOKE=false
CITIES=""
NO_CITIES=false
CITY_NAMES=false
for arg in "$@"; do
  case "$arg" in
    --fresh) FRESH=true ;;
    --clean) CLEAN=true ;;
    --rebuild) REBUILD=true ;;
    --smoke) SMOKE=true ;;
    --cities) CITIES="cities500" ;;
    --no-cities) NO_CITIES=true ;;
    --cities=*) CITIES="${arg#--cities=}"
      case "$CITIES" in cities15000|cities5000|cities1000|cities500) ;; *) echo "Unknown city list: $CITIES (use cities15000, cities5000, cities1000 or cities500)" >&2; exit 2 ;; esac ;;
    --city-names) CITY_NAMES=true ;;
    -h|--help) awk 'NR>1 && /^#/ {sub(/^# ?/,""); print; next} NR>1 {exit}' "$0"; exit 0 ;;
    *) echo "Unknown option: $arg (try --help)" >&2; exit 2 ;;
  esac
done
# Almost every city of the world is searchable by default (one-time import); the CI smoke check and --no-cities skip it.
if [[ -z "$CITIES" ]] && ! $SMOKE && ! $NO_CITIES; then CITIES="cities500"; fi

if $CLEAN; then
  DEMO_HOME="$ROOT_DIR/.local/demo"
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

# shellcheck source=lib/local-postgis.sh
source "$ROOT_DIR/scripts/lib/local-postgis.sh"
source "$ROOT_DIR/scripts/lib/geonames-offline.sh"
local_postgis_init "$ROOT_DIR"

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
for port in "$WEB_PORT" "$BACKEND_PORT"; do
  port_free "$port" || die "Port $port is already in use. Stop whatever listens there (an earlier run of this script?) and retry."
done

# ---------------------------------------------------------------- toolchain (micromamba)
local_postgis_toolchain

# ---------------------------------------------------------------- database
if [[ -n "${DB_URL:-}" ]]; then
  say "Using the database from DB_URL"
  : "${DB_USERNAME:?DB_USERNAME is required with DB_URL}" "${DB_PASSWORD:?DB_PASSWORD is required with DB_URL}"
else
  if $FRESH; then rm -f "$HOME_DIR"/geonames-*.done; local_postgis_start --fresh; else local_postgis_start; fi
fi

# ---------------------------------------------------------------- build (skipped per side when inputs & outputs are unchanged)
BACKEND_CLASSPATH_ARGFILE="$ROOT_DIR/backend/build/local-demo/classpath.argfile"
WEB_DIST_DIR="$ROOT_DIR/composeApp/build/dist/wasmJs/developmentExecutable"
BACKEND_STAMP_FILE="$HOME_DIR/build-backend.stamp"
WEB_STAMP_FILE="$HOME_DIR/build-web.stamp"

COMMON_BUILD_PATHS=(gradle build.gradle.kts settings.gradle.kts gradle.properties shared/build.gradle.kts shared/src/commonMain)
BACKEND_BUILD_PATHS=(backend/build.gradle.kts backend/src/main shared/src/jvmMain "${COMMON_BUILD_PATHS[@]}")
WEB_BUILD_PATHS=(composeApp/build.gradle.kts composeApp/src/commonMain composeApp/src/wasmJsMain composeApp/src/webMain composeApp/webpack.config.d shared/src/wasmJsMain "${COMMON_BUILD_PATHS[@]}")

hash_stdin() {
  if have sha256sum; then sha256sum | awk '{print $1}'
  else shasum -a 256 | awk '{print $1}'; fi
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
    local status_out
    status_out="$(git status --porcelain=v1 -uall -- "${paths[@]}" 2>/dev/null || true)"
    printf 'status:\n%s\n' "$status_out"
    if [[ -n "$status_out" ]]; then
      while IFS= read -r line; do
        local f="${line:3}"
        # Handle renames ("old -> new") by checking the destination path.
        f="${f##* -> }"
        f="${f%\"}"; f="${f#\"}"
        if [[ -f "$f" ]]; then
          printf 'file=%s ' "$f"
          hash_stdin < "$f"
        fi
      done <<< "$status_out"
    fi
  } | hash_stdin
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

if $NEED_BACKEND_BUILD && $NEED_WEB_BUILD; then
  say "Building the backend and the web UI (first build takes a few minutes; subsequent runs are incremental)"
  ./gradlew --console=plain -q -Ptripventory.webOnly=true \
    :backend:writeLocalDemoClasspath :composeApp:wasmJsBrowserDevelopmentExecutableDistribution
elif $NEED_BACKEND_BUILD; then
  say "Building the backend (web UI is up to date; pass --rebuild to force both)"
  ./gradlew --console=plain -q -Ptripventory.backendOnly=true \
    :backend:writeLocalDemoClasspath
elif $NEED_WEB_BUILD; then
  say "Building the web UI (backend is up to date; pass --rebuild to force both)"
  ./gradlew --console=plain -q -Ptripventory.webOnly=true \
    :composeApp:wasmJsBrowserDevelopmentExecutableDistribution
else
  say "Build is up to date (skipping Gradle; pass --rebuild to force)"
fi

if $NEED_BACKEND_BUILD && BACKEND_FINGERPRINT="$(build_fingerprint "${BACKEND_BUILD_PATHS[@]}")"; then
  printf '%s\n' "$BACKEND_FINGERPRINT" >"$BACKEND_STAMP_FILE"
fi
if $NEED_WEB_BUILD && WEB_FINGERPRINT="$(build_fingerprint "${WEB_BUILD_PATHS[@]}")"; then
  printf '%s\n' "$WEB_FINGERPRINT" >"$WEB_STAMP_FILE"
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
    elif [[ "$CITIES" == "cities500" ]] && ! $CITY_NAMES; then
      echo "download.geonames.org is not reachable; using the offline city list instead."
      geonames_offline_prepare "$GN_DIR"
    else
      die "download.geonames.org is not reachable. Use the default --cities=cities500 (offline copy) or rerun with --no-cities."
    fi
    if $CITY_NAMES; then
      fetch_gn alternateNamesV2.zip
      ALT_ZIP="$GN_DIR/alternateNamesV2.zip"
    else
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

# ---------------------------------------------------------------- run
wait_for() { # url name pid log  (also fails fast if the other process died)
  local i
  for i in $(seq 1 900); do # 900 x 0.2 s = 3 minutes
    curl -fsS "$1" >/dev/null 2>&1 && return 0
    kill -0 "$3" 2>/dev/null || { tail -n 40 "$4" >&2; die "$2 stopped before it was ready (log above)."; }
    if [[ -n "${5:-}" ]] && ! kill -0 "$5" 2>/dev/null; then tail -n 40 "$6" >&2; die "${7:-A process} stopped while waiting for $2 (log above)."; fi
    sleep 0.2
  done
  tail -n 40 "$4" >&2
  die "$2 was not ready after 3 minutes (log above)."
}

say "Starting the backend and web server"
SERVER_PORT="$BACKEND_PORT" java -XX:TieredStopAtLevel=1 "@$BACKEND_CLASSPATH_ARGFILE" \
  io.tripventory.backend.TripventoryApplicationKt --spring.profiles.active=local \
  --tripventory.local.demo-data.enabled=true >"$LOG_DIR/backend.log" 2>&1 &
BACKEND_PID=$!

jwebserver -b 127.0.0.1 -p "$WEB_PORT" -d "$WEB_DIST_DIR" -o none >"$LOG_DIR/web.log" 2>&1 &
WEB_PID=$!

# Each wait also watches the other process so a crash on either side is reported immediately.
wait_for "http://127.0.0.1:$WEB_PORT/" "Web server" "$WEB_PID" "$LOG_DIR/web.log" "$BACKEND_PID" "$LOG_DIR/backend.log" "Backend"
wait_for "http://127.0.0.1:$BACKEND_PORT/actuator/health" "Backend" "$BACKEND_PID" "$LOG_DIR/backend.log" "$WEB_PID" "$LOG_DIR/web.log" "Web server"

FLIGHTS="$(curl -fsS "http://127.0.0.1:$BACKEND_PORT/api/v1/flights" | grep -o '"flightNumber"' | wc -l | tr -d ' ')"
VISITS="$(curl -fsS "http://127.0.0.1:$BACKEND_PORT/api/v1/visits" | grep -o '"geoEntityId"' | wc -l | tr -d ' ')"
grep -i "Local demo data ready" "$LOG_DIR/backend.log" | sed 's/^.*Local demo data ready/Demo data ready/' | tail -n 1 || true

if $SMOKE; then
  (( FLIGHTS >= 50 && VISITS >= 30 )) || die "Smoke check failed: only $FLIGHTS flights and $VISITS visits were loaded (see $LOG_DIR/backend.log)."
  say "Smoke check passed: $FLIGHTS flights, $VISITS visits"
  exit 0
fi

cat <<MSG

  ============================================================
    Tripventory is running with $FLIGHTS flights and $VISITS visits, signed in.

      Open:  http://127.0.0.1:$WEB_PORT/

    Press Ctrl+C to stop everything. Logs: .local/demo/logs/
  ============================================================

MSG
wait "$BACKEND_PID"

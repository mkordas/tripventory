#!/usr/bin/env bash
# One command to try the Tripventory web app with a large synthetic travel history, already signed in.
#
#   scripts/run-local-demo.sh            build (first run only) and start everything, print the link
#   scripts/run-local-demo.sh --fresh    throw the demo database away and start from scratch
#   scripts/run-local-demo.sh --smoke    start, check the services and the demo data, stop (for CI)
#
# Runs on macOS (Apple silicon and Intel) and Linux. It needs no Docker, Homebrew, sudo or global installs:
# everything it provisions lives in .local/demo/ inside the checkout (delete that folder to uninstall).
#   - micromamba (one ~10 MB static binary) installs a private PostgreSQL + PostGIS, and a JDK 21 only when the
#     machine has none. Anything already present is used as is.
#   - Gradle (via ./gradlew) builds the backend and the Compose web UI. Android and iOS are never built.
# "Signed in": the backend's `local` profile uses one fixed development user, so the web app opens straight into it.
# This is for local testing only; never expose these ports.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

FRESH=false
SMOKE=false
for arg in "$@"; do
  case "$arg" in
    --fresh) FRESH=true ;;
    --smoke) SMOKE=true ;;
    -h|--help) sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown option: $arg (try --help)" >&2; exit 2 ;;
  esac
done

BACKEND_PORT=8081 # fixed: the web build calls http://127.0.0.1:8081
WEB_PORT=8080     # fixed: the local profile's CORS allows http://127.0.0.1:8080

# shellcheck source=lib/local-postgis.sh
source "$ROOT_DIR/scripts/lib/local-postgis.sh"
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
  [[ -n "$WEB_PID" ]] && kill "$WEB_PID" 2>/dev/null || true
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
  if $FRESH; then local_postgis_start --fresh; else local_postgis_start; fi
fi

# ---------------------------------------------------------------- build (Gradle skips what is up to date)
say "Building the backend and the web UI (the first build downloads dependencies and takes several minutes)"
./gradlew --console=plain -q :backend:bootJar :composeApp:wasmJsBrowserDevelopmentExecutableDistribution

BACKEND_JAR="$(find "$ROOT_DIR/backend/build/libs" -maxdepth 1 -name 'backend-*.jar' ! -name '*-plain.jar' | head -n 1)"
WEB_DIST_DIR="$ROOT_DIR/composeApp/build/dist/wasmJs/developmentExecutable"
[[ -f "$BACKEND_JAR" ]] || die "Backend jar not found after the build."
[[ -d "$WEB_DIST_DIR" ]] || die "Web distribution not found at $WEB_DIST_DIR."

# ---------------------------------------------------------------- run
wait_for() { # url name pid log
  local i
  for i in $(seq 1 360); do
    curl -fsS "$1" >/dev/null 2>&1 && return 0
    kill -0 "$3" 2>/dev/null || { tail -n 40 "$4" >&2; die "$2 stopped before it was ready (log above)."; }
    sleep 0.5
  done
  tail -n 40 "$4" >&2
  die "$2 was not ready after 3 minutes (log above)."
}

say "Starting the backend (loading the demo history on first start)"
SERVER_PORT="$BACKEND_PORT" java -jar "$BACKEND_JAR" --spring.profiles.active=local \
  --tripventory.local.demo-data.enabled=true >"$LOG_DIR/backend.log" 2>&1 &
BACKEND_PID=$!
wait_for "http://127.0.0.1:$BACKEND_PORT/actuator/health" "Backend" "$BACKEND_PID" "$LOG_DIR/backend.log"

say "Starting the web server"
jwebserver -b 127.0.0.1 -p "$WEB_PORT" -d "$WEB_DIST_DIR" -o none >"$LOG_DIR/web.log" 2>&1 &
WEB_PID=$!
wait_for "http://127.0.0.1:$WEB_PORT/" "Web server" "$WEB_PID" "$LOG_DIR/web.log"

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

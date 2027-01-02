#!/usr/bin/env bash
set -euo pipefail
if [[ $# == 1 && ( "$1" == --help || "$1" == -h ) ]]; then
  cat <<'USAGE'
Usage: scripts/run-web-e2e.sh [Gradle test arguments]
Example: TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh --tests '*Explore*'
Normal runs may start PostGIS and build the backend and web app.
In ci-only mode, use scripts/preflight.sh --ci-only and draft CI instead.
USAGE
  exit 0
fi
if [ "${TRIPVENTORY_VERIFY_MODE:-}" = ci-only ]; then
  echo "NOT_RUN local Playwright disabled in ci-only mode; use scripts/preflight.sh --ci-only and draft CI." >&2
  exit 2
fi

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

# Without a usable Docker (e.g. cloud agent sessions) PostGIS comes from scripts/lib/local-postgis.sh (micromamba).
# shellcheck source=lib/local-postgis.sh
source "$ROOT_DIR/scripts/lib/local-postgis.sh"
local_postgis_init "$ROOT_DIR"
USE_DOCKER=true
if ! docker_usable; then USE_DOCKER=false; fi

ARTIFACT_DIR="$ROOT_DIR/e2eTest/build/e2e-artifacts/local-run"
mkdir -p "$ARTIFACT_DIR"
BACKEND_LOG="$ARTIFACT_DIR/backend.log"
WEB_LOG="$ARTIFACT_DIR/web.log"
BACKEND_PID=""
WEB_PID=""
READINESS_PID=""
READINESS_DIR=""

stop_process_tree() {
  local pid="$1"
  local child
  [[ -n "$pid" ]] || return 0
  for child in $(pgrep -P "$pid" 2>/dev/null || true); do
    stop_process_tree "$child"
  done
  kill "$pid" 2>/dev/null || true
  wait "$pid" 2>/dev/null || true
}

cleanup() {
  local exit_code=$?
  stop_process_tree "$READINESS_PID"
  if [[ -n "$READINESS_DIR" ]]; then rm -rf -- "$READINESS_DIR"; fi
  stop_process_tree "$WEB_PID"
  stop_process_tree "$BACKEND_PID"
  local_postgis_stop
  exit "$exit_code"
}
trap cleanup EXIT INT TERM

command -v curl >/dev/null 2>&1 || { echo "curl is required for service health checks." >&2; exit 1; }
if $USE_DOCKER; then
  command -v java >/dev/null 2>&1 || { echo "java is required to run the Spring Boot backend." >&2; exit 1; }
fi

# Honour the repository's conventional .env file when present.
if [[ -f .env ]]; then
  set -a
  # shellcheck disable=SC1091
  source .env
  set +a
fi

export SERVER_PORT="${SERVER_PORT:-8081}"
export TRIPVENTORY_WEB_BASE_URL="${TRIPVENTORY_WEB_BASE_URL:-http://127.0.0.1:8080}"
export TRIPVENTORY_BACKEND_BASE_URL="${TRIPVENTORY_BACKEND_BASE_URL:-http://127.0.0.1:8081}"
export TRIPVENTORY_E2E_BROWSER="${TRIPVENTORY_E2E_BROWSER:-chromium}"
export TRIPVENTORY_E2E_WORKERS="${TRIPVENTORY_E2E_WORKERS:-1}"
BACKEND_ARGS=(--spring.profiles.active=local "--tripventory.local.craft-root=$ROOT_DIR/server-assets/craft" --tripventory.local.e2e-knowledge-fixture=true --tripventory.local.story-fixture=true --tripventory.local.recorded-track-fixture=true)
# Country-seal cases belong to the catalogue/discovery complement (and full runs).
# Provision their four unranked airports once per backend, not through shared test-time writes.
case "${TRIPVENTORY_E2E_SHARD:-all}" in
  all|catalogue|discovery) BACKEND_ARGS+=(--tripventory.local.e2e-country-seal-fixture=true) ;;
esac
case "$TRIPVENTORY_E2E_WORKERS" in
  1) ;;
  2)
    if [[ "$TRIPVENTORY_WEB_BASE_URL" != "http://127.0.0.1:8080" ||
          "$TRIPVENTORY_BACKEND_BASE_URL" != "http://127.0.0.1:8081" ||
          "$SERVER_PORT" != "8081" ||
          "${TRIPVENTORY_WEB_PORT:-8080}" != "8080" ]]; then
      echo "Two E2E workers require the standard loopback origins and ports." >&2
      exit 1
    fi
    # Origin selects one of two synthetic local fixtures, never a production identity.
    BACKEND_ARGS+=(--server.address=127.0.0.1 --tripventory.local.e2e-parallel=true --tripventory.local.demo-data.enabled=false)
    ;;
  *) echo "TRIPVENTORY_E2E_WORKERS must be 1 or 2." >&2; exit 1 ;;
esac

# Reject invalid worker/port combinations before bootstrapping local services.
if ! $USE_DOCKER && [[ -z "${DB_URL:-}" ]]; then
  printf 'Docker is not usable; starting PostGIS without it (scripts/lib/local-postgis.sh)...\n'
  local_postgis_toolchain
  local_postgis_start
fi

export DB_URL="${DB_URL:-jdbc:postgresql://127.0.0.1:5432/tripventory}"
export DB_USERNAME="${DB_USERNAME:-tripventory}"
export DB_PASSWORD="${DB_PASSWORD:-${POSTGRES_PASSWORD:-tripventory-local-only}}"
export POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-$DB_PASSWORD}"

WEB_PORT="${TRIPVENTORY_WEB_PORT:-}"
if [[ -z "$WEB_PORT" ]]; then
  if [[ "$TRIPVENTORY_WEB_BASE_URL" =~ :([0-9]+)(/|$) ]]; then
    WEB_PORT="${BASH_REMATCH[1]}"
  else
    WEB_PORT="8080"
  fi
fi

# Start PostGIS in the background first so container startup overlaps with build/browser setup.
if $USE_DOCKER; then
  printf 'Starting PostGIS in background...\n'
  docker compose up -d postgres
fi

BACKEND_JAR="${TRIPVENTORY_BACKEND_JAR:-}"
WEB_DIST_DIR="${TRIPVENTORY_WEB_DIST_DIR:-}"

# Prebuilt CI runs can install the browser and compile test classes as dependencies of :test.
# Local builds still prepare the backend/UI before starting their servers.
unset TRIPVENTORY_E2E_READINESS_DIR
PREBUILT=false
export TRIPVENTORY_E2E_INSTALL_ON_TEST=false
E2E_GRADLE_ARGS=()
if [[ -n "$BACKEND_JAR" && -f "$BACKEND_JAR" && -n "$WEB_DIST_DIR" && -d "$WEB_DIST_DIR" ]]; then
  if [[ "${TRIPVENTORY_E2E_SKIP_BROWSER_INSTALL:-false}" != "true" ]]; then
    export TRIPVENTORY_E2E_INSTALL_ON_TEST=true
  fi
  PREBUILT=true
  E2E_GRADLE_ARGS+=(-Ptripventory.e2eOnly=true)
  printf 'Using prebuilt backend and web distribution; configuring only shared JVM and E2E modules.\n'
else
  PREPARE_TASKS=()
  if [[ -z "$BACKEND_JAR" ]] || [[ ! -f "$BACKEND_JAR" ]]; then
    PREPARE_TASKS+=(":backend:bootJar")
  fi
  if [[ -z "$WEB_DIST_DIR" ]] || [[ ! -d "$WEB_DIST_DIR" ]]; then
    PREPARE_TASKS+=(":composeApp:wasmJsBrowserDevelopmentExecutableDistribution")
  fi
  if [[ "${TRIPVENTORY_E2E_SKIP_BROWSER_INSTALL:-false}" != "true" ]]; then
    PREPARE_TASKS+=(":e2eTest:installPlaywrightBrowsers")
  fi
  PREPARE_TASKS+=(":e2eTest:testClasses")

  printf 'Preparing E2E artifacts and browser (%s)...\n' "${PREPARE_TASKS[*]}"
  ./gradlew "${PREPARE_TASKS[@]}"
fi

if [[ -z "$BACKEND_JAR" ]]; then
  BACKEND_JAR="$(find "$ROOT_DIR/backend/build/libs" -maxdepth 1 -name 'backend-*.jar' ! -name '*-plain.jar' | head -n 1)"
fi
[[ -n "$BACKEND_JAR" && -f "$BACKEND_JAR" ]] || {
  echo "Could not locate built backend bootJar. Set TRIPVENTORY_BACKEND_JAR or ensure :backend:bootJar succeeded." >&2
  exit 1
}

if [[ -z "$WEB_DIST_DIR" ]]; then
  WEB_DIST_DIR="$ROOT_DIR/composeApp/build/dist/wasmJs/developmentExecutable"
fi
[[ -d "$WEB_DIST_DIR" ]] || {
  echo "Could not locate built Compose Wasm distribution at $WEB_DIST_DIR." >&2
  exit 1
}
WEB_DIST_DIR="$(cd "$WEB_DIST_DIR" && pwd)"

if $USE_DOCKER; then
  printf 'Waiting for PostGIS to become healthy...\n'
  docker compose up -d --wait postgres
fi

printf 'Starting Kotlin backend (%s)...\n' "$(basename "$BACKEND_JAR")"
java -jar "$BACKEND_JAR" "${BACKEND_ARGS[@]}" >"$BACKEND_LOG" 2>&1 &
BACKEND_PID=$!

printf 'Starting Compose Wasm static server on port %s (%s)...\n' "$WEB_PORT" "$WEB_DIST_DIR"
if command -v jwebserver >/dev/null 2>&1; then
  jwebserver -b 127.0.0.1 -p "$WEB_PORT" -d "$WEB_DIST_DIR" -o none >"$WEB_LOG" 2>&1 &
  WEB_PID=$!
elif command -v python3 >/dev/null 2>&1; then
  python3 -m http.server "$WEB_PORT" --bind 127.0.0.1 --directory "$WEB_DIST_DIR" >"$WEB_LOG" 2>&1 &
  WEB_PID=$!
else
  echo "jwebserver (JDK 21) or python3 is required to serve the built Compose Wasm UI." >&2
  exit 1
fi

wait_for_url() {
  local url="$1"
  local name="$2"
  local log_file="$3"
  local pid="$4"
  for _ in $(seq 1 240); do
    if curl --silent --fail "$url" >/dev/null; then
      printf '%s is ready (%s)\n' "$name" "$url"
      return 0
    fi
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "$name process exited before becoming ready. Log follows:" >&2
      cat "$log_file" >&2
      return 1
    fi
    sleep 0.5
  done
  echo "$name did not become ready in 120 seconds. Log follows:" >&2
  cat "$log_file" >&2
  return 1
}


wait_for_services() {
  wait_for_url "$TRIPVENTORY_BACKEND_BASE_URL/actuator/health" "Backend" "$BACKEND_LOG" "$BACKEND_PID" || return 1
  wait_for_url "$TRIPVENTORY_WEB_BASE_URL/" "Compose web UI" "$WEB_LOG" "$WEB_PID" || return 1
  if [[ "$TRIPVENTORY_E2E_WORKERS" == "2" ]]; then
    wait_for_url "http://localhost:8080/" "Second fixture origin" "$WEB_LOG" "$WEB_PID"
  fi
}

if $PREBUILT && [[ "${CI:-}" == true && "${TRIPVENTORY_E2E_OVERLAP_READY:-}" == true && "$TRIPVENTORY_E2E_BROWSER" == chromium ]]; then
  READINESS_DIR="$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/tripventory-ready.XXXXXXXX")"
  export TRIPVENTORY_E2E_READINESS_DIR="$READINESS_DIR"
  (
    if wait_for_services; then
      : > "$READINESS_DIR/ready"
    else
      : > "$READINESS_DIR/failed"
    fi
  ) &
  READINESS_PID=$!
else
  wait_for_services
fi

printf 'Running Playwright browser tests (%s)...\n' "$TRIPVENTORY_E2E_BROWSER"
run_e2e() {
  if [[ -z "${DISPLAY:-}" ]] && command -v xvfb-run >/dev/null 2>&1; then
    LIBGL_ALWAYS_SOFTWARE=1 xvfb-run --auto-servernum --server-args="-screen 0 1440x1000x24" \
      ./gradlew :e2eTest:test ${E2E_GRADLE_ARGS[@]+"${E2E_GRADLE_ARGS[@]}"} "$@"
  else
    ./gradlew :e2eTest:test ${E2E_GRADLE_ARGS[@]+"${E2E_GRADLE_ARGS[@]}"} "$@"
  fi
}

# Preserve the first failure and its evidence. Replaying a whole suite for one
# failure wastes CI time and can turn a flaky test green. For diagnosis callers
# can explicitly select a test with Gradle's --tests filter.
run_e2e "$@"

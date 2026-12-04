#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

ARTIFACT_DIR="$ROOT_DIR/e2eTest/build/e2e-artifacts/local-run"
mkdir -p "$ARTIFACT_DIR"
BACKEND_LOG="$ARTIFACT_DIR/backend.log"
WEB_LOG="$ARTIFACT_DIR/web.log"
BACKEND_PID=""
WEB_PID=""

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
  stop_process_tree "$WEB_PID"
  stop_process_tree "$BACKEND_PID"
  exit "$exit_code"
}
trap cleanup EXIT INT TERM

command -v docker >/dev/null 2>&1 || { echo "Docker is required for the PostGIS E2E database." >&2; exit 1; }
command -v curl >/dev/null 2>&1 || { echo "curl is required for service health checks." >&2; exit 1; }

# Honour the repository's conventional .env file when present.
if [[ -f .env ]]; then
  set -a
  # shellcheck disable=SC1091
  source .env
  set +a
fi

export DB_URL="${DB_URL:-jdbc:postgresql://127.0.0.1:5432/tripventory}"
export DB_USERNAME="${DB_USERNAME:-tripventory}"
export DB_PASSWORD="${DB_PASSWORD:-${POSTGRES_PASSWORD:-tripventory-local-only}}"
export POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-$DB_PASSWORD}"
export SERVER_PORT="${SERVER_PORT:-8081}"
export TRIPVENTORY_WEB_BASE_URL="${TRIPVENTORY_WEB_BASE_URL:-http://127.0.0.1:8080}"
export TRIPVENTORY_BACKEND_BASE_URL="${TRIPVENTORY_BACKEND_BASE_URL:-http://127.0.0.1:8081}"
export TRIPVENTORY_E2E_BROWSER="${TRIPVENTORY_E2E_BROWSER:-chromium}"

printf 'Starting PostGIS...\n'
docker compose up -d --wait postgres

printf 'Starting Kotlin backend...\n'
./gradlew --no-daemon :backend:bootRun --args='--spring.profiles.active=local' >"$BACKEND_LOG" 2>&1 &
BACKEND_PID=$!

printf 'Starting Compose Wasm web UI...\n'
./gradlew --no-daemon :composeApp:wasmJsBrowserDevelopmentRun >"$WEB_LOG" 2>&1 &
WEB_PID=$!

wait_for_url() {
  local url="$1"
  local name="$2"
  local log_file="$3"
  for attempt in $(seq 1 120); do
    if curl --silent --fail "$url" >/dev/null; then
      printf '%s is ready (%s)\n' "$name" "$url"
      return 0
    fi
    if ! kill -0 "$4" 2>/dev/null; then
      echo "$name process exited before becoming ready. Log follows:" >&2
      cat "$log_file" >&2
      return 1
    fi
    sleep 2
  done
  echo "$name did not become ready in 240 seconds. Log follows:" >&2
  cat "$log_file" >&2
  return 1
}

wait_for_url "$TRIPVENTORY_BACKEND_BASE_URL/actuator/health" "Backend" "$BACKEND_LOG" "$BACKEND_PID"
wait_for_url "$TRIPVENTORY_WEB_BASE_URL/" "Compose web UI" "$WEB_LOG" "$WEB_PID"

printf 'Installing the browser version pinned by Playwright Java...\n'
./gradlew --no-daemon :e2eTest:installPlaywrightBrowsers

printf 'Running Playwright browser tests (%s)...\n' "$TRIPVENTORY_E2E_BROWSER"
if [[ -z "${DISPLAY:-}" ]] && command -v xvfb-run >/dev/null 2>&1; then
  LIBGL_ALWAYS_SOFTWARE=1 xvfb-run --auto-servernum --server-args="-screen 0 1440x1000x24" \
    ./gradlew --no-daemon :e2eTest:test
else
  ./gradlew --no-daemon :e2eTest:test
fi

printf 'E2E artifacts: %s\n' "$ROOT_DIR/e2eTest/build/e2e-artifacts"

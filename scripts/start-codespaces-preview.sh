#!/usr/bin/env bash
# Codespaces lifecycle hook; restart on container start, not on every editor attach.
set -euo pipefail

if [[ "${CODESPACES:-}" != "true" ]]; then
  echo "Not in GitHub Codespaces. To run locally: scripts/run-local-demo.sh"
  exit 0
fi

cd "$(dirname "${BASH_SOURCE[0]}")/.."
state="$PWD/.local/codespaces"
mkdir -p "$state"

# A private Codespace is the security boundary for the fixed demo identity.
# Use its own synthetic database and do not inherit real provider credentials.
# flock releases automatically when the demo exits, including after a Codespace stop.
nohup flock -n -F "$state/preview.lock" env \
  -u DB_URL -u DB_USERNAME -u DB_PASSWORD \
  -u SPRING_DATASOURCE_URL -u SPRING_DATASOURCE_USERNAME -u SPRING_DATASOURCE_PASSWORD \
  -u SPRING_APPLICATION_JSON -u TRIPVENTORY_GEMINI_API_KEY -u TRIPVENTORY_AERODATABOX_API_KEY \
  TRIPVENTORY_GEMINI_ENABLED=false TRIPVENTORY_AERODATABOX_ENABLED=false \
  bash scripts/run-local-demo.sh --preview --no-watch \
  >>"$state/preview.log" 2>&1 </dev/null &
disown
echo "Tripventory preview starting (or already running)."
echo "Build log: tail -f .local/codespaces/preview.log"
echo "Open port 8081 in the Ports tab when ready; keep its visibility Private."

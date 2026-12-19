#!/usr/bin/env bash
# The launcher runs the existing real service probes; do not infer readiness here.
set -euo pipefail

directory="$1"
# At most three unchanged 120-second probes. Fail closed if their writer disappears.
for ((attempt = 0; attempt < 750; attempt++)); do
  if [[ ! -d "$directory" || -e "$directory/failed" ]]; then
    echo "Web E2E fixture readiness failed (see the launcher health logs)." >&2
    exit 1
  fi
  if [[ -f "$directory/ready" ]]; then
    exit 0
  fi
  sleep 0.5
done
echo "Web E2E fixture readiness result did not arrive." >&2
exit 1

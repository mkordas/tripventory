#!/usr/bin/env bash
# Hosted Ubuntu runners only: overlap the existing Compose image pull with Java/cache/artifact setup.
set -euo pipefail

unit=tripventory-web-e2e-postgis-prefetch.service

logs() {
  sudo -n journalctl -u "$unit" --no-pager -o cat -n 120 || true
}

case "${1:-}" in
  start)
    # A supervised unit survives step boundaries but cannot outlive this deadline.
    # Run Compose as the same unprivileged user and from the same directory as before.
    docker=$(command -v docker)
    sudo -n systemd-run --no-block --remain-after-exit --unit="$unit" \
      --property=Type=oneshot --property=TimeoutStartSec=180s --property=TimeoutStopSec=5s \
      --uid="$(id -un)" --working-directory="$PWD" "$docker" compose pull postgres
    ;;
  wait)
    deadline=$((SECONDS + 190))
    while ((SECONDS < deadline)); do
      state="$(systemctl show "$unit" --property=ActiveState --value)"
      if [[ "$(systemctl show "$unit" --property=LoadState --value)" != loaded ]]; then
        echo "PostGIS prefetch unit missing or not loaded." >&2
        exit 1
      fi
      case "$state" in
        active)
          logs
          if [[ "$(systemctl show "$unit" --property=Result --value)" != success ||
                "$(systemctl show "$unit" --property=ExecMainStatus --value)" != 0 ]]; then
            echo "PostGIS prefetch failed despite active state." >&2
            exit 1
          fi
          exit 0
          ;;
        failed)
          logs
          echo "PostGIS image prefetch failed; no retry." >&2
          exit 1
          ;;
        activating|inactive) sleep 1 ;;
        *) echo "Unexpected PostGIS prefetch state: $state" >&2; exit 1 ;;
      esac
    done
    logs
    echo "Timed out waiting for the PostGIS image prefetch." >&2
    exit 1
    ;;
  stop)
    # This runs even if an earlier setup step failed or canceled before the join.
    if [[ "$(systemctl show "$unit" --property=LoadState --value)" == loaded ]]; then
      sudo -n systemctl stop "$unit"
    fi
    ;;
  *) echo "Usage: $0 start|wait|stop" >&2; exit 2 ;;
esac

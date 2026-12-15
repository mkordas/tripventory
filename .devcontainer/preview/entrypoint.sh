#!/usr/bin/env bash
# Start SSH before the container command, preserving the non-root runtime.
set -euo pipefail
if [[ "$(id -u)" == 0 ]]; then
  /usr/local/sbin/tripventory-preview-start-ssh
else
  sudo -n /usr/local/sbin/tripventory-preview-start-ssh
fi
exec "$@"

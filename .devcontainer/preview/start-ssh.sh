#!/usr/bin/env bash
# Keep host keys unique and verify both standard SSH listeners.
set -euo pipefail
test "$(id -u)" = 0
install -d -m 0755 /run/sshd
ssh-keygen -A
/usr/sbin/sshd -t
/etc/init.d/ssh start
for port in 22 2222; do
  ready=false
  for attempt in 1 2 3 4 5; do
    if ss -H -ltn "sport = :$port" | grep -q .; then ready=true; break; fi
    sleep 1
  done
  if [[ "$ready" != true ]]; then
    echo "SSH listener missing on port $port" >&2
    exit 1
  fi
done
echo "Preview SSH listeners ready: 22, 2222."

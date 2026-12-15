#!/usr/bin/env bash
# Run as root through the trusted devcontainer postStart hook. Never bake host keys into GHCR.
set -euo pipefail
test "$(id -u)" = 0
install -d -m 0755 /run/sshd
ssh-keygen -A
/usr/sbin/sshd -t
/etc/init.d/ssh start
/etc/init.d/ssh status

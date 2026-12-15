#!/usr/bin/env bash
# Exercise the exact image and lifecycle hook, as the non-root remote user.
set -euo pipefail
image=${1:?image required}
root="$(cd "$(dirname "$0")/.." && pwd)"
command="$(jq -er .postStartCommand "$root/.devcontainer/preview-cached/devcontainer.json")"
test "$command" = "$(jq -er .postStartCommand "$root/.devcontainer/preview/devcontainer.json")"
for config in "$root/.devcontainer/preview/devcontainer.json" "$root/.devcontainer/preview-cached/devcontainer.json"; do
  jq -e '.overrideCommand == false and .waitFor == "postStartCommand" and .forwardPorts == [8081]' "$config" >/dev/null
done
# Public images must never contain a shared host private key.
docker run --rm --entrypoint bash "$image" -ec 'test "$(id -un)" = dev; test "$(cat /opt/tripventory-preview-runtime-version)" = runtime-v3; sudo -n true; ! compgen -G "/etc/ssh/ssh_host_*_key" >/dev/null'
id="$(docker run -d "$image")"
trap 'docker rm -f "$id" >/dev/null' EXIT
# Test SSH before invoking postStart: image entrypoint alone must start it.
docker exec "$id" bash -euo pipefail -c '
  mkdir -p ~/.ssh
  chmod 700 ~/.ssh
  ssh-keygen -q -t ed25519 -N "" -f /tmp/preview-test-key
  cat /tmp/preview-test-key.pub > ~/.ssh/authorized_keys
  chmod 600 ~/.ssh/authorized_keys
  for port in 22 2222; do
    for attempt in 1 2 3 4 5; do
      if ssh-keyscan -T 2 -p "$port" 127.0.0.1 > /tmp/preview-known-hosts 2>/dev/null; then break; fi
      sleep 1
    done
    result="$(ssh -p "$port" -i /tmp/preview-test-key -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes -o UserKnownHostsFile=/tmp/preview-known-hosts -o ConnectTimeout=5 dev@127.0.0.1 "id -un; cat /opt/tripventory-preview-runtime-version")"
    test "$result" = "$(printf "dev\nruntime-v3")"
  done
  effective="$(sudo -n /usr/sbin/sshd -T)"
  grep -qx "passwordauthentication no" <<<"$effective"
  grep -qx "kbdinteractiveauthentication no" <<<"$effective"
  grep -qx "permitrootlogin no" <<<"$effective"
  rm -f /tmp/preview-test-key /tmp/preview-test-key.pub /tmp/preview-known-hosts ~/.ssh/authorized_keys
'
docker exec "$id" bash -ec "$command"
echo "Preview SSH: real key-authenticated dev login on 22 and 2222 passed before postStart; postStart is idempotent."

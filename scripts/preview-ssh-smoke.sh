#!/usr/bin/env bash
# Exercise the exact image and lifecycle hook, as the non-root remote user.
set -euo pipefail
image=${1:?image required}
root="$(cd "$(dirname "$0")/.." && pwd)"
command="$(jq -er .postStartCommand "$root/.devcontainer/preview-cached/devcontainer.json")"
test "$command" = "$(jq -er .postStartCommand "$root/.devcontainer/preview/devcontainer.json")"
# Public images must never contain a shared host private key.
docker run --rm --entrypoint bash "$image" -ec 'test "$(id -un)" = dev; test "$(cat /opt/tripventory-preview-runtime-version)" = runtime-v2; sudo -n true; ! compgen -G "/etc/ssh/ssh_host_*_key" >/dev/null'
id="$(docker run -d "$image")"
trap 'docker rm -f "$id" >/dev/null' EXIT
docker exec "$id" bash -ec "$command"
docker exec "$id" bash -euo pipefail -c '
  mkdir -p ~/.ssh
  chmod 700 ~/.ssh
  ssh-keygen -q -t ed25519 -N "" -f /tmp/preview-test-key
  cat /tmp/preview-test-key.pub > ~/.ssh/authorized_keys
  chmod 600 ~/.ssh/authorized_keys
  ssh-keyscan -T 5 -p 2222 127.0.0.1 > /tmp/preview-known-hosts 2>/dev/null
  result="$(ssh -p 2222 -i /tmp/preview-test-key -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes -o UserKnownHostsFile=/tmp/preview-known-hosts -o ConnectTimeout=5 dev@127.0.0.1 "id -un; cat /opt/tripventory-preview-runtime-version")"
  test "$result" = "$(printf "dev\nruntime-v2")"
  effective="$(sudo -n /usr/sbin/sshd -T)"
  grep -qx "passwordauthentication no" <<<"$effective"
  grep -qx "kbdinteractiveauthentication no" <<<"$effective"
  grep -qx "permitrootlogin no" <<<"$effective"
  rm -f /tmp/preview-test-key /tmp/preview-test-key.pub /tmp/preview-known-hosts ~/.ssh/authorized_keys
'
echo "Preview SSH: real key-authenticated dev login passed."

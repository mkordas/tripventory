#!/usr/bin/env bash
# Fails when docs/agent/CONTEXT_DIGEST.md no longer reflects the backlog:
# the highest TV id in NEXT_BACKLOG.md must be mentioned in the digest.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
backlog="$root/docs/implementation/NEXT_BACKLOG.md"
digest="$root/docs/agent/CONTEXT_DIGEST.md"
max="$(grep -oE '^### TV-[0-9]+' "$backlog" | sed 's/^### //' | sort -t- -k2 -n | tail -1)"
if grep -qE "${max}([^0-9]|$)" "$digest"; then
  echo "OK digest mentions $max"
else
  echo "FAILED docs/agent/CONTEXT_DIGEST.md is stale: backlog goes up to $max. Update the priorities section." >&2
  exit 1
fi

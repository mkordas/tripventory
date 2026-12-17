#!/usr/bin/env bash
# Fast repo integrity check run on every PR (`digest` job) and docs-only `check-changed.sh`:
# 1. docs/agent/CONTEXT_DIGEST.md mentions the highest TV-xxx id in NEXT_BACKLOG.md.
# 2. No duplicate Flyway migration version prefixes (V<num>__) exist in backend/src/main/resources/db/migration/.
# 3. scripts/backlog-item.sh passes its parallel-routing self-test.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
backlog="$root/docs/implementation/NEXT_BACKLOG.md"
digest="$root/docs/agent/CONTEXT_DIGEST.md"

max="$(grep -oE '^### TV-[0-9]+' "$backlog" | sed 's/^### //' | sort -t- -k2 -n | tail -1)"
if grep -qE "${max}([^0-9]|$)" "$digest"; then
  echo "OK digest mentions $max"
else
  echo "FAILED docs/agent/CONTEXT_DIGEST.md is stale: backlog goes up to $max." >&2
  exit 1
fi

dups="$(ls "$root/backend/src/main/resources/db/migration"/V*__*.sql 2>/dev/null \
  | xargs -n1 basename | sed -E 's/^(V[0-9]+)__.*/\1/' | sort | uniq -d)"
if [ -n "$dups" ]; then
  echo "FAILED duplicate Flyway migration version(s): $dups" >&2
  exit 1
fi

bash "$root/scripts/test-backlog-item.sh"
bash "$root/scripts/test-check-changed.sh"
bash "$root/scripts/test-wait-ci.sh"
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_packet.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_ci_failures.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_local.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_preflight.py

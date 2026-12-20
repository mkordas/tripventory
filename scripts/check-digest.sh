#!/usr/bin/env bash
# Fast repo integrity check run on every PR (`digest` job) and docs-only `check-changed.sh`:
# 1. docs/agent/CONTEXT_DIGEST.md mentions the highest TV-xxx id in NEXT_BACKLOG.md.
# 2. No duplicate Flyway migration numeric versions (including segmented versions) exist in backend/src/main/resources/db/migration/.
# 3. scripts/backlog-item.sh passes its parallel-routing self-test.
# 4. Added lines introduce no personal data; the scanner and its exception table come from the base branch.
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

python3 "$root/scripts/check-flyway-versions.py" "$root/backend/src/main/resources/db/migration"
python3 -m unittest discover -s "$root/scripts/tests" -p test_flyway_versions.py

# Exercise the real launcher environment; the self-test must isolate its fixtures.
TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CAPS= bash "$root/scripts/test-backlog-item.sh"
bash "$root/scripts/test-check-changed.sh"
bash "$root/scripts/test-wait-ci.sh"
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_packet.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_golden_art_packet.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_ci_failures.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_next_local.py
python3 -m unittest discover -s "$root/scripts/tests" -p test_preflight.py
# Every mandatory release item stays under TV-1070, and nothing optional slips into it.
python3 -m unittest discover -s "$root/scripts/tests" -p test_release_graph.py
# The model outcome report parses claim metadata and the guide's price table without the network.
python3 -m unittest discover -s "$root/scripts/tests" -p test_model_outcomes.py

python3 -m unittest discover -s "$root/scripts/tests" -p test_privacy_scan.py

# The privacy scan runs the scanner and exception table from the base branch, so a candidate cannot weaken either. While
# the base has no scanner (the one-time bootstrap), the candidate's copy runs and the scan says so.
privacy_base="${CHECK_BASE:-origin/main}"
privacy_tmp="$(mktemp -d)"
trap 'rm -rf "$privacy_tmp"' EXIT
if git -C "$root" cat-file -e "$privacy_base:scripts/privacy-scan.py" 2>/dev/null; then
  git -C "$root" show "$privacy_base:scripts/privacy-scan.py" > "$privacy_tmp/privacy-scan.py"
  privacy_scanner="$privacy_tmp/privacy-scan.py"
else
  privacy_scanner="$root/scripts/privacy-scan.py"
fi

# Scan the PR's commits. Exit 3 means the fetched graph is incomplete: deepen in bounded steps, then fail explicitly.
# No full-history checkout: each step adds at most 100 commits to the shallow boundaries.
deepen_attempts=0
while :; do
  status=0
  python3 -I "$privacy_scanner" --repo "$root" --base "$privacy_base" || status=$?
  if [ "$status" -ne 3 ]; then
    exit "$status"
  fi
  if [ "$deepen_attempts" -ge 4 ]; then
    echo "FAILED privacy scan: history still incomplete after $deepen_attempts deepen steps." >&2
    exit 3
  fi
  deepen_attempts=$((deepen_attempts + 1))
  echo "privacy scan needs more history; deepening (step $deepen_attempts of 4)"
  git -C "$root" fetch --no-tags --quiet --deepen=100 origin +refs/heads/main:refs/remotes/origin/main || {
    echo "FAILED privacy scan: could not deepen origin/main; history incomplete." >&2
    exit 3
  }
  # The PR head may be unfetchable by SHA (for example a synthetic merge ref); the scan result stays the gate.
  git -C "$root" fetch --no-tags --quiet --deepen=100 origin "$(git -C "$root" rev-parse HEAD)" \
    || echo "note: deepening by HEAD SHA failed; relying on the scan result." >&2
done

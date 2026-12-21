#!/usr/bin/env bash
# Keep digest assertions on their original checkout; scan the exact PR branch separately.
set -euo pipefail
root="${1:?exact PR worktree required}"

# The privacy scan runs the scanner and exception table from the base branch, so a candidate cannot weaken either. While
# the base has no scanner (the one-time bootstrap), the candidate's copy runs and the scan says so.
privacy_base="${2:?exact privacy scan base required}"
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
  python3 -I "$privacy_scanner" --repo "$root" --base "$privacy_base" --observe || status=$?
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

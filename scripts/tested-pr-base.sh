#!/usr/bin/env bash
# Resolve the base from the exact tested PR merge commit, not a possibly older webhook base.
set -euo pipefail
revision="$1"
head="$2"
[[ "$revision" =~ ^[0-9a-f]{40}$ && "$head" =~ ^[0-9a-f]{40}$ ]] || { echo "Invalid tested revision or PR head" >&2; exit 1; }
[[ "$(git rev-parse HEAD)" == "$revision" ]] || { echo "Checkout is not the tested revision" >&2; exit 1; }
# Read raw commit headers; rev-list omits parents for a shallow Actions checkout.
mapfile -t parents < <(git cat-file -p "$revision" | sed -n '/^$/q; s/^parent //p')
[[ ${#parents[@]} == 2 && "${parents[0]}" =~ ^[0-9a-f]{40}$ && "${parents[1]}" == "$head" ]] || {
  echo "Unexpected tested merge parents" >&2
  exit 1
}
printf '%s\n' "${parents[0]}"

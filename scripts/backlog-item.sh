#!/usr/bin/env bash
# Print one backlog item (or list ids). Usage: scripts/backlog-item.sh TV-031 | --list
set -eu
f="$(dirname "$0")/../docs/implementation/NEXT_BACKLOG.md"
case "${1:-}" in
  ""|--list) grep -E '^### TV-' "$f" | sed 's/^### //' ;;
  *) awk -v id="$1" '/^### /{p=index($0,"### " id " ")==1} /^## /{p=0} p' "$f" ;;
esac

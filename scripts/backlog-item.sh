#!/usr/bin/env bash
# Token-efficient access to docs/implementation/NEXT_BACKLOG.md.
#   scripts/backlog-item.sh TV-031   print one item
#   scripts/backlog-item.sh --list   all ids and titles
#   scripts/backlog-item.sh --open   items not yet implemented: "id - title [status]"
set -eu
f="$(dirname "$0")/../docs/implementation/NEXT_BACKLOG.md"
case "${1:-}" in
  ""|--list) grep -E '^### TV-' "$f" | sed 's/^### //' ;;
  --open)
    awk '
      function flush() { if (id != "" && status !~ /^IMPLEMENTED/) print id " [" status "]" }
      /^### TV-/ { flush(); id = substr($0, 5); status = "NO STATUS"; want = 1; next }
      /^## /     { flush(); id = ""; want = 0 }
      want && /^\*\*[A-Z]/ { s = $0; sub(/^\*\*/, "", s); sub(/\*\*.*/, "", s); status = s; want = 0 }
      END        { flush() }
    ' "$f" ;;
  *) awk -v id="$1" '/^### /{p=index($0,"### " id " ")==1} /^## /{p=0} p' "$f" ;;
esac

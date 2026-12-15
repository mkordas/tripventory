#!/usr/bin/env bash
# Table test for scripts/check-pr-body.sh.
set -u
root="$(cd "$(dirname "$0")/.." && pwd)"; t="$(mktemp -d)"; fail=0
case_() { # name expected(0|1) body files
  printf '%s' "$3" >"$t/b"; printf '%s' "$4" >"$t/f"
  bash "$root/scripts/check-pr-body.sh" "$t/b" --files "$t/f" >/dev/null 2>&1; rc=$?
  if [ "$rc" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected $2 got $rc"; fail=1; fi
}
ui='composeApp/src/commonMain/kotlin/io/x/A.kt'; be='backend/src/main/kotlin/A.kt'
case_ "backend ok"         0 $'## What you can try\nx\n' "$be"
case_ "missing heading"    1 $'## Summary\nx\n' "$be"
case_ "leading comment ok" 0 $'<!-- t -->\n## What you can try\nx\n' "$be"
case_ "ui automatic"       0 $'## What you can try\nx\n' "$ui"
case_ "ui with image"      0 $'## What you can try\nx\n![a](https://x/y.png)\n' "$ui"
case_ "ui pending"         0 $'## What you can try\nVisual gate: pending (cannot run the app here)\n' "$ui"
case_ "ui explicit"        0 $'## What you can try\nScreenshots: flight-detail mobile\n' "$ui"
case_ "ui invalid view"    1 $'## What you can try\nScreenshots: unknown-view\n' "$ui"
case_ "duplicate selector" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' "$ui"
rm -rf "$t"; exit $fail

#!/usr/bin/env bash
# Checks a PR body against .github/PULL_REQUEST_TEMPLATE.md rules.
#   scripts/check-pr-body.sh <body-file> [<base-ref>]   changed files = git diff <base>...HEAD (default origin/main)
#   scripts/check-pr-body.sh <body-file> --files <list> list = newline-separated paths in a file (used by the test)
# Rules: starts with "## What you can try"; a UI-changing PR has an image link or "Visual gate: pending".
set -eu
body="${1:?usage: $0 <body-file> [<base-ref> | --files <list>]}"
if [ "${2:-}" = "--files" ]; then files="$(cat "${3:?list file}")"
else files="$(git diff --name-only --no-renames "${2:-origin/main}"...HEAD)"; fi
rc=0
first="$(grep -m1 -v '^[[:space:]]*\(<!--.*-->\)\?[[:space:]]*$' "$body" || true)"
if [ "$first" != "## What you can try" ]; then
  echo "PR body must start with '## What you can try' (first line is: ${first:-<empty>})"; rc=1
fi
if printf '%s\n' "$files" | grep -Eq '^composeApp/src/(common|wasmJs|android|ios)Main/.*\.kt$|^composeApp/src/commonMain/composeResources/drawable'; then
  if ! grep -Eq '!\[[^]]*\]\([^)]+\)|Visual gate: pending' "$body"; then
    echo "UI files changed: add screenshots (![alt](url)) or 'Visual gate: pending (cannot run the app here)'"; rc=1
  fi
fi
exit $rc

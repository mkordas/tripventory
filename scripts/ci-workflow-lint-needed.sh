#!/usr/bin/env bash
# Print true/false: lint workflow/config changes in the exact tested tree.
# PR base is the tested merge's base; push base is the event's before SHA
# (not HEAD^: a push may contain multiple commits or replace history).
# Unknown events or unavailable revisions conservatively enable lint.
set -eu
event="$1"
base="$2"
case "$event" in
  pull_request|push)
    if [[ ! "$base" =~ ^[0-9a-f]{40}$ || "$base" == 0000000000000000000000000000000000000000 ]]; then
      echo true
      exit 0
    fi
    if ! changed="$(git diff --name-only --no-renames "$base" HEAD -- .github/workflows .github/actionlint.yaml .github/actionlint.yml)"; then
      echo true
    elif [[ -n "$changed" ]]; then
      echo true
    else
      echo false
    fi
    ;;
  *) echo true ;;
esac

#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [[ $# -eq 0 ]]; then
  exec ./gradlew -q :composeApp:placeArt --args="--help"
fi

# Quote each argument for Ant's Commandline.translateCommandline used by Gradle --args.
quote_ant_arg() {
  local s="$1"
  if [[ -z "$s" ]]; then
    printf '""'
    return
  fi
  if [[ "$s" != *"'"* ]]; then
    printf "'%s'" "$s"
    return
  fi
  if [[ "$s" != *'"'* ]]; then
    printf '"%s"' "$s"
    return
  fi
  # Contains both single and double quotes: emit piecewise quoted segments without backslashes.
  local out="" chunk rest="$s"
  while [[ -n "$rest" ]]; do
    if [[ "$rest" == *"'"* ]]; then
      chunk="${rest%%\'*}"
      [[ -n "$chunk" ]] && out+="\"$chunk\""
      out+="\"'\""
      rest="${rest#*\'}"
    else
      out+="\"$rest\""
      rest=""
    fi
  done
  printf '%s' "$out"
}

QUOTED_ARGS=""
for arg in "$@"; do
  if [[ -n "$QUOTED_ARGS" ]]; then
    QUOTED_ARGS+=" "
  fi
  QUOTED_ARGS+="$(quote_ant_arg "$arg")"
done

exec ./gradlew -q :composeApp:placeArt --args="$QUOTED_ARGS"

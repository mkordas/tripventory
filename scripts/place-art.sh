#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [[ $# -eq 0 ]]; then
  exec ./gradlew -q :composeApp:placeArt --args="--help"
fi

# Quote each argument cleanly for Gradle's --args parsing.
QUOTED_ARGS=""
for arg in "$@"; do
  if [[ -n "$QUOTED_ARGS" ]]; then
    QUOTED_ARGS+=" "
  fi
  printf -v escaped "%q" "$arg"
  QUOTED_ARGS+="$escaped"
done

exec ./gradlew -q :composeApp:placeArt --args="$QUOTED_ARGS"

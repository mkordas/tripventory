#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

if [[ $# -eq 0 ]]; then
  set -- --help
fi

CACHE_DIR="$ROOT_DIR/composeApp/build/place-art"
ARGFILE="$CACHE_DIR/classpath.argfile"
JAVA_BIN_FILE="$CACHE_DIR/java-bin.txt"
STAMP_FILE="$CACHE_DIR/inputs.stamp"
CLASSES_DIR="$ROOT_DIR/composeApp/build/classes/kotlin/jvm/main"

compute_stamp() {
  local head status_hash
  head="$(git rev-parse HEAD 2>/dev/null || echo nogit)"
  status_hash="$({
    git status --porcelain=v1 -z -uall -- \
      shared/src/commonMain \
      shared/src/jvmMain \
      composeApp/src/commonMain \
      composeApp/src/jvmMain \
      shared/build.gradle.kts \
      composeApp/build.gradle.kts \
      build.gradle.kts \
      settings.gradle.kts \
      gradle/libs.versions.toml 2>/dev/null \
    | while IFS= read -r -d '' entry; do
        printf '%s\0' "$entry"
        local code="${entry:0:2}"
        local file="${entry:3}"
        if [[ "$code" == R* || "$code" == C* ]]; then
          IFS= read -r -d '' _orig || true
        fi
        if [[ -f "$file" ]]; then
          sha256sum "$file"
        fi
      done
  } | sha256sum | awk '{print $1}')"
  printf '%s:%s\n' "$head" "$status_hash"
}

STAMP="$(compute_stamp)"
NEED_REBUILD=0

if [[ "${PLACE_ART_REBUILD:-0}" == "1" ]] \
   || [[ ! -s "$ARGFILE" ]] \
   || [[ ! -s "$JAVA_BIN_FILE" ]] \
   || [[ ! -s "$STAMP_FILE" ]] \
   || [[ ! -d "$CLASSES_DIR" ]] \
   || [[ "$(<"$STAMP_FILE")" != "$STAMP" ]]; then
  NEED_REBUILD=1
fi

if [[ "$NEED_REBUILD" -eq 0 ]]; then
  JAVA_BIN="$(<"$JAVA_BIN_FILE")"
  [[ -x "$JAVA_BIN" ]] || NEED_REBUILD=1
fi

if [[ "$NEED_REBUILD" -eq 1 ]]; then
  ./gradlew -q --console=plain --warning-mode=none -Ptripventory.jvmOnly=true :composeApp:writePlaceArtClasspath
  mkdir -p "$CACHE_DIR"
  printf '%s\n' "$STAMP" > "$STAMP_FILE"
  JAVA_BIN="$(<"$JAVA_BIN_FILE")"
fi

exec "$JAVA_BIN" "@$ARGFILE" io.tripventory.compose.art.PlaceArtCliMainKt "$@"

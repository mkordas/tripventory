#!/usr/bin/env bash
set -euo pipefail

# Help at the end of a valid command stays local, even after other options.
trailing_help=false
needs_value=false
remaining=$#
for argument in "$@"; do
  remaining=$((remaining - 1))
  if [[ "$needs_value" == true ]]; then
    needs_value=false
    continue
  fi
  case "$argument" in
    --src|--out|--max-chunk-bytes|--shard|--art-root|--art-key|--seed|--key|--answers|--item|--choice|--reviewer|--author|--date)
      # Match the value-taking options consumed by PlaceArtCliMain.kt.
      needs_value=true
      ;;
    --help|-h)
      if [[ "$remaining" -eq 0 ]]; then trailing_help=true; fi
      ;;
  esac
done
if [[ $# -eq 0 || ${1-} == --help || ${1-} == -h ]] ||
   [[ "$trailing_help" == true && ${1-} =~ ^(pack|validate|sheet)$ ]] ||
   [[ "$trailing_help" == true && ${1-} == recognize && ( $# -eq 2 || ${2-} =~ ^(prepare|record)$ ) ]]; then
  cat <<'EOF'
Usage: scripts/place-art.sh <subcommand> [options]

  pack [--src <dir>] [--out <dir>] [--max-chunk-bytes <bytes>]
  validate (--shard <name> | --final | --featured | --featured-release) [--art-root <dir>]
  sheet --shard <name> [--out <file>] [--art-root <dir>]
  recognize prepare --shard <name> [--art-key <key>] [--out <dir>] [--seed <seed>] [--art-root <dir>]
  recognize record --key <answer-key.json> (--item <id> --choice <choice> | --answers <json>)
                   --reviewer <id> [--author <id>] [--date <yyyy-MM-dd>] [--update-registry]
                   [--art-root <dir>] [--shard <name>]
EOF
  exit 0
fi

# Reject command-name mistakes before touching the build cache or invoking Gradle.
case "$1" in
  pack|validate|sheet) ;;
  recognize)
    case "${2-}" in
      prepare|record) ;;
      *) printf '%s\n' 'Usage: scripts/place-art.sh recognize <prepare|record> [options]' >&2; exit 2 ;;
    esac
    ;;
  *)
    printf '%s\n' 'Unknown place-art subcommand. See scripts/place-art.sh --help.' >&2
    exit 2
    ;;
esac

if [[ "${TRIPVENTORY_VERIFY_MODE:-}" == ci-only ]]; then
  printf '%s\n' 'Place art rendering/validation runs in CI or on a cloud runner (CI-only mode).' >&2
  exit 2
fi

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

CACHE_DIR="$ROOT_DIR/composeApp/build/place-art"
ARGFILE="$CACHE_DIR/classpath.argfile"
JAVA_BIN_FILE="$CACHE_DIR/java-bin.txt"
STAMP_FILE="$CACHE_DIR/inputs.stamp"
CLASSES_DIR="$ROOT_DIR/composeApp/build/classes/kotlin/jvm/main"

# GNU coreutils are not required on a stock Mac developer machine.
if command -v sha256sum >/dev/null 2>&1; then
  sha256_command=(sha256sum)
elif command -v shasum >/dev/null 2>&1; then
  sha256_command=(shasum -a 256)
else
  printf '%s\n' 'Cannot check the place-art cache: install sha256sum or shasum.' >&2
  exit 2
fi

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
      gradle.properties \
      gradle/wrapper/gradle-wrapper.properties \
      gradlew \
      gradle/libs.versions.toml 2>/dev/null \
    | while IFS= read -r -d '' entry; do
        printf '%s\0' "$entry"
        local code="${entry:0:2}"
        local file="${entry:3}"
        if [[ "$code" == R* || "$code" == C* ]]; then
          IFS= read -r -d '' _orig || true
        fi
        if [[ -f "$file" ]]; then
          "${sha256_command[@]}" < "$file"
        fi
      done
  } | "${sha256_command[@]}" | awk '{print $1}')"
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

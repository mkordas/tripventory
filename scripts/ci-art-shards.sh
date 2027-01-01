#!/usr/bin/env bash
# Selects place-art shards that must be validated for a git diff or path list.
#   scripts/ci-art-shards.sh <base>     reads `git diff --name-only --no-renames <base>...HEAD`
#   scripts/ci-art-shards.sh --stdin    reads newline-separated paths from stdin
# Emits unique sorted shard identifiers space-separated on one line (or empty line if none).
set -eu

root="$(cd "$(dirname "$0")/.." && pwd)"

if [ "${1:-}" = "--stdin" ]; then
  files="$(cat)"
elif [ -n "${1:-}" ]; then
  files="$(git -C "$root" diff --name-only --no-renames "$1"...HEAD)"
else
  echo "usage: $0 <base>|--stdin" >&2
  exit 2
fi

shards=""
add_shard() {
  shards="$shards
$1"
}

add_drawn_canonical_shards() {
  local places_dir="$root/catalogue-art/places"
  [ -d "$places_dir" ] || return 0
  local group dir base
  for group in non-unesco unesco-natural unesco-cultural; do
    [ -d "$places_dir/$group" ] || continue
    for dir in "$places_dir/$group"/*; do
      [ -d "$dir" ] || continue
      if find "$dir" -maxdepth 1 -type f -name '*.svg' | grep -q .; then
        base="$(basename "$dir")"
        add_shard "$group/$base"
      fi
    done
  done
}

while IFS= read -r f; do
  [ -n "$f" ] || continue
  case "$f" in
    catalogue-art/places/non-unesco/[0-9][0-9]/*|\
    catalogue-art/places/unesco-natural/[0-9][0-9]/*|\
    catalogue-art/places/unesco-cultural/[0-9][0-9]/*|\
    catalogue-art/reviews/non-unesco/[0-9][0-9]/*|\
    catalogue-art/reviews/unesco-natural/[0-9][0-9]/*|\
    catalogue-art/reviews/unesco-cultural/[0-9][0-9]/*|\
    catalogue-art/artwork-reviews/non-unesco/[0-9][0-9]/*|\
    catalogue-art/artwork-reviews/unesco-natural/[0-9][0-9]/*|\
    catalogue-art/artwork-reviews/unesco-cultural/[0-9][0-9]/*)
      rest="${f#catalogue-art/*/}"
      group="${rest%%/*}"
      rest="${rest#*/}"
      nn="${rest%%/*}"
      add_shard "$group/$nn"
      ;;
    catalogue-art/registry/*.tsv|catalogue-art/briefs/*.tsv)
      base="$(basename "$f" .tsv)"
      group="${base%-*}"
      nn="${base##*-}"
      case "$group/$nn" in
        non-unesco/[0-9][0-9]|unesco-natural/[0-9][0-9]|unesco-cultural/[0-9][0-9])
          add_shard "$group/$nn"
          ;;
      esac
      ;;
    catalogue-art/pilot/*|docs/explore-art/golden-drafts/pilot/golden/*.svg)
      add_shard "pilot"
      ;;
    catalogue-art/places/production/*|catalogue-art/fixtures/*|scripts/check-approved-place-art.py)
      add_shard "fixtures/01"
      ;;
    catalogue-art/featured-edition.json)
      add_shard "golden"
      ;;
    .github/workflows/ci.yml)
      # Reuse the same revision-aware proof as the platform selector.
      # Only known isolated platform steps can skip the full art sweep.
      scope=all
      if [ "$1" != "--stdin" ]; then
        scope="$(cd "$root" && python3 scripts/ci-workflow-scope.py "$1")" || scope=all
      fi
      case "$scope" in
        "") scope=all ;;
      esac
      for group in $scope; do
        case "$group" in
          jvm|web|android|ios) ;;
          *) add_shard "fixtures/01"; add_drawn_canonical_shards; break ;;
        esac
      done
      ;;
    catalogue-art/STYLE.md|catalogue-art/manifest.json|catalogue-art/unesco-metadata.tsv|\
    catalogue-art/places-metadata.json|backend/src/main/resources/catalogue/sets/*|\
    backend/src/main/resources/catalogue/sets-i18n/*|backend/src/main/resources/catalogue/continents-m49.json|\
    scripts/place-art.sh|scripts/ci-art-shards.sh|scripts/ci-workflow-scope.py|gradle/libs.versions.toml|\
    composeApp/src/jvmMain/kotlin/io/tripventory/compose/art/*|\
    shared/src/commonMain/kotlin/io/tripventory/shared/art/*|\
    composeApp/src/commonMain/kotlin/io/tripventory/compose/art/*)
      add_shard "fixtures/01"
      add_drawn_canonical_shards
      ;;
  esac
done <<EOF2
$files
EOF2

printf '%s\n' "$shards" | awk 'NF && !seen[$0]++' | LC_ALL=C sort | paste -sd' ' -

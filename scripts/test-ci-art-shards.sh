#!/usr/bin/env bash
# Table test for scripts/ci-art-shards.sh.
set -u
root="$(cd "$(dirname "$0")/.." && pwd)"
fail=0

# All path-table cases use an isolated repository, regardless of production art progress.
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/scripts"
cp "$root/scripts/ci-art-shards.sh" "$tmp/scripts/ci-art-shards.sh"

run_case() {
  local name="$1" expected="$2" files="$3" got
  got="$(printf '%s' "$files" | bash "$tmp/scripts/ci-art-shards.sh" --stdin)" || {
    echo "FAIL $name: script error"
    fail=1
    return
  }
  if [ "$got" = "$expected" ]; then
    echo "ok   $name"
  else
    echo "FAIL $name: expected '$expected' got '$got'"
    fail=1
  fi
}

run_case "empty diff" "" ""
run_case "unrelated files" "" $'backend/src/main/kotlin/App.kt\ndocs/README.md\ncatalogue-art/REVIEW.md'
run_case "single svg" "non-unesco/01" $'catalogue-art/places/non-unesco/01/sight-namib.svg'
run_case "registry and brief" "unesco-cultural/12 unesco-natural/03" $'catalogue-art/registry/unesco-cultural-12.tsv\ncatalogue-art/briefs/unesco-natural-03.tsv'
run_case "reviews and artwork reviews" "non-unesco/05 unesco-cultural/02" $'catalogue-art/reviews/non-unesco/05/sight-eiffel-tower.json\ncatalogue-art/artwork-reviews/unesco-cultural/02/unesco-100.json'
run_case "validator tooling" "fixtures/01" $'scripts/place-art.sh\ncomposeApp/src/jvmMain/kotlin/io/tripventory/compose/art/PlaceArtQualityGates.kt'
run_case "shared subset" "fixtures/01" $'shared/src/commonMain/kotlin/io/tripventory/shared/art/PlaceArtSvgSubset.kt'
run_case "fixtures change" "fixtures/01" $'catalogue-art/fixtures/manifest.json'
run_case "pilot svg" "pilot" $'catalogue-art/pilot/engraved/sight-eiffel-tower.svg'
run_case "style guide on empty canonical" "fixtures/01" $'catalogue-art/STYLE.md'

# Synthetic drawn canonical shard under STYLE.md change
mkdir -p "$tmp/catalogue-art/places/unesco-natural/04"
echo '<svg/>' > "$tmp/catalogue-art/places/unesco-natural/04/unesco-999.svg"
got_style="$(printf '%s\n' 'catalogue-art/STYLE.md' | bash "$tmp/scripts/ci-art-shards.sh" --stdin)"
if [ "$got_style" = "fixtures/01 unesco-natural/04" ]; then
  echo "ok   style guide with drawn canonical shard"
else
  echo "FAIL style guide with drawn canonical shard: expected 'fixtures/01 unesco-natural/04' got '$got_style'"
  fail=1
fi
got_renderer="$(printf '%s\n' 'composeApp/src/commonMain/kotlin/io/tripventory/compose/art/PlaceArt.kt' | bash "$tmp/scripts/ci-art-shards.sh" --stdin)"
if [ "$got_renderer" = "fixtures/01 unesco-natural/04" ]; then
  echo "ok   renderer edit with drawn canonical shard"
else
  echo "FAIL renderer edit with drawn canonical shard: expected 'fixtures/01 unesco-natural/04' got '$got_renderer'"
  fail=1
fi

run_case "parser edit with drawn canonical shard" "fixtures/01 unesco-natural/04"  "all ci-art-shards cases passed" || { echo "ci-art-shards tests FAILED" >&2; exit 1; }
shared/src/commonMain/kotlin/io/tripventory/shared/art/PlaceArtSvgSubset.kt'
run_case "validator edit with drawn canonical shard" "fixtures/01 unesco-natural/04"  "all ci-art-shards cases passed" || { echo "ci-art-shards tests FAILED" >&2; exit 1; }
composeApp/src/jvmMain/kotlin/io/tripventory/compose/art/PlaceArtQualityGates.kt'
run_case "catalogue edit with drawn canonical shard" "fixtures/01 unesco-natural/04"  "all ci-art-shards cases passed" || { echo "ci-art-shards tests FAILED" >&2; exit 1; }
backend/src/main/resources/catalogue/sets/unesco-sites.tsv'
run_case "dependency edit with drawn canonical shard" "fixtures/01 unesco-natural/04"  "all ci-art-shards cases passed" || { echo "ci-art-shards tests FAILED" >&2; exit 1; }
gradle/libs.versions.toml'

[ "$fail" -eq 0 ] && echo "all ci-art-shards cases passed" || { echo "ci-art-shards tests FAILED" >&2; exit 1; }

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
run_case "approved production change" "fixtures/01" 'catalogue-art/places/production/sight-eiffel-tower.svg'
run_case "featured edition manifest" "golden" 'catalogue-art/featured-edition.json'
run_case "fixtures change" "fixtures/01" $'catalogue-art/fixtures/manifest.json'
run_case "golden draft svg" "pilot" $'docs/explore-art/golden-drafts/pilot/golden/sight-fuji.svg'
run_case "golden draft notes" "" $'docs/explore-art/golden-drafts/README.md'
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

run_case "parser edit with drawn canonical shard" "fixtures/01 unesco-natural/04" 'shared/src/commonMain/kotlin/io/tripventory/shared/art/PlaceArtSvgSubset.kt'
run_case "validator edit with drawn canonical shard" "fixtures/01 unesco-natural/04" 'composeApp/src/jvmMain/kotlin/io/tripventory/compose/art/PlaceArtQualityGates.kt'
run_case "catalogue edit with drawn canonical shard" "fixtures/01 unesco-natural/04" 'backend/src/main/resources/catalogue/sets/unesco-sites.tsv'
run_case "dependency edit with drawn canonical shard" "fixtures/01 unesco-natural/04" 'gradle/libs.versions.toml'

run_case "path-only workflow fail-safe" "fixtures/01 unesco-natural/04" '.github/workflows/ci.yml'
run_case "scope helper changes fail-safe" "fixtures/01 unesco-natural/04" 'scripts/ci-workflow-scope.py'

# Exercise the actual revision-aware path, with a second drawn shard to prove
# unrelated art is not selected in a mixed native/art PR.
if ! python3 -c 'import yaml'; then
  echo "PyYAML is required for workflow scope tests" >&2
  exit 1
fi
cp "$root/scripts/ci-workflow-scope.py" "$tmp/scripts/"
mkdir -p "$tmp/.github/workflows" "$tmp/catalogue-art/places/non-unesco/02"
cp "$root/.github/workflows/ci.yml" "$tmp/.github/workflows/"
echo '<svg/>' > "$tmp/catalogue-art/places/non-unesco/02/sight-a.svg"
git_run() { git -C "$tmp" -c user.email=t@example.invalid -c user.name=t -c commit.gpgsign=false "$@"; }
git_run init -q -b main
git_run add -A; git_run commit -qm base
base="$(git_run rev-parse HEAD)"

check_git() {
  local name="$1" expected="$2" got
  got="$(bash "$tmp/scripts/ci-art-shards.sh" "$base")" || { echo "FAIL $name: script error"; fail=1; return; }
  if [ "$got" = "$expected" ]; then echo "ok   $name"; else echo "FAIL $name: expected '$expected' got '$got'"; fail=1; fi
}
workflow_edit() {
  python3 - "$tmp/.github/workflows/ci.yml" "$1" "$2" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
s = p.read_text()
assert s.count(sys.argv[2]) == 1
p.write_text(s.replace(sys.argv[2], sys.argv[3]))
PY
}
workflow_edit 'name: Build framework, Xcode app, and run XCUITest' 'name: Verify iOS'
git_run commit -qam ios
check_git "git: isolated native workflow does not select art" ""
echo '<svg>changed</svg>' > "$tmp/catalogue-art/places/non-unesco/02/sight-a.svg"
git_run commit -qam artwork
check_git "git: native workflow plus actual artwork" "non-unesco/02"
git_run reset -q --hard "$base"
workflow_edit 'name: Run PostGIS-backed web E2E' 'name: Verify browser'
git_run commit -qam web
check_git "git: isolated web workflow does not select art" ""
git_run reset -q --hard "$base"
workflow_edit 'name: Validate changed place-art shards' 'name: Validate art'
git_run commit -qam art-validator
check_git "git: changed art job selects all art" "fixtures/01 non-unesco/02 unesco-natural/04"
git_run reset -q --hard "$base"
workflow_edit 'name: Compute job flags' 'name: Compute flags'
git_run commit -qam selector
check_git "git: changed selector selects all art" "fixtures/01 non-unesco/02 unesco-natural/04"
git_run reset -q --hard "$base"
workflow_edit 'JAVA_VERSION: "21"' 'JAVA_VERSION: "25"'
git_run commit -qam global
check_git "git: global workflow change selects all art" "fixtures/01 non-unesco/02 unesco-natural/04"
git_run reset -q --hard "$base"
git_run rm -q .github/workflows/ci.yml; git_run commit -qm deletion
check_git "git: deleted workflow selects all art" "fixtures/01 non-unesco/02 unesco-natural/04"

[ "$fail" -eq 0 ] && echo "all ci-art-shards cases passed" || { echo "ci-art-shards tests FAILED" >&2; exit 1; }

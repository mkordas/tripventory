#!/usr/bin/env bash
# Git's three-dot diff covers the entire PR, including both sides of renames.
# Only constant group names and booleans are written to GITHUB_OUTPUT.
set -euo pipefail
base=${1:?expected base revision}
head=${2:?expected head revision}
event=${3:-pull_request}
case "$event" in
  pull_request) revisions=("$base...$head") ;;
  push)
    # A push compares endpoints, including force pushes. If the previous
    # commit is unavailable, run both checks that apply to main.
    if ! git cat-file -e "$base^{commit}" 2>/dev/null; then
      echo "research=true"
      echo "release=true"
      exit 0
    fi
    revisions=("$base" "$head")
    ;;
  *) echo "Unsupported event: $event" >&2; exit 2 ;;
esac

select_group() {
  local group=$1 status
  shift
  if [[ $event == push && $group != research && $group != release ]]; then return 0; fi
  # Extra online checks run only for their own inputs, including their action.
  case "$group" in
    anac|statcan|achievements|research) set -- "$@" scripts/ci-pr-checks.sh .github/workflows/pr-checks.yml ;;
  esac
  if git diff --quiet --no-renames "${revisions[@]}" -- "$@"; then
    echo "$group=false"
  else
    status=$?
    # An unavailable revision or failed diff must never silently omit a check.
    if [[ $status != 1 ]]; then exit "$status"; fi
    echo "$group=true"
  fi
}

select_group anac \
  'scripts/import-anac-airports.py' \
  'scripts/tests/test_import_anac_airports.py' \
  '.github/workflows/anac-airport-review.yml'

select_group statcan \
  'scripts/import-statcan-airports.py' \
  'scripts/tests/test_import_statcan_airports.py' \
  'scripts/data/statcan-airport-identities.tsv' \
  'scripts/lib/ourairports-offline.sh' \
  'backend/src/main/resources/catalogue/airport-passengers.tsv' \
  'backend/src/main/resources/catalogue/airport-historical-codes.tsv' \
  '.github/workflows/statcan-airport-review.yml'

select_group achievements \
  'backend/src/main/resources/catalogue/attraction-achievements*/**' \
  'backend/src/main/resources/catalogue/attraction-achievements.tsv' \
  'backend/src/main/resources/catalogue/attraction-achievement-successors.tsv' \
  'backend/src/main/resources/catalogue/standalone-sights.tsv' \
  'backend/src/main/resources/catalogue/standalone-sights-i18n/**' \
  'scripts/validate-attraction-achievements.py' \
  'scripts/tests/test_attraction_achievements.py' \
  'backend/src/main/resources/catalogue/sets/**' \
  '.github/workflows/attraction-achievements.yml'

select_group research \
  'docs/research/top-1000/**' \
  'backend/src/main/resources/catalogue/sets/**' \
  'backend/src/main/resources/catalogue/attraction-achievements.tsv' \
  'backend/src/main/resources/catalogue/attraction-achievement-successors.tsv' \
  'backend/src/main/resources/catalogue/standalone-sights.tsv' \
  'backend/src/main/resources/catalogue/candidate-preview.tsv' \
  'backend/src/main/resources/catalogue/standalone-sights-i18n/**' \
  'backend/src/main/resources/catalogue/attraction-achievements-i18n/**' \
  'backend/src/main/resources/catalogue/sets-i18n/**' \
  'scripts/serial-component-candidates.json'

select_group eurostat \
  'scripts/import-eurostat-airports.py' \
  'scripts/tests/test_import_eurostat_airports.py' \
  '.github/workflows/eurostat-airport-review.yml' \
  'scripts/lib/ourairports-offline.sh' \
  'scripts/data/eurostat-airport-provenance.tsv' \
  'backend/src/main/resources/catalogue/airport-passengers.tsv' \
  'backend/src/main/resources/catalogue/airport-historical-codes.tsv' \
  ':(glob).github/actions/eurostat-airport-review/**'

select_group unesco \
  'backend/src/main/resources/catalogue/sets/unesco-sites.tsv' \
  'scripts/sync-unesco-from-whc.py' \
  'scripts/generate-unesco-manifest.py' \
  '.github/workflows/verify-unesco-live.yml' \
  ':(glob).github/actions/verify-unesco-live/**'

select_group map \
  ':(glob)composeApp/src/commonMain/composeResources/files/map/**' \
  'scripts/validate-quiet-map-style.py' \
  'scripts/render-quiet-map.mjs' \
  'composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/map/MapNodeLayer.kt' \
  'composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/map/AtlasBasemap.kt' \
  '.github/workflows/quiet-map-style.yml' \
  ':(glob).github/actions/quiet-map-style/**'

select_group release \
  ':(glob).github/workflows/release*.yml' \
  ':(glob)scripts/*release-plan.sh' \
  'scripts/test-store-readiness.py' \
  'docs/ops/STORE_READINESS.md' \
  'androidApp/src/main/AndroidManifest.xml' \
  ':(glob)**/*.gradle.kts' \
  'iosApp/Tripventory/PrivacyInfo.xcprivacy' \
  'iosApp/Tripventory/Info.plist' \
  ':(glob)iosApp/Tripventory/*.lproj/InfoPlist.strings' \
  'iosApp/Tripventory.xcodeproj/project.pbxproj' \
  ':(glob)gradle/**' \
  'gradlew' \
  ':(glob).github/actions/release-check/**'

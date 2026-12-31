#!/usr/bin/env bash
# Git's three-dot diff covers the entire PR, including both sides of renames.
# Only constant group names and booleans are written to GITHUB_OUTPUT.
set -euo pipefail
base=${1:?expected base revision}
head=${2:?expected PR head}

select_group() {
  local group=$1 status
  shift
  if git diff --quiet --no-renames "$base...$head" -- "$@" scripts/ci-catalogue-checks.sh .github/workflows/pr-checks.yml; then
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
  'scripts/serial-component-candidates.json' \
  '.github/workflows/top-1000-research.yml'

#!/usr/bin/env bash
# Table test for scripts/check-changed.sh step selection via --dry-run --stdin.
set -eu
unset TRIPVENTORY_VERIFY_MODE
root="$(cd "$(dirname "$0")/.." && pwd)"
fail=0

run_case() { # name expected_lines files
  local name="$1" expected="$2" files="$3" out got
  shift 3
  out="$(cd "$root" && printf '%s' "$files" | CHECK_BASE=origin/main bash "$root/scripts/check-changed.sh" --dry-run --stdin "$@")" || {
    echo "FAIL $name: script exited non-zero"
    fail=1
    return
  }
  got="$(printf '%s\n' "$out" | sed -n 's/^would run: //p')"
  if [ "$got" = "$expected" ]; then
    echo "ok   $name"
  else
    echo "FAIL $name:"
    echo "  expected: [$expected]"
    echo "  got:      [$got]"
    fail=1
  fi
}

run_case "coordinate evidence-only uses mandatory validators without Gradle deferral" \
  $'python3 scripts/data-doctor.py --baseline scripts/data/quality-baseline.json\npython3 scripts/validate-coordinate-provenance.py\npython3 -m unittest discover -s scripts/tests -p test_data_doctor.py\npython3 -m unittest discover -s scripts/tests -p test_validate_coordinate_provenance.py\npython3 -m unittest discover -s scripts/tests -p test_import_gnis_coordinates.py\npython3 -m unittest discover -s scripts/tests -p test_import_tigerweb_park_coordinates.py' \
  'scripts/data/coordinate-provenance.json' --ci-only --digest-already-passed

for country_path in \
  backend/src/main/resources/catalogue/country-profile/phrases.tsv \
  composeApp/src/commonMain/composeResources/font/cp_native_cjk_jp.otf \
  composeApp/src/commonMain/kotlin/io/tripventory/compose/countryprofile/CountryNativeFontCoverage.kt \
  composeApp/src/commonMain/composeResources/files/legal/country_native_fonts_license.txt \
  docs/legal/COUNTRY_NATIVE_FONTS.json \
  scripts/country_profile/build_native_fonts.py; do
  run_case "country native corpus gate: $country_path" \
    "python3 scripts/country_profile/validate_country_profile_data.py" "$country_path" --ci-only --digest-already-passed
done

run_case "docs only" \
  "scripts/check-digest.sh" \
  $'docs/architecture/PRODUCT_PRINCIPLES.md\nAGENTS.md'

run_case "catalogue locale properties run catalogue i18n check" \
  $'python3 -m unittest discover -s scripts/tests -p \'test_catalogue_i18n*.py\'\npython3 scripts/i18n/catalogue_i18n.py --check\nscripts/check.sh backend' \
  $'backend/src/main/resources/catalogue/achievements-i18n/pl.properties'

run_case "experience shard edit runs validator and backend" \
  $'python3 -m unittest discover -s scripts/tests -p test_validate_experience_intelligence.py\npython3 scripts/validate-experience-intelligence.py --summary\nscripts/check.sh backend' \
  $'backend/src/main/resources/catalogue/experience/top-001-060.tsv'

run_case "catalogue i18n tool edits run its unittest" \
  $'python3 -m unittest discover -s scripts/tests -p \'test_catalogue_i18n*.py\'\npython3 scripts/i18n/catalogue_i18n.py --check\nbash scripts/test-ci-changes.sh\nbash scripts/test-ci-art-shards.sh\nbash scripts/test-check-changed.sh\nbash scripts/test-wait-ci.sh\nbash scripts/test-check-pr-body.sh' \
  $'scripts/i18n/catalogue_i18n.py'

# Check each helper independently so a mixed path cannot hide an unintended route.
for path in scripts/check-flyway-versions.py scripts/tests/test_flyway_versions.py; do
  run_case "Flyway digest local: $path" "scripts/check-digest.sh" "$path"
  run_case "Flyway digest CI-only: $path" "scripts/check-digest.sh" "$path" --ci-only
  run_case "Flyway digest already passed local: $path" "" "$path" --digest-already-passed
  run_case "Flyway digest already passed CI-only: $path" "" "$path" --ci-only --digest-already-passed
done

for helper in scripts/research-source.py scripts/tests/test_research_source.py scripts/preflight-push.sh scripts/tests/test_preflight_push.py scripts/test-claim-integration.sh scripts/next-workflow.sh; do
  run_case "runner evidence helper local: $helper" "scripts/check-digest.sh" "$helper"
  run_case "runner evidence helper CI-only: $helper" "scripts/check-digest.sh" "$helper" --ci-only
  run_case "runner evidence helper after digest: $helper" "" "$helper" --ci-only --digest-already-passed
done

run_case "portable claim digest plus backend preserves local product checks" \
  "scripts/check.sh backend" \
  $'scripts/test-claim-integration.sh\nscripts/next-workflow.sh\nbackend/src/main/kotlin/Service.kt' --digest-already-passed

run_case "portable claim digest plus backend defers only selected CI checks" \
  "" $'scripts/test-claim-integration.sh\nscripts/next-workflow.sh\nbackend/src/main/kotlin/Service.kt' --ci-only --digest-already-passed

# Exact comparator-only changes have their own Python tests, not phantom Gradle deferrals.
for comparator in scripts/performance_compare.py scripts/tests/test_performance_compare.py; do
  run_case "performance policy local: $comparator" "python3 -m unittest discover -s scripts/tests -p 'test_performance*.py'" "$comparator"
  run_case "performance policy CI-only: $comparator" "python3 -m unittest discover -s scripts/tests -p 'test_performance*.py'" "$comparator" --ci-only --digest-already-passed
done
run_case "performance policy mixed with backend keeps local backend checks" \
  $'python3 -m unittest discover -s scripts/tests -p \'test_performance*.py\'\nscripts/check.sh backend' \
  $'scripts/performance_compare.py\nbackend/src/main/kotlin/Service.kt' --digest-already-passed
run_case "performance policy mixed with backend defers only selected CI checks" \
  "python3 -m unittest discover -s scripts/tests -p 'test_performance*.py'" \
  $'scripts/performance_compare.py\nbackend/src/main/kotlin/Service.kt' --ci-only --digest-already-passed

run_case "Flyway digest plus migration preserves local backend checks" \
  "scripts/check.sh backend" \
  $'scripts/check-flyway-versions.py\nscripts/tests/test_flyway_versions.py\nbackend/src/main/resources/db/migration/V999__test.sql' --digest-already-passed

run_case "Flyway digest plus migration defers backend in CI-only" \
  "" $'scripts/check-flyway-versions.py\nscripts/tests/test_flyway_versions.py\nbackend/src/main/resources/db/migration/V999__test.sql' --ci-only --digest-already-passed

run_case "backend only uses default backendOnly scope" \
  "scripts/check.sh backend" \
  $'backend/src/main/kotlin/io/tripventory/Service.kt'

run_case "query budget perf edit includes perf tag" \
  "CHECK_INCLUDE_PERF=1 scripts/check.sh backend" \
  $'backend/src/test/kotlin/io/tripventory/performance/QueryBudgetPerformanceTest.kt'

run_case "compose commonMain skips backend and runs compose+wasm" \
  $'scripts/check.sh composeApp\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'composeApp/src/commonMain/kotlin/io/tripventory/compose/App.kt'

run_case "compose jvmMain runs only composeApp" \
  "scripts/check.sh composeApp" \
  $'composeApp/src/jvmMain/kotlin/io/tripventory/compose/art/PlaceArtCliMain.kt'

run_case "wasmJsMain compiles wasm without backend" \
  "TASK=compileKotlinWasmJs scripts/check.sh composeApp" \
  $'composeApp/src/wasmJsMain/kotlin/Main.kt'

run_case "shared tests only runs shared" \
  "scripts/check.sh shared" \
  $'shared/src/commonTest/kotlin/io/tripventory/shared/FooTest.kt'

run_case "shared iOS changes do not require Wasm" \
  "scripts/check.sh shared" \
  $'shared/src/iosMain/kotlin/Platform.kt'

run_case "shared main fans out with shared jvmOnly config cache" \
  $'CHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh shared\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh composeApp\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'shared/src/commonMain/kotlin/io/tripventory/shared/Contract.kt'

run_case "art shard SVG runs registry check only" \
  "python3 scripts/generate-art-registry.py --check --base-ref origin/main" \
  $'catalogue-art/places/unesco/01/unesco-0001.svg'

run_case "art fixtures runs registry check and PlaceArt tests" \
  $'python3 scripts/generate-art-registry.py --check --base-ref origin/main\nscripts/check.sh composeApp \'*PlaceArt*\'' \
  $'catalogue-art/fixtures/manifest.json'

run_case "routing script edit runs script self-tests" \
  $'bash scripts/test-ci-changes.sh\nbash scripts/test-ci-art-shards.sh\nbash scripts/test-check-changed.sh\nbash scripts/test-wait-ci.sh\nbash scripts/test-check-pr-body.sh' \
  $'scripts/ci-changes.sh'

run_case "after digest script routing keeps only checks not already run" \
  $'bash scripts/test-ci-changes.sh\nbash scripts/test-ci-art-shards.sh\nbash scripts/test-check-pr-body.sh\nTASK=testClasses scripts/check.sh backend' \
  $'scripts/wait-ci.py\nbackend/src/main/kotlin/Service.kt' --digest-already-passed --ci-backend

run_case "after digest docs-only does not repeat it" \
  "" $'docs/testing/TEST_STRATEGY.md' --digest-already-passed

run_case "workflow scope helper runs selector and art regressions" \
  $'bash scripts/test-ci-changes.sh\nbash scripts/test-ci-art-shards.sh\nbash scripts/test-check-changed.sh\nbash scripts/test-wait-ci.sh\nbash scripts/test-check-pr-body.sh' \
  $'scripts/ci-workflow-scope.py'

run_case "lint selector runs script regressions" \
  $'bash scripts/test-ci-changes.sh\nbash scripts/test-ci-art-shards.sh\nbash scripts/test-check-changed.sh\nbash scripts/test-wait-ci.sh\nbash scripts/test-check-pr-body.sh' \
  $'scripts/ci-workflow-lint-needed.sh'

run_case "screenshot pipeline runs contract tests without Gradle" \
  "python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'" \
  $'scripts/pr-screenshots.py\nscripts/publish-evidence.sh\nscripts/request-pr-screenshots.sh\nscripts/reuse-screenshot-bundle.sh\nscripts/late-screenshot-bundle.sh\nscripts/screenshot-views/new-view.json\n.github/workflows/pr-screenshots.yml'

run_case "renderer only exercises contracts and defers the selected Web build" \
  "python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'" \
  ".github/workflows/render-pr-screenshots.yml" --ci-only --digest-already-passed

registry_check="python3 scripts/tests/test_pr_screenshots.py ScreenshotSelectionTest.test_catalogue_has_unique_checkpoint_names"
browser_case='e2eTest/src/test/kotlin/io/tripventory/e2e/CountryHistoryImportWebE2ETest.kt'
run_case "E2E checkpoint check is local in CI-only mode" "$registry_check" "$browser_case" --ci-only --digest-already-passed
run_case "E2E checkpoint check precedes the compile in local mode" \
  "$registry_check"$'\n'"TASK=testClasses scripts/check.sh e2eTest" "$browser_case" --digest-already-passed
run_case "E2E checkpoint check is not duplicated by full screenshot suite" \
  "python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'" \
  "$browser_case"$'\n'"scripts/screenshot-views/country-history.json" --ci-only --digest-already-passed

# Run the real CLI and screenshot parser, not just the dry-run plan, in an isolated fixture.
probe_checkpoint_gate() (
  set -eu
  local tmp path status
  tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' EXIT
  path=e2eTest/src/test/kotlin/io/tripventory/e2e/FixtureWebE2ETest.kt
  mkdir -p "$tmp/scripts/tests" "$tmp/scripts/screenshot-views" "$tmp/$(dirname "$path")"
  cp "$root"/scripts/{check-changed.sh,ci-changes.sh,pr-screenshots.py} "$tmp/scripts/"
  cp "$root/scripts/tests/test_pr_screenshots.py" "$tmp/scripts/tests/"
  printf '%s
' '{"checkpoints":[["fixture-wide","desktop"]],"paths":[]}' > "$tmp/scripts/screenshot-views/fixture.json"
  printf '%s
' 'class FixtureWebE2ETest { @Test fun test() { captureEvidence("fixture-wide") } }' > "$tmp/$path"
  cd "$tmp"
  printf '%s
' "$path" | bash scripts/check-changed.sh --stdin --ci-only --digest-already-passed > good 2>&1 || exit 1
  grep -Fq 'ScreenshotSelectionTest.test_catalogue_has_unique_checkpoint_names' good || exit 1
  printf '%s
' 'fun extra() { captureEvidence("fixture-missing") }' >> "$path"
  status=0
  printf '%s
' "$path" | bash scripts/check-changed.sh --stdin --ci-only --digest-already-passed > rejected 2>&1 || status=$?
  test "$status" -eq 1 || exit 1
  grep -Fq 'Capture checkpoints missing from registry' rejected || exit 1
  grep -Fq 'fixture-missing' rejected || exit 1
  # The registered name exists in source, but a helper is not a JUnit owner.
  printf '%s\n' 'class FixtureWebE2ETest { @Test fun test() { helper() } fun helper() { captureEvidence("fixture-wide") } }' > "$path"
  status=0
  printf '%s\n' "$path" | bash scripts/check-changed.sh --stdin --ci-only --digest-already-passed > unowned 2>&1 || status=$?
  test "$status" -eq 1 || exit 1
  grep -Fq 'No scenario for fixture-wide' unowned || exit 1
)
if probe_checkpoint_gate; then
  echo 'ok   E2E checkpoint check blocks missing registration and JUnit ownership'
else
  echo 'FAIL E2E checkpoint check did not validate the actual CI-only entry point'
  fail=1
fi

run_case "exact screenshot controller batch retains contract tests in CI only" \
  "python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'" \
  $'docs/architecture/SCREENSHOT_REGISTRY.md\nscripts/pr-screenshots.py\nscripts/request-pr-screenshots.sh\nscripts/reuse-screenshot-bundle.sh\nscripts/late-screenshot-bundle.sh\nscripts/tests/test_pr_screenshots.py\nscripts/tests/test_pr_screenshot_workflow.py' --ci-only --digest-already-passed

run_case "screenshot contract test edit runs contract tests" \
  "python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'" \
  $'scripts/tests/test_pr_screenshots.py\nscripts/tests/test_pr_screenshot_workflow.py'

run_case "screenshot plus backend keeps backend verification" \
  $'python3 -m unittest discover -s scripts/tests -p \'test_pr_screenshot*.py\'\nscripts/check.sh backend' \
  $'scripts/pr-screenshots.py\nbackend/src/main/kotlin/Service.kt'

run_case "local launcher and CI diagnoses use focused script tests" \
  $'python3 -m unittest discover -s scripts/tests -p test_ci_failures.py\npython3 -m unittest discover -s scripts/tests -p test_next_local.py' \
  $'scripts/next-local.zsh\nscripts/ci-failures.py'

run_case "bootstrap runs launcher tests only" \
  "python3 -m unittest discover -s scripts/tests -p test_next_local.py" \
  "scripts/tripventory-bootstrap.sh"

run_case "local tooling tests are not repeated after digest" \
  "" $'scripts/tests/test_next_local.py\nscripts/tripventory-bootstrap.sh\nscripts/tests/test_ci_failures.py' --digest-already-passed

# Research preclaim is a script-only capability gate, also covered by check-digest.
for path in .opencode/opencode.jsonc scripts/research-preflight.py scripts/tests/test_research_preflight.py; do
  run_case "research preclaim local: $path" "python3 -m unittest discover -s scripts/tests -p test_research_preflight.py" "$path"
  run_case "research preclaim CI-only: $path" "python3 -m unittest discover -s scripts/tests -p test_research_preflight.py" "$path" --ci-only
  run_case "research preclaim after digest: $path" "" "$path" --ci-only --digest-already-passed
done

run_case "preflight tooling runs only its own contract tests" \
  "python3 -m unittest discover -s scripts/tests -p test_preflight.py" \
  $'scripts/preflight.sh\nscripts/preflight.py\nscripts/tests/test_preflight.py'

run_case "web launcher includes its failure-contract tests" \
  $'python3 -m unittest discover -s scripts/tests -p test_run_web_e2e.py\nscripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'scripts/run-web-e2e.sh'

run_case "web launcher test edits run just the launcher tests" \
  "python3 -m unittest discover -s scripts/tests -p test_run_web_e2e.py" \
  $'scripts/tests/test_run_web_e2e.py'

run_case "Wasm cache helper edits run key contract tests" \
  "python3 -m unittest discover -s scripts/tests -p test_ci_wasm_cache_key.py" \
  $'scripts/ci-wasm-cache-key.py\nscripts/tests/test_ci_wasm_cache_key.py'

run_case "ci-only does not repeat preflight tests after digest" \
  "" $'scripts/preflight.py\nbackend/src/main/kotlin/Service.kt\ncomposeApp/src/commonMain/kotlin/Main.kt\ne2eTest/src/test/kotlin/Spec.kt' --ci-only --digest-already-passed

# Check each route in isolation: a mixed change can hide a missing CI group.
for path in \
  shared/src/commonMain/kotlin/Contract.kt \
  shared/src/commonTest/kotlin/ContractTest.kt \
  shared/src/jvmTest/kotlin/ContractTest.kt \
  shared/src/iosMain/kotlin/Platform.kt \
  composeApp/src/commonMain/kotlin/Main.kt \
  composeApp/src/jvmMain/kotlin/Main.kt \
  composeApp/src/jvmTest/kotlin/MainTest.kt \
  composeApp/src/commonTest/kotlin/MainTest.kt \
  composeApp/src/androidMain/kotlin/Main.kt \
  composeApp/src/iosMain/kotlin/Main.kt \
  composeApp/src/wasmJsMain/kotlin/Main.kt \
  androidApp/src/main/AndroidManifest.xml \
  iosApp/iosApp/App.swift \
  backend/src/main/kotlin/Service.kt \
  backend/src/test/kotlin/io/tripventory/performance/QueryBudgetPerformanceTest.kt \
  e2eTest/src/test/kotlin/Spec.kt \
  scripts/check.sh scripts/data-doctor.py scripts/validate-coordinate-provenance.py \
  settings.gradle.kts
do
  run_case "ci-only isolated route: $path" "" "$path" --ci-only --digest-already-passed
done

run_case "normal preflight uses the exact owner decision checker" \
  "python3 scripts/owner-decision-doctor.py --self-test" \
  'scripts/owner-decision-doctor.py' --digest-already-passed

run_case "CI-only preflight still uses the cheap owner decision checker" \
  "python3 scripts/owner-decision-doctor.py --self-test" \
  'scripts/owner-decision-doctor.py' --ci-only --digest-already-passed

run_case "ci-only preserves web launcher contract tests" \
  "python3 -m unittest discover -s scripts/tests -p test_run_web_e2e.py" \
  "scripts/run-web-e2e.sh" --ci-only --digest-already-passed

run_case "gradle settings fail-safe fans out" \
  $'CHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh shared\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh composeApp\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'settings.gradle.kts'

git_shim="$(mktemp -d)"
real_git="$(command -v git)"
trap 'rm -rf "$git_shim"' EXIT
cat > "$git_shim/git" <<'SH'
#!/usr/bin/env bash
if [[ "$1" == fetch ]]; then
  : > "$FETCH_MARKER"
  exit 91
fi
if [[ "$1" == "${FAIL_GIT_PHASE:-}" ]]; then
  printf '%s\n' 'backend/src/main/kotlin/Partial.kt'
  echo 'fixture: working tree scan failed' >&2
  exit 92
fi
exec "$REAL_GIT" "$@"
SH
chmod +x "$git_shim/git"
base_status=0
base_error="$(PATH="$git_shim:$PATH" REAL_GIT="$real_git" FETCH_MARKER="$git_shim/fetched" \
  CHECK_BASE=missing-check-base-fixture bash "$root/scripts/check-changed.sh" --dry-run 2>&1)" || base_status=$?
if [[ "$base_status" == 2 && ! -e "$git_shim/fetched" && "$base_error" == *'Cannot resolve CHECK_BASE=missing-check-base-fixture'* ]]; then
  echo 'ok   unresolved custom base is reported without fetching main'
else
  echo "FAIL unresolved custom base: $base_status [$base_error]"
  fail=1
fi

for phase in diff ls-files; do
  scan_status=0
  scan_output="$(PATH="$git_shim:$PATH" REAL_GIT="$real_git" FETCH_MARKER="$git_shim/fetched" \
    FAIL_GIT_PHASE="$phase" CHECK_BASE=HEAD bash "$root/scripts/check-changed.sh" --dry-run 2>&1)" || scan_status=$?
  if [[ "$scan_status" == 2 && "$scan_output" == *'Cannot complete the changed-path scan'* &&
        "$scan_output" != *'would run:'* && "$scan_output" != *'nothing to check'* ]]; then
    echo "ok   $phase failure rejects the incomplete changed-path set"
  else
    echo "FAIL $phase error was not propagated: $scan_status [$scan_output]"
    fail=1
  fi
done

for command in awk sort; do
  cat > "$git_shim/$command" <<'SH'
#!/usr/bin/env bash
echo 'fixture: normalization failed' >&2
exit 93
SH
  chmod +x "$git_shim/$command"
  scan_status=0
  scan_output="$(printf '%s\n' 'backend/src/main/kotlin/Foo.kt' | PATH="$git_shim:$PATH" \
    bash "$root/scripts/check-changed.sh" --dry-run --stdin 2>&1)" || scan_status=$?
  if [[ "$scan_status" == 2 && "$scan_output" == *'Cannot normalize changed paths'* &&
        "$scan_output" != *'would run:'* && "$scan_output" != *'nothing to check'* ]]; then
    echo "ok   $command failure is not an empty change"
  else
    echo "FAIL $command failure was not propagated: $scan_status [$scan_output]"
    fail=1
  fi
  rm "$git_shim/$command"
done

# Drive the real step selector/executor. Only the individual Gradle wrapper is stubbed.
driver_repo="$git_shim/driver"
mkdir -p "$driver_repo/scripts"
cp "$root/scripts/check-changed.sh" "$root/scripts/ci-changes.sh" "$driver_repo/scripts/"
cat > "$driver_repo/scripts/check.sh" <<'SH'
#!/usr/bin/env bash
case "$1:${TASK:-}" in
  shared:)
    if [ "${CHECK_FIXTURE_MODE:-}" = shared_failure ]; then
      echo 'FAILED :shared:jvmTest (exit 2)'
      exit 2
    fi
    if [ "${CHECK_FIXTURE_MODE:-}" = mixed ]; then
      echo 'OK :shared:jvmTest (2 tests, 1 skipped)'
      echo 'WARNING: 1 test(s) were skipped - not verified locally.'
      exit 0
    fi
    echo 'NOT_RUN :shared:jvmTest (1 tests, 1 skipped) - no executed tests'
    exit 2 ;;
  backend:testClasses)
    echo 'OK :backend:testClasses'
    exit 0 ;;
  backend:)
    if [ "${CHECK_FIXTURE_MODE:-}" = shared_failure ]; then
      echo 'NOT_RUN :backend:test (1 tests, 1 skipped) - no executed tests'
      exit 2
    fi
    echo 'FAILED :backend:test (exit 2)'
    exit 2 ;;
  *) exit 99 ;;
esac
SH
chmod +x "$driver_repo/scripts/check.sh" "$driver_repo/scripts/ci-changes.sh"

run_driver() { # label status marker files mode followed by extra options
  local label="$1" expected="$2" marker="$3" paths="$4" mode="$5" status=0 output
  shift 5
  output="$(cd "$driver_repo" && printf '%s\n' "$paths" |
    CHECK_FIXTURE_MODE="$mode" bash scripts/check-changed.sh --stdin --digest-already-passed "$@" 2>&1)" || status=$?
  if [ "$status" -eq "$expected" ] && [[ "$output" == *"$marker"* ]]; then
    echo "ok   $label"
  else
    echo "FAIL $label: $status [$output]"
    fail=1
  fi
}

shared_fixture='shared/src/commonTest/kotlin/io/tripventory/shared/FooTest.kt'
backend_fixture='backend/src/main/kotlin/Backend.kt'
run_driver 'executed step with no test evidence remains NOT_RUN' 2 'no executed tests' "$shared_fixture" ''
run_driver 'a real failure wins even when another step is NOT_RUN' 1 'FAILED :backend:test' "$shared_fixture"$'\n'"$backend_fixture" ''
run_driver 'a later NOT_RUN cannot replace a prior real failure' 1 'NOT_RUN :backend:test' "$shared_fixture"$'\n'"$backend_fixture" shared_failure
run_driver 'an ordinary step exit 2 is a failure, not NOT_RUN' 1 'FAILED :backend:test' "$backend_fixture" ''
run_driver 'mixed executed/skipped tests preserve warning and success' 0 '1 test(s) were skipped' "$shared_fixture" mixed
run_driver 'backend compile-only success does not require test reports' 0 'OK :backend:testClasses' "$backend_fixture" '' --ci-backend

[ "$fail" -eq 0 ] && echo "all check-changed cases passed" || { echo "check-changed tests FAILED" >&2; exit 1; }

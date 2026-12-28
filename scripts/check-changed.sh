#!/usr/bin/env bash
# Runs only the local scripts/check.sh modules affected by the working tree vs origin/main.
#   scripts/check-changed.sh             run the selected checks
#   scripts/check-changed.sh --dry-run   print the flags and the checks, run nothing
#   scripts/check-changed.sh --stdin     read changed paths from stdin (combinable with --dry-run)
#   --ci-backend                       compile backend tests; run the full suite in CI
#   --ci-only                          keep script/data checks; defer Gradle to selected CI jobs
#   --digest-already-passed             used by preflight after the digest succeeds
# Mapping prints the CI job flags from scripts/ci-changes.sh, while local execution selects only the
# actually impacted modules (:shared, :composeApp, :backend, WasmJs, e2e compile, or script tests).
# For UI changes also run: TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh
set -u
cd "$(dirname "$0")/.."

dry=false
use_stdin=false
digest_already_passed=false
ci_backend=false
ci_only=false
while [ "$#" -gt 0 ]; do
  case "$1" in
    --dry-run) dry=true ;;
    --stdin) use_stdin=true ;;
    --digest-already-passed) digest_already_passed=true ;;
    --ci-backend) ci_backend=true ;;
    --ci-only) ci_only=true ;;
    *) sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
  esac
  shift
done
if [ "${TRIPVENTORY_VERIFY_MODE:-}" = ci-only ]; then ci_only=true; fi
# Keep launcher mode out of subprocess contract fixtures; dispatch above owns the mode.
unset TRIPVENTORY_VERIFY_MODE

base="${CHECK_BASE:-origin/main}"
if $use_stdin; then
  mb="$base"
  paths="$(cat)" || { echo 'Cannot read changed paths from stdin.' >&2; exit 2; }
else
  if ! base_commit="$(git rev-parse --verify -q --end-of-options "$base^{commit}")"; then
    # Fetching main cannot resolve an explicitly selected alternative base.
    if [ "$base" != origin/main ]; then
      printf 'Cannot resolve CHECK_BASE=%s to a local commit. Fetch the intended branch or provide a local commit.\n' "$base" >&2
      exit 2
    fi
    git fetch -q origin main || { echo "Cannot fetch origin/main" >&2; exit 2; }
    base_commit="$(git rev-parse --verify -q --end-of-options "$base^{commit}")" || {
      echo "Cannot resolve origin/main after fetch" >&2; exit 2;
    }
  fi
  mb="$(git merge-base "$base_commit" HEAD)" || { echo "No merge-base with $base" >&2; exit 2; }
  paths="$(git diff --name-only --no-renames "$mb" && git ls-files --others --exclude-standard)" || {
    echo 'Cannot complete the changed-path scan; no checks were selected.' >&2
    exit 2
  }
fi
files="$(set -o pipefail; printf '%s\n' "$paths" | awk 'NF' | sort -u)" || {
  echo 'Cannot normalize changed paths; no checks were selected.' >&2
  exit 2
}

if [ -z "$files" ]; then echo "No changes vs $base; nothing to check."; exit 0; fi

flags="$(printf '%s\n' "$files" | scripts/ci-changes.sh --stdin)" || exit 2
flag() { printf '%s\n' "$flags" | grep -qx "$1=true"; }
echo "Changed files: $(printf '%s\n' "$files" | wc -l | tr -d ' '); selected: $(printf '%s' "$flags" | tr '\n' ' ')"

need_shared=false
need_compose=false
need_compose_art=false
need_backend=false
need_backend_perf=false
need_wasm=false
need_e2e_compile=false
need_digest=false
need_script_tests=false
need_local_next_tests=false
need_research_preflight_tests=false
need_ci_failure_tests=false
need_preflight_tests=false
need_performance_tests=false
need_screenshot_tests=false
need_screenshot_registry=false
need_web_launcher_tests=false
need_wasm_cache_tests=false
need_owner_decision=false
need_art_registry=false
need_approved_art=false
need_catalogue_i18n=false
need_experience_validator=false
need_country_profile_validator=false
need_coordinate_evidence=false

while IFS= read -r f; do
  [ -n "$f" ] || continue
  # Add the scoped country catalogue/font evidence check without suppressing the
  # normal backend/Compose selector for the same path.
  case "$f" in
    backend/src/main/resources/catalogue/country-profile/*|scripts/country_profile/*|composeApp/src/commonMain/composeResources/font/cp_native_*|composeApp/src/commonMain/kotlin/io/tripventory/compose/countryprofile/CountryNativeFontCoverage.kt|composeApp/src/commonMain/composeResources/files/legal/country_native_fonts_license.txt|docs/legal/COUNTRY_NATIVE_FONTS*)
      need_country_profile_validator=true ;;
  esac
  case "$f" in
    scripts/data/coordinate-provenance.json)
      need_coordinate_evidence=true
      ;;
    backend/src/main/resources/catalogue/experience*|scripts/validate-experience-intelligence.py|scripts/tests/test_validate_experience_intelligence.py)
      need_experience_validator=true
      need_backend=true
      if [[ "$f" == *experience-i18n/* ]]; then need_catalogue_i18n=true; fi
      ;;
    docs/i18n/requests/*) need_catalogue_i18n=true; need_digest=true ;;
    docs/*|*.md|.github/*TEMPLATE*)
      need_digest=true
      ;;
    .devcontainer/*|.github/workflows/devcontainer.yml|.github/workflows/pr-preview.yml|.github/workflows/pr-title.yml|.github/workflows/pr-body.yml|.github/workflows/backlog-doctor.yml|.github/workflows/pr-checks.yml|.github/workflows/performance.yml|.github/workflows/preview-runtime-image.yml)
      ;;
    scripts/backlog-item.sh|scripts/test-backlog-item.sh|scripts/test-claim-integration.sh|scripts/next-workflow.sh|scripts/next-packet.py|scripts/tests/test_next_packet.py|scripts/check-digest.sh|scripts/check-flyway-versions.py|scripts/tests/test_flyway_versions.py|scripts/research-source.py|scripts/tests/test_research_source.py|scripts/preflight-push.sh|scripts/tests/test_preflight_push.py)
      need_digest=true
      ;;
    scripts/owner-decision-doctor.py)
      need_owner_decision=true
      ;;
    scripts/check-pr-body.sh|scripts/test-check-pr-body.sh|scripts/ci-changes.sh|scripts/ci-workflow-scope.py|scripts/ci-workflow-lint-needed.sh|scripts/test-ci-changes.sh|scripts/check-changed.sh|scripts/test-check-changed.sh|scripts/wait-ci.sh|scripts/wait-ci.py|scripts/tests/test_wait_ci.py|scripts/test-wait-ci.sh|scripts/ci-art-shards.sh|scripts/test-ci-art-shards.sh|scripts/warm-devbox.sh|scripts/test-release-plan.sh)
      need_script_tests=true
      ;;
    scripts/i18n/catalogue_i18n.py|scripts/i18n/google_catalogue.py|scripts/i18n/publish_requests.py|scripts/i18n/catalogues.tsv|scripts/tests/test_catalogue_i18n*.py)
      need_catalogue_i18n=true
      need_script_tests=true
      ;;
    docs/i18n/*|.github/workflows/catalogue-publisher.yml)
      need_catalogue_i18n=true
      ;;
    scripts/ci-failures.sh|scripts/ci-failures.py|scripts/tests/test_ci_failures.py)
      need_ci_failure_tests=true
      ;;
    scripts/next-local.zsh|scripts/tripventory-bootstrap.sh|scripts/tests/test_next_local.py)
      need_local_next_tests=true
      ;;
    .opencode/opencode.jsonc|scripts/research-preflight.py|scripts/tests/test_research_preflight.py)
      need_research_preflight_tests=true
      ;;
    scripts/preflight.sh|scripts/preflight.py|scripts/tests/test_preflight.py)
      need_preflight_tests=true
      ;;
    # The performance workflow owns these exact Python inputs; exercise its policy locally.
    scripts/performance_compare.py|scripts/tests/test_performance_compare.py)
      need_performance_tests=true
      ;;
    scripts/place-art.sh)
      need_compose_art=true
      ;;
    .github/workflows/render-pr-screenshots.yml)
      # Same web-only scope as ci-changes.sh. Product inputs still add their own jobs.
      need_screenshot_tests=true
      need_wasm=true
      ;;
    scripts/pr-screenshots.py|scripts/publish-evidence.sh|scripts/request-pr-screenshots.sh|scripts/reuse-screenshot-bundle.sh|scripts/late-screenshot-bundle.sh|scripts/screenshot-views/*.json|.github/workflows/pr-screenshots.yml|scripts/tests/test_pr_screenshots.py|scripts/tests/test_pr_screenshot_workflow.py|scripts/screenshots.sh|scripts/screenshot-access.py|scripts/tests/test_pr_screenshot_access.py)
      need_screenshot_tests=true
      ;;
    scripts/tests/test_run_web_e2e.py)
      need_web_launcher_tests=true
      ;;
    scripts/ci-wasm-cache-key.py|scripts/tests/test_ci_wasm_cache_key.py)
      need_wasm_cache_tests=true
      ;;
    scripts/generate-art-registry.py|scripts/tests/*)
      need_art_registry=true
      ;;
    scripts/run-web-e2e.sh|scripts/lib/local-postgis.sh)
      need_web_launcher_tests=true
      need_backend=true
      need_wasm=true
      ;;
    scripts/run-local-demo.sh|scripts/start-codespaces-preview.sh|scripts/preview-*.sh)
      need_backend=true
      need_wasm=true
      ;;
    scripts/run-ios-xcode-tests.sh)
      ;;
    shared/src/commonTest/*|shared/src/jvmTest/*)
      need_shared=true
      ;;
    # iOS-specific shared code cannot affect Wasm; native validation stays in CI.
    shared/src/iosMain/*)
      need_shared=true
      ;;
    shared/*)
      need_shared=true
      need_compose=true
      need_backend=true
      need_wasm=true
      ;;
    composeApp/src/jvmMain/*|composeApp/src/jvmTest/*|composeApp/src/commonTest/*)
      need_compose=true
      ;;
    catalogue-art/places/production/*|composeApp/src/commonMain/composeResources/files/art/*|scripts/check-approved-place-art.py)
      need_approved_art=true
      need_compose_art=true
      need_art_registry=true
      ;;
    composeApp/src/commonMain/*)
      need_compose=true
      need_wasm=true
      ;;
    composeApp/src/wasmJsMain/*)
      need_wasm=true
      ;;
    composeApp/src/androidMain/*)
      need_compose=true
      ;;
    composeApp/src/iosMain/*|androidApp/*|iosApp/*)
      ;;
    e2eTest/src/test/kotlin/io/tripventory/e2e/*WebE2ETest.kt)
      need_screenshot_registry=true
      need_e2e_compile=true
      ;;
    e2eTest/*)
      need_e2e_compile=true
      ;;
    backend/src/test/kotlin/io/tripventory/performance/QueryBudgetPerformanceTest.kt)
      need_backend=true
      need_backend_perf=true
      ;;
    backend/src/main/resources/catalogue/*-i18n/*|backend/src/main/resources/catalogue/*/*-i18n/*)
      need_catalogue_i18n=true
      need_backend=true
      ;;
    composeApp/src/commonMain/composeResources/files/catalogue/*-i18n/*)
      need_catalogue_i18n=true
      need_compose=true
      ;;
    backend/*)
      need_backend=true
      ;;
    catalogue-art/fixtures/*|catalogue-art/manifest.json)
      need_compose_art=true
      need_art_registry=true
      ;;
    catalogue-art/*)
      need_art_registry=true
      ;;
    *.gradle.kts|gradle/*|gradle.properties|.github/workflows/*|scripts/*|*)
      need_shared=true
      need_compose=true
      need_backend=true
      need_wasm=true
      ;;
  esac
done <<EOF2
$files
EOF2

gradle_modules=0
$need_shared && gradle_modules=$((gradle_modules + 1))
$need_compose && gradle_modules=$((gradle_modules + 1))
$need_backend && gradle_modules=$((gradle_modules + 1))
scope_prefix=""
if [ "$gradle_modules" -ge 2 ]; then
  scope_prefix="CHECK_GRADLE_SCOPE=jvmOnly "
fi

steps=()
if $need_coordinate_evidence; then
  steps+=("python3 scripts/data-doctor.py --baseline scripts/data/quality-baseline.json")
  steps+=("python3 scripts/validate-coordinate-provenance.py")
  for pattern in test_data_doctor.py test_validate_coordinate_provenance.py test_import_gnis_coordinates.py test_import_tigerweb_park_coordinates.py; do
    steps+=("python3 -m unittest discover -s scripts/tests -p $pattern")
  done
fi
if $need_country_profile_validator; then
  steps+=("python3 scripts/country_profile/validate_country_profile_data.py")
fi
if $need_experience_validator; then
  steps+=("python3 -m unittest discover -s scripts/tests -p test_validate_experience_intelligence.py")
  steps+=("python3 scripts/validate-experience-intelligence.py --summary")
fi
if $need_owner_decision; then
  steps+=("python3 scripts/owner-decision-doctor.py --self-test")
fi
if $need_catalogue_i18n; then
  steps+=("python3 -m unittest discover -s scripts/tests -p 'test_catalogue_i18n*.py'")
  steps+=("python3 scripts/i18n/catalogue_i18n.py --check")
fi
if $need_approved_art; then
  approved_art_check="python3 scripts/check-approved-place-art.py"
  if ! $use_stdin; then approved_art_check="$approved_art_check --base-ref $mb"; fi
  steps+=("$approved_art_check")
fi
if $need_script_tests; then
  steps+=(
    "bash scripts/test-ci-changes.sh"
    "bash scripts/test-ci-art-shards.sh"
  )
  if ! $digest_already_passed; then
    steps+=("bash scripts/test-check-changed.sh" "bash scripts/test-wait-ci.sh")
  fi
  steps+=("bash scripts/test-check-pr-body.sh")
fi
if ! $digest_already_passed && $need_ci_failure_tests; then
    steps+=("python3 -m unittest discover -s scripts/tests -p test_ci_failures.py")
fi
if ! $digest_already_passed && $need_local_next_tests; then
    steps+=("python3 -m unittest discover -s scripts/tests -p test_next_local.py")
fi
if ! $digest_already_passed && $need_research_preflight_tests; then
    steps+=("python3 -m unittest discover -s scripts/tests -p test_research_preflight.py")
fi
if ! $digest_already_passed && $need_preflight_tests; then
  steps+=("python3 -m unittest discover -s scripts/tests -p test_preflight.py")
fi
if $need_performance_tests; then
  steps+=("python3 -m unittest discover -s scripts/tests -p 'test_performance*.py'")
fi
if $need_screenshot_tests; then
  steps+=("python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'")
elif $need_screenshot_registry; then
  steps+=("python3 scripts/tests/test_pr_screenshots.py ScreenshotSelectionTest.test_catalogue_has_unique_checkpoint_names")
fi
if $need_web_launcher_tests; then
  steps+=("python3 -m unittest discover -s scripts/tests -p test_run_web_e2e.py")
fi
if $need_wasm_cache_tests; then
  steps+=("python3 -m unittest discover -s scripts/tests -p test_ci_wasm_cache_key.py")
fi
if $need_art_registry && [ -f "catalogue-art/manifest.json" ]; then
  steps+=("python3 scripts/generate-art-registry.py --check --base-ref $mb")
fi
if $ci_only; then
  # The same path classifier also selects the required CI jobs on the tested merge.
  # Never report a deferral to a job which this change does not select.
  if $need_shared || $need_compose || $need_compose_art || $need_backend; then
    flag jvm || { echo "FAIL cannot defer Gradle JVM checks: JVM CI not selected." >&2; exit 1; }
    echo "DEFER JVM compilation/tests and backend/PostGIS where applicable (Tripventory CI)"
  fi
  if $need_backend_perf; then
    echo "DEFER paired JVM/PostGIS benchmarks (Continuous performance comparison)"
  fi
  if $need_wasm || $need_e2e_compile; then
    flag web || { echo "FAIL cannot defer Wasm/E2E checks: web CI not selected." >&2; exit 1; }
    echo "DEFER Wasm build and E2E compilation where applicable (Tripventory CI)"
  fi
else
  if $need_shared; then
    steps+=("${scope_prefix}scripts/check.sh shared")
  fi
  if $need_compose; then
    steps+=("${scope_prefix}scripts/check.sh composeApp")
  elif $need_compose_art; then
    steps+=("scripts/check.sh composeApp '*PlaceArt*'")
  fi
  if $need_backend; then
    if $ci_backend && flag jvm; then
      steps+=("${scope_prefix}TASK=testClasses scripts/check.sh backend")
      echo "DEFER backend tests / PostGIS (Tripventory CI)"
    elif $need_backend_perf; then
      steps+=("${scope_prefix}CHECK_INCLUDE_PERF=1 scripts/check.sh backend")
    else
      steps+=("${scope_prefix}scripts/check.sh backend")
    fi
  fi
  if $need_wasm; then
    steps+=("TASK=compileKotlinWasmJs scripts/check.sh composeApp")
  fi
  if $need_e2e_compile; then
    steps+=("TASK=testClasses scripts/check.sh e2eTest")
  fi
fi
if ! $digest_already_passed && [ "${#steps[@]}" -eq 0 ] && { $need_digest || { ! flag android && ! flag ios; }; }; then
  steps+=("scripts/check-digest.sh")
fi

if flag android || flag ios; then
  echo "Note: android/ios selected; those targets are verified by CI only."
fi
if flag ui && ! $ci_backend && ! $ci_only; then
  echo "Note: for UI changes also run TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh"
fi

rc=0
step_log=""
trap 'if [ -n "$step_log" ]; then rm -f -- "$step_log"; fi' EXIT
for s in ${steps[@]+"${steps[@]}"}; do
  if $dry; then echo "would run: $s"; continue; fi
  echo "+ $s"
  if [ -z "$step_log" ]; then
    step_log="$(mktemp)" || exit 1
  fi
  bash -c "$s" 2>&1 | tee "$step_log"
  status=("${PIPESTATUS[@]}")
  # Exit 2 by itself is not evidence that tests were skipped (Gradle or usage errors can also return 2).
  if [ "${status[1]}" -ne 0 ]; then
    rc=1
  elif [ "${status[0]}" -eq 2 ] && grep -Eq '^NOT_RUN :.* - no executed tests$' "$step_log"; then
    [ "$rc" -eq 0 ] && rc=2
  elif [ "${status[0]}" -ne 0 ]; then
    rc=1
  fi
done
exit "$rc"

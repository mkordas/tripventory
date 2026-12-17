#!/usr/bin/env bash
# Table test for scripts/check-changed.sh step selection via --dry-run --stdin.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
fail=0

run_case() { # name expected_lines files
  local name="$1" expected="$2" files="$3" out got
  out="$(cd "$root" && printf '%s' "$files" | CHECK_BASE=origin/main bash "$root/scripts/check-changed.sh" --dry-run --stdin)" || {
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

run_case "docs only" \
  "scripts/check-digest.sh" \
  $'docs/architecture/PRODUCT_PRINCIPLES.md\nAGENTS.md'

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

run_case "workflow scope helper runs selector and art regressions" \
  $'bash scripts/test-ci-changes.sh\nbash scripts/test-ci-art-shards.sh\nbash scripts/test-check-changed.sh\nbash scripts/test-wait-ci.sh\nbash scripts/test-check-pr-body.sh' \
  $'scripts/ci-workflow-scope.py'

run_case "lint selector runs script regressions" \
  $'bash scripts/test-ci-changes.sh\nbash scripts/test-ci-art-shards.sh\nbash scripts/test-check-changed.sh\nbash scripts/test-wait-ci.sh\nbash scripts/test-check-pr-body.sh' \
  $'scripts/ci-workflow-lint-needed.sh'

run_case "screenshot pipeline runs contract tests without Gradle" \
  "python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'" \
  $'scripts/pr-screenshots.py\nscripts/publish-evidence.sh\nscripts/request-pr-screenshots.sh\nscripts/reuse-screenshot-bundle.sh\nscripts/screenshot-views/new-view.json\n.github/workflows/pr-screenshots.yml'

run_case "screenshot contract test edit runs contract tests" \
  "python3 -m unittest discover -s scripts/tests -p 'test_pr_screenshot*.py'" \
  $'scripts/tests/test_pr_screenshots.py\nscripts/tests/test_pr_screenshot_workflow.py'

run_case "screenshot plus backend keeps backend verification" \
  $'python3 -m unittest discover -s scripts/tests -p \'test_pr_screenshot*.py\'\nscripts/check.sh backend' \
  $'scripts/pr-screenshots.py\nbackend/src/main/kotlin/Service.kt'

run_case "preflight tooling runs only its own contract tests" \
  "python3 -m unittest discover -s scripts/tests -p test_preflight.py" \
  $'scripts/preflight.sh\nscripts/preflight.py\nscripts/tests/test_preflight.py'

run_case "web launcher includes its failure-contract tests" \
   \
  $'CHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh shared\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh composeApp\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'settings.gradle.kts'

[ "$fail" -eq 0 ] && echo "all check-changed cases passed" || { echo "check-changed tests FAILED" >&2; exit 1; }
python3 -m unittest discover -s scripts/tests -p test_run_web_e2e.py\nscripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
   \
  $'CHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh shared\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh composeApp\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'settings.gradle.kts'

[ "$fail" -eq 0 ] && echo "all check-changed cases passed" || { echo "check-changed tests FAILED" >&2; exit 1; }
scripts/run-web-e2e.sh'

run_case "web launcher test edits run just the launcher tests" \
  "python3 -m unittest discover -s scripts/tests -p test_run_web_e2e.py" \
   \
  $'CHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh shared\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh composeApp\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'settings.gradle.kts'

[ "$fail" -eq 0 ] && echo "all check-changed cases passed" || { echo "check-changed tests FAILED" >&2; exit 1; }
scripts/tests/test_run_web_e2e.py'

run_case "Wasm cache helper edits run key contract tests" \
  "python3 -m unittest discover -s scripts/tests -p test_ci_wasm_cache_key.py" \
   \
  $'CHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh shared\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh composeApp\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'settings.gradle.kts'

[ "$fail" -eq 0 ] && echo "all check-changed cases passed" || { echo "check-changed tests FAILED" >&2; exit 1; }
scripts/ci-wasm-cache-key.py\nscripts/tests/test_ci_wasm_cache_key.py'

run_case "gradle settings fail-safe fans out" \
  $'CHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh shared\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh composeApp\nCHECK_GRADLE_SCOPE=jvmOnly scripts/check.sh backend\nTASK=compileKotlinWasmJs scripts/check.sh composeApp' \
  $'settings.gradle.kts'

[ "$fail" -eq 0 ] && echo "all check-changed cases passed" || { echo "check-changed tests FAILED" >&2; exit 1; }

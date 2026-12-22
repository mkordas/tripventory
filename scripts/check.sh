#!/usr/bin/env bash
# Quiet, token-efficient Gradle test runner.
# Usage: scripts/check.sh <module> [test-filter]
#        scripts/check.sh --help
#   scripts/check.sh backend '*Dashboard*'   -> :backend:test --tests '*Dashboard*'
#   scripts/check.sh shared|composeApp       -> :<module>:jvmTest (fast; Wasm/iOS/Android targets are left to CI)
# Prints only a one-line verdict plus failures/compile errors (max 60 lines).
# Set TASK=<gradle task> to override (e.g. TASK=compileKotlinWasmJs).
# Set CHECK_GRADLE_SCOPE=auto|full|jvmOnly|backendOnly|webOnly (default: auto).
# Set CHECK_INCLUDE_PERF=1 to include @Tag("perf") tests during unfiltered backend runs.
set -u
print_usage() {
  awk 'NR == 1 { next } /^#/ { sub(/^# ?/, ""); print; next } { exit }' "${BASH_SOURCE[0]}"
}
usage_error() {
  echo "Expected a module and at most one test filter. See scripts/check.sh --help." >&2
  exit 2
}
[ "$#" -le 2 ] || usage_error
case "${1:-}" in
  -h|--help) [ "$#" -eq 1 ] || usage_error; print_usage; exit 0 ;;
  -*) usage_error ;;
esac
case "${2:-}" in
  -h|--help) print_usage; exit 0 ;;
  -*) usage_error ;;
esac
if [ "${TRIPVENTORY_VERIFY_MODE:-}" = ci-only ]; then
  echo "NOT_RUN local Gradle disabled in ci-only mode; use scripts/preflight.sh --ci-only and draft CI." >&2
  exit 2
fi
module="${1:-}"
filter="${2:-}"
if [ -z "$module" ]; then
  print_usage
  exit 2
fi
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)" || exit 1
cd "$root" || exit 1
module="${module#:}"

task="${TASK:-test}"
if [ -z "${TASK:-}" ] && { [ "$module" = "shared" ] || [ "$module" = "composeApp" ]; }; then
  task="jvmTest"
fi

scope="${CHECK_GRADLE_SCOPE:-auto}"
scope_args=()
case "$scope" in
  full) ;;
  jvmOnly|backendOnly|webOnly)
    scope_args+=("-Ptripventory.${scope}=true")
    ;;
  auto)
    case "$task" in
      *WasmJs*|*wasmJs*)
        scope_args+=("-Ptripventory.webOnly=true")
        ;;
      *)
        if [ "$module" = "e2eTest" ] && { [ "$task" = "testClasses" ] || [ "$task" = "compileTestKotlin" ]; }; then
          scope_args+=("-Ptripventory.e2eOnly=true")
        elif [ "$module" = "backend" ] && [[ "$task" != *kover* ]]; then
          scope_args+=("-Ptripventory.backendOnly=true")
        elif { [ "$module" = "shared" ] || [ "$module" = "composeApp" ]; } && [[ "$task" == jvm* || "$task" == *Jvm* || "$task" = "placeArt" || "$task" = "runMotionHost" ]]; then
          scope_args+=("-Ptripventory.jvmOnly=true")
        fi
        ;;
    esac
    ;;
  *)
    echo "Unknown CHECK_GRADLE_SCOPE='$scope' (expected auto|full|jvmOnly|backendOnly|webOnly)" >&2
    exit 2
    ;;
esac

perf_args=()
perf_note=""
if [ "$module" = "backend" ] && [ "$task" = "test" ] && [ -z "$filter" ] && [ "${CHECK_INCLUDE_PERF:-0}" != "1" ]; then
  perf_args+=("-Ptripventory.excludePerfTests=true")
  perf_note=" (excluding @Tag(\"perf\"); CI runs them, or set CHECK_INCLUDE_PERF=1)"
fi

args=(":${module}:${task}")
[ ${#scope_args[@]} -gt 0 ] && args+=("${scope_args[@]}")
[ ${#perf_args[@]} -gt 0 ] && args+=("${perf_args[@]}")
# Docker availability is not a Gradle task input: skipped Testcontainers results get reused as "up to date".
# CHECK_RERUN=1 (set automatically below when tests were skipped but Docker is usable) forces a real run.
[ -n "${CHECK_RERUN:-}" ] && args+=(--rerun)
args+=(--quiet --console=plain --warning-mode=none)
[ -n "$filter" ] && args+=(--tests "$filter")

if [ -n "${CHECK_LOG_DIR:-}" ]; then
  # The parent owns a private directory; keep the original output even on failure.
  log="$(mktemp "$CHECK_LOG_DIR/gradle.XXXXXX")" || exit 1
  printf 'GRADLE_LOG %s\n' "$log"
else
  log="$(mktemp)" || exit 1
  trap 'rm -f "$log"' EXIT
fi

./gradlew "${args[@]}" >"$log" 2>&1
status=$?

if [ $status -eq 0 ]; then
  # Gradle reports skipped tests (e.g. Testcontainers without Docker) as success; surface them.
  counts="$(find "$module/build/test-results/$task" -name 'TEST-*.xml' -print0 2>/dev/null \
    | xargs -0 grep -ho '<testsuite [^>]*' 2>/dev/null \
    | sed -E 's/.*tests="([0-9]+)" skipped="([0-9]+)".*/\1 \2/' \
    | awk '{t+=$1; s+=$2} END {print t+0, s+0}')"
  total="${counts% *}"; skipped="${counts#* }"
  reports="$(find "$module/build/test-results/$task" -name 'TEST-*.xml' 2>/dev/null | head -1)"
  case "$task" in
    *[Tt]est)
      if [ -z "$reports" ]; then detail=" (no test reports found, nothing verified)"; skipped=0
      else detail=" (${total} tests, ${skipped} skipped)"; fi ;;
    *) detail=""; skipped=0 ;;
  esac
  if [ "${skipped:-0}" -gt 0 ] && [ -z "${CHECK_RERUN:-}${CHECK_NO_RETRY:-}" ] && docker info >/dev/null 2>&1; then
    echo "(${skipped} skipped but Docker is running: re-running to replace stale cached results)"
    # exec does not run this shell's EXIT trap. Retain only explicitly requested logs.
    if [ -z "${CHECK_LOG_DIR:-}" ]; then rm -f -- "$log"; fi
    CHECK_RERUN=1 exec bash "$root/scripts/check.sh" "$@"
  fi
  case "$task" in
    *[Tt]est)
      if [ -z "$reports" ] || [ "$total" -le "$skipped" ]; then
        echo "NOT_RUN :${module}:${task}${filter:+ --tests '$filter'}${detail}${perf_note} - no executed tests"
        exit 2
      fi ;;
  esac
  echo "OK :${module}:${task}${filter:+ --tests '$filter'}${detail}${perf_note}"
  [ "${skipped:-0}" -gt 0 ] && echo "WARNING: ${skipped} test(s) were skipped (Docker/Testcontainers unavailable? run 'start-docker' or 'dockerd &') - not verified locally."
  exit 0
fi

echo "FAILED :${module}:${task}${filter:+ --tests '$filter'} (exit $status)"
{
  # Gradle's own explanation (first lines after "What went wrong").
  awk '/^\* What went wrong/{f=1;c=0;next} f&&c<4&&NF{print;c++} /^\* Try/{f=0}' "$log"
  # Compile errors and failed tests.
  grep -E '^e: |FAILED$|AssertionError|expected:' "$log"
} | grep -vE 'Run with --|Get more help' | awk '!seen[$0]++' | head -60
if [ -n "${CHECK_LOG_DIR:-}" ]; then
  echo "(excerpt; full Gradle output retained in $log)"
else
  echo "(log trimmed; re-run ./gradlew directly for details)"
fi
exit $status

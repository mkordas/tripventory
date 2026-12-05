#!/usr/bin/env bash
# Quiet, token-efficient Gradle test runner.
# Usage: scripts/check.sh <module> [test-filter]
#   scripts/check.sh backend '*Dashboard*'   -> :backend:test --tests '*Dashboard*'
#   scripts/check.sh shared                  -> :shared:jvmTest (fast; Wasm/iOS targets are left to CI)
# Prints only a one-line verdict plus failures/compile errors (max 60 lines).
# Set TASK=<gradle task> to override (e.g. TASK=compileKotlinWasmJs).
set -u
cd "$(dirname "$0")/.."

module="${1:-}"
filter="${2:-}"
if [ -z "$module" ]; then
  sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'
  exit 2
fi
module="${module#:}"

task="${TASK:-test}"
if [ -z "${TASK:-}" ] && [ "$module" = "shared" ]; then
  task="jvmTest"
fi

args=(":${module}:${task}" --quiet --console=plain --warning-mode=none)
[ -n "$filter" ] && args+=(--tests "$filter")

log="$(mktemp)"
trap 'rm -f "$log"' EXIT

./gradlew "${args[@]}" >"$log" 2>&1
status=$?

if [ $status -eq 0 ]; then
  echo "OK :${module}:${task}${filter:+ --tests '$filter'}"
  exit 0
fi

echo "FAILED :${module}:${task}${filter:+ --tests '$filter'} (exit $status)"
{
  # Gradle's own explanation (first lines after "What went wrong").
  awk '/^\* What went wrong/{f=1;c=0;next} f&&c<4&&NF{print;c++} /^\* Try/{f=0}' "$log"
  # Compile errors and failed tests.
  grep -E '^e: |FAILED$|AssertionError|expected:' "$log"
} | grep -vE 'Run with --|Get more help' | awk '!seen[$0]++' | head -60
echo "(log trimmed; re-run ./gradlew directly for details)"
exit $status

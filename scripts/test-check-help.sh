#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/repo/scripts" "$tmp/caller"
cp "$root/scripts/check.sh" "$tmp/repo/scripts/"
cat > "$tmp/repo/gradlew" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$@" > gradle-called
STUB
chmod +x "$tmp/repo/gradlew"
cd "$tmp/caller"
unset TASK CHECK_GRADLE_SCOPE CHECK_INCLUDE_PERF CHECK_LOG_DIR CHECK_RERUN
script=../repo/scripts/check.sh

for mode in '' ci-only; do
  for help in -h --help; do
    TRIPVENTORY_VERIFY_MODE="$mode" bash "$script" "$help" > output
    grep -Fq 'Usage: scripts/check.sh' output
    test ! -e ../repo/gradle-called
  done
done
status=0
TRIPVENTORY_VERIFY_MODE='' bash "$script" > output || status=$?
test "$status" -eq 2
grep -Fq 'Usage: scripts/check.sh' output
test ! -e ../repo/gradle-called

status=0
TRIPVENTORY_VERIFY_MODE=ci-only bash "$script" shared > output 2>&1 || status=$?
test "$status" -eq 2
grep -Fq 'NOT_RUN local Gradle disabled' output
test ! -e ../repo/gradle-called

TRIPVENTORY_VERIFY_MODE='' bash "$script" shared > output
grep -Fxq ':shared:jvmTest' ../repo/gradle-called
for task in testClasses compileTestKotlin; do
  TASK="$task" TRIPVENTORY_VERIFY_MODE='' bash "$script" e2eTest > output
  grep -Fxq ":e2eTest:$task" ../repo/gradle-called
  grep -Fxq -- '-Ptripventory.e2eOnly=true' ../repo/gradle-called
done
# Compile-only must not change the path for an ordinary browser test or full override.
TRIPVENTORY_VERIFY_MODE='' bash "$script" e2eTest > output
grep -Fxq ':e2eTest:test' ../repo/gradle-called
! grep -Fq -- 'tripventory.e2eOnly' ../repo/gradle-called
TASK=testClasses CHECK_GRADLE_SCOPE=full TRIPVENTORY_VERIFY_MODE='' bash "$script" e2eTest > output
grep -Fxq ':e2eTest:testClasses' ../repo/gradle-called
! grep -Fq -- 'tripventory.e2eOnly' ../repo/gradle-called
rm ../repo/gradle-called
status=0
TASK=testClasses TRIPVENTORY_VERIFY_MODE=ci-only bash "$script" e2eTest > output 2>&1 || status=$?
test "$status" -eq 2
test ! -e ../repo/gradle-called
# The first Gradle run can reuse skipped results written before Docker was available.
# Exercise automatic retry from the same non-repository cwd without using real Docker.
mkdir -p "$tmp/bin" "$tmp/retry-tmp"
cat > "$tmp/bin/docker" <<'STUB'
#!/usr/bin/env bash
[ "$#" -eq 1 ] && [ "$1" = info ]
STUB
cat > "$tmp/repo/gradlew" <<'STUB'
#!/usr/bin/env bash
set -eu
printf '%s\n' "$@" >> gradle-retry-args
mkdir -p shared/build/test-results/jvmTest
skipped=1
if [ "${CHECK_RERUN:-}" = 1 ]; then skipped=0; fi
printf '<testsuite tests="1" skipped="%s">\n' "$skipped" > shared/build/test-results/jvmTest/TEST-local.xml
STUB
chmod +x "$tmp/bin/docker" "$tmp/repo/gradlew"
unset CHECK_NO_RETRY
(
  cd "$tmp/repo/scripts"
  PATH="$tmp/bin:$PATH" TMPDIR="$tmp/retry-tmp" TRIPVENTORY_VERIFY_MODE='' bash ./check.sh shared
) > output 2>&1 || {
  cat output >&2
  exit 1
}
test "$(grep -Fxc -- ':shared:jvmTest' ../repo/gradle-retry-args)" -eq 2
test "$(grep -Fxc -- '--rerun' ../repo/gradle-retry-args)" -eq 1
grep -Fq 'OK :shared:jvmTest (1 tests, 0 skipped)' output
test -z "$(find "$tmp/retry-tmp" -type f -print -quit)"
echo 'check.sh help and execution contracts passed.'

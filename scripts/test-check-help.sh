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
echo 'check.sh help and execution contracts passed.'

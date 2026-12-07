#!/usr/bin/env bash
# Runs the scripts/check.sh subset that scripts/ci-changes.sh selects for the working tree vs origin/main.
#   scripts/check-changed.sh             run the selected checks
#   scripts/check-changed.sh --dry-run   print the flags and the checks, run nothing
# One rule source: the path rules live in scripts/ci-changes.sh. The working tree means committed, staged,
# unstaged and untracked files since the merge-base with origin/main.
# Mapping: jvm -> shared/composeApp jvmTest + backend test; web -> composeApp compileKotlinWasmJs;
# android/ios -> not run here (CI only). A docs-only change runs scripts/check-digest.sh.
# For UI changes also run: TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh
set -u
cd "$(dirname "$0")/.."

dry=false
case "${1:-}" in
  --dry-run) dry=true ;;
  "") ;;
  *) sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac

base="${CHECK_BASE:-origin/main}"
git rev-parse --verify -q "$base" >/dev/null || git fetch -q origin main || { echo "Cannot resolve $base" >&2; exit 2; }
mb="$(git merge-base "$base" HEAD)" || { echo "No merge-base with $base" >&2; exit 2; }

files="$({ git diff --name-only --no-renames "$mb"; git ls-files --others --exclude-standard; } | sort -u)"
if [ -z "$files" ]; then echo "No changes vs $base; nothing to check."; exit 0; fi

flags="$(printf '%s\n' "$files" | scripts/ci-changes.sh --stdin)" || exit 2
flag() { printf '%s\n' "$flags" | grep -qx "$1=true"; }
echo "Changed files: $(printf '%s\n' "$files" | wc -l | tr -d ' '); selected: $(printf '%s' "$flags" | tr '\n' ' ')"

steps=()
if flag jvm; then
  steps+=("scripts/check.sh shared" "scripts/check.sh composeApp" "scripts/check.sh backend")
fi
if flag web; then
  steps+=("TASK=compileKotlinWasmJs scripts/check.sh composeApp")
fi
if ! flag jvm && ! flag web && ! flag android && ! flag ios; then
  steps+=("scripts/check-digest.sh")
fi
if flag android || flag ios; then
  echo "Note: android/ios selected; those targets are verified by CI only."
fi
if flag web; then
  echo "Note: for UI changes also run TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh"
fi

rc=0
for s in ${steps[@]+"${steps[@]}"}; do
  if $dry; then echo "would run: $s"; continue; fi
  echo "+ $s"
  bash -c "$s" || rc=1
done
exit $rc

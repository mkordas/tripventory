#!/usr/bin/env bash
# Self-test for scripts/backlog-item.sh (per-ticket status override, Depends:, open-PR filtering, tier & lane routing).
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

mkdir -p "$tmp/status"
cat >"$tmp/backlog.md" <<'EOF'
# Test backlog

## E0 - Test

### TV-100 - Base shared ticket
**PLANNED** · Standard · XS · Depends: none
- **Touch:** New `shared/src/commonMain/Base.kt`.

### TV-101 - Dependent footprint ticket
**PLANNED** · Advanced · S · Depends: TV-100
- **Touch:** `backend/footprint/UserFootprintService.kt`.

### TV-102 - Parallel airport ticket
**PLANNED** · Advanced · S · Depends: TV-100
- **Touch:** `backend/geography/AirportService.kt`.

### TV-103 - Parallel UI leaf ticket
**PLANNED** · Standard · S · Depends: TV-100
- **Touch:** New `composeApp/rarity/RarityFilterBar.kt`.

### TV-104 - Blocked downstream ticket
**PLANNED** · Advanced · M · Depends: TV-101, TV-102
- **Touch:** `composeApp/App.kt`.
EOF

run_bl() {
  BACKLOG_FILE="$tmp/backlog.md" STATUS_DIR="$tmp/status" OPEN_PRS_TEXT="${1}" \
    bash "$root/scripts/backlog-item.sh" "${@:2}"
}

# 1. Initially only TV-100 is ready.
r1="$(run_bl "" --ready)"
[ "$(printf '%s\n' "$r1" | wc -l | tr -d ' ')" = "1" ] || { echo "FAIL initial ready: $r1"; exit 1; }
printf '%s\n' "$r1" | grep -q '^TV-100 ' || { echo "FAIL expected TV-100: $r1"; exit 1; }

# 2. Per-ticket status/TV-100.md marks TV-100 IMPLEMENTED without editing backlog.md!
cat >"$tmp/status/TV-100.md" <<'EOF'
# TV-100 status

**Status:** IMPLEMENTED (verified in CI)
EOF

open_list="$(run_bl "" --open)"
if printf '%s\n' "$open_list" | grep -q '^TV-100 '; then
  echo "FAIL TV-100 should be closed via status file: $open_list"; exit 1
fi

# 3. With TV-100 implemented and an open PR claiming TV-101, --ready excludes TV-101, --next advanced picks TV-102, --next standard picks TV-103.
prs="#77 feat(footprint): implement policy (TV-101) footprint-policy"
r2="$(run_bl "$prs" --ready)"
if printf '%s\n' "$r2" | grep -q '^TV-101 '; then
  echo "FAIL claimed TV-101 should be excluded: $r2"; exit 1
fi
next_advanced="$(run_bl "$prs" --next advanced | head -n 1)"
[ "$next_advanced" = "### TV-102 - Parallel airport ticket" ] || { echo "FAIL next advanced: $next_advanced"; exit 1; }
next_standard="$(run_bl "$prs" --next standard | head -n 1)"
[ "$next_standard" = "### TV-103 - Parallel UI leaf ticket" ] || { echo "FAIL next standard: $next_standard"; exit 1; }

# 4. --wave picks disjoint lanes (TV-102 backend-airports + TV-103 compose-leaf), skipping busy backend-footprint lane.
wave="$(run_bl "$prs" --wave)"
printf '%s\n' "$wave" | grep -q '^TV-102 ' || { echo "FAIL wave missing TV-102: $wave"; exit 1; }
printf '%s\n' "$wave" | grep -q '^TV-103 ' || { echo "FAIL wave missing TV-103: $wave"; exit 1; }

# Pushed-but-PR-less claim (remote branch only) also excludes the ticket.
r_branch="$(run_bl "branch tv-102-airport-work" --ready)"
if printf '%s\n' "$r_branch" | grep -q '^TV-102 '; then echo "FAIL remote branch claim ignored: $r_branch"; exit 1; fi

echo "OK backlog-item self-test passed"

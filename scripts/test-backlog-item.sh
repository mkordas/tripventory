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
**PLANNED** · Low · XS · Depends: none
- **Touch:** New `shared/src/commonMain/Base.kt`.

### TV-101 - Dependent footprint ticket
**PLANNED** · High · S · Depends: TV-100
- **Touch:** `backend/footprint/UserFootprintService.kt`.

### TV-102 - Parallel airport ticket
**PLANNED** · High · S · Depends: TV-100
- **Touch:** `backend/geography/AirportService.kt`.

### TV-103 - Parallel UI leaf ticket
**PLANNED** · Med · S · Depends: TV-100
- **Touch:** New `composeApp/rarity/RarityFilterBar.kt`.

### TV-104 - Blocked downstream ticket
**PLANNED** · High · M · Depends: TV-101, TV-102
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

[[ "$(run_bl "" --next low | head -n1)" == "### TV-100 - Base shared ticket" ]]
if run_bl "" --next >/dev/null 2>&1; then echo "FAIL default med must not fall back to low"; exit 1; else [ "$?" = 1 ]; fi

# 2. Per-ticket status/TV-100.md marks TV-100 IMPLEMENTED without editing backlog.md!
cat >"$tmp/status/TV-100.md" <<'EOF'
# TV-100 status

**Status:** IMPLEMENTED (verified in CI)
EOF

open_list="$(run_bl "" --open)"
if printf '%s\n' "$open_list" | grep -q '^TV-100 '; then
  echo "FAIL TV-100 should be closed via status file: $open_list"; exit 1
fi

# 3. With TV-100 implemented and TV-101 claimed, high picks TV-102 and med picks TV-103.
prs="#77 feat(footprint): implement policy (TV-101) footprint-policy"
r2="$(run_bl "$prs" --ready)"
if printf '%s\n' "$r2" | grep -q '^TV-101 '; then
  echo "FAIL claimed TV-101 should be excluded: $r2"; exit 1
fi
next_advanced="$(run_bl "$prs" --next high | head -n 1)"
[ "$next_advanced" = "### TV-102 - Parallel airport ticket" ] || { echo "FAIL next advanced: $next_advanced"; exit 1; }
next_standard="$(run_bl "$prs" --next med | head -n 1)"
[ "$next_standard" = "### TV-103 - Parallel UI leaf ticket" ] || { echo "FAIL next standard: $next_standard"; exit 1; }

[[ "$(run_bl "$prs" --next | head -n1)" == "$next_standard" ]]
[[ "$(run_bl "$prs" --next medium | head -n1)" == "$next_standard" ]]
[[ "$(run_bl "$prs" --next standard | head -n1)" == "$next_standard" ]]
[[ "$(run_bl "$prs" --next advanced | head -n1)" == "$next_advanced" ]]
[[ "$(run_bl "$prs" --ready high)" == TV-102* ]]
[[ "$(run_bl "$prs" --ready med)" == TV-103* ]]
[[ -z "$(run_bl "$prs" --ready low)" ]]
[[ "$(run_bl "$prs" --wave high)" == TV-102* ]]
[[ "$(run_bl "$prs" --wave med)" == TV-103* ]]
[[ -z "$(run_bl "$prs" --wave low)" ]]

# 4. --wave picks disjoint lanes (TV-102 backend-airports + TV-103 compose-leaf), skipping busy backend-footprint lane.
wave="$(run_bl "$prs" --wave)"
printf '%s\n' "$wave" | grep -q '^TV-102 ' || { echo "FAIL wave missing TV-102: $wave"; exit 1; }
printf '%s\n' "$wave" | grep -q '^TV-103 ' || { echo "FAIL wave missing TV-103: $wave"; exit 1; }

# Pushed-but-PR-less claim (remote branch only) also excludes the ticket.
r_branch="$(run_bl "branch tv-102-airport-work" --ready)"
if printf '%s\n' "$r_branch" | grep -q '^TV-102 '; then echo "FAIL remote branch claim ignored: $r_branch"; exit 1; fi


# Two independently claimable surfaces and one cross-surface ticket.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-105 - Import view
**PLANNED** · Med · S · Depends: TV-100 · Lanes: compose-ui/imports, backend-imports

### TV-106 - Logbook view
**PLANNED** · Med · S · Depends: TV-100 · Lanes: compose-ui/logbook

### TV-107 - Batch read
**PLANNED** · Med · S · Depends: TV-100 · Lanes: backend-imports

### TV-108 - Shell wiring
**PLANNED** · Med · S · Depends: TV-100 · Lanes: compose-ui

### TV-109 - Owner approval
**BLOCKED** · Med · S · Depends: TV-100 · Lanes: backend-imports
EOF
unavailable() {
  local expected="$1"
  shift
  if run_bl "$@" >/dev/null 2>&1; then
    echo "FAIL unexpectedly available: $*"; exit 1
  else
    local actual=$?
    [ "$actual" = "$expected" ] || { echo "FAIL expected $expected, got $actual: $*"; exit 1; }
  fi
}
wave="$(run_bl "" --wave)"
for id in TV-106; do
  [[ "$wave" == *"$id ["* ]] || { echo "FAIL missing disjoint lane $id"; exit 1; }
done
[[ "$wave" == *"TV-105 ["* || "$wave" == *"TV-107 ["* ]] || { echo "FAIL missing import lane: $wave"; exit 1; }
[[ "$wave" != *"TV-105 ["* || "$wave" != *"TV-107 ["* ]] || { echo "FAIL conflicting imports: $wave"; exit 1; }
for id in TV-108 TV-109; do
  [[ "$wave" != *"$id ["* ]] || { echo "FAIL overlapping lane or gate $id"; exit 1; }
done
unavailable 1 '' --next low
unavailable 2 '' --next invalid
unavailable 2 '' --ready invalid
unavailable 2 '' --wave invalid
# A low ticket cannot bypass a high ticket's lane reservation.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-114 - Small footprint view
**PLANNED** · Low · XS · Depends: TV-100 · Lanes: backend-footprint/detail
EOF
run_bl '' --next low | grep -q '^### TV-114 '
run_bl '' --wave low | grep -q '^TV-114 '
unavailable 1 '#77 footprint (TV-101)' --next low
unavailable 4 '#77 footprint (TV-101)' --claimable TV-114
run_bl '' --doctor | grep -q '^low: planned=1 ready=1 claimable=1 wave=1'
run_bl '' --doctor | grep -q '^med: planned='
run_bl '' --doctor | grep -q '^high: planned='
# Backward-compatible metadata for in-flight backlog PRs.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-115 - Legacy medium
**PLANNED** · Standard · S · Depends: TV-100 · Lanes: test/legacy-med

### TV-116 - Legacy high
**PLANNED** · Advanced · S · Depends: TV-100 · Lanes: test/legacy-high
EOF
run_bl '' --ready med | grep -q '^TV-115 '
run_bl '' --ready high | grep -q '^TV-116 '
run_bl '' --doctor | grep -q '^warning TV-115: legacy tier standard; use med'
unavailable 4 '#10 shell (TV-108)' --claimable TV-105
unavailable 4 '#10 import view (TV-105)' --claimable TV-107
unavailable 4 '#10 import view (TV-105)' --claimable TV-108
run_bl '#10 import view (TV-105)' --claimable TV-106
unavailable 4 '' --claimable TV-109
unavailable 4 '' --claimable TV-104
unavailable 1 '#10 (TV-101) (TV-102) (TV-116)' --next high

# A retained completed branch does not reserve its lane; a current open PR does.
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-107.md"
run_bl 'branch tv-107-old-batch' --claimable TV-105
unavailable 4 '#20 follow-up (TV-107)' --claimable TV-105

# Simultaneous preflights: only the earliest overlapping open draft can start.
racing="$(printf '%s\n' '#22 logbook (TV-106)' '#21 shell (TV-108)' '#20 import (TV-105)' 'branch tv-105-import')"
run_bl "$racing" --claimable TV-105 20
unavailable 4 "$racing" --claimable TV-108 21
unavailable 3 "$racing" --claimable TV-105 42
# A retained external-approval branch does not block unrelated work; an open PR still does.
printf '**Status:** EXTERNAL CONFIG REQUIRED (codec approval)\n' >"$tmp/status/TV-108.md"
run_bl 'branch tv-108-renderer-spike' --claimable TV-106
unavailable 4 '#23 renderer (TV-108)' --claimable TV-106
# Independent implementation may start before integration/release requirements.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-110 - Independent contract
**PLANNED** · High · S · P0 · Depends: TV-100 · IntegratesWith: TV-104 · ReleaseRequires: TV-109 · Lanes: shared-domain/contract
EOF
run_bl '' --claimable TV-110
unavailable 4 '' --release-ready TV-110
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-109.md"
run_bl '' --release-ready TV-110
[[ "$(run_bl '' --next advanced | head -n1)" == '### TV-110 - Independent contract' ]]
run_bl '' --wave advanced | grep -q '^TV-110 '
run_bl 'branch tv-108-renderer-spike' --doctor | grep -q 'stale branch reservations ignored=TV-108'
# Multi-module legacy fallback reserves both UI and backend writes.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-113 - Multi-surface legacy ticket
**PLANNED** · Med · S · Depends: TV-100
- **Touch:** composeApp/Example.kt, backend/imports/ImportService.kt.
EOF
unavailable 4 '#10 shell (TV-108)' --claimable TV-113
unavailable 4 '#10 import view (TV-105)' --claimable TV-113
run_bl '#90 fix(data): untracked' --doctor | grep -q 'warning open PRs without known ticket lanes (inspect changed paths): #90'
# Hard cycles and missing references fail CI, informational/release refs do not block dispatch.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-111 - Cycle
**PLANNED** · Med · S · Depends: TV-112

### TV-112 - Cycle
**PLANNED** · Med · S · Depends: TV-111, TV-999
EOF
unavailable 2 '' --doctor
# Four tiers and manual consolidation: original child ID is a nonclaimable redirect.
cat >"$tmp/backlog.md" <<'EOF'
### TV-910 - Canonical combined feature
**PLANNED** · High · M · P0 · Depends: TV-912 · Lanes: test/a, test/b

### TV-911 - Old scope
**CONSOLIDATED** · High · S · Depends: TV-910 · MergedInto: TV-910

### TV-912 - External prerequisite
**PLANNED** · Ultra · S · P0 · Depends: none · Lanes: test/gate

### TV-913 - Consumer of original ID
**PLANNED** · Med · S · Depends: TV-911 · Lanes: test/c

### TV-914 - Conflicting work
**PLANNED** · Low · S · Depends: none · Lanes: test/b/leaf
EOF
run_bl '' --next auto | grep -q 'Recommendation only: use tier ultra'
run_bl '' --next ultra | grep -q '^### TV-912 '
unavailable 4 '' --claimable TV-911
unavailable 4 '' --claimable TV-910
unavailable 4 '' --claimable TV-913
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-912.md"
run_bl '' --claimable TV-910
run_bl '' --next high | grep -q '^### TV-910 '
unavailable 4 '#10 old scope (TV-911)' --claimable TV-910
unavailable 4 'branch tv-911-legacy' --claimable TV-914
unavailable 4 '#10 (TV-910)' --claimable TV-914
run_bl '' TV-911 | grep -q '^### TV-910 '
if run_bl '' --open | grep -q '^TV-911 '; then echo 'FAIL retired ID dispatched'; exit 1; fi
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-911.md"
unavailable 4 '' --claimable TV-913
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-910.md"
run_bl '' --claimable TV-913
unavailable 4 '' --claimable TV-911
run_bl '' --doctor | grep -q '^consolidated historical IDs: 1'
sed -i 's/MergedInto: TV-910/MergedInto: TV-911/' "$tmp/backlog.md"
unavailable 2 '' --doctor
echo "OK backlog-item self-test passed"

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
# Six-tier dispatch and session bundles: no bypass of prerequisites or lane claims.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-901 - Bundle foundation
**PLANNED** · High+ · S · Depends: TV-100 · Lanes: test/bundle-foundation · Bundle: example

### TV-902 - Bundle dependent
**PLANNED** · High+ · S · Depends: TV-901 · Lanes: test/bundle-dependent · Bundle: example

### TV-903 - Low effort frontier
**PLANNED** · Expert · M · Depends: TV-100 · Lanes: test/ultra-low

### TV-904 - High effort frontier
**PLANNED** · Ultra · M · Depends: TV-100 · Lanes: test/ultra
EOF
run_bl '' --next high+ | grep -q '^### TV-901 '
run_bl '' --next high-plus | grep -q '^### TV-901 '
run_bl '' --next expert | grep -q '^### TV-903 '
run_bl '' --next ultra- | grep -q '^### TV-903 '
run_bl '' --next -ultra | grep -q '^### TV-903 '
run_bl '' --next ultra | grep -q '^### TV-904 '
unavailable 1 '' --bundle TV-901
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-901.md"
run_bl '' --bundle TV-901 | grep -q '^### TV-902 '
unavailable 1 '#99 (TV-902)' --bundle TV-901
unavailable 2 '' --bundle TV-903
# A live lookup must fail closed if GitHub PR visibility fails, not dispatch a claimed sibling.
mkdir -p "$tmp/fake-bin"
printf '#!/bin/sh\nexit 1\n' >"$tmp/fake-bin/gh"
chmod +x "$tmp/fake-bin/gh"
if (unset OPEN_PRS_TEXT; PATH="$tmp/fake-bin:$PATH" SKIP_GH=0 BACKLOG_FILE="$tmp/backlog.md" STATUS_DIR="$tmp/status" bash "$root/scripts/backlog-item.sh" --bundle TV-901) >"$tmp/bundle-error" 2>&1; then
  echo 'FAIL bundle lookup bypassed GitHub visibility'; exit 1
else
  [[ "$?" == 3 ]]
fi
grep -q 'cannot list open PRs' "$tmp/bundle-error"
# Explicit offline lookup remains supported for tests and manually verified claims.
(unset OPEN_PRS_TEXT; SKIP_GH=1 BACKLOG_FILE="$tmp/backlog.md" STATUS_DIR="$tmp/status" bash "$root/scripts/backlog-item.sh" --bundle TV-901) | grep -q '^### TV-902 '

# Prefer reusable context only when priority and downstream impact tie.
# Isolated fixture: no accidental dependency on earlier tests.
cat >"$tmp/backlog.md" <<'EOF'
### TV-910 - Independent equal-priority ticket
**PLANNED** · High · S · P1 · Depends: none · Lanes: test/standalone

### TV-911 - Ready sibling A
**PLANNED** · High · S · P1 · Depends: none · Lanes: test/sibling-a · Bundle: reuse

### TV-912 - Ready sibling B
**PLANNED** · High · S · P1 · Depends: none · Lanes: test/sibling-b · Bundle: reuse
EOF
run_bl '' --next high | grep -q '^### TV-911 '
run_bl '#10 (TV-912)' --next high | grep -q '^### TV-910 '
cat >>"$tmp/backlog.md" <<'EOF'

### TV-913 - More important standalone
**PLANNED** · High · S · P0 · Depends: none · Lanes: test/urgent
EOF
run_bl '' --next high | grep -q '^### TV-913 '
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-913.md"
cat >>"$tmp/backlog.md" <<'EOF'

### TV-914 - Downstream of standalone
**PLANNED** · Med · S · P1 · Depends: TV-910 · Lanes: test/downstream
EOF
run_bl '' --next high | grep -q '^### TV-910 '
# Atomic claims: dependency order, all external gates and union of lanes, no partial claims.
cat >"$tmp/backlog.md" <<'EOF'
### TV-920 - Atomic foundation
**PLANNED** · High+ · M · P0 · Depends: none · Lanes: test/a · Atomic: demo

### TV-921 - Atomic consumer
**PLANNED** · High+ · S · P0 · Depends: TV-920, TV-922 · Lanes: test/b · Atomic: demo

### TV-922 - External prerequisite
**PLANNED** · Med · S · Depends: none · Lanes: test/c

### TV-923 - Outside conflicting work
**PLANNED** · High · S · Depends: none · Lanes: test/b/leaf

### TV-924 - Conditional follow-up
**PLANNED** · High · S · Depends: TV-922 · Lanes: test/d · RouteIf: Med after TV-922
EOF
unavailable 4 '' --group-plan TV-920
run_bl '' --next auto | grep -q 'Recommendation only: use tier high+'
printf '**Status:** IMPLEMENTED (verified)\n' >"$tmp/status/TV-922.md"
[[ "$(run_bl '' --group-plan TV-921)" == 'TV-920 TV-921' ]]
run_bl '' --next high+ | grep -q 'Claim together with --claim-group TV-920'
unavailable 4 '#10 (TV-923)' --group-plan TV-920
unavailable 4 'branch tv-920-tv-921-demo' --group-plan TV-920
unavailable 4 'branch tv-920-tv-921-demo' --claimable TV-923
unavailable 3 '#20 (TV-920)' --group-plan TV-920 20
[[ "$(run_bl '#20 (TV-920, TV-921) tv-920-tv-921-demo' --group-plan TV-920 20)" == 'TV-920 TV-921' ]]
racing="$(printf '%s\n' '#20 (TV-923)' '#21 (TV-920, TV-921)')"
unavailable 4 "$racing" --group-plan TV-920 21
run_bl '' --ready high | grep -q '^TV-924 '
[[ -z "$(run_bl '' --ready med)" ]]
printf '\n**Routing-ready TV-924:** med | exact contract and negative fixtures\n' >>"$tmp/status/TV-922.md"
run_bl '' --ready med | grep -q '^TV-924 '
run_bl '' --next med | grep -q 'Effective tier: med (base high'
printf '\n**Routing-ready TV-924:** med | duplicate marker\n' >>"$tmp/status/TV-922.md"
run_bl '' --ready high | grep -q '^TV-924 '
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-920.md"
unavailable 4 '' --group-plan TV-921
run_bl '' --claimable TV-921
run_bl '' --doctor | grep -q '^atomic groups: 1;'
echo "OK backlog-item self-test passed"

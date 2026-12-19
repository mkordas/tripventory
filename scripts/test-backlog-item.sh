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
- **Run:** code · Why: fixture.
- **Touch:** New `shared/src/commonMain/Base.kt`.

### TV-101 - Dependent footprint ticket
**PLANNED** · High · S · Depends: TV-100
- **Run:** code · Why: fixture.
- **Touch:** `backend/footprint/UserFootprintService.kt`.

### TV-102 - Parallel airport ticket
**PLANNED** · High · S · Depends: TV-100
- **Run:** code · Why: fixture.
- **Touch:** `backend/geography/AirportService.kt`.

### TV-103 - Parallel UI leaf ticket
**PLANNED** · Med · S · Depends: TV-100
- **Run:** code · Why: fixture.
- **Touch:** New `composeApp/rarity/RarityFilterBar.kt`.

### TV-104 - Blocked downstream ticket
**PLANNED** · High · M · Depends: TV-101, TV-102
- **Run:** code · Why: fixture.
- **Touch:** `composeApp/App.kt`.
EOF

run_bl() {
  BACKLOG_FILE="$tmp/backlog.md" STATUS_DIR="$tmp/status" OPEN_PRS_TEXT="${1}" \
    bash "$root/scripts/backlog-item.sh" "${@:2}"
}

# Claim provenance is rendered from the authoritative parser, without GitHub writes.
unset TRIPVENTORY_CLAIM_AGENT TRIPVENTORY_CLAIM_MODEL TRIPVENTORY_CLAIM_TIER \
  TRIPVENTORY_CLAIM_REASONING_EFFORT TRIPVENTORY_CLAIM_SESSION_ID
unset CODEX_THREAD_ID CLAUDECODE CURSOR_AGENT
metadata="$(run_bl "" --claim-metadata TV-100)"
[[ "$(printf '%s\n' "$metadata" | sed '$d')" == '## Claim metadata
- agent: `unknown`
- model: `unknown`
- tier: `low`
- reasoning_effort: `unknown`' ]]
printf '%s\n' "$metadata" | grep -Eq '^- session_id: `tv-claim-[a-f0-9]{32}`$'
[[ "$metadata" != "$(run_bl "" --claim-metadata TV-100)" ]]
metadata="$(TRIPVENTORY_CLAIM_AGENT=codex TRIPVENTORY_CLAIM_MODEL=glm-5.3 \
  TRIPVENTORY_CLAIM_TIER=medium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium run_bl "" --claim-metadata TV-103)"
[[ "$(printf '%s\n' "$metadata" | sed '$d')" == '## Claim metadata
- agent: `codex`
- model: `glm-5.3`
- tier: `med`
- reasoning_effort: `medium`' ]]
if TRIPVENTORY_CLAIM_TIER=high run_bl "" --claim-metadata TV-103; then exit 1; else [ "$?" = 2 ]; fi
if run_bl "" --claim-metadata TV-999; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_AGENT=$'codex\n**Status:** IMPLEMENTED' run_bl "" --claim-metadata TV-103; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_SESSION_ID='private-opaque-session' run_bl "" --claim-metadata TV-103; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_MODEL='https://private.example/path/opaque' run_bl "" --claim-metadata TV-103; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_MODEL='opaque-credential' run_bl "" --claim-metadata TV-103; then exit 1; else [ "$?" = 2 ]; fi

# Direct mode only relaxes optional provenance, not arbitration or private session IDs.
if TRIPVENTORY_CLAIM_TIER=high run_bl "" --claim-metadata TV-103 --direct; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_AGENT=not-a-client run_bl "" --claim-metadata TV-103 --direct; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_SESSION_ID=private-session run_bl "" --claim-metadata TV-103 --direct; then exit 1; else [ "$?" = 2 ]; fi
metadata="$(TRIPVENTORY_CLAIM_MODEL='Claude Sonnet 4.6' run_bl "" --claim-metadata TV-103 --direct)"
[[ "$metadata" == *'- model: `claude-sonnet-4-6`'* ]]

# Normalize only known public labels; client markers never identify a model.
metadata="$(TRIPVENTORY_CLAIM_AGENT='Claude Code' TRIPVENTORY_CLAIM_MODEL='Claude Sonnet 4.6' \
  TRIPVENTORY_CLAIM_REASONING_EFFORT='Extra High' run_bl "" --claim-metadata TV-103)"
[[ "$metadata" == *'- agent: `claude-code`'* && "$metadata" == *'- model: `claude-sonnet-4-6`'* && "$metadata" == *'- reasoning_effort: `xhigh`'* ]]
session=12345678-1234-1234-1234-123456789abc
metadata="$(CODEX_THREAD_ID="$session" run_bl "" --claim-metadata TV-103)"
[[ "$metadata" == *'- agent: `codex`'* && "$metadata" == *'- model: `unknown`'* && "$metadata" != *"$session"* ]]
metadata="$(CLAUDECODE=1 run_bl "" --claim-metadata TV-103)"
[[ "$metadata" == *'- agent: `claude-code`'* ]]
metadata="$(CURSOR_AGENT=1 run_bl "" --claim-metadata TV-103)"
[[ "$metadata" == *'- agent: `cursor`'* ]]
metadata="$(CODEX_THREAD_ID="$session" CLAUDECODE=1 run_bl "" --claim-metadata TV-103)"
[[ "$metadata" == *'- agent: `unknown`'* ]]
metadata="$(CODEX_THREAD_ID="$session" TRIPVENTORY_CLAIM_AGENT=cursor run_bl "" --claim-metadata TV-103)"
[[ "$metadata" == *'- agent: `cursor`'* ]]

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
- **Run:** code · Why: fixture.

### TV-106 - Logbook view
**PLANNED** · Med · S · Depends: TV-100 · Lanes: compose-ui/logbook
- **Run:** code · Why: fixture.

### TV-107 - Batch read
**PLANNED** · Med · S · Depends: TV-100 · Lanes: backend-imports
- **Run:** code · Why: fixture.

### TV-108 - Shell wiring
**PLANNED** · Med · S · Depends: TV-100 · Lanes: compose-ui
- **Run:** code · Why: fixture.

### TV-109 - Owner approval
**BLOCKED** · Med · S · Depends: TV-100 · Lanes: backend-imports
- **Run:** code · Why: fixture.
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
- **Run:** code · Why: fixture.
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
- **Run:** code · Why: fixture.

### TV-116 - Legacy high
**PLANNED** · Advanced · S · Depends: TV-100 · Lanes: test/legacy-high
- **Run:** code · Why: fixture.
EOF
run_bl '' --ready med | grep -q '^TV-115 '
[[ "$(run_bl '' --claim-metadata TV-115)" == *'- tier: `med`'* ]]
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
- **Run:** code · Why: fixture.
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
- **Run:** code · Why: fixture.
- **Touch:** composeApp/Example.kt, backend/imports/ImportService.kt.
EOF
unavailable 4 '#10 shell (TV-108)' --claimable TV-113
unavailable 4 '#10 import view (TV-105)' --claimable TV-113
run_bl '#90 fix(data): untracked' --doctor | grep -q 'warning open PRs without known ticket lanes (inspect changed paths): #90'
# Hard cycles and missing references fail CI, informational/release refs do not block dispatch.
cat >>"$tmp/backlog.md" <<'EOF'

### TV-111 - Cycle
**PLANNED** · Med · S · Depends: TV-112
- **Run:** code · Why: fixture.

### TV-112 - Cycle
**PLANNED** · Med · S · Depends: TV-111, TV-999
- **Run:** code · Why: fixture.
EOF
unavailable 2 '' --doctor

# A fetch from another worktree may move origin/main between archive and switch.
# Run real Git against throwaway repositories and stop before any actual claim writes.
(
    real_git="$(command -v git)"
    claim_repo="$tmp/claim-repo"
    mkdir -p "$claim_repo/scripts" "$claim_repo/docs/implementation/status" "$claim_repo/docs/agent" "$tmp/fake-bin"
    cp "$root/scripts/backlog-item.sh" "$claim_repo/scripts/"
    cat >"$claim_repo/docs/implementation/NEXT_BACKLOG.md" <<'BACKLOG'
### TV-900 - Claim base fixture
**PLANNED** · Med · S
- **Run:** code · Why: claim must use its pinned guide.
BACKLOG
    cat >"$claim_repo/docs/agent/MODEL_GUIDE.md" <<'GUIDE'
<!-- profiles:start -->
| code | Features | Model A | high | Model B · medium | Model C · high |
<!-- profiles:end -->
GUIDE
    : >"$claim_repo/docs/implementation/status/.keep"
    "$real_git" init -q --bare "$tmp/claim-origin"
    "$real_git" init -q -b main "$claim_repo"
    cd "$claim_repo"
    "$real_git" remote add origin "$tmp/claim-origin"
    "$real_git" add .
    "$real_git" -c user.name=Fixture -c user.email=fixture@example.invalid commit -qm base
    pinned="$("$real_git" rev-parse HEAD)"
    "$real_git" push -q origin main
    printf '%s\n' 'This checkout deliberately lacks a valid profile table.' >docs/agent/MODEL_GUIDE.md
    "$real_git" add docs/agent/MODEL_GUIDE.md
    "$real_git" -c user.name=Fixture -c user.email=fixture@example.invalid commit -qm advance
    advanced="$("$real_git" rev-parse HEAD)"
    cat >"$tmp/fake-bin/git" <<'GIT'
#!/usr/bin/env bash
case "$1" in
archive)
  "$REAL_GIT" "$@" || exit
  "$REAL_GIT" update-ref refs/remotes/origin/main "$ADVANCED_SHA"
  ;;
switch)
  # The exact base is at the end of the invocation. No switch, push, or draft.
  printf '%s\n' "${@: -1}" >"$SWITCH_BASE"
  exit 79
  ;;
*) exec "$REAL_GIT" "$@" ;;
esac
GIT
    printf '#!/usr/bin/env bash\nexit 0\n' >"$tmp/fake-bin/gh"
    chmod +x "$tmp/fake-bin/"*
    rc=0
    env -u OPEN_PRS_TEXT -u SKIP_GH -u BACKLOG_FILE -u STATUS_DIR \
      REAL_GIT="$real_git" ADVANCED_SHA="$advanced" SWITCH_BASE="$tmp/switch-base" \
      PATH="$tmp/fake-bin:$PATH" bash scripts/backlog-item.sh --claim TV-900 || rc=$?
    [[ "$rc" == 79 && "$(<"$tmp/switch-base")" == "$pinned" ]]
    [[ "$("$real_git" rev-parse origin/main)" == "$advanced" ]]
    [[ -z "$("$real_git" status --porcelain)" ]]
)

# Sprint policy: auto-select only in scope; direct claims retain existing rules.
(
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/status"
cat >"$tmp/tickets.md" <<'EOT'
### TV-990 - Unrelated high-priority feature
**PLANNED** · Med · S · P0 · Depends: none · Lanes: feature/unrelated
- **Run:** code · Why: fixture.

### TV-991 - Sprint focus feature
**PLANNED** · Med · S · P1 · Depends: none · Lanes: feature/focus
- **Run:** code · Why: fixture.
EOT
export SKIP_GH=1 OPEN_PRS_TEXT='' STATUS_DIR="$tmp/status" BACKLOG_FILE="$tmp/backlog.md"
dispatch() { bash "$root/scripts/backlog-item.sh" "$@"; }
cp "$tmp/tickets.md" "$BACKLOG_FILE"
[[ "$(dispatch --next med)" == *TV-990* ]]
{ echo '<!-- active-sprint-next: TV-991 -->'; cat "$tmp/tickets.md"; } >"$BACKLOG_FILE"
[[ "$(dispatch --next med)" == *TV-991* ]]
wave="$(dispatch --wave med)"
[[ "$wave" == "TV-991 "* && "$wave" != *$'\n'* ]]
[[ "$(dispatch --ready med)" == *TV-990* ]]
dispatch --claimable TV-990
if OPEN_PRS_TEXT='#42 example (TV-991)' dispatch --next med >"$tmp/blocked" 2>&1; then
    echo 'Must not fall back outside the sprint'; exit 1
fi
grep -Fq 'No ready unclaimed tickets for med in the active sprint' "$tmp/blocked"
[[ -z "$(OPEN_PRS_TEXT='#42 example (TV-991)' dispatch --wave med)" ]]
for invalid in '<!-- active-sprint-next: TV-999 -->' '<!-- active-sprint-next: TV-991, TV-991 -->' '<!-- active-sprint-next: -->'; do
    { echo "$invalid"; cat "$tmp/tickets.md"; } >"$BACKLOG_FILE"
    if dispatch --doctor >"$tmp/blocked" 2>&1; then echo 'Invalid sprint list accepted'; exit 1; else [[ "$?" == 2 ]]; fi
    grep -Fq 'Invalid active sprint ticket list' "$tmp/blocked"
done
printf 'Sprint dispatch tests passed\n'
)
# Execution profiles, capabilities and sprint union.
(
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/status"
cat >"$tmp/guide.md" <<'EOG'
<!-- profiles:start -->
| Profile | Use for | Primary | Effort | Economical alternative | Stronger fallback |
|---|---|---|---|---|---|
| code | Features | Model A | high | Model B · medium | Model C · medium |
| research | Sourced facts | Model D | medium | Model A · high | Model C · high |
<!-- profiles:end -->
EOG
cat >"$tmp/tickets.md" <<'EOT'
### TV-980 - Research ticket
**PLANNED** · Med · S · P0 · Depends: none · Lanes: research/a
- **Run:** research · Needs: web · Why: needs cited sources.

### TV-981 - Code ticket
**PLANNED** · Med · S · P1 · Depends: none · Lanes: code/b
- **Run:** code · Model: Model X medium · Why: pinned contract.

### TV-982 - Unprofiled ticket
**PLANNED** · Med · S · P0 · Depends: none · Lanes: code/c
EOT
export SKIP_GH=1 OPEN_PRS_TEXT='' STATUS_DIR="$tmp/status" BACKLOG_FILE="$tmp/backlog.md" MODEL_GUIDE_FILE="$tmp/guide.md"
dispatch() { bash "$root/scripts/backlog-item.sh" "$@"; }
cp "$tmp/tickets.md" "$BACKLOG_FILE"
[[ "$(dispatch TV-980)" == *'*(Run: research → Model D · medium; economical: Model A · high; stronger fallback: Model C · high; needs: web)*'* ]]
[[ "$(dispatch TV-981)" == *'*(Run: code → Model X medium; economical: Model B · medium;'* ]]
[[ "$(dispatch TV-982)" == *'Run: none declared'* ]]
# Unprofiled tickets stay visible in the inventory but are never auto-dispatched.
[[ "$(dispatch --ready med)" == *'TV-982 - Unprofiled ticket [med · S · lane:code/c · run:none]'* ]]
[[ "$(dispatch --next med | head -n1)" == '### TV-980 - Research ticket' ]]
[[ "$(dispatch --wave med)" != *TV-982* ]]
dispatch --doctor | grep -Fq 'warning PLANNED without Run: (automatic dispatch skips): TV-982'
# Capabilities hide work the agent cannot finish, for selection and claims alike.
[[ "$(TRIPVENTORY_CAPS=vision dispatch --next med | head -n1)" == '### TV-981 - Code ticket' ]]
[[ "$(TRIPVENTORY_CAPS=web,vision dispatch --next med | head -n1)" == '### TV-980 - Research ticket' ]]
[[ "$(TRIPVENTORY_CAPS= dispatch --wave med)" == 'TV-981 [med · S · lane:code/b · run:code] - Code ticket' ]]
if TRIPVENTORY_CAPS=vision dispatch --claimable TV-980 2>"$tmp/err"; then echo 'claim ignored needs'; exit 1; else [[ "$?" == 4 ]]; fi
grep -Fq 'TV-980 needs web' "$tmp/err"
TRIPVENTORY_CAPS=web dispatch --claimable TV-980
TRIPVENTORY_CAPS=vision dispatch --doctor | grep -Fq 'capabilities vision hide: TV-980'
# Malformed execution lines fail the doctor.
for bad in '- **Run:** wizard · Why: x.' '- **Run:** code · Needs: telepathy · Why: x.' '- **Run:** code · Needs: web' \
    '- **Run:** code · Model: Model X · Why: x.' '- **Run:** code · Cost: low · Why: x.'; do
  { cat "$tmp/tickets.md"; printf '\n### TV-983 - Bad\n**PLANNED** · Low · XS · Depends: none\n%s\n' "$bad"; } >"$BACKLOG_FILE"
  if dispatch --doctor >"$tmp/err" 2>&1; then echo "accepted: $bad"; exit 1; else [[ "$?" == 2 ]]; fi
  grep -q '^TV-983: ' "$tmp/err"
done
expect_rejected() {
  local expected="$1" rc=0
  shift
  dispatch "$@" >"$tmp/err" 2>&1 || rc=$?
  [[ "$rc" == "$expected" ]] || { cat "$tmp/err"; echo "unexpected status $rc: $*"; exit 1; }
}
cp "$tmp/tickets.md" "$BACKLOG_FILE"
sed '/<!-- profiles:end -->/i\
| code | Duplicate code | Other | high | B | C |' "$tmp/guide.md" >"$tmp/duplicate.md"
sed 's/| Model A | high |/| Model A | invalid-effort |/' "$tmp/guide.md" >"$tmp/bad-effort.md"
for guide in "$tmp/missing.md" "$tmp/duplicate.md" "$tmp/bad-effort.md"; do
  MODEL_GUIDE_FILE="$guide" expect_rejected 2 --doctor
  MODEL_GUIDE_FILE="$guide" expect_rejected 2 --next med
  MODEL_GUIDE_FILE="$guide" expect_rejected 2 --wave med
  MODEL_GUIDE_FILE="$guide" expect_rejected 4 --claimable TV-980
  [[ "$(MODEL_GUIDE_FILE="$guide" dispatch --ready med)" == *'run:invalid'* ]]
done
sed 's/Needs: web · Why:/Needs: web · Needs: none · Why:/' "$tmp/tickets.md" >"$BACKLOG_FILE"
expect_rejected 2 --doctor
TRIPVENTORY_CAPS= expect_rejected 4 --claimable TV-980
[[ "$(TRIPVENTORY_CAPS= dispatch --next med | head -n1)" == '### TV-981 - Code ticket' ]]
[[ "$(TRIPVENTORY_CAPS= dispatch --wave med)" != *TV-980* ]]
# Ledger/status stays separate: no Run profile is required for an explicit legacy claim.
dispatch --claimable TV-982
# Several sprint markers form one union; a ticket may appear in only one of them.
{ echo '<!-- active-sprint-next: TV-981 -->'; echo '<!-- active-sprint-next: TV-982 -->'; cat "$tmp/tickets.md"; } >"$BACKLOG_FILE"
[[ "$(dispatch --next med | head -n1)" == '### TV-981 - Code ticket' ]]
{ echo '<!-- active-sprint-next: TV-981 -->'; echo '<!-- active-sprint-next: TV-981 -->'; cat "$tmp/tickets.md"; } >"$BACKLOG_FILE"
if dispatch --doctor >"$tmp/err" 2>&1; then echo 'duplicate sprint accepted'; exit 1; else [[ "$?" == 2 ]]; fi
# Current model labels normalize to allowlisted public IDs.
cp "$tmp/tickets.md" "$BACKLOG_FILE"
metadata="$(TRIPVENTORY_CLAIM_MODEL='Claude Opus 5.5' TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-981)"
[[ "$metadata" == *'- model: `claude-opus-5-5`'* ]]
metadata="$(TRIPVENTORY_CLAIM_MODEL='gpt-6-luna' dispatch --claim-metadata TV-981)"
[[ "$metadata" == *'- model: `gpt-6-luna`'* ]]
printf 'Execution profile tests passed\n'
)
bash "$root/scripts/test-claim-integration.sh"
echo "OK backlog-item self-test passed"

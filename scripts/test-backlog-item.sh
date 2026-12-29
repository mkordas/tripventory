#!/usr/bin/env bash
# Self-test for scripts/backlog-item.sh (per-ticket status override, Depends:, open-PR filtering, tier & lane routing).
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
profiles_pid=
wait_for_profiles() {
  [[ -n "$profiles_pid" ]] || return 0
  local rc=0
  wait "$profiles_pid" || rc=$?
  profiles_pid=
  cat "$tmp/execution-profiles.log" || return 1
  return "$rc"
}
# On an earlier failure, collect the isolated suite before removing its log.
trap 'wait_for_profiles || :; rm -rf "$tmp"' EXIT

mkdir -p "$tmp/status"
cat >"$tmp/backlog.md" <<'EOF'
# Test backlog

## E0 - Test

### TV-100 - Base shared ticket
**PLANNED** · Low · XS · Depends: none
- **Run:** code-low · Why: fixture.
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

### TV-117 - Legacy provenance fixture
**PLANNED** · Med · XS · Depends: TV-104
EOF

run_bl() {
  BACKLOG_FILE="$tmp/backlog.md" STATUS_DIR="$tmp/status" OPEN_PRS_TEXT="${1}" \
    bash "$root/scripts/backlog-item.sh" "${@:2}"
}

# A stale status, merge link or partial SHA cannot create new work.
(
  unset TRIPVENTORY_MODELS TRIPVENTORY_CAPS TRIPVENTORY_LOCAL_MODEL_POLICY
  file="$tmp/status/TV-100.md"
  printf 'Previous delivery #12 merged.\n' >"$file"
  if run_bl '' --claimable TV-100; then exit 1; else [[ "$?" == 4 ]]; fi
  printf '**Status:** PLANNED (reopened)\nPrevious delivery #12 merged.\n' >"$file"
  if run_bl '' --claimable TV-100; then exit 1; else [[ "$?" == 4 ]]; fi
  run_bl '' --explain-tier low | grep -q 'review prior acceptance'
  printf '**Remaining acceptance:** #12 @ abcd — Validate the fixture.\n' >>"$file"
  if run_bl '' --claimable TV-100; then exit 1; else [[ "$?" == 4 ]]; fi
  printf '**Status:** PLANNED\n**Remaining acceptance:** #12 @ %040d — Validate the fixture.\n' 1 >"$file"
  run_bl '' --claimable TV-100
  run_bl '' TV-100 | grep -q 'Validate the fixture'
  if run_bl '#21 active (TV-100)' --claimable TV-100; then exit 1; else [[ "$?" == 4 ]]; fi
  printf '**Dispatch:** Verification only\n' >>"$file"
  run_bl '' --verification low | grep -q '^TV-100 #12 '
  [[ "$(run_bl '' --ready low)" != *TV-100* ]]
  [[ "$(run_bl '' --wave low)" != *TV-100* ]]
  if run_bl '' --next low >/dev/null 2>&1; then exit 1; else [[ "$?" == 1 ]]; fi
  run_bl '' --claimable TV-100
  [[ -z "$(run_bl '#21 active (TV-100)' --verification)" ]]
  rm "$file"
)
# Claim provenance is rendered from the authoritative parser, without GitHub writes. TV-117 has no Run: line,
# so only label rules apply; profiled tickets add the compatibility gate tested further below.
# Fixtures exercise their own model and capability combinations, not any
# caller-owned launcher policy, known or newly introduced.
for inherited in ${!TRIPVENTORY_@}; do unset "$inherited"; done
unset CODEX_THREAD_ID CLAUDECODE CURSOR_AGENT
metadata="$(run_bl "" --claim-metadata TV-117)"
[[ "$(printf '%s\n' "$metadata" | sed '$d')" == '## Claim metadata
- agent: `unknown`
- model: `unknown`
- tier: `med`
- reasoning_effort: `unknown`' ]]
printf '%s\n' "$metadata" | grep -Eq '^- session_id: `tv-claim-[a-f0-9]{32}`$'
[[ "$metadata" != "$(run_bl "" --claim-metadata TV-117)" ]]
metadata="$(TRIPVENTORY_CLAIM_AGENT=codex TRIPVENTORY_CLAIM_MODEL=glm-5.3 \
  TRIPVENTORY_CLAIM_TIER=medium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium run_bl "" --claim-metadata TV-117)"
[[ "$(printf '%s\n' "$metadata" | sed '$d')" == '## Claim metadata
- agent: `codex`
- model: `glm-5.3`
- tier: `med`
- reasoning_effort: `medium`' ]]
if TRIPVENTORY_CLAIM_TIER=high run_bl "" --claim-metadata TV-117; then exit 1; else [ "$?" = 2 ]; fi
if run_bl "" --claim-metadata TV-999; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_AGENT=$'codex\n**Status:** IMPLEMENTED' run_bl "" --claim-metadata TV-117; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_SESSION_ID='private-opaque-session' run_bl "" --claim-metadata TV-117; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_MODEL='https://private.example/path/opaque' run_bl "" --claim-metadata TV-117; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_MODEL='opaque-credential' run_bl "" --claim-metadata TV-117; then exit 1; else [ "$?" = 2 ]; fi

# Direct mode only relaxes optional provenance, not arbitration or private session IDs.
if TRIPVENTORY_CLAIM_TIER=high run_bl "" --claim-metadata TV-117 --direct; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_AGENT=not-a-client run_bl "" --claim-metadata TV-117 --direct; then exit 1; else [ "$?" = 2 ]; fi
if TRIPVENTORY_CLAIM_SESSION_ID=private-session run_bl "" --claim-metadata TV-117 --direct; then exit 1; else [ "$?" = 2 ]; fi
metadata="$(TRIPVENTORY_CLAIM_MODEL='Claude Sonnet 4.6' run_bl "" --claim-metadata TV-117 --direct)"
[[ "$metadata" == *'- model: `claude-sonnet-4-6`'* ]]

# Normalize only known public labels; client markers never identify a model.
metadata="$(TRIPVENTORY_CLAIM_AGENT='Claude Code' TRIPVENTORY_CLAIM_MODEL='Claude Sonnet 4.6' \
  TRIPVENTORY_CLAIM_REASONING_EFFORT='Extra High' run_bl "" --claim-metadata TV-117)"
[[ "$metadata" == *'- agent: `claude-code`'* && "$metadata" == *'- model: `claude-sonnet-4-6`'* && "$metadata" == *'- reasoning_effort: `xhigh`'* ]]
session=12345678-1234-1234-1234-123456789abc
metadata="$(CODEX_THREAD_ID="$session" run_bl "" --claim-metadata TV-117)"
[[ "$metadata" == *'- agent: `codex`'* && "$metadata" == *'- model: `unknown`'* && "$metadata" != *"$session"* ]]
metadata="$(CLAUDECODE=1 run_bl "" --claim-metadata TV-117)"
[[ "$metadata" == *'- agent: `claude-code`'* ]]
metadata="$(CURSOR_AGENT=1 run_bl "" --claim-metadata TV-117)"
[[ "$metadata" == *'- agent: `cursor`'* ]]
metadata="$(CODEX_THREAD_ID="$session" CLAUDECODE=1 run_bl "" --claim-metadata TV-117)"
[[ "$metadata" == *'- agent: `unknown`'* ]]
metadata="$(CODEX_THREAD_ID="$session" TRIPVENTORY_CLAIM_AGENT=cursor run_bl "" --claim-metadata TV-117)"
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
- **Run:** code-low · Why: fixture.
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
[[ "$(TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high run_bl '' --claim-metadata TV-115)" == *'- tier: `med`'* ]]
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
# An implemented direct prerequisite does not waive its own release gate.
cat >>"$tmp/backlog.md" <<'EOT'
### TV-131 - Nested release proof
**PLANNED** · Low · XS · Depends: none

### TV-132 - Completed direct prerequisite
**IMPLEMENTED** · Low · XS · Depends: none · ReleaseRequires: TV-131

### TV-133 - Release whose direct gate is a hard dependency
**PLANNED** · Low · XS · Depends: TV-132
EOT
unavailable 4 '' --release-ready TV-133
printf '**Status:** IMPLEMENTED\n' >"$tmp/status/TV-131.md"
run_bl '' --release-ready TV-133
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
    cp "$root/scripts/backlog-item.sh" "$root/scripts/next-packet.py" "$claim_repo/scripts/"
    cat >"$claim_repo/docs/implementation/NEXT_BACKLOG.md" <<'BACKLOG'
### TV-900 - Claim base fixture
**PLANNED** · Med · S
- **Run:** code · Why: claim must use its pinned guide.
BACKLOG
    cat >"$claim_repo/docs/agent/MODEL_GUIDE.md" <<'GUIDE'
<!-- models:start -->
| Model A | `glm-5.3` | no | medium, high | 1 / 1 | text-only |
| Model B | `gpt-6-luna` | yes | medium, high | 1 / 1 | fixture |
| Model C | `gpt-6.2-sol` | yes | medium, high | 1 / 1 | fixture |
<!-- models:end -->
<!-- profiles:start -->
| code | Features | — | Model A | high | Model B · medium | Model C · high |
<!-- profiles:end -->
GUIDE
    printf '**Status:** PLANNED\n**Remaining acceptance:** #123 @ %040d — Check outstanding rendering.\n' 1 >"$claim_repo/docs/implementation/status/TV-900.md"
    "$real_git" init -q --bare "$tmp/claim-origin"
    "$real_git" init -q -b main "$claim_repo"
    cd "$claim_repo"
    "$real_git" remote add origin "$tmp/claim-origin"
    "$real_git" add .
    "$real_git" -c user.name=Fixture -c user.email=fixture@example.invalid commit -qm base
    pinned="$("$real_git" rev-parse HEAD)"
    "$real_git" push -q origin main
    old=tv-900-claim-base-fixture
    "$real_git" branch "$old" "$pinned"
    "$real_git" branch "$old-resume-${pinned:0:8}" "$pinned"
    printf '%s\n' 'This checkout deliberately lacks a valid profile table.' >docs/agent/MODEL_GUIDE.md
    "$real_git" add docs/agent/MODEL_GUIDE.md
    "$real_git" -c user.name=Fixture -c user.email=fixture@example.invalid commit -qm advance
    advanced="$("$real_git" rev-parse HEAD)"
    cat >"$tmp/fake-bin/git" <<'GIT'
#!/usr/bin/env bash
# The test transport is a throwaway local bare repo; emulate the canonical URL
# for its identity probe only. All other operations still use real local Git.
if [[ "$1" == -C && "$3" == remote && "$4" == get-url ]]; then
  if [[ "$5" == --push ]]; then
    printf '%s\n' "${PUSH_ORIGIN_FIXTURE:-https://github.com/mkordas/tripventory.git}"
  else
    printf '%s\n' "${FETCH_ORIGIN_FIXTURE:-https://github.com/mkordas/tripventory.git}"
  fi
  exit 0
fi
if [[ "${ASSERT_NO_NETWORK:-0}" == 1 ]]; then
  printf 'unexpected git action\n' >>"$NETWORK_CALLS"
  exit 91
fi
case "$1" in
archive)
  "$REAL_GIT" "$@" || exit
  "$REAL_GIT" update-ref refs/remotes/origin/main "$ADVANCED_SHA"
  ;;
switch)
  printf '%s\n' "${@: -2:1}" >"$SWITCH_BASE.branch"
  # The exact base is at the end of the invocation. No switch, push, or draft.
  printf '%s\n' "${@: -1}" >"$SWITCH_BASE"
  exit 79
  ;;
*) exec "$REAL_GIT" "$@" ;;
esac
GIT
    cat >"$tmp/fake-bin/gh" <<'GH'
#!/usr/bin/env bash
[[ "$GH_HOST" == github.com && "$GH_REPO" == github.com/mkordas/tripventory &&
   "$GITHUB_REPOSITORY" == mkordas/tripventory ]] || exit 92
if [[ "${ASSERT_NO_NETWORK:-0}" == 1 ]]; then
  printf 'unexpected gh action\n' >>"$NETWORK_CALLS"
  exit 91
fi
exit 0
GH
    chmod +x "$tmp/fake-bin/"*
    : >"$tmp/identity-network"
    for mode in --claim --claim-direct; do
      for side in FETCH_ORIGIN_FIXTURE PUSH_ORIGIN_FIXTURE; do
        rc=0
        env -u OPEN_PRS_TEXT -u SKIP_GH -u BACKLOG_FILE -u STATUS_DIR \
          REAL_GIT="$real_git" ASSERT_NO_NETWORK=1 NETWORK_CALLS="$tmp/identity-network" \
          "$side=https://FIXTURE_SECRET@github.com/other/tripventory.git" \
          TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high \
          PATH="$tmp/fake-bin:$PATH" bash -x scripts/backlog-item.sh "$mode" TV-900 \
          >"$tmp/identity-out" 2>"$tmp/identity-err" || rc=$?
        [[ "$rc" == 3 && ! -s "$tmp/identity-network" && ! -s "$tmp/identity-out" ]]
        grep -Fq 'Claim requires canonical Tripventory fetch and push origin' "$tmp/identity-err"
        ! grep -Fq 'FIXTURE_SECRET' "$tmp/identity-err"
      done
    done
    rc=0
    env -u OPEN_PRS_TEXT -u SKIP_GH -u BACKLOG_FILE -u STATUS_DIR \
      REAL_GIT="$real_git" ADVANCED_SHA="$advanced" SWITCH_BASE="$tmp/switch-base" \
      GH_HOST=foreign.example GH_REPO=other/repo GITHUB_REPOSITORY=other/repo \
      TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high \
      PATH="$tmp/fake-bin:$PATH" bash scripts/backlog-item.sh --claim TV-900 || rc=$?
    [[ "$rc" == 79 && "$(<"$tmp/switch-base")" == "$pinned" ]]
    [[ "$(<"$tmp/switch-base.branch")" == "$old-resume-${pinned:0:8}-2" ]]
    [[ "$("$real_git" rev-parse "$old")" == "$pinned" ]]
    [[ "$("$real_git" rev-parse "$old-resume-${pinned:0:8}")" == "$pinned" ]]
    [[ "$("$real_git" rev-parse origin/main)" == "$advanced" ]]
    [[ -z "$("$real_git" status --porcelain)" ]]
)

# A refused direct claim writes nothing: no branch, commit, push, status file or draft PR.
(
    real_git="$(command -v git)"
    refuse_repo="$tmp/refuse-repo"
    mkdir -p "$refuse_repo/scripts" "$refuse_repo/docs/implementation/status" "$refuse_repo/docs/agent" "$tmp/refuse-bin"
    cp "$root/scripts/backlog-item.sh" "$root/scripts/next-packet.py" "$refuse_repo/scripts/"
    printf '%s\n' '### TV-900 - Refused claim fixture' '**PLANNED** · Med · S' \
      '- **Run:** code · Why: only the recommended models may claim.' >"$refuse_repo/docs/implementation/NEXT_BACKLOG.md"
    cat >"$refuse_repo/docs/agent/MODEL_GUIDE.md" <<'GUIDE'
<!-- models:start -->
| Model A | `glm-5.3` | no | medium, high | 1 / 1 | text-only |
| Model B | `gpt-6-luna` | yes | medium, high | 1 / 1 | fixture |
| Model C | `gpt-6.2-sol` | yes | medium, high | 1 / 1 | fixture |
<!-- models:end -->
<!-- profiles:start -->
| code | Features | — | Model A | high | Model B · medium | Model C · high |
<!-- profiles:end -->
GUIDE
    : >"$refuse_repo/docs/implementation/status/.keep"
    "$real_git" init -q --bare "$tmp/refuse-origin"
    "$real_git" init -q -b main "$refuse_repo"
    cd "$refuse_repo"
    "$real_git" remote add origin "$tmp/refuse-origin"
    "$real_git" add .
    "$real_git" -c user.name=Fixture -c user.email=fixture@example.invalid commit -qm base
    "$real_git" push -q origin main
    head_before="$("$real_git" rev-parse HEAD)"
    cat >"$tmp/refuse-bin/git" <<'GIT'
#!/usr/bin/env bash
# The test transport is a throwaway local bare repo; emulate the canonical URL
# for its identity probe only. All other operations still use real local Git.
if [[ "$1" == -C && "$3" == remote && "$4" == get-url ]]; then
  printf '%s\n' 'https://github.com/mkordas/tripventory.git'
  exit 0
fi
case "$1" in
switch|checkout|commit|push|branch|worktree|update-ref|tag|reset|merge) printf 'git %s\n' "$*" >>"$WRITES" ;;
esac
exec "$REAL_GIT" "$@"
GIT
    printf '#!/usr/bin/env bash\nprintf "gh %%s\\n" "$*" >>"$GH_CALLS"\nexit 0\n' >"$tmp/refuse-bin/gh"
    chmod +x "$tmp/refuse-bin/"*
    : >"$tmp/refuse-writes"; : >"$tmp/refuse-gh"
    rc=0
    env -u OPEN_PRS_TEXT -u SKIP_GH -u BACKLOG_FILE -u STATUS_DIR \
      REAL_GIT="$real_git" WRITES="$tmp/refuse-writes" GH_CALLS="$tmp/refuse-gh" \
      TRIPVENTORY_CLAIM_MODEL=gpt-6.2-sol TRIPVENTORY_CLAIM_REASONING_EFFORT=high \
      PATH="$tmp/refuse-bin:$PATH" bash scripts/backlog-item.sh --claim-direct TV-900 >/dev/null 2>"$tmp/refuse-err" || rc=$?
    [[ "$rc" == 4 ]] || { cat "$tmp/refuse-err"; echo "refused direct claim: expected 4, got $rc"; exit 1; }
    grep -Fq 'not recommended for a fresh claim' "$tmp/refuse-err"
    [[ ! -s "$tmp/refuse-writes" ]] || { cat "$tmp/refuse-writes"; echo "refused claim ran a write command"; exit 1; }
    ! grep -Eq -- '-X (POST|PATCH|PUT)|--method|pr create' "$tmp/refuse-gh"
    [[ "$("$real_git" rev-parse HEAD)" == "$head_before" ]]
    [[ -z "$("$real_git" status --porcelain)" ]]
    [[ "$("$real_git" ls-remote --heads origin | wc -l)" -eq 1 ]]
    [[ ! -e docs/implementation/status/TV-900.md ]]
)

# Sprint policy: priority, not a claim gate; direct claims retain existing rules.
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
[[ "$wave" == "TV-991 "* && "$wave" == *$'\nTV-990 '* ]]
[[ "$(dispatch --ready med)" == *TV-990* ]]
dispatch --claimable TV-990
[[ "$(OPEN_PRS_TEXT='#42 example (TV-991)' dispatch --next med)" == *TV-990* ]]
[[ "$(OPEN_PRS_TEXT='#42 example (TV-991)' dispatch --wave med)" == "TV-990 "* ]]
# A non-sprint candidate sharing a sprint lane cannot displace it in a wave.
cat >>"$BACKLOG_FILE" <<'EOT'
### TV-992 - Competing non-sprint feature
**PLANNED** · Med · S · P0 · Depends: none · Lanes: feature/focus
- **Run:** code · Why: fixture.

### TV-993 - Deferred ticket
**DEFERRED** · Med · S · P0 · Depends: none · Lanes: feature/deferred
- **Run:** code · Why: fixture.

### TV-994 - Missing dependency
**PLANNED** · Med · S · P0 · Depends: TV-993 · Lanes: feature/dependent
- **Run:** code · Why: fixture.
EOT
wave="$(dispatch --wave med)"
[[ "$wave" == "TV-991 "* && "$wave" == *$'\nTV-990 '* && "$wave" != *TV-992* && "$wave" != *TV-993* && "$wave" != *TV-994* ]]
# When all dispatchable lanes are busy, there truly is no fallback.
if OPEN_PRS_TEXT=$'#42 example (TV-991)\n#43 example (TV-990)' dispatch --next med >"$tmp/blocked" 2>&1; then
    echo 'No eligible ticket should remain'; exit 1
fi
grep -Fq 'No ready unclaimed tickets for med.' "$tmp/blocked"
[[ -z "$(OPEN_PRS_TEXT=$'#42 example (TV-991)\n#43 example (TV-990)' dispatch --wave med)" ]]

# Optional P2 development is dispatchable, but does not displace higher-priority
# eligible work. Even the direct claim path must respect real dependencies.
cat >"$BACKLOG_FILE" <<'EOT'
<!-- active-sprint-next: TV-991 -->
### TV-991 - Sprint work
**PLANNED** · Med · S · P1 · Depends: none · Lanes: feature/sprint
- **Run:** code · Why: fixture.

### TV-990 - Higher priority outside sprint
**PLANNED** · Med · S · P0 · Depends: none · Lanes: feature/high
- **Run:** code · Why: fixture.

### TV-993 - Optional development
**PLANNED** · Med · S · P2 · Depends: none · Lanes: feature/optional
- **Run:** code · Why: fixture.

### TV-994 - Optional work with real dependency
**PLANNED** · Med · S · P2 · Depends: TV-993 · Lanes: feature/dependent
- **Run:** code · Why: fixture.
EOT
[[ "$(dispatch --next med)" == *TV-991* ]]
[[ "$(OPEN_PRS_TEXT='#42 example (TV-991)' dispatch --next med)" == *TV-990* ]]
[[ "$(OPEN_PRS_TEXT=$'#42 example (TV-991)\n#43 example (TV-990)' dispatch --next med)" == *TV-993* ]]
dispatch --claimable TV-993
if dispatch --claimable TV-994; then
    echo 'Optional ticket bypassed its dependency'; exit 1
fi

# Sprint capacity wins even when two narrower non-sprint tickets could yield a larger wave.
cat >"$BACKLOG_FILE" <<'EOT'
<!-- active-sprint-next: TV-995 -->
### TV-995 - Sprint spanning two lanes
**PLANNED** · Med · S · P1 · Depends: none · Lanes: feature/a, feature/b
- **Run:** code · Why: fixture.

### TV-996 - Non-sprint A
**PLANNED** · Med · S · P0 · Depends: none · Lanes: feature/a
- **Run:** code · Why: fixture.

### TV-997 - Non-sprint B
**PLANNED** · Med · S · P0 · Depends: none · Lanes: feature/b
- **Run:** code · Why: fixture.

### TV-998 - Disjoint non-sprint C
**PLANNED** · Med · S · P0 · Depends: none · Lanes: feature/c
- **Run:** code · Why: fixture.
EOT
wave="$(dispatch --wave med)"
[[ "$wave" == "TV-995 "* && "$wave" == *$'\nTV-998 '* && "$wave" != *TV-996* && "$wave" != *TV-997* ]]
[[ "$(dispatch --next med)" == *TV-995* ]]
# If the sprint claim occupies both lanes, C remains eligible.
[[ "$(OPEN_PRS_TEXT='#42 example (TV-995)' dispatch --wave med)" == "TV-998 "* ]]
for invalid in '<!-- active-sprint-next: TV-999 -->' '<!-- active-sprint-next: TV-991, TV-991 -->' '<!-- active-sprint-next: -->'; do
    { echo "$invalid"; cat "$tmp/tickets.md"; } >"$BACKLOG_FILE"
    if dispatch --doctor >"$tmp/blocked" 2>&1; then echo 'Invalid sprint list accepted'; exit 1; else [[ "$?" == 2 ]]; fi
    grep -Fq 'Invalid active sprint ticket list' "$tmp/blocked"
done
printf 'Sprint dispatch tests passed\n'
)
# Execution profiles, capabilities and sprint union. Its own temporary
# fixtures are independent of the claim and status suites below.
(
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/status"
cat >"$tmp/guide.md" <<'EOG'
<!-- models:start -->
| Model | Claim ID | Vision | Efforts | Price in/out | Notes |
|---|---|---|---|---|---|
| Model A | `glm-5.3` | no | medium, high | 1 / 1 | text-only |
| Model B | `gpt-6-luna` | yes | medium, high | 1 / 1 | fixture |
| Model C | `gpt-6.2-sol` | yes | low, medium, high | 1 / 1 | fixture |
| Model D | `claude-sonnet-5-5` | yes | medium, high | 1 / 1 | fixture |
| Model X | `gemini-4-hydrogen` | yes | medium | 1 / 1 | fixture |
<!-- models:end -->
<!-- profiles:start -->
| Profile | Use for | Requires | Primary | Effort | Economical alternative | Stronger fallback |
|---|---|---|---|---|---|---|
| code | Features | — | Model A | high | Model B · medium | Model C · medium |
| research | Sourced facts | web | Model D | medium | Model A · high | Model C · high |
| code-low | Bounded moves | — | Model A | medium | Model B · medium | Model C · medium |
| ui | Screens | vision | Model D | medium | Model X · medium | Model C · high |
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
[[ "$(dispatch TV-980)" == *'*(Run: research → Model D · medium; stronger fallback after claim only: Model C · high; needs: web)*'* ]]
[[ "$(dispatch TV-981)" == *'*(Run: code → Model X · medium; Model B · medium;'* ]]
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
# Idle output lists only unclaimed PLANNED work. Explicit diagnostics retain recovery details.
(
  cat >>"$BACKLOG_FILE" <<'EOT'
### TV-983 - Dependent Code
**PLANNED** · Med · S · P1 · Depends: TV-980 · Lanes: research/a
- **Run:** code · Why: pending dependency.
### TV-984 - Deferred feature
**DEFERRED** · Med · S · P1 · Depends: none · Lanes: deferred/a
- **Run:** code · Why: deliberately deferred.
### TV-985 - Other tier
**PLANNED** · Low · S · P1 · Depends: none · Lanes: code/low
- **Run:** code-low · Why: other tier.
### TV-986 - Busy nested lane
**PLANNED** · Med · S · P1 · Depends: none · ReleaseRequires: TV-980 · Lanes: code/b/details
- **Run:** code · Why: nested lane and later gate.
EOT
  export TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CAPS=none TRIPVENTORY_FIXED_EFFORT=medium
  export OPEN_PRS_TEXT='#42 example (TV-981)'
  if dispatch --next med >"$tmp/explain.out" 2>"$tmp/explain.err"; then echo 'FAIL empty diagnostic selected a ticket'; exit 1; else [[ "$?" = 1 ]]; fi
  [[ ! -s "$tmp/explain.out" ]]
  grep -Fq 'No ready unclaimed tickets for med.' "$tmp/explain.err"
  grep -Fq 'MED unclaimed planned tickets: 4' "$tmp/explain.err"
  if grep -Eq 'TV-981|TV-984' "$tmp/explain.err"; then echo 'FAIL idle list included reserved or deferred work'; exit 1; fi
  grep -Fq 'Ready: 0; reasons overlap:' "$tmp/explain.err"
  grep -Fq 'missing capabilities:' "$tmp/explain.err"
  grep -Fq 'Top dependency blockers' "$tmp/explain.err"
  grep -Fq 'Full diagnostics:' "$tmp/explain.err"
  [[ "$(wc -l < "$tmp/explain.err")" -lt 30 ]]
  ! grep -Fq 'Fresh-claim models' "$tmp/explain.err"
  # Explicit diagnostics retain every detail, without a second live query
  # in the idle invocation.
  dispatch --explain-tier med >"$tmp/explain.err"
  grep -Fq 'TV-980 — Research ticket' "$tmp/explain.err"
  grep -Fq 'missing capabilities: web' "$tmp/explain.err"
  grep -Fq 'no compatible routed model/effort' "$tmp/explain.err"
  grep -Fq 'claude-sonnet-5-5 medium (primary)' "$tmp/explain.err"
  grep -Fq 'already claimed: TV-981 (#42)' "$tmp/explain.err"
  grep -Fq 'gemini-4-hydrogen medium (override)' "$tmp/explain.err"
  grep -Fq 'missing/invalid Run profile' "$tmp/explain.err"
  grep -Fq 'dependencies: TV-980 [PLANNED]' "$tmp/explain.err"
  grep -Fq 'backlog state DEFERRED' "$tmp/explain.err"
  grep -Fq 'write lane busy: TV-981 (#42)' "$tmp/explain.err"
  grep -Fq 'Later release gate (does not block claim): TV-980' "$tmp/explain.err"
  ! grep -Fq 'TV-985' "$tmp/explain.err"
  dispatch --explain-tier med >"$tmp/explain-explicit"
  grep -Fq 'MED unfinished tickets: 6' "$tmp/explain-explicit"
)
cp "$tmp/tickets.md" "$BACKLOG_FILE"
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
| code | Duplicate code | — | Model A | high | Model B · medium | Model C · medium |' "$tmp/guide.md" >"$tmp/duplicate.md"
sed 's/| Model A | high |/| Model A | invalid-effort |/' "$tmp/guide.md" >"$tmp/bad-effort.md"
# A second table, a blank cell or a short row is never read as a valid guide.
{ cat "$tmp/guide.md"; sed -n '/<!-- profiles:start -->/,/<!-- profiles:end -->/p' "$tmp/guide.md"; } >"$tmp/two-tables.md"
sed 's/| code | Features | — |/| code | | — |/' "$tmp/guide.md" >"$tmp/blank-cell.md"
sed 's/| Model B | `gpt-6-luna` | yes | medium, high | 1 \/ 1 | fixture |/| Model B | `gpt-6-luna` | yes | medium, high | 1 \/ 1 |/' \
  "$tmp/guide.md" >"$tmp/short-row.md"
for guide in "$tmp/missing.md" "$tmp/duplicate.md" "$tmp/bad-effort.md" "$tmp/two-tables.md" "$tmp/blank-cell.md" \
    "$tmp/short-row.md"; do
  cmp -s "$guide" "$tmp/guide.md" && { echo "fixture unchanged: $guide"; exit 1; }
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
# Current model labels normalize to allowlisted public IDs, Gemini included, for pinned and direct claims.
cp "$tmp/tickets.md" "$BACKLOG_FILE"
TRIPVENTORY_CLAIM_MODEL='Claude Opus 5.5' TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-982 >/dev/null 2>"$tmp/cost"
grep -q COST_WARNING "$tmp/cost"
metadata="$(TRIPVENTORY_CLAIM_MODEL='gpt-6-luna' dispatch --claim-metadata TV-982)"
[[ "$metadata" == *'- model: `gpt-6-luna`'* ]]
for label in 'Gemini 4 Hydrogen:gemini-4-hydrogen' 'gemini-neon:gemini-4-neon' \
    'gpt-6.3-astra:gpt-6.3-astra'; do
  for mode in '' --direct; do
    metadata="$(TRIPVENTORY_CLAIM_AGENT=gemini TRIPVENTORY_CLAIM_MODEL="${label%%:*}" dispatch --claim-metadata TV-982 $mode 2>"$tmp/err")"
    [[ "$metadata" == *'- model: `'"${label##*:}"'`'* && "$metadata" == *'- agent: `gemini-cli`'* ]]
    if [[ "$label" == gpt-6.3-astra:* ]]; then grep -q COST_WARNING "$tmp/err"; else [[ ! -s "$tmp/err" ]]; fi
  done
done
# Malformed capability declarations stop every command, and a claim before any Git work.
mkdir "$tmp/bin"
printf '#!/bin/sh\necho "git $*" >> "%s/git-calls"\nexit 99\n' "$tmp" >"$tmp/bin/git"
chmod +x "$tmp/bin/git"
for caps in visoin 'web,,render' 'web,web' 'web vision'; do
  for command in --next --check-env '--claimable TV-981' '--claim-direct TV-981' '--claim TV-981'; do
    if TRIPVENTORY_CAPS="$caps" PATH="$tmp/bin:$PATH" dispatch $command >/dev/null 2>"$tmp/err"; then
      echo "accepted caps $caps for $command"; exit 1
    else
      [[ "$?" == 2 ]]
    fi
    grep -Fq 'Invalid TRIPVENTORY_CAPS' "$tmp/err"
  done
done
[[ ! -e "$tmp/git-calls" ]]
TRIPVENTORY_CAPS=' Web , Render ' dispatch --check-env
TRIPVENTORY_CAPS=none dispatch --check-env
# Model declarations: unknown, duplicate or empty IDs fail; vision needs a model that has it.
for models in 'gemini-4-carbon' 'gpt-9' 'glm-5.3,glm-5.3' '' 'glm-5.3,'; do
  if TRIPVENTORY_MODELS="$models" PATH="$tmp/bin:$PATH" dispatch --claim-direct TV-981 >/dev/null 2>"$tmp/err"; then
    echo "accepted models $models"; exit 1
  else
    [[ "$?" == 2 ]]
  fi
  grep -Fq 'Invalid TRIPVENTORY_MODELS' "$tmp/err"
done
if TRIPVENTORY_CAPS=vision TRIPVENTORY_MODELS=glm-5.3 dispatch --check-env 2>"$tmp/err"; then echo 'text-only vision accepted'; exit 1; fi
grep -Fq 'no model in TRIPVENTORY_MODELS can provide vision' "$tmp/err"
TRIPVENTORY_CAPS=vision TRIPVENTORY_MODELS='glm-5.3,Model X' dispatch --check-env 2>/dev/null && { echo 'display name accepted as claim ID'; exit 1; }
TRIPVENTORY_CAPS=vision TRIPVENTORY_MODELS='glm-5.3,gemini-4-hydrogen' dispatch --check-env
# A model set keeps only tickets that recommend one of its models, and names the slot to launch.
[[ "$(TRIPVENTORY_MODELS=gpt-6-luna dispatch --next med | head -n1)" == '### TV-981 - Code ticket' ]]
if TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CAPS=web dispatch --next med >/dev/null 2>&1; then echo 'GLM researched via economical slot'; exit 1; fi
[[ "$(TRIPVENTORY_MODELS=glm-5.3 dispatch TV-980)" == *'this agent: none of its models is recommended'* ]]
[[ "$(TRIPVENTORY_MODELS=glm-5.3,claude-sonnet-5-5 dispatch --run-model TV-980)" == 'claude-sonnet-5-5 medium' ]]
[[ "$(TRIPVENTORY_MODELS=gemini-4-hydrogen dispatch --run-model TV-981)" == 'gemini-4-hydrogen medium' ]]
# The stronger fallback is never a fresh assignment.
if TRIPVENTORY_MODELS=gpt-6.2-sol dispatch --next med >/dev/null 2>&1; then echo 'fallback-only model selected'; exit 1; fi
if TRIPVENTORY_MODELS=gpt-6.2-sol dispatch --run-model TV-981 >/dev/null 2>&1; then echo 'fallback-only run'; exit 1; else [[ "$?" == 4 ]]; fi
if TRIPVENTORY_MODELS=gpt-6.2-sol dispatch --claimable TV-981 2>"$tmp/err"; then echo 'fallback-only claim'; exit 1; else [[ "$?" == 4 ]]; fi
grep -Fq 'TV-981 recommends none of TRIPVENTORY_MODELS' "$tmp/err"
if TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CLAIM_MODEL=gpt-6-luna dispatch --claim-metadata TV-981 --direct 2>"$tmp/err"; then
  echo 'claim model outside the declared set'; exit 1
fi
grep -Fq 'TRIPVENTORY_CLAIM_MODEL is not one of TRIPVENTORY_MODELS' "$tmp/err"
TRIPVENTORY_MODELS=glm-5.3 dispatch --doctor | grep -Fq 'models glm-5.3 are not recommended for: TV-980,TV-981'
# A planned LOW ticket must not advertise GLM High as its only GLM slot.
{ cat "$tmp/tickets.md"; printf '\n### TV-983 - Wrong effort\n**PLANNED** · Low · XS · P0 · Depends: none\n- **Run:** code · Why: fixture.\n'; } >"$BACKLOG_FILE"
if dispatch --doctor >"$tmp/err" 2>&1; then echo 'LOW high GLM floor accepted'; exit 1; else [[ "$?" == 2 ]]; fi
grep -Fq 'TV-983: LOW cannot require GLM above medium' "$tmp/err"
# Profile requirements become ticket needs: a vision profile is hidden from an agent without vision.
{ cat "$tmp/tickets.md"; printf '\n### TV-984 - Screen\n**PLANNED** · Low · XS · P0 · Depends: none · Lanes: ui/d\n- **Run:** ui · Why: screenshot judgement.\n'; } >"$BACKLOG_FILE"
[[ "$(dispatch --ready low)" == *'TV-984 - Screen [low · XS · lane:ui/d · run:ui(vision)]'* ]]
if TRIPVENTORY_CAPS=render dispatch --next low >/dev/null 2>&1; then echo 'vision profile without vision'; exit 1; fi
[[ "$(TRIPVENTORY_CAPS=render,vision dispatch --next low | head -n1)" == '### TV-984 - Screen' ]]
# A mixed local launcher never lends the visual provider's capabilities to other work.
(
  export TRIPVENTORY_MODELS=glm-5.3,gemini-4-hydrogen TRIPVENTORY_CAPS=vision,render,web
  export TRIPVENTORY_ROUTE_BASE_MODEL=glm-5.3 TRIPVENTORY_ROUTE_VISUAL_MODEL=gemini-4-hydrogen TRIPVENTORY_ROUTE_BASE_CAPS=web
  [[ "$(dispatch --run-model TV-984)" == 'gemini-4-hydrogen medium' ]]
  if dispatch --run-model TV-980 >/dev/null 2>&1; then echo 'GLM accepted web ticket'; exit 1; fi
  # A capable explicitly named alternative is different from leaking visual caps.
  [[ "$(dispatch --run-model TV-981)" == 'gemini-4-hydrogen medium' ]]
  [[ "$(dispatch --run-route TV-981)" == visual ]]
  TRIPVENTORY_ROUTE_BASE_CAPS= dispatch --claimable TV-984
  if TRIPVENTORY_ROUTE_BASE_CAPS= dispatch --claimable TV-980 >/dev/null 2>&1; then echo 'visual web leaked to base model'; exit 1; fi
  if TRIPVENTORY_ROUTE_BASE_CAPS= dispatch --run-model TV-980 >/dev/null 2>&1; then echo 'run-model ignored per-route capabilities'; exit 1; fi
  if TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-984 --direct >/dev/null 2>&1; then echo 'mismatched claim accepted'; exit 1; fi
  TRIPVENTORY_CLAIM_MODEL=gemini-4-hydrogen TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-984 --direct >/dev/null
  printf '\n### TV-985 - Visual research\n**PLANNED** · Low · XS · P0 · Depends: none\n- **Run:** ui · Needs: web-research · Why: discover visual sources.\n' >>"$BACKLOG_FILE"
  if dispatch --run-model TV-985 >/dev/null 2>&1; then echo 'visual research routed to Ultra'; exit 1; fi
  printf '\n### TV-986 - Text only\n**PLANNED** · Med · XS · P0 · Depends: none\n- **Run:** code · Why: bounded text.\n' >>"$BACKLOG_FILE"
  [[ "$(dispatch --run-model TV-986)" == 'glm-5.3 high' ]]
  printf '\n### TV-988 - Bounded extraction\n**PLANNED** · Low · XS · P0 · Depends: none\n- **Run:** code-low · Why: pinned extraction.\n' >>"$BACKLOG_FILE"
  export TRIPVENTORY_FIXED_EFFORT=medium TRIPVENTORY_FIXED_EFFORT_MODEL=glm-5.3
  [[ "$(dispatch --run-model TV-988)" == 'glm-5.3 medium' ]]
  if dispatch --run-model TV-986 >/dev/null 2>&1; then echo 'overrode high floor'; exit 1; fi
  [[ "$(dispatch --run-model TV-984)" == 'gemini-4-hydrogen medium' ]]
  if TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-988 --direct >/dev/null 2>&1; then echo 'overrode low fixed effort'; exit 1; fi
  TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-988 --direct >/dev/null
  unset TRIPVENTORY_FIXED_EFFORT TRIPVENTORY_FIXED_EFFORT_MODEL
  printf '\n### TV-987 - Vision with full discovery\n**PLANNED** · High · XS · P0 · Depends: none\n- **Run:** ui · Model: Model C high · Needs: web-research · Why: original sources.\n' >>"$BACKLOG_FILE"
  export TRIPVENTORY_MODELS=gpt-6.2-sol,gemini-4-hydrogen TRIPVENTORY_ROUTE_BASE_MODEL=gpt-6.2-sol
  export TRIPVENTORY_ROUTE_BASE_CAPS=vision,web-research TRIPVENTORY_CAPS=vision,render,web-research
  [[ "$(dispatch --run-model TV-987)" == 'gpt-6.2-sol high' ]]
  if TRIPVENTORY_ROUTE_BASE_CAPS=vision dispatch --run-model TV-987 >/dev/null 2>&1; then echo 'visual research bypassed declared research capability'; exit 1; fi
  [[ "$(dispatch --run-model TV-984)" == 'gemini-4-hydrogen medium' ]]
)
# Pinned security uses MED Neon Medium; unresolved security uses only the approved
# Neon XHigh slot. Ordinary text and hard field needs stay on their original gates.
(
  export MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md"
  export TRIPVENTORY_MODELS=glm-5.3,gemini-4-neon TRIPVENTORY_CAPS=vision,render,web
  export TRIPVENTORY_ROUTE_BASE_MODEL=glm-5.3 TRIPVENTORY_ROUTE_VISUAL_MODEL=gemini-4-neon TRIPVENTORY_ROUTE_BASE_CAPS=web
  export TRIPVENTORY_FIXED_EFFORT=high TRIPVENTORY_FIXED_EFFORT_MODEL=glm-5.3
  export BACKLOG_FILE="$tmp/security.md"
  cat >"$BACKLOG_FILE" <<'EOT'
### TV-991 - Pinned security contract
**PLANNED** · Med · S · P0 · Depends: none · Lanes: security/pinned
- **Run:** secure-pinned · Why: fixed consent contract with adversarial acceptance.
### TV-992 - Open security judgement
**PLANNED** · Med · S · P0 · Depends: none · Lanes: security/open
- **Run:** secure · Why: unresolved authentication judgement.
### TV-993 - Pinned but source discovery required
**PLANNED** · Med · S · P0 · Depends: none · Lanes: security/research
- **Run:** secure-pinned · Needs: web-research · Why: independently sourced evidence.
### TV-994 - Store preparation without credentials
**PLANNED** · Med · S · P1 · Depends: none · ReleaseRequires: TV-995 · Lanes: release/preparation
- **Run:** ops · Why: independent credential-free work.
### TV-995 - Physical field qualification
**PLANNED** · Med · S · P1 · Depends: TV-994 · Lanes: release/device
- **Run:** ops · Needs: device, owner · Why: actual device and participation are necessary to begin.
EOT
  [[ "$(dispatch --next med | head -n1)" == '### TV-991 - Pinned security contract' ]]
  [[ "$(dispatch --run-model TV-991)" == 'gemini-4-neon medium' ]]
  dispatch --claimable TV-991
  TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-991 --direct >"$tmp/secure-metadata"
  grep -Fxq -- '- model: `gemini-4-neon`' "$tmp/secure-metadata"
  grep -Fxq -- '- reasoning_effort: `medium`' "$tmp/secure-metadata"
  if TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-991 --direct >/dev/null 2>&1; then echo 'wrong security claim model'; exit 1; fi
  if TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=low dispatch --claim-metadata TV-991 --direct >/dev/null 2>&1; then echo 'security accepted below medium'; exit 1; fi
  [[ "$(dispatch --run-model TV-992)" == 'gemini-4-neon xhigh' ]]
  dispatch --claimable TV-992
  TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=xhigh dispatch --claim-metadata TV-992 --direct >/dev/null
  if TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-992 --direct >/dev/null 2>&1; then echo 'open security accepted below xhigh'; exit 1; fi
  for blocked in TV-993 TV-995; do
    if dispatch --claimable "$blocked" >/dev/null 2>&1; then echo "blocked security/evidence ticket claimable: $blocked"; exit 1; fi
  done
  [[ "$(dispatch --run-model TV-994)" == 'glm-5.3 high' ]]
  dispatch --claimable TV-994
  if dispatch --release-ready TV-994 >/dev/null 2>&1; then echo 'release gate bypassed'; exit 1; fi
  printf '**Status:** IMPLEMENTED\n' >"$STATUS_DIR/TV-995.md"
  dispatch --release-ready TV-994
  rm "$STATUS_DIR/TV-995.md"
  [[ "$(OPEN_PRS_TEXT=$'#42 example (TV-991)\n#43 example (TV-992)' dispatch --next med | head -n1)" == '### TV-994 - Store preparation without credentials' ]]
  unset TRIPVENTORY_ROUTE_BASE_MODEL TRIPVENTORY_ROUTE_VISUAL_MODEL TRIPVENTORY_ROUTE_LIGHT_MODEL TRIPVENTORY_ROUTE_RESEARCH_MODEL TRIPVENTORY_ROUTE_BASE_CAPS
  (
    export TRIPVENTORY_MODELS=gpt-6.3-astra TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra
    unset TRIPVENTORY_FIXED_EFFORT TRIPVENTORY_FIXED_EFFORT_MODEL
    for ticket in TV-991 TV-992; do
      [[ "$(dispatch --run-model "$ticket")" == 'gpt-6.3-astra medium' ]]
      for effort in medium high xhigh max; do
        TRIPVENTORY_CLAIM_REASONING_EFFORT="$effort" dispatch --claim-metadata "$ticket" --direct >"$tmp/astra-security-metadata"
        grep -Fxq -- "- reasoning_effort: \`$effort\`" "$tmp/astra-security-metadata"
      done
      TRIPVENTORY_CLAIM_REASONING_EFFORT=X-High dispatch --claim-metadata "$ticket" --direct >"$tmp/astra-security-metadata"
      grep -Fxq -- '- reasoning_effort: `xhigh`' "$tmp/astra-security-metadata"
      if TRIPVENTORY_CLAIM_REASONING_EFFORT=low dispatch --claim-metadata "$ticket" --direct >"$tmp/astra-security-error" 2>&1; then
        echo "$ticket accepted Astra below Medium"; exit 1
      fi
      grep -Fq 'effort low is below the recommended medium' "$tmp/astra-security-error"
    done
  )
  export TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CAPS=web
  if dispatch --claimable TV-991 >/dev/null 2>&1; then echo 'GLM-only route claimed pinned security'; exit 1; fi
  printf '\n### TV-996 - Incorrect tier\n**PLANNED** · Low · XS · P1 · Depends: none\n- **Run:** secure-pinned · Why: invalid tier.\n' >>"$BACKLOG_FILE"
  if dispatch --doctor >"$tmp/secure-doctor" 2>&1; then echo 'pinned security accepted outside MED'; exit 1; fi
  grep -Fq 'TV-996: secure-pinned requires MED tier' "$tmp/secure-doctor"
  printf '\n### TV-997 - Incorrect open security tier\n**PLANNED** · Low · S · P1 · Depends: none\n- **Run:** secure · Why: invalid tier.\n' >>"$BACKLOG_FILE"
  if dispatch --doctor >"$tmp/secure-doctor" 2>&1; then echo 'generic security accepted LOW tier'; exit 1; fi
  grep -Fq 'TV-997: secure requires MED or HIGH tier' "$tmp/secure-doctor"
  printf '\n### TV-998 - Weak security override\n**PLANNED** · Med · S · P1 · Depends: none\n- **Run:** secure · Model: GLM-5.3 high · Why: invalid.\n### TV-999 - Underpowered security override\n**PLANNED** · Med · S · P1 · Depends: none\n- **Run:** secure · Model: Gemini 4 Neon medium · Why: invalid.\n' >>"$BACKLOG_FILE"
  if dispatch --doctor >"$tmp/secure-doctor" 2>&1; then echo 'weak security overrides accepted'; exit 1; fi
  grep -Fq 'TV-998: security override requires an approved model at its profile effort floor' "$tmp/secure-doctor"
  grep -Fq 'TV-999: security override requires an approved model at its profile effort floor' "$tmp/secure-doctor"
  if dispatch --claimable TV-997 >/dev/null 2>&1; then echo 'LOW secure ticket claimable'; exit 1; fi
)
# Helium discovery gets its own capability route and true claim effort.
(
  export MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md"
  export BACKLOG_FILE="$tmp/helium.md"
  cat >"$BACKLOG_FILE" <<'EOT'
### TV-971 - Three airport sources
**PLANNED** · Low · XS · P0 · Depends: none
- **Run:** source-research · Why: live search and evidence.
### TV-972 - Editorial research
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** research · Needs: web-research · Why: live attraction sources.
### TV-973 - Complex research
**PLANNED** · High · M · P0 · Depends: none
- **Run:** research · Needs: web-research · Why: complex evidence.
### TV-974 - Bounded text
**PLANNED** · Low · XS · P0 · Depends: none
- **Run:** code-low · Why: no discovery.
### TV-975 - Security research
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** secure · Needs: web-research · Why: unresolved security.
### TV-976 - Known URL
**PLANNED** · Low · S · P0 · Depends: none
- **Run:** verify · Why: named source.
### TV-977 - Visual work
**PLANNED** · Low · XS · P0 · Depends: none
- **Run:** ui-lite · Why: review rendered UI.
### TV-978 - Higher effort override
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** research · Model: Gemini Helium high · Needs: web-research · Why: complex.
### TV-979 - Complex visual with named reference
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** ui · Needs: web · Why: inspect known reference and UI.
### TV-980 - High text with Docker
**PLANNED** · High · S · P0 · Depends: none
- **Run:** code · Needs: docker · Why: local tests.
### TV-981 - Bounded MED visual
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** ui-lite · Why: fully pinned.
### TV-982 - MED text with qualified Neon override
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** code · Model: Gemini 4 Neon high · Why: difficult implementation under fixed contract.
### TV-983 - MED text with qualified Helium override
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** code · Model: Gemini Helium high · Why: owner-pinned preference.
### TV-984 - Bounded MED visual with stronger floor
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** ui-lite · Model: Gemini Helium high · Why: delicate interactions.
### TV-985 - MED source discovery with Neon override
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** research · Model: Gemini 4 Neon high · Needs: web-research · Why: difficult judgement.
### TV-986 - LOW explicit text on Helium
**PLANNED** · Low · XS · P0 · Depends: none
- **Run:** code-low · Model: Gemini Helium medium · Why: mechanical developer change.
### TV-987 - MED visual implementation using supplied web design
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** ui-lite · Needs: web · Why: implement the supplied design.
### TV-988 - MED developer override with old effort
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** code · Model: Gemini Helium medium · Why: pinned implementation.
EOT
  export TRIPVENTORY_MODELS=glm-5.3,gemini-helium,gemini-4-neon
  export TRIPVENTORY_CAPS=vision,render,web,web-research
  export TRIPVENTORY_ROUTE_BASE_MODEL=glm-5.3 TRIPVENTORY_ROUTE_VISUAL_MODEL=gemini-4-neon TRIPVENTORY_ROUTE_LIGHT_MODEL=gemini-helium TRIPVENTORY_ROUTE_BASE_CAPS=none
  export TRIPVENTORY_ROUTE_RESEARCH_MODEL=gemini-helium
  export TRIPVENTORY_FIXED_EFFORT=medium TRIPVENTORY_FIXED_EFFORT_MODEL=glm-5.3
  [[ "$(dispatch --run-model TV-971)" == 'gemini-helium medium' ]]
  [[ "$(dispatch --run-model TV-972)" == 'gemini-helium medium' ]]
  [[ "$(dispatch --run-model TV-973)" == 'gemini-4-neon medium' ]]
  [[ "$(dispatch --run-model TV-974)" == 'glm-5.3 medium' ]]
  [[ "$(dispatch --run-model TV-976)" == 'gemini-helium medium' ]]
  [[ "$(dispatch --run-route TV-976)" == visual ]]
  [[ "$(dispatch --run-model TV-977)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-route TV-977)" == visual ]]
  [[ "$(dispatch --run-route TV-971)" == research ]]
  [[ "$(dispatch --run-model TV-978)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-979)" == 'gemini-4-neon medium' ]]
  [[ "$(dispatch --run-route TV-979)" == visual ]]
  [[ "$(dispatch --run-model TV-981)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-982)" == 'gemini-4-neon high' ]]
  [[ "$(dispatch --run-route TV-982)" == visual ]]
  [[ "$(dispatch --run-model TV-983)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-984)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-985)" == 'gemini-4-neon high' ]]
  [[ "$(dispatch --run-route TV-985)" == research ]]
  [[ "$(dispatch --run-model TV-986)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-987)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-988)" == 'gemini-helium high' ]]
  [[ "$(dispatch TV-988)" == *'Run: code → Gemini Helium · high'* ]]
  if TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-988 --direct >/dev/null 2>&1; then echo 'MED developer override weakened High floor'; exit 1; fi
  [[ "$(dispatch --run-route TV-987)" == visual ]]
  TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-986 --direct >/dev/null
  if TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-986 --direct >/dev/null 2>&1; then echo 'explicit Medium override weakened Helium development'; exit 1; fi
  if TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-971 --direct >/dev/null 2>"$tmp/cost"; then exit 1; fi
  grep -q "claim effort differs" "$tmp/cost"
  TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-981 --direct >/dev/null
  for dev in TV-977 TV-981; do
    if TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata "$dev" --direct >/dev/null 2>&1; then echo "Helium development accepted Medium: $dev"; exit 1; fi
  done
  TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-982 --direct >/dev/null
  if TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-982 --direct >/dev/null 2>&1; then echo 'economical slot bypassed explicit model effort'; exit 1; fi
  if TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-984 --direct >/dev/null 2>&1; then echo 'bounded visual bypassed explicit high floor'; exit 1; fi
  (
    unset TRIPVENTORY_ROUTE_RESEARCH_MODEL
    export TRIPVENTORY_CAPS=vision,render,web
    if dispatch --claimable TV-985 >/dev/null 2>&1; then echo 'override bypassed Exa'; exit 1; fi
  )
  [[ "$(dispatch --run-model TV-975)" == 'gemini-4-neon xhigh' ]]
  TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-971 --direct >/dev/null
  if TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-973 --direct >/dev/null 2>"$tmp/helium-err"; then echo 'high research accepted with medium effort'; exit 1; fi
  grep -Fq 'forbidden for this tier or effective Needs' "$tmp/helium-err"
  if TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-971 --direct >/dev/null 2>&1; then echo 'GLM inherited Helium research'; exit 1; fi
  if TRIPVENTORY_CAPS=vision,render,web dispatch --claimable TV-971 >/dev/null 2>&1; then echo 'research route accepted without aggregate capability'; exit 1; fi
  unset TRIPVENTORY_ROUTE_BASE_MODEL TRIPVENTORY_ROUTE_VISUAL_MODEL TRIPVENTORY_ROUTE_LIGHT_MODEL TRIPVENTORY_ROUTE_RESEARCH_MODEL TRIPVENTORY_ROUTE_BASE_CAPS
  unset TRIPVENTORY_FIXED_EFFORT TRIPVENTORY_FIXED_EFFORT_MODEL
  export TRIPVENTORY_MODELS=gemini-helium TRIPVENTORY_CAPS=web-research,vision,render,web
  [[ "$(dispatch --run-model TV-974)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-977)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-971)" == 'gemini-helium medium' ]]
  if TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-974 --direct >/dev/null 2>&1; then echo 'direct text development accepted Medium'; exit 1; fi
  if dispatch --run-model TV-973 >/dev/null 2>&1; then echo 'Helium claimed HIGH'; exit 1; fi
  # The actual HIGH Mac configuration has one model for both capability routes.
  export TRIPVENTORY_MODELS=gemini-4-neon TRIPVENTORY_CAPS=vision,render,web,web-research
  export TRIPVENTORY_ROUTE_BASE_MODEL=gemini-4-neon TRIPVENTORY_ROUTE_VISUAL_MODEL=gemini-4-neon
  export TRIPVENTORY_ROUTE_RESEARCH_MODEL=gemini-4-neon TRIPVENTORY_ROUTE_BASE_CAPS=vision,render,web
  export TRIPVENTORY_FIXED_EFFORT=xhigh TRIPVENTORY_FIXED_EFFORT_MODEL=gemini-4-neon
  [[ "$(dispatch --run-model TV-973)" == 'gemini-4-neon xhigh' ]]
  [[ "$(dispatch --run-route TV-973)" == research ]]
  if TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-973 --direct >/dev/null 2>&1; then echo 'HIGH claimed below xhigh'; exit 1; fi
  TRIPVENTORY_CLAIM_MODEL=gemini-4-neon TRIPVENTORY_CLAIM_REASONING_EFFORT=xhigh dispatch --claim-metadata TV-973 --direct >/dev/null
  TRIPVENTORY_CAPS=vision,render,web,web-research,docker TRIPVENTORY_ROUTE_BASE_CAPS=vision,render,web,docker dispatch --claimable TV-980 >/dev/null
  unset TRIPVENTORY_ROUTE_RESEARCH_MODEL
  if TRIPVENTORY_CAPS=vision,render,web,web-research TRIPVENTORY_ROUTE_BASE_CAPS=vision,render,web,web-research dispatch --run-model TV-973 >/dev/null 2>&1; then echo 'same-model base caps bypassed Exa route'; exit 1; fi
  if TRIPVENTORY_CAPS=vision,render,web dispatch --run-model TV-973 >/dev/null 2>&1; then echo 'HIGH research accepted without Exa'; exit 1; fi
  unset TRIPVENTORY_ROUTE_BASE_MODEL TRIPVENTORY_ROUTE_VISUAL_MODEL TRIPVENTORY_ROUTE_LIGHT_MODEL TRIPVENTORY_ROUTE_BASE_CAPS
  unset TRIPVENTORY_FIXED_EFFORT TRIPVENTORY_FIXED_EFFORT_MODEL
  export TRIPVENTORY_MODELS=claude-opus-5-6 TRIPVENTORY_CAPS=web-research,vision,render
  printf "\n### TV-9998 - Research override\n**PLANNED** · Med · S · P1 · Depends: none\n- **Run:** research · Model: Gemini Helium high · Needs: web-research · Why: reconcile identities.\n" >>"$BACKLOG_FILE"
  [[ "$(TRIPVENTORY_MODELS=claude-opus-5-5 dispatch --run-model TV-9998)" == "claude-opus-5-5 high" ]]
  [[ "$(dispatch --run-model TV-975)" == 'claude-opus-5-6 medium' ]]
  TRIPVENTORY_CLAIM_MODEL=claude-opus-5.6 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-975 --direct >/dev/null 2>"$tmp/cost"
  grep -q COST_WARNING "$tmp/cost"
  printf '### TV-975 - Security research\n**PLANNED** · High · S · P0 · Depends: none\n- **Run:** secure · Needs: web-research · Why: unresolved security.\n' >"$tmp/high-security.md"
  export BACKLOG_FILE="$tmp/high-security.md"
  [[ "$(dispatch --run-model TV-975)" == 'claude-opus-5-6 medium' ]]
  TRIPVENTORY_CLAIM_MODEL=claude-opus-5.6 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-975 --direct >"$tmp/opus56"
  grep -Fxq -- '- model: `claude-opus-5-6`' "$tmp/opus56"
)
# Luna can gather official sources with discovery tools at High effort.
(
  export MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md" BACKLOG_FILE="$tmp/luna.md"
  export TRIPVENTORY_MODELS=gpt-6-luna TRIPVENTORY_CLAIM_MODEL=gpt-6-luna
  export TRIPVENTORY_CAPS=web-research TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  for tier in Low Med High; do
    cat >"$BACKLOG_FILE" <<EOT
### TV-823 - Discover official sources
**PLANNED** · $tier · S · P0 · Depends: none
- **Run:** source-research · Why: gather official evidence.
EOT
    if [[ "$tier" == High ]]; then
      if dispatch --run-model TV-823 >/dev/null 2>&1; then exit 1; fi
      if dispatch --claim-metadata TV-823 --direct >/dev/null 2>&1; then exit 1; fi
      continue
    fi
    [[ "$(dispatch --run-model TV-823)" == 'gpt-6-luna high' ]]
    dispatch --claim-metadata TV-823 --direct >/dev/null
    if TRIPVENTORY_CAPS=web dispatch --run-model TV-823 >/dev/null 2>&1; then exit 1; fi
    if TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-823 --direct >/dev/null 2>&1; then exit 1; fi
  done
)
# Shared Astra MED eligibility and strict direct effort; local policy never downgrades security/rating.
(
  export MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md"
  export BACKLOG_FILE="$tmp/local-astra.md"
  cat >"$BACKLOG_FILE" <<'EOT'
### TV-811 - Pinned text
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** code · Why: explicit implementation contract.
### TV-812 - Simple UX
**PLANNED** · Med · XS · P0 · Depends: none
- **Run:** ui-lite · Why: rendered evidence.
### TV-813 - Visual implementation
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** code · Needs: render · Why: UI behavior.
### TV-814 - Security
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** secure · Why: security judgement.
### TV-815 - Explicit higher floor
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** code · Model: GPT-6.3 Astra high · Why: complex implementation.
### TV-816 - Sourced facts
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** source-research · Why: discovery.
### TV-817 - High architecture
**PLANNED** · High · S · P0 · Depends: none
- **Run:** arch · Why: complex implementation.
### TV-818 - Bounded LOW development
**PLANNED** · Low · XS · P0 · Depends: none
- **Run:** code-low · Why: mechanical developer change.
### TV-819 - Bounded LOW research
**PLANNED** · Low · XS · P0 · Depends: none
- **Run:** source-research · Why: public evidence.
### TV-820 - Rated place
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** place-rating · Why: editorial scoring.
### TV-821 - Complexity signal on another client
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** code · Model: Gemini 4 Neon high · Why: demanding pinned implementation.
EOT
  (
    export TRIPVENTORY_MODELS=claude-sonnet TRIPVENTORY_CAPS=none TRIPVENTORY_FIXED_EFFORT=medium
    export TRIPVENTORY_CLAIM_AGENT=antigravity TRIPVENTORY_CLAIM_MODEL=claude-sonnet TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
    cat >>"$BACKLOG_FILE" <<'EOT'
### TV-822 - Physical qualification
**PLANNED** · Med · S · P0 · Depends: none
- **Run:** ops · Needs: device · Why: physical playback.
EOT
    if dispatch --run-model TV-822 >/dev/null 2>"$tmp/device.err"; then exit 1; fi
    grep -q device "$tmp/device.err"
    [[ "$(TRIPVENTORY_CAPS=device dispatch --run-model TV-822)" == 'claude-sonnet medium' ]]
    [[ "$(dispatch --run-model TV-811)" == 'claude-sonnet medium' ]]
    dispatch --claim-metadata TV-811 --direct >/dev/null
    for version in 5.5 5-5 5.6 5-6; do
      (
        export TRIPVENTORY_MODELS="claude-sonnet-$version"
        export TRIPVENTORY_CLAIM_MODEL="$TRIPVENTORY_MODELS" TRIPVENTORY_FIXED_EFFORT_MODEL="$TRIPVENTORY_MODELS"
        [[ "$(dispatch --run-model TV-811)" == 'claude-sonnet medium' ]]
        dispatch --claim-metadata TV-811 --direct | grep -Fxq -- '- model: `claude-sonnet`'
        export TRIPVENTORY_MODELS="claude-opus-$version" TRIPVENTORY_CLAIM_MODEL="claude-opus-$version"
        unset TRIPVENTORY_FIXED_EFFORT_MODEL
        if dispatch --run-model TV-817 >/dev/null 2>&1; then exit 1; fi
        export TRIPVENTORY_FIXED_EFFORT=high TRIPVENTORY_CLAIM_REASONING_EFFORT=high
        [[ "$(dispatch --run-model TV-817)" == "claude-opus-${version/./-} high" ]]
        dispatch --claim-metadata TV-817 --direct >/dev/null
      )
    done
    [[ "$(dispatch --run-model TV-818)" == 'claude-sonnet medium' ]]
    dispatch --claim-metadata TV-818 --direct >/dev/null
    TRIPVENTORY_FIXED_EFFORT=high TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-818 --direct >/dev/null 2>"$tmp/cost"
    grep -q COST_WARNING "$tmp/cost"
  )
  export TRIPVENTORY_MODELS=gpt-6.3-astra TRIPVENTORY_CAPS=vision,render,web
  # Direct cloud has no Mac marker: same bounded eligibility, actual effort never promoted.
  [[ "$(TRIPVENTORY_FIXED_EFFORT=low dispatch --run-model TV-811)" == 'gpt-6.3-astra low' ]]
  [[ "$(TRIPVENTORY_FIXED_EFFORT=medium dispatch --run-model TV-811)" == 'gpt-6.3-astra medium' ]]
  [[ "$(TRIPVENTORY_FIXED_EFFORT=medium dispatch --run-model TV-812)" == 'gpt-6.3-astra medium' ]]
  [[ "$(TRIPVENTORY_FIXED_EFFORT=medium dispatch --run-model TV-821)" == 'gpt-6.3-astra medium' ]]
  for t in TV-812 TV-813 TV-814 TV-815 TV-816 TV-820 TV-821; do
    if TRIPVENTORY_FIXED_EFFORT=low dispatch --run-model "$t" >/dev/null 2>&1; then echo "unsafe direct Astra Low: $t"; exit 1; fi
  done
  TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=low TRIPVENTORY_FIXED_EFFORT=low dispatch --claim-metadata TV-811 --direct >/dev/null
  if TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=low TRIPVENTORY_FIXED_EFFORT=low dispatch --claim-metadata TV-812 --direct >/dev/null 2>&1; then echo 'direct UX accepted Low effort'; exit 1; fi
  [[ "$(TRIPVENTORY_CAPS=vision,render,web,web-research TRIPVENTORY_FIXED_EFFORT=medium dispatch --run-model TV-820)" == 'gpt-6.3-astra medium' ]]
  if TRIPVENTORY_CAPS=web,vision TRIPVENTORY_FIXED_EFFORT=medium dispatch --run-model TV-820 >/dev/null 2>&1; then echo 'direct rating accepted without source discovery'; exit 1; fi
  export TRIPVENTORY_LOCAL_MODEL_POLICY=astra
  [[ "$(dispatch --run-model TV-811)" == 'gpt-6.3-astra low' ]]
  [[ "$(dispatch --run-model TV-812)" == 'gpt-6.3-astra medium' ]]
  [[ "$(dispatch --run-model TV-813)" == 'gpt-6.3-astra medium' ]]
  [[ "$(dispatch --run-model TV-814)" == 'gpt-6.3-astra medium' ]]
  [[ "$(dispatch --run-model TV-821)" == 'gpt-6.3-astra medium' ]]
  for t in TV-815 TV-816 TV-820; do
    if dispatch --run-model "$t" >/dev/null 2>&1; then echo "unsafe Astra MED claim: $t"; exit 1; fi
  done
  if TRIPVENTORY_CAPS=vision,render,web,web-research dispatch --run-model TV-816 >/dev/null 2>&1; then echo 'native discovery bypass'; exit 1; fi
  # The explicitly approved local rating floor is Medium, but a declaration
  # alone cannot attest Exa. Keep the actual claim blocked until the real adapter proof.
  [[ "$(dispatch TV-820)" == *'GPT-6.3 Astra · medium'* ]]
  if TRIPVENTORY_CAPS=vision,render,web,web-research dispatch --run-model TV-820 >/dev/null 2>&1; then echo 'rating bypassed native discovery'; exit 1; fi
  (
    export TRIPVENTORY_NATIVE_EXA_ROUTE=oauth TRIPVENTORY_CAPS=vision,render,web,web-research
    [[ "$(dispatch --run-model TV-820)" == 'gpt-6.3-astra medium' ]]
    [[ "$(dispatch --run-route TV-820)" == research ]]
    [[ "$(dispatch --run-model TV-816)" == 'gpt-6.3-astra medium' ]]
    export TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
    if dispatch --claim-metadata TV-820 --direct >/dev/null 2>&1; then echo 'native claim without real proof'; exit 1; fi
    export TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION=0123456789abcdef0123456789abcdef01234567
    export TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE="$tmp/native-exa-proof.json"
    python3 - <<'PYTHON'
import datetime, json, os
from pathlib import Path
p = Path(os.environ["TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"])
p.write_text(json.dumps({"runtime":"codex-exa-oauth","ticket":"TV-820",
 "model":"gpt-6.3-astra", "effort":"medium","revision":os.environ["TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION"],
 "evidence":[{"url":f"https://authority{i}.example.org/","checked_source_text":f"Verified public source fact #{i}","checked_date":datetime.datetime.now(datetime.timezone.utc).date().isoformat()} for i in range(3)]}))
p.chmod(0o600)
PYTHON
    dispatch --claim-metadata TV-820 --direct >/dev/null
    for bad in private duplicate missing-date future-date extra-field; do
      cp "$TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE" "$tmp/native-exa-good.json"
      python3 - "$bad" <<'PYTHON'
import json, os, sys
from pathlib import Path
p = Path(os.environ["TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"])
v = json.loads(p.read_text())
kind = sys.argv[1]
if kind == "private": v["evidence"][0]["url"] = "https://127.0.0.1/"
elif kind == "duplicate": v["evidence"][0]["url"] = v["evidence"][1]["url"] + "#different"
elif kind == "missing-date": del v["evidence"][0]["checked_date"]
elif kind == "future-date": v["evidence"][0]["checked_date"] = "9999-12-31"
elif kind == "extra-field": v["evidence"][0]["fake"] = "untrusted"
p.write_text(json.dumps(v))
PYTHON
      if dispatch --claim-metadata TV-820 --direct >/dev/null 2>&1; then echo "native claim accepted malformed proof ($bad)"; exit 1; fi
      mv "$tmp/native-exa-good.json" "$TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"
    done
    if TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa dispatch --claim-metadata TV-820 --direct >/dev/null 2>&1; then echo 'native claim accepted stale base proof'; exit 1; fi
    if TRIPVENTORY_CLAIM_REASONING_EFFORT=low dispatch --claim-metadata TV-820 --direct >/dev/null 2>&1; then echo 'rating claimed Low'; exit 1; fi
    if dispatch --claim-metadata TV-816 --direct >/dev/null 2>&1; then echo 'native claim accepted another ticket proof'; exit 1; fi
    chmod 644 "$TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"
    if dispatch --claim-metadata TV-820 --direct >/dev/null 2>&1; then echo 'native proof not owner-only'; exit 1; fi
    # Attraction claims must revalidate the same stable IDs and named passages,
    # even if a legacy unscoped positive proof has otherwise valid metadata.
    cat >>"$BACKLOG_FILE" <<'EOT'
### TV-823 - Scoped rating fixture
**PLANNED** · Med · S · P0 · Depends: none · Lanes: data/ratings/attractions-23
- **Run:** place-rating · Why: editorial scoring.
EOT
    python3 - "$root" <<'PYTHON'
import datetime, json, os, runpy, sys
from pathlib import Path
root = Path(sys.argv[1])
probe = runpy.run_path(str(root / "scripts/research-preflight.py"))
sample = probe["attraction_sample"]("attractions-23", root)
p = Path(os.environ["TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"])
payload = {"runtime": "codex-exa-oauth", "ticket": "TV-823", "model": "gpt-6.3-astra",
    "effort": "medium", "revision": os.environ["TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION"],
    "evidence": [{"url": f"https://authority{i}.example.org/",
        "checked_source_text": f"{name} {country} has a marked walking path beside its viewpoint",
        "checked_date": datetime.datetime.now(datetime.timezone.utc).date().isoformat(),
        "place_slug": key} for i, (key, (name, country, _)) in enumerate(list(sample.items())[:3])]}
p.write_text(json.dumps(payload))
p.chmod(0o600)
PYTHON
    dispatch --claim-metadata TV-823 --direct >/dev/null
    for bad in unscoped wrong-subject wrong-passage scattered-name repeated-subject; do
      cp "$TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE" "$tmp/native-exa-good.json"
      python3 - "$bad" <<'PYTHON'
import json, os, sys
from pathlib import Path
p = Path(os.environ["TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"])
v = json.loads(p.read_text())
kind = sys.argv[1]
if kind == "unscoped":
    for row in v["evidence"]: del row["place_slug"]
elif kind == "wrong-subject": v["evidence"][0]["place_slug"] = "candidate:outside-batch"
elif kind == "wrong-passage": v["evidence"][0]["checked_source_text"] = "A different landmark has a wonderful viewpoint"
elif kind == "scattered-name":
    # The first real batch item has a multi-word public name. Insert unrelated
    # words between every token: all original tokens remain, but not the name.
    fact = v["evidence"][0]["checked_source_text"]
    name, rest = fact.split(" has a marked walking path", 1)
    v["evidence"][0]["checked_source_text"] = " unrelated ".join(name.split()) + " has a marked walking path" + rest
elif kind == "repeated-subject": v["evidence"][0]["place_slug"] = v["evidence"][1]["place_slug"]
p.write_text(json.dumps(v))
PYTHON
      if dispatch --claim-metadata TV-823 --direct >/dev/null 2>&1; then echo "native attraction claim accepted malformed proof ($bad)"; exit 1; fi
      mv "$tmp/native-exa-good.json" "$TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"
    done
  )


  TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-812 --direct >/dev/null
  if TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=low dispatch --claim-metadata TV-813 --direct >/dev/null 2>&1; then echo 'UX accepted Low effort'; exit 1; fi
  export TRIPVENTORY_MODELS=gpt-6-astra
  [[ "$(dispatch --run-model TV-817)" == 'gpt-6-astra high' ]]
  export TRIPVENTORY_MODELS=gemini-helium TRIPVENTORY_CAPS=vision,render,web,web-research
  [[ "$(dispatch --run-model TV-818)" == 'gemini-helium high' ]]
  [[ "$(dispatch --run-model TV-819)" == 'gemini-helium medium' ]]
  if dispatch --run-model TV-811 >/dev/null 2>&1; then echo 'Gemini claimed MED'; exit 1; fi
  export TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CAPS=none
  if dispatch --run-model TV-818 >/dev/null 2>&1; then echo 'GLM claimed LOW'; exit 1; fi
)
# Rating follow-ups use profile alternatives while retaining the native Astra route.
(
  export MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md"
  export BACKLOG_FILE="$tmp/rating-wave.md"
  unset TRIPVENTORY_LOCAL_MODEL_POLICY TRIPVENTORY_NATIVE_EXA_ROUTE TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION
  unset TRIPVENTORY_FIXED_EFFORT TRIPVENTORY_FIXED_EFFORT_MODEL TRIPVENTORY_ROUTE_BASE_MODEL TRIPVENTORY_ROUTE_VISUAL_MODEL TRIPVENTORY_ROUTE_LIGHT_MODEL TRIPVENTORY_ROUTE_RESEARCH_MODEL TRIPVENTORY_ROUTE_BASE_CAPS
  for n in {1270..1288}; do
    tier=Med; profile=place-rating
    [[ "$n" != 1285 && "$n" != 1287 ]] || tier=High
    [[ "$n" != 1286 ]] || profile=source-research
    lane="fixture/wave-$n"
    [[ $n != 1271 ]] || lane=data/ratings/attractions-03
    [[ $n != 1283 ]] || lane=data/sight-scores/reseed-01
    [[ $n != 1284 ]] || lane=data/ratings/airports-01
    printf '### TV-%s - Follow-up %s\n**PLANNED** · %s · S · P0 · Depends: none · Lanes: %s\n- **Run:** %s · Needs: web-research · Why: fixture.\n\n' "$n" "$n" "$tier" "$lane" "$profile"
  done > "$BACKLOG_FILE"
  export TRIPVENTORY_MODELS=gpt-6.3-astra TRIPVENTORY_CAPS=vision,web-research
  for n in {1271..1287}; do
    ticket="TV-$n"
    [[ "$(dispatch --run-model "$ticket")" == 'gpt-6.3-astra medium' ]]
    dispatch "$ticket" | grep -q 'GPT-6.3 Astra · medium'
    dispatch --claimable "$ticket" >/dev/null
    for mode in direct launcher; do
      mode_arg=; [[ "$mode" != direct ]] || mode_arg=direct
      TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata "$ticket" ${mode_arg:+--direct} >/dev/null
      for effort in low unknown; do
        if TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT="$effort" dispatch --claim-metadata "$ticket" ${mode_arg:+--direct} >/dev/null 2>&1; then echo "$ticket accepted incorrect effort $effort"; exit 1; fi
      done
      if TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=medium TRIPVENTORY_CAPS=vision,web dispatch --claim-metadata "$ticket" ${mode_arg:+--direct} >/dev/null 2>&1; then echo "$ticket accepted known-URL web instead of discovery"; exit 1; fi
      if [[ "$n" != 1286 ]]; then
        if TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=medium TRIPVENTORY_CAPS=web-research dispatch --claim-metadata "$ticket" ${mode_arg:+--direct} >/dev/null 2>&1; then echo "$ticket accepted rating without vision"; exit 1; fi
      else
        TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=medium TRIPVENTORY_CAPS=web-research dispatch --claim-metadata "$ticket" ${mode_arg:+--direct} >/dev/null
      fi
    done
    if TRIPVENTORY_FIXED_EFFORT=low dispatch --run-model "$ticket" >/dev/null 2>&1; then echo "$ticket selected below floor"; exit 1; fi
    [[ "$(TRIPVENTORY_FIXED_EFFORT=high dispatch --run-model "$ticket")" == 'gpt-6.3-astra high' ]]
    if TRIPVENTORY_CAPS=web dispatch --run-model "$ticket" >/dev/null 2>&1; then echo "$ticket selected without discovery"; exit 1; fi
  done
  [[ "$(dispatch --next high | sed -n '1p')" == '### TV-1285 - Follow-up 1285' ]]
  for pair in 'gpt-6-astra max' 'gpt-6.1-sol max' 'claude-sonnet medium' 'gemini-4-neon medium' 'claude-opus-5-6 high' 'claude-opus-5-5 medium'; do
    read -r model floor <<<"$pair"
    export TRIPVENTORY_MODELS="$model"
    for ticket in TV-1271 TV-1283 TV-1284 TV-1285 TV-1287; do
      effort=$floor
      if [[ $floor == medium && ( $ticket == TV-1285 || $ticket == TV-1287 || ( $ticket == TV-1284 && $model != claude-opus-5-5 ) ) ]]; then
        effort=high
      fi
      [[ "$(dispatch --run-model "$ticket")" == "$model $effort" ]]
      for mode in direct launcher; do
        mode_arg=; [[ "$mode" != direct ]] || mode_arg=direct
        TRIPVENTORY_CLAIM_MODEL="$model" TRIPVENTORY_CLAIM_REASONING_EFFORT="$effort" dispatch --claim-metadata "$ticket" ${mode_arg:+--direct} >/dev/null
      done
      if [[ $floor == max ]] && TRIPVENTORY_CLAIM_MODEL="$model" TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata "$ticket" --direct >/dev/null 2>&1; then echo 'Max floor bypassed'; exit 1; fi
    done
  done
  export TRIPVENTORY_MODELS=grok-4.7
  [[ "$(dispatch --run-model TV-1271)" == 'grok-4.7 medium' ]]
  [[ "$(TRIPVENTORY_CAPS=web-research dispatch --run-model TV-1286)" == 'grok-4.7 medium' ]]
  TRIPVENTORY_CLAIM_MODEL=grok-4.7 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-1271 --direct >/dev/null
  for caps in web-research vision,web; do
    if TRIPVENTORY_CAPS="$caps" TRIPVENTORY_CLAIM_MODEL=grok-4.7 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-1271 --direct >/dev/null 2>&1; then echo 'incomplete Grok capabilities accepted'; exit 1; fi
  done
  for ticket in TV-1284 TV-1285 TV-1287; do
    if dispatch --run-model "$ticket" >/dev/null 2>&1; then echo "Grok selected for $ticket"; exit 1; fi
  done
  for model in grok-4.5 gpt-6-luna; do
    export TRIPVENTORY_MODELS="$model"
    [[ "$(TRIPVENTORY_CAPS=web-research dispatch --run-model TV-1286)" == "$model high" ]]
    if TRIPVENTORY_CAPS=web-research dispatch --run-model TV-1271 >/dev/null 2>&1; then echo 'source-only executor selected for scoring'; exit 1; fi
  done
  export TRIPVENTORY_MODELS=claude-sonnet
  for ticket in TV-1270 TV-1288; do
    [[ "$(dispatch --run-model "$ticket")" == 'claude-sonnet high' ]]
  done
  [[ "$(dispatch --next high | sed -n '1p')" == '### TV-1285 - Follow-up 1285' ]]
  # Native OAuth route still requires exact source proof; ordinary portable
  # direct clients keep their existing declaration and implementation evidence gates.
  export TRIPVENTORY_LOCAL_MODEL_POLICY=astra TRIPVENTORY_NATIVE_EXA_ROUTE=oauth
  export TRIPVENTORY_MODELS=gpt-6-astra,gpt-6.3-astra
  export TRIPVENTORY_CLAIM_MODEL=gpt-6.3-astra TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  [[ "$(dispatch --run-model TV-1285)" == 'gpt-6.3-astra medium' ]]
  [[ "$(dispatch --run-route TV-1285)" == 'research' ]]
  if dispatch --claim-metadata TV-1285 --direct >/dev/null 2>&1; then echo 'native scoped claim without proof'; exit 1; fi
  export TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION=0123456789abcdef0123456789abcdef01234567
  export TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE="$tmp/rating-wave-proof.json"
  python3 - <<'PYTHON'
import datetime, json, os
from pathlib import Path
p = Path(os.environ["TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"])
p.write_text(json.dumps({"runtime":"codex-exa-oauth","ticket":"TV-1285",
 "model":"gpt-6.3-astra", "effort":"medium","revision":os.environ["TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION"],
 "evidence":[{"url":f"https://authority{i}.example.org/","checked_source_text":f"Verified public source fact #{i}","checked_date":datetime.datetime.now(datetime.timezone.utc).date().isoformat()} for i in range(3)]}))
p.chmod(0o600)
PYTHON
  dispatch --claim-metadata TV-1285 --direct >/dev/null
  if dispatch --claim-metadata TV-1287 --direct >/dev/null 2>&1; then echo 'native proof crossed scoped ticket boundary'; exit 1; fi
  if TRIPVENTORY_NATIVE_EXA_ROUTE= dispatch --claim-metadata TV-1285 --direct >/dev/null 2>&1; then echo 'native scoped claim without OAuth'; exit 1; fi
  # The actual assigned union must revalidate exact unique subject IDs and
  # facts, not accept an unrelated legacy generic cache.
  python3 - "$root" <<'PYTHON'
import datetime, json, os, runpy, sys
from pathlib import Path
root = Path(sys.argv[1])
backlog = Path(os.environ["BACKLOG_FILE"])
backlog.write_text(backlog.read_text().replace("fixture/wave-1272",
    "data/ratings/attractions-04, data/ratings/attractions-06"))
probe = runpy.run_path(str(root / "scripts/research-preflight.py"))
sample = probe["attraction_sample"](("attractions-04", "attractions-06"), root)
p = Path(os.environ["TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"])
payload = {"runtime": "codex-exa-oauth", "ticket": "TV-1272", "model": "gpt-6.3-astra",
    "effort": "medium", "revision": os.environ["TRIPVENTORY_NATIVE_EXA_EXPECTED_REVISION"],
    "evidence": [{"url": f"https://authority{i}.example.org/",
        "checked_source_text": f"{name} {country} has a marked walking path beside its viewpoint",
        "checked_date": datetime.datetime.now(datetime.timezone.utc).date().isoformat(),
        "place_slug": key} for i, (key, (name, country, _)) in enumerate(list(sample.items())[:3])]}
p.write_text(json.dumps(payload))
p.chmod(0o600)
PYTHON
  dispatch --claim-metadata TV-1272 --direct >/dev/null
  python3 - <<'PYTHON'
import json, os
from pathlib import Path
p = Path(os.environ["TRIPVENTORY_NATIVE_EXA_EVIDENCE_FILE"])
v = json.loads(p.read_text())
v["evidence"][0]["place_slug"] = "candidate:unassigned-fixture"
p.write_text(json.dumps(v))
PYTHON
  if dispatch --claim-metadata TV-1272 --direct >/dev/null 2>&1; then echo 'multi-batch proof accepted unassigned subject'; exit 1; fi
)

# Editorial place-rating is fail-closed, including explicit claims and overrides.
(
  export MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md"
  export BACKLOG_FILE="$tmp/place-rating.md"
  cat >"$BACKLOG_FILE" <<'EOT'
### TV-961 - Rate a place
**PLANNED** · Med · S · P0 · Depends: none · Lanes: data/ratings/attractions-test
- **Run:** place-rating · Why: globally calibrated editorial judgement.
### TV-962 - Verify a pinned fact
**PLANNED** · Low · XS · P0 · Depends: none
- **Run:** verify · Why: one official fact only.
### TV-963 - Gather evidence only
**PLANNED** · Low · S · P0 · Depends: none · Lanes: data/ratings/airport-nominations
- **Run:** source-research · Why: no rating.
EOT
  export TRIPVENTORY_MODELS=glm-5.3 TRIPVENTORY_CAPS=web
  if dispatch --claimable TV-961 >/dev/null 2>&1; then echo 'GLM claimed rating'; exit 1; fi
  if TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-961 --direct >/dev/null 2>&1; then echo 'GLM direct rating claim accepted'; exit 1; fi
  if dispatch --run-model TV-962 >/dev/null 2>&1; then echo 'GLM accepted known-source fact lookup'; exit 1; fi
  export TRIPVENTORY_MODELS=gemini-helium TRIPVENTORY_CAPS=web-research,vision
  [[ "$(dispatch --run-model TV-963)" == 'gemini-helium medium' ]]
  for google_model in gemini-4-argon gemini-3.8-flash; do
    export TRIPVENTORY_MODELS="$google_model"
    [[ "$(dispatch --run-model TV-961)" == "$google_model high" ]]
    TRIPVENTORY_CLAIM_MODEL="$google_model" TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-961 --direct >/dev/null
    if TRIPVENTORY_CAPS=web,vision dispatch --claimable TV-961 >/dev/null 2>&1; then echo "$google_model rating accepted without source discovery"; exit 1; fi
    if TRIPVENTORY_CLAIM_MODEL="$google_model" TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-961 --direct >/dev/null 2>&1; then echo "$google_model rating accepted with medium effort"; exit 1; fi
  done
  # MED Mac: attraction ratings use Neon Medium with the verified research route.
  export TRIPVENTORY_MODELS=glm-5.3,gemini-helium,gemini-4-neon TRIPVENTORY_CAPS=vision,render,web,web-research
  export TRIPVENTORY_ROUTE_BASE_MODEL=glm-5.3 TRIPVENTORY_ROUTE_VISUAL_MODEL=gemini-4-neon TRIPVENTORY_ROUTE_LIGHT_MODEL=gemini-helium TRIPVENTORY_ROUTE_RESEARCH_MODEL=gemini-helium TRIPVENTORY_ROUTE_BASE_CAPS=none
  [[ "$(dispatch --run-model TV-961)" == 'gemini-4-neon medium' ]]
  [[ "$(dispatch --run-route TV-961)" == research ]]
  unset TRIPVENTORY_ROUTE_RESEARCH_MODEL
  if TRIPVENTORY_CAPS=vision,render,web dispatch --claimable TV-961 >/dev/null 2>&1; then echo 'MED Mac rating accepted without Exa'; exit 1; fi
  unset TRIPVENTORY_ROUTE_BASE_MODEL TRIPVENTORY_ROUTE_VISUAL_MODEL TRIPVENTORY_ROUTE_LIGHT_MODEL TRIPVENTORY_ROUTE_BASE_CAPS
  export TRIPVENTORY_MODELS=claude-sonnet TRIPVENTORY_CAPS=web-research,vision
  [[ "$(dispatch --run-model TV-961)" == 'claude-sonnet medium' ]]
  if TRIPVENTORY_CAPS=web,vision dispatch --claimable TV-961 >/dev/null 2>&1; then echo 'rating accepted without discovery'; exit 1; fi
  if TRIPVENTORY_CAPS=web-research dispatch --claimable TV-961 >/dev/null 2>&1; then echo 'rating accepted without vision'; exit 1; fi
  TRIPVENTORY_CLAIM_MODEL=claude-sonnet TRIPVENTORY_CLAIM_REASONING_EFFORT=medium dispatch --claim-metadata TV-961 --direct >/dev/null
  TRIPVENTORY_CLAIM_MODEL=claude-sonnet TRIPVENTORY_CLAIM_REASONING_EFFORT=high dispatch --claim-metadata TV-961 --direct >/dev/null
  printf '\n### TV-964 - Bypass policy\n**PLANNED** · Med · S · Depends: none · Lanes: data/ratings/airports-test\n- **Run:** research · Model: GLM-5.3 high · Why: invalid.\n' >>"$BACKLOG_FILE"
  if dispatch --doctor >"$tmp/rating-doctor" 2>&1; then echo 'rating bypass accepted'; exit 1; fi
  grep -Fq 'TV-964: editorial place rating requires place-rating profile' "$tmp/rating-doctor"
  printf '\n### TV-965 - Overpowered LOW override\n**PLANNED** · Low · XS · Depends: none\n- **Run:** mech · Model: Gemini 4 Neon medium · Why: too expensive.\n' >>"$BACKLOG_FILE"
  dispatch --doctor >"$tmp/low-override-doctor" 2>&1 || [[ "$?" == 2 ]]
  ! grep -q '^TV-965:' "$tmp/low-override-doctor" || exit 1
)
# A text-only model can never be recommended for vision work: in a profile, as a slot, or by override.
for bad in '- **Run:** code · Needs: vision · Why: x.' '- **Run:** ui · Model: Model A high · Why: x.' \
    '- **Run:** code · Model: Model Q high · Why: x.' '- **Run:** code · Model: Model X high · Why: x.'; do
  { cat "$tmp/tickets.md"; printf '\n### TV-983 - Bad\n**PLANNED** · Low · XS · Depends: none\n%s\n' "$bad"; } >"$BACKLOG_FILE"
  if dispatch --doctor >"$tmp/err" 2>&1; then echo "accepted: $bad"; exit 1; else [[ "$?" == 2 ]]; fi
  grep -q '^TV-983: ' "$tmp/err"
  [[ "$(dispatch --next low 2>/dev/null | head -n1)" != '### TV-983 - Bad' ]]
done
cp "$tmp/tickets.md" "$BACKLOG_FILE"
for broken in 's/| Model X | `gemini-4-hydrogen` | yes/| Model X | `gemini-4-hydrogen` | no/' \
    's/`gpt-6-luna`/`gpt-9-luna`/' 's/| Model D | medium | Model X · medium/| Model D | medium | Model X · high/' \
    's/| ui | Screens | vision | Model D/| ui | Screens | vision | Model A/' 's/| 1 \/ 1 | text-only |/| text-only |/'; do
  sed "$broken" "$tmp/guide.md" >"$tmp/broken.md"
  if MODEL_GUIDE_FILE="$tmp/broken.md" dispatch --doctor >"$tmp/err" 2>&1; then echo "accepted guide: $broken"; exit 1; fi
  grep -Eq 'profile ui|model guide' "$tmp/err"
done
# Every alternative is validated, and a fallback cannot be smuggled in as a fresh choice.
for alternatives in 'Model X · medium; Model A · high' 'Model X · medium; Model C · high' \
    'Model X · medium; Model X · medium' 'Model X · medium;' 'Model X · medium; Model Q · medium'; do
  sed "s/Model X · medium | Model C · high/$alternatives | Model C · high/" "$tmp/guide.md" >"$tmp/bad-alternatives.md"
  MODEL_GUIDE_FILE="$tmp/bad-alternatives.md" expect_rejected 2 --doctor
done
# Claim time: model, effort and capabilities must match the ticket. Missing declarations are refused, never assumed.
{ cat "$tmp/tickets.md"; printf '\n### TV-984 - Screen\n**PLANNED** · Low · XS · P0 · Depends: none · Lanes: ui/d\n- **Run:** ui · Why: screenshot judgement.\n'; } >"$BACKLOG_FILE"
gate() {
  local expected="$1" pattern="$2" rc=0
  shift 2
  env "$@" bash "$root/scripts/backlog-item.sh" --claim-metadata "${GATE_TICKET}" ${GATE_MODE:-} >"$tmp/gate" 2>"$tmp/err" || rc=$?
  [[ "$rc" == "$expected" ]] || { cat "$tmp/err"; echo "gate $GATE_TICKET ${GATE_MODE:-}: expected $expected, got $rc: $*"; exit 1; }
  [[ -z "$pattern" ]] || grep -Fq "$pattern" "$tmp/err" || { cat "$tmp/err"; echo "missing: $pattern"; exit 1; }
}
for GATE_MODE in '' --direct; do
  GATE_TICKET=TV-981
  gate 4 'declare TRIPVENTORY_CLAIM_MODEL' TRIPVENTORY_CLAIM_AGENT=codex
  gate 4 'declare TRIPVENTORY_CLAIM_MODEL' TRIPVENTORY_CLAIM_MODEL=claude-opus-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  gate 4 'not recommended for a fresh claim' TRIPVENTORY_CLAIM_MODEL=gpt-6.2-sol TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  gate 4 'declare TRIPVENTORY_CLAIM_REASONING_EFFORT' TRIPVENTORY_CLAIM_MODEL=gemini-4-hydrogen
  gate 4 'declare TRIPVENTORY_CLAIM_REASONING_EFFORT' TRIPVENTORY_CLAIM_MODEL=gpt-6-luna TRIPVENTORY_CLAIM_REASONING_EFFORT=low
  gate 0 '' TRIPVENTORY_CLAIM_MODEL='Gemini 4 Hydrogen' TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  gate 0 '' TRIPVENTORY_CLAIM_MODEL=gpt-6-luna TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  # A per-ticket Model: override replaces the profile primary for fresh claims.
  gate 4 'not recommended for a fresh claim' TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  # A web ticket needs the capability declared, not merely left unset.
  GATE_TICKET=TV-980
  gate 4 'declare TRIPVENTORY_CAPS' TRIPVENTORY_CLAIM_MODEL=claude-sonnet-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  gate 4 'needs web that TRIPVENTORY_CAPS does not declare' TRIPVENTORY_CAPS=render \
    TRIPVENTORY_CLAIM_MODEL=claude-sonnet-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  gate 0 '' TRIPVENTORY_CAPS=web TRIPVENTORY_CLAIM_MODEL=claude-sonnet-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  gate 4 'forbidden for this tier or effective Needs' TRIPVENTORY_CAPS=web TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  gate 4 'forbidden for this tier or effective Needs' TRIPVENTORY_CAPS=web TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  # Vision is inspection by the model. Rendering screenshots never satisfies it, and a text-only model never claims it.
  GATE_TICKET=TV-984
  gate 4 'declare TRIPVENTORY_CAPS' TRIPVENTORY_CLAIM_MODEL=claude-sonnet-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  gate 4 'needs vision that TRIPVENTORY_CAPS does not declare' TRIPVENTORY_CAPS=render \
    TRIPVENTORY_CLAIM_MODEL=claude-sonnet-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  gate 4 'forbidden for this tier or effective Needs' TRIPVENTORY_CAPS=vision TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  gate 0 '' TRIPVENTORY_CAPS=vision,render TRIPVENTORY_CLAIM_MODEL=gemini-4-hydrogen TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  gate 0 'COST_WARNING' TRIPVENTORY_CAPS=vision,render TRIPVENTORY_CLAIM_MODEL=claude-sonnet-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
  # Legacy MED tickets without Run: keep explicit claims with unknown provenance.
  GATE_TICKET=TV-982
  gate 4 'forbidden for this tier or effective Needs' TRIPVENTORY_CLAIM_MODEL='Gemini 4 Carbon' TRIPVENTORY_CLAIM_REASONING_EFFORT=high
  gate 0 '' TRIPVENTORY_CLAIM_AGENT=codex
done
# Opus warns below HIGH. Haiku stays LOW only.
(
  export MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md" BACKLOG_FILE="$tmp/tier-efforts.md"
  printf '### TV-9902 - Med UI Opus\n**PLANNED** · Med · S · P1 · Depends: none\n- **Run:** ui · Why: Bounded Medium work.\n' >"$BACKLOG_FILE"
  printf '\n### TV-9903 - High UI Opus\n**PLANNED** · High · S · P1 · Depends: none\n- **Run:** ui · Why: Opus medium is the High-tier slot.\n' >>"$BACKLOG_FILE"
  printf '\n### TV-9904 - Med art Sonnet\n**PLANNED** · Med · S · P1 · Depends: none\n- **Run:** art · Why: Sonnet at Medium.\n' >>"$BACKLOG_FILE"
  printf '\n### TV-9905 - Med code Haiku\n**PLANNED** · Med · S · P1 · Depends: none\n- **Run:** code · Why: Haiku is LOW only.\n' >>"$BACKLOG_FILE"
  printf '\n### TV-9906 - Low code Haiku\n**PLANNED** · Low · XS · P1 · Depends: none\n- **Run:** code · Why: Haiku is LOW work.\n' >>"$BACKLOG_FILE"
  n=20
  for p in art research source-research; do
    printf '\n### TV-99%02d - Med %s Opus\n**PLANNED** · Med · S · P1 · Depends: none\n- **Run:** %s · Why: Bounded Medium work.\n' "$n" "$p" "$p" >>"$BACKLOG_FILE"
    printf '\n### TV-99%02d - High %s Opus\n**PLANNED** · High · S · P1 · Depends: none\n- **Run:** %s · Why: Opus medium is the High-tier slot.\n' "$((n + 1))" "$p" "$p" >>"$BACKLOG_FILE"
    n=$((n + 2))
  done
  for GATE_MODE in '' --direct; do
    GATE_TICKET=TV-9902
    gate 0 'COST_WARNING' TRIPVENTORY_MODELS=claude-opus-5-6 TRIPVENTORY_CAPS=web-research,vision,render \
      TRIPVENTORY_CLAIM_MODEL=claude-opus-5-6 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
    GATE_TICKET=TV-9903
    gate 0 '' TRIPVENTORY_MODELS=claude-opus-5-6 TRIPVENTORY_CAPS=web-research,vision,render \
      TRIPVENTORY_CLAIM_MODEL=claude-opus-5-6 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
    gate 4 'effort low is below the recommended medium' TRIPVENTORY_MODELS=claude-opus-5-6 TRIPVENTORY_CAPS=web-research,vision,render \
      TRIPVENTORY_CLAIM_MODEL=claude-opus-5-6 TRIPVENTORY_CLAIM_REASONING_EFFORT=low
    GATE_TICKET=TV-9904
    gate 0 '' TRIPVENTORY_MODELS=claude-sonnet TRIPVENTORY_CAPS=web-research,vision,render \
      TRIPVENTORY_CLAIM_MODEL=claude-sonnet TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
    gate 4 'effort low is below the recommended medium' TRIPVENTORY_MODELS=claude-sonnet TRIPVENTORY_CAPS=web-research,vision,render \
      TRIPVENTORY_CLAIM_MODEL=claude-sonnet TRIPVENTORY_CLAIM_REASONING_EFFORT=low
    GATE_TICKET=TV-9905
    gate 4 'forbidden for this tier or effective Needs' TRIPVENTORY_MODELS=claude-haiku-5-5 \
      TRIPVENTORY_CLAIM_MODEL=claude-haiku-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
    GATE_TICKET=TV-9906
    gate 0 '' TRIPVENTORY_MODELS=claude-haiku-5-5 \
      TRIPVENTORY_CLAIM_MODEL=claude-haiku-5-5 TRIPVENTORY_CLAIM_REASONING_EFFORT=high
    for GATE_TICKET in TV-9920 TV-9922 TV-9924; do
      gate 0 'COST_WARNING' TRIPVENTORY_MODELS=claude-opus-5-6 TRIPVENTORY_CAPS=web-research,vision,render \
        TRIPVENTORY_CLAIM_MODEL=claude-opus-5-6 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
    done
    for GATE_TICKET in TV-9921 TV-9923 TV-9925; do
      gate 0 '' TRIPVENTORY_MODELS=claude-opus-5-6 TRIPVENTORY_CAPS=web-research,vision,render \
        TRIPVENTORY_CLAIM_MODEL=claude-opus-5-6 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
      gate 4 'effort low is below the recommended medium' TRIPVENTORY_MODELS=claude-opus-5-6 TRIPVENTORY_CAPS=web-research,vision,render \
        TRIPVENTORY_CLAIM_MODEL=claude-opus-5-6 TRIPVENTORY_CLAIM_REASONING_EFFORT=low
    done
  done
  # The High-tier floor: a table slot below Medium is never a fresh claim, even on HIGH work.
  sed '/^| ui | /s/Claude Opus 5.6 · medium/Claude Opus 5.6 · low/' "$root/docs/agent/MODEL_GUIDE.md" >"$tmp/opus-low-guide.md"
  grep -q 'Claude Opus 5.6 · low' "$tmp/opus-low-guide.md"
  GATE_TICKET=TV-9903 GATE_MODE=--direct
  MODEL_GUIDE_FILE="$tmp/opus-low-guide.md" gate 4 'effort low is below the recommended medium' TRIPVENTORY_MODELS=claude-opus-5-6 \
    TRIPVENTORY_CAPS=web-research,vision,render TRIPVENTORY_CLAIM_MODEL=claude-opus-5-6 TRIPVENTORY_CLAIM_REASONING_EFFORT=low
)
# Unprofiled LOW still requires known provenance.
printf '\n### TV-989 - Legacy LOW\n**PLANNED** · Low · XS · P1 · Depends: none\n' >>"$BACKLOG_FILE"
GATE_MODE=--direct GATE_TICKET=TV-989
gate 4 'explicit LOW claims require' TRIPVENTORY_CLAIM_AGENT=codex
gate 0 'COST_WARNING' TRIPVENTORY_CLAIM_MODEL=gpt-6.2-sol TRIPVENTORY_CLAIM_REASONING_EFFORT=high
gate 0 '' TRIPVENTORY_CLAIM_MODEL=glm-5.3 TRIPVENTORY_CLAIM_REASONING_EFFORT=medium
# A premium-only profile is still runnable.
cp "$BACKLOG_FILE" "$tmp/pre-low-premium.md"
cat >>"$BACKLOG_FILE" <<'EOT'
### TV-9890 - Premium-only LOW
**PLANNED** · Low · XS · P1 · Depends: none · Lanes: research/high
- **Run:** research · Why: no affordable LOW slot in the fixture.
EOT
sed "/^| research | /s/Model A · high | Model C · high/Model C · high | Model A · high/" "$tmp/guide.md" >"$tmp/premium-guide.md"
MODEL_GUIDE_FILE="$tmp/premium-guide.md" dispatch --doctor >/dev/null
cp "$tmp/pre-low-premium.md" "$BACKLOG_FILE"
# The real guide is complete: every profile model is known, compatible and claimable.
MODEL_GUIDE_FILE="$root/docs/agent/MODEL_GUIDE.md" BACKLOG_FILE="$root/docs/implementation/NEXT_BACKLOG.md" \
  STATUS_DIR="$root/docs/implementation/status" dispatch --doctor >/dev/null
printf 'Execution profile tests passed\n'
) >"$tmp/execution-profiles.log" 2>&1 &
profiles_pid=$!
bash "$root/scripts/test-claim-integration.sh"

# Ticket status documents follow the completion rules (AGENTS.md "Completion and verification"); the doctor enforces
# them for TV-NNN.md only, with its own fixture so the rules are tested in isolation.
rules="$tmp/status-rules"
mkdir -p "$rules/status"
cat >"$rules/backlog.md" <<'EOF2'
### TV-200 - Rules fixture
**PLANNED** · Low · XS · Depends: none · Lanes: rules-fixture
- **Run:** code-low · Why: fixture.
EOF2
doctor_rules() { BACKLOG_FILE="$rules/backlog.md" STATUS_DIR="$rules/status" OPEN_PRS_TEXT="" bash "$root/scripts/backlog-item.sh" --doctor; }
expect_rules() {
  local want="$1" got=0
  if doctor_rules >"$rules/out" 2>&1; then got=0; else got=$?; fi
  [ "$got" = "$want" ] || { echo "FAIL status rules expected $want got $got:"; cat "$rules/out"; exit 1; }
}
rm -f "$rules/status"/*
expect_rules 0
printf '# TV-201\n\n**Status:** IMPLEMENTED\n\n## Data coverage\n- two rows entered\n' >"$rules/status/TV-201.md"
expect_rules 0
printf '# TV-202\n\n**Status:** IMPLEMENTED\n\n## Open\n- rows still to enter\n' >"$rules/status/TV-202.md"
expect_rules 2
grep -q "TV-202: IMPLEMENTED but 'Open' lists open items" "$rules/out" || { echo "FAIL missing open-items message"; exit 1; }
rm -f "$rules/status/TV-202.md"
printf '# TV-203\n\n**Status:** IN_PROGRESS\n\nPENDING tests\n' >"$rules/status/TV-203.md"
expect_rules 2
grep -q "TV-203: line 5: PENDING without a named external dependency" "$rules/out" || { echo "FAIL missing PENDING message"; exit 1; }
rm -f "$rules/status/TV-203.md"
printf '# TV-204\n\n**Status:** IN_PROGRESS\n\nPENDING: owner decision OD-13 review\n' >"$rules/status/TV-204.md"
expect_rules 0
rm -f "$rules/status/TV-204.md"
printf '# TV-206\n\n**Status:** IN_PROGRESS\n\n- A prose mention of PENDING is not a declaration.\n' >"$rules/status/TV-206.md"
expect_rules 0
rm -f "$rules/status/TV-206.md"
printf '# TV-207\n\n**Status:** IN_PROGRESS\n\n- PENDING: owner\n' >"$rules/status/TV-207.md"
expect_rules 2
grep -q "TV-207: line 5: PENDING without a named external dependency" "$rules/out" || { echo "FAIL generic owner accepted"; exit 1; }
rm -f "$rules/status/TV-207.md"
printf '# TV-208\n\n**Status:** PENDING (Needs: web)\n' >"$rules/status/TV-208.md"
expect_rules 0
rm -f "$rules/status/TV-208.md"
printf '# TV-209\n\n**Status:** PENDING: TV-209\n' >"$rules/status/TV-209.md"
expect_rules 2
grep -q "TV-209: line 3: PENDING without a named external dependency" "$rules/out" || { echo "FAIL self-reference accepted"; exit 1; }
printf '# TV-209\n\n**Status:** PENDING (Needs: TV-209)\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: [status](https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md#open)\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: [status](https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-208.md)\n' >"$rules/status/TV-209.md"
expect_rules 0
printf '# TV-209\n\n**Status:** PENDING: TV-209 awaits TV-208\n' >"$rules/status/TV-209.md"
expect_rules 0
printf '# TV-209\n\n**Status:** PENDING: needs: TV-209.\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: `TV-209`\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: **TV-209**\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: TV-209-\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: [TV-209](https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md)\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: .\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: ..\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: [status](https://other.example/docs/implementation/status/TV-209.md)\n' >"$rules/status/TV-209.md"
expect_rules 0
printf '# TV-209\n\n**Status:** PENDING: needs: TV-209, TV-208\n' >"$rules/status/TV-209.md"
expect_rules 0
printf '# TV-209\n\n**Status:** PENDING: needs: TV-209, .\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: TV-209, TV-209\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: TV-209 and web\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: https://github.com/mkordas/tripventory/blob/main/docs/implementation/NEXT_BACKLOG.md#tv-209\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: TV-209.md\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: TV-0209\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: https://github.com/other/repo/blob/main/docs/implementation/NEXT_BACKLOG.md#tv-209\n' >"$rules/status/TV-209.md"
expect_rules 0
printf '# TV-209\n\n**Status:** PENDING: needs: https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-0209.md\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: https://github.com/mkordas/tripventory/blob/main/docs/other/TV-209.md\n' >"$rules/status/TV-209.md"
expect_rules 0
printf '# TV-209\n\n**Status:** PENDING: needs: **https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md**\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: `https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md`\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: _https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md_\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: (https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md)\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: http://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: https://www.github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: [x](https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md "status")\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: <https://github.com/mkordas/tripventory/blob/main/docs/implementation/status/TV-209.md>\n' >"$rules/status/TV-209.md"
expect_rules 2
printf '# TV-209\n\n**Status:** PENDING: needs: [x](https://other.example/docs/implementation/status/TV-209.md "status")\n' >"$rules/status/TV-209.md"
expect_rules 0
rm -f "$rules/status/TV-209.md"
printf '# TV-205\n\nNo status line here.\n' >"$rules/status/TV-205.md"
expect_rules 2
rm -f "$rules/status/TV-205.md"
printf '# TV-205\n\n**Status:**\n\n## Verification\n- Local command passed\n' >"$rules/status/TV-205.md"
expect_rules 2
grep -Fq 'TV-205: missing **Status:** line' "$rules/out"
rm -f "$rules/status/TV-205.md"
printf '**Status:** IMPLEMENTED\n\n## Open\n- not a ticket document\n' >"$rules/status/README.md"
expect_rules 0
echo "status rule tests passed"
# A delivery prerequisite opens the research lanes; incomplete lane coverage does not reopen it.
cat >>"$rules/backlog.md" <<'EOT'
### TV-210 - Airport research fixture
**PLANNED** · Low · XS · Depends: TV-200 · Lanes: research-fixture, file/airport-knowledge-identities
- **Run:** source-research · Needs: web-research · Why: independently finds official sources.
### TV-211 - Later airport research fixture
**PLANNED** · Low · XS · Depends: TV-200 · Lanes: research-later, file/airport-knowledge-identities
- **Run:** source-research · Needs: web-research · Why: independently finds official sources.
EOT
research_ready() {
  BACKLOG_FILE="$rules/backlog.md" STATUS_DIR="$rules/status" OPEN_PRS_TEXT="" TRIPVENTORY_CAPS=web \
    bash "$root/scripts/backlog-item.sh" --ready low
}
printf '**Status:** IN_PROGRESS\n' >"$rules/status/TV-200.md"
[[ "$(research_ready)" != *TV-210* ]] || { echo "FAIL research opened before foundation"; exit 1; }
printf '**Status:** IMPLEMENTED\n' >"$rules/status/TV-200.md"
ready="$(research_ready)"
[[ "$ready" == *TV-210* && "$ready" == *TV-211* ]] || { echo "FAIL research not ready after foundation"; exit 1; }
printf '**Status:** IN_PROGRESS\n' >"$rules/status/TV-211.md"
[[ "$(research_ready)" == *TV-210* ]] || { echo "FAIL unfinished sibling blocked research"; exit 1; }
research_claim() {
  BACKLOG_FILE="$rules/backlog.md" STATUS_DIR="$rules/status" OPEN_PRS_TEXT="" TRIPVENTORY_CAPS="$1" \
    bash "$root/scripts/backlog-item.sh" --claimable TV-210
}
if research_claim "" >"$rules/out" 2>&1; then
  echo "FAIL research claimed without web"
  exit 1
fi
grep -qi 'web' "$rules/out" || { echo "FAIL research rejected for a reason other than web"; cat "$rules/out"; exit 1; }
if research_claim "web" >"$rules/out" 2>&1; then
  echo "FAIL known-URL web claimed a source discovery ticket"
  exit 1
fi
grep -Fq 'web-research' "$rules/out"
research_claim "web-research"
research_route() {
  BACKLOG_FILE="$rules/backlog.md" STATUS_DIR="$rules/status" OPEN_PRS_TEXT="" TRIPVENTORY_CAPS="$1" \
    TRIPVENTORY_MODELS="$2" bash "$root/scripts/backlog-item.sh" --wave low
}
[[ "$(research_route web claude-sonnet)" != *TV-210* ]]
[[ "$(research_route web-research glm-5.3)" != *TV-210* ]]
[[ "$(research_route web-research claude-sonnet)" == *TV-210* ]]
[[ "$(research_route web-research gemini-helium)" == *TV-210* ]]
research_metadata() {
  BACKLOG_FILE="$rules/backlog.md" STATUS_DIR="$rules/status" OPEN_PRS_TEXT="" TRIPVENTORY_CAPS="$1" \
    TRIPVENTORY_CLAIM_MODEL=gemini-helium TRIPVENTORY_CLAIM_REASONING_EFFORT=medium \
    bash "$root/scripts/backlog-item.sh" --claim-metadata TV-210 --direct
}
if research_metadata web >"$rules/out" 2>&1; then echo "FAIL metadata let plain web through"; exit 1; fi
grep -Fq 'web-research' "$rules/out"
research_metadata web-research >"$rules/out"
grep -Fxq -- '- model: `gemini-helium`' "$rules/out"
rm -f "$rules/status/TV-211.md"
wave="$(research_route web-research gemini-helium)"
[[ "$wave" == *TV-210* && "$wave" != *TV-211* ]] || { echo "FAIL shared identity lane offered two writers"; exit 1; }
if BACKLOG_FILE="$rules/backlog.md" STATUS_DIR="$rules/status" OPEN_PRS_TEXT="TV-210 - Airport research fixture" \
    TRIPVENTORY_CAPS=web-research TRIPVENTORY_MODELS=gemini-helium \
    bash "$root/scripts/backlog-item.sh" --claimable TV-211 >"$rules/out" 2>&1; then
  echo "FAIL shared identity lane allowed a second claim"; exit 1
fi
grep -Fq "busy write lane" "$rules/out"
echo "airport research dependency tests passed"

wait_for_profiles
echo "OK backlog-item self-test passed"

# Render-only tickets need an actual rendering path, not a vision model if the
# base environment already supplies render. Otherwise route capability-first.
(
  export BACKLOG_FILE="$tmp/render-reservation.md" STATUS_DIR="$tmp/render-status"
  mkdir -p "$STATUS_DIR" "$tmp/reservation-bin"
  cat >"$BACKLOG_FILE" <<'EOT'
### TV-1 - Research
**PLANNED** · Low · XS · P0 · Depends: none · Lanes: research
- **Run:** source-research · Why: public research.
### TV-2 - Render
**PLANNED** · Low · XS · P1 · Depends: none · Lanes: render
- **Run:** mech · Needs: render · Why: generate images.
### TV-3 - Ordinary code
**PLANNED** · Low · XS · P2 · Depends: none · Lanes: shared/lane
- **Run:** code-low · Why: basic implementation.
### TV-4 - Merged pending status
**IN_PROGRESS** · Med · XS · P1 · Depends: none · Lanes: shared
- **Run:** code · Why: fixture.
### TV-5 - Orphan
**IN_PROGRESS** · Low · XS · P1 · Depends: none · Lanes: orphan
- **Run:** code-low · Why: fixture.
EOT
  export TRIPVENTORY_MODELS=glm-5.3,gemini-helium TRIPVENTORY_CAPS=vision,render,web,web-research
  export TRIPVENTORY_ROUTE_BASE_MODEL=glm-5.3 TRIPVENTORY_ROUTE_VISUAL_MODEL=gemini-helium
  export TRIPVENTORY_ROUTE_RESEARCH_MODEL=gemini-helium TRIPVENTORY_ROUTE_BASE_CAPS=none
  export TRIPVENTORY_FIXED_EFFORT=medium TRIPVENTORY_FIXED_EFFORT_MODEL=glm-5.3
  export OPEN_PRS_TEXT=''
  select_fixture() { bash "$root/scripts/backlog-item.sh" "$@"; }
  [[ "$(select_fixture --run-model TV-2)" == 'gemini-helium high' ]]
  [[ "$(select_fixture --run-route TV-2)" == visual ]]
  [[ "$(TRIPVENTORY_ROUTE_BASE_CAPS=render select_fixture --run-model TV-2)" == 'glm-5.3 medium' ]]
  [[ "$(select_fixture --next low | head -n1)" == '### TV-1 - Research' ]]
  [[ "$(TRIPVENTORY_DEFER_RESEARCH=1 select_fixture --next low | head -n1)" == "### TV-3 - Ordinary code" ]]
  [[ "$(TRIPVENTORY_DEFER_RESEARCH=1 TRIPVENTORY_SKIP_LOCAL_TICKET=TV-3 select_fixture --next low | head -n1)" == "### TV-2 - Render" ]]
  [[ "$(select_fixture --run-model TV-3)" == 'glm-5.3 medium' ]]
  sha=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
  export MERGED_FIXTURE_SHA="$sha"
  cat >"$tmp/reservation-bin/gh" <<'EOT'
#!/usr/bin/env bash
[[ ${DENY_MERGED_LOOKUP:-0} == 0 ]] || exit 1
printf 'main\ttv-4-merged\t%s\tmkordas/tripventory\tmkordas/tripventory\t%s\n' "$MERGED_FIXTURE_SHA" "${CLOSED_FIXTURE_STATE:-merged}"
if [[ ${AMBIGUOUS_TERMINAL:-0} == 1 ]]; then
  printf 'main\ttv-4-merged\t%s\tmkordas/tripventory\tmkordas/tripventory\tclosed\n' "$MERGED_FIXTURE_SHA"
fi
EOT
  chmod +x "$tmp/reservation-bin/gh"
  export PATH="$tmp/reservation-bin:$PATH"
  export OPEN_PRS_TEXT="branch tv-4-merged $sha"
  select_fixture --claimable TV-3
  if CLOSED_FIXTURE_STATE=closed select_fixture --claimable TV-3 >/dev/null 2>&1; then echo "FAIL released closed unmerged writer"; exit 1; fi
  if CLOSED_FIXTURE_STATE=closed select_fixture --claimable TV-4 >/dev/null 2>&1; then echo "FAIL automatically reclaimed closed PR"; exit 1; fi
  # A terminal branch is not proof of completion or permission to steal a writer.
  # Owner recovery requires a PLANNED status, an exact closed ref, no competing
  # open PR or branch, and explicit stopped-writer confirmation at the outer CLI.
  if CLOSED_FIXTURE_STATE=closed select_fixture --closed-recovery-check TV-4 tv-4-merged "$sha"; then exit 1; else [[ "$?" == 4 ]]; fi
  printf '# TV-4 status\n\n**Status:** PLANNED (remaining verification reopened)\n' >"$STATUS_DIR/TV-4.md"
  CLOSED_FIXTURE_STATE=closed select_fixture --closed-recovery-check TV-4 tv-4-merged "$sha"
  if CLOSED_FIXTURE_STATE=closed select_fixture --closed-recovery-check TV-4 tv-4-merged bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb; then exit 1; else [[ "$?" == 4 ]]; fi
  if OPEN_PRS_TEXT="$OPEN_PRS_TEXT"$'\n#77 ticket TV-4 tv-4-other' CLOSED_FIXTURE_STATE=closed select_fixture --closed-recovery-check TV-4 tv-4-merged "$sha"; then exit 1; else [[ "$?" == 4 ]]; fi
  if OPEN_PRS_TEXT="$OPEN_PRS_TEXT"$'\nbranch tv-4-other bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb' CLOSED_FIXTURE_STATE=closed select_fixture --closed-recovery-check TV-4 tv-4-merged "$sha"; then exit 1; else [[ "$?" == 4 ]]; fi
  if select_fixture --closed-recovery-check TV-4 tv-4-merged "$sha"; then exit 1; else [[ "$?" == 4 ]]; fi
  if select_fixture --recover-closed TV-4 tv-4-merged "$sha"; then exit 1; else [[ "$?" == 2 ]]; fi
  # A reviewed exact merged resume marker may retry unfinished acceptance;
  # no other branch/head or unavailable lookup may grant it.
  if select_fixture --claimable TV-4; then exit 1; else [[ "$?" == 4 ]]; fi
  python3 - "$BACKLOG_FILE" "$sha" <<'PYTEST'
from pathlib import Path
import sys
p = Path(sys.argv[1])
p.write_text(p.read_text().replace("### TV-5 - Orphan", "- **Resume merged claim:** `tv-4-merged` @ `" + sys.argv[2] + "`.\n\n### TV-5 - Orphan"))
PYTEST
  # Exact branch provenance does not say which acceptance remains.
  if select_fixture --claimable TV-4; then exit 1; else [[ "$?" == 4 ]]; fi
  printf '**Remaining acceptance:** #4 @ %s — Cover the missing case.\n' "$sha" >>"$STATUS_DIR/TV-4.md"
  TRIPVENTORY_ROUTE_BASE_MODEL=glm-5.3 TRIPVENTORY_FIXED_EFFORT=high select_fixture --claimable TV-4
  if CLOSED_FIXTURE_STATE=closed select_fixture --claimable TV-4; then exit 1; else [[ "$?" == 4 ]]; fi
  if DENY_MERGED_LOOKUP=1 select_fixture --claimable TV-4; then exit 1; else [[ "$?" == 4 ]]; fi
  if AMBIGUOUS_TERMINAL=1 select_fixture --claimable TV-4; then exit 1; else [[ "$?" == 4 ]]; fi
  rm "$STATUS_DIR/TV-4.md"
  select_fixture --doctor --summary-only | grep -q "Backlog validation PASS"
  select_fixture --explain-tier low | grep -q 'possible abandoned claim: no open PR or live branch'
  if select_fixture --claimable TV-4 >/dev/null 2>&1; then echo 'FAIL reclaimed merged ticket'; exit 1; fi
  export OPEN_PRS_TEXT="branch tv-4-merged bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
  if select_fixture --claimable TV-3 >/dev/null 2>&1; then echo 'FAIL released changed branch'; exit 1; fi
  select_fixture --explain-tier low | grep -q 'shared/lane ↔ shared'
  export OPEN_PRS_TEXT="branch tv-4-merged $sha"
  if DENY_MERGED_LOOKUP=1 select_fixture --claimable TV-3 >/dev/null 2>&1; then echo 'FAIL released unverified branch'; exit 1; fi
  export OPEN_PRS_TEXT="#77 ticket TV-4 tv-4-merged"$'\n'"branch tv-4-merged $sha"
  if select_fixture --claimable TV-3 >/dev/null 2>&1; then echo 'FAIL released open PR'; exit 1; fi
)
echo 'OK capability-first and reservation reconciliation tests passed'

# Exercise the owner-only mutation against throwaway Git refs (not GitHub).
(
  # Exercise a symlinked temp directory even on Linux (macOS /var -> /private/var).
  mkdir -p "$tmp/closed-recovery"
  ln -s "$tmp/closed-recovery" "$tmp/recovery-link"
  recovery="$tmp/recovery-link"
  mkdir -p "$recovery/bin" "$recovery/work/scripts" "$recovery/work/docs/implementation/status" "$recovery/work/docs/agent"
  recovery="$(cd "$recovery" && pwd -P)"
  git init -q --bare --initial-branch=main "$recovery/origin"
  cd "$recovery/work"
  git init -q --initial-branch=main
  git config user.name "Recovery fixture"
  git config user.email "recovery@example.invalid"
  git config commit.gpgsign false
  cp "$root/scripts/backlog-item.sh" "$root/scripts/next-packet.py" scripts/
  cp "$root/docs/agent/MODEL_GUIDE.md" docs/agent/
  printf '### TV-1 - Recovery fixture\n**PLANNED** · Med · S · Lanes: fixture/recovery\n- **Run:** code · Why: fixture.\n' > docs/implementation/NEXT_BACKLOG.md
  printf '**Status:** PLANNED\n' > docs/implementation/status/TV-1.md
  git add . && git commit -qm base
  git remote add origin "$recovery/origin"
  git push -qu origin main
  git switch -qc tv-1-closed
  git commit --allow-empty -qm partial
  git push -q origin HEAD
  head="$(git rev-parse HEAD)"
  git switch -q main
  export RECOVERY_ROOT="$recovery" RECOVERY_HEAD="$head" RECOVERY_REAL_GIT="$(command -v git)"
  cat > "$recovery/bin/git" <<'GIT'
#!/usr/bin/env bash
if [[ "${1-}" == -C && "${2-}" -ef "$RECOVERY_ROOT/work" && "${3-}" == remote && "${4-}" == get-url ]]; then
  [[ "$("$RECOVERY_REAL_GIT" -C "$2" config --get remote.origin.url)" == "$RECOVERY_ROOT/origin" ]] || exit 95
  printf '%s\n' 'https://github.com/mkordas/tripventory.git'
  exit
fi
exec "$RECOVERY_REAL_GIT" "$@"
GIT
  cat > "$recovery/bin/gh" <<'GH'
#!/usr/bin/env bash
case "$*" in
  'api user --jq .login') echo mkordas ;;
  *state=closed*) printf 'main\ttv-1-closed\t%s\tmkordas/tripventory\tmkordas/tripventory\tclosed\n' "$RECOVERY_HEAD" ;;
  *state=open*)
    if [[ "${REOPEN_RACE:-0}" == 1 && "$*" == *'@tsv'* ]]; then printf 'TV-1 reopened\ttv-1-closed\n'; fi ;;
  *) exit 99 ;;
esac
GH
  chmod +x "$recovery/bin/git" "$recovery/bin/gh"
  export PATH="$recovery/bin:$PATH"
  # These inputs are normally set by the running test's previous fixture.
  unset BACKLOG_FILE STATUS_DIR MODEL_GUIDE_FILE OPEN_PRS_TEXT SKIP_GH
  if REOPEN_RACE=1 bash scripts/backlog-item.sh --recover-closed TV-1 tv-1-closed "$head" --writer-stopped; then
    echo 'FAIL reopened PR reservation deleted'; exit 1
  else [[ "$?" == 4 ]]; fi
  [[ "$(git ls-remote origin refs/heads/tv-1-closed | cut -f1)" == "$head" ]]
  bash scripts/backlog-item.sh --recover-closed TV-1 tv-1-closed "$head" --writer-stopped
  [[ -z "$(git ls-remote origin refs/heads/tv-1-closed)" ]]
  [[ "$(git branch --show-current)" == main ]]
  [[ "$(git rev-parse HEAD)" == "$(git ls-remote origin refs/heads/main | cut -f1)" ]]
)
echo 'OK owner-confirmed exact closed-recovery integration'

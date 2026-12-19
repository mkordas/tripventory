#!/usr/bin/env bash
# Read-only entry point shared by Linux/cloud and the interactive Mac launcher.
set -eu
here="$(cd "$(dirname "$0")" && pwd -P)"
# gh api expands repository placeholders. A fork, Enterprise host or inherited
# GH_REPO must not make us plan against another repository's open-PR queue.
export GH_HOST=github.com GH_REPO=github.com/mkordas/tripventory
export GITHUB_REPOSITORY=mkordas/tripventory

usage() {
  printf '%s\n' 'Usage: scripts/next-workflow.sh plan low|med|high | plan --ticket TV-123 | ci PR FULL_HEAD_SHA' >&2
  exit 2
}

case "${1:-}" in
  plan)
    case "$#:${2:-}" in
      2:low|2:med|2:high)
        # Backlog selection checks branch-only claims via git ls-remote origin.
        # Pin that source as well as gh api, or a fork yields a mixed queue.
        origin="$(git -C "$here/.." remote get-url origin 2>/dev/null)" || origin=""
        case "$origin" in
          https://github.com/mkordas/tripventory.git|https://github.com/mkordas/tripventory|git@github.com:mkordas/tripventory.git) ;;
          *) printf '%s\n' 'Cannot select automatically without canonical Tripventory origin; use plan --ticket TV-123 for a named packet.' >&2; exit 3 ;;
        esac
        set -- --next "$2"
        ;;
      3:--ticket) [[ "$3" =~ ^TV-[0-9]+$ ]] || usage; set -- --ticket "$3" ;;
      *) usage ;;
    esac
    # Agent-facing planning always uses real checkout and open-PR data, not test overrides.
    # TRIPVENTORY_MODELS and TRIPVENTORY_CAPS are the agent's own declaration and pass through.
    unset OPEN_PRS_TEXT SKIP_GH BACKLOG_FILE STATUS_DIR MODEL_GUIDE_FILE
    exec python3 -I "$here/next-packet.py" "$@"
    ;;
  ci)
    [[ $# == 3 && "$2" =~ ^[1-9][0-9]*$ && "$3" =~ ^[[:xdigit:]]{40}$ ]] || usage
    head="$(printf '%s' "$3" | LC_ALL=C tr 'A-F' 'a-f')"
    rc=0
    status="$(python3 -I "$here/wait-ci.py" "$2" --expect-head "$head" --once --summary-only)" || rc=$?
    if [[ "$rc" == 3 && -z "$status" ]]; then
      printf '%s\n' 'STATUS EVIDENCE_UNAVAILABLE'
    elif [[ -n "$status" ]]; then
      printf '%s\n' "$status"
    fi
    if [[ "$rc" == 1 ]]; then
      # Diagnose only the failed runs identified by the exact-head waiter.
      # PR-number mode could choose a green Tripventory CI run for a failed metadata check.
      diagnosed=false
      while IFS= read -r line; do
        [[ "$line" == 'FAILED_IDS '* ]] || continue
        read -r -a failed_runs <<< "${line#FAILED_IDS }"
        for run in "${failed_runs[@]}"; do
          [[ "$run" =~ ^[1-9][0-9]{9,}$ ]] || continue
          diagnosed=true
          bash "$here/ci-failures.sh" "$run" --expect-head "$head" || true
        done
      done <<< "$status"
      if [[ "$diagnosed" == false ]]; then
        printf '%s\n' 'No failed run ID in the exact CI verdict; see the failure above.'
      fi
    fi
    exit "$rc"
    ;;
  *) usage ;;
esac

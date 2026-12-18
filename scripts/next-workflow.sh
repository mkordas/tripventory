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
    unset OPEN_PRS_TEXT SKIP_GH BACKLOG_FILE STATUS_DIR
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
      # The reader independently revalidates the SHA; no repeat of the status poll.
      bash "$here/ci-failures.sh" "$2" --expect-head "$head" || true
    fi
    exit "$rc"
    ;;
  *) usage ;;
esac

#!/usr/bin/env bash
# Read-only entry point shared by Linux/cloud and the interactive Mac launcher.
set -eu
here="$(cd "$(dirname "$0")" && pwd -P)"

usage() {
  printf '%s\n' 'Usage: scripts/next-workflow.sh plan low|med|high | plan --ticket TV-123 | ci PR FULL_HEAD_SHA' >&2
  exit 2
}

case "${1:-}" in
  plan)
    case "$#:${2:-}" in
      2:low|2:med|2:high) set -- --next "$2" ;;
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
    export GITHUB_REPOSITORY=mkordas/tripventory
    umask 077
    status="$(mktemp "${TMPDIR:-/tmp}/tripventory-ci-status.XXXXXXXX")"
    trap 'rm -f -- "$status"' EXIT
    rc=0
    python3 -I "$here/wait-ci.py" "$2" --expect-head "$head" --once --summary-only >"$status" || rc=$?
    if [[ "$rc" == 3 && ! -s "$status" ]]; then
      printf '%s\n' 'STATUS EVIDENCE_UNAVAILABLE'
    else
      cat "$status"
    fi
    if [[ "$rc" == 1 ]]; then
      # The reader independently revalidates the SHA; no repeat of the status poll.
      bash "$here/ci-failures.sh" "$2" --expect-head "$head" || true
    fi
    exit "$rc"
    ;;
  *) usage ;;
esac

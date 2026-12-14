#!/usr/bin/env bash
# Read the owner's explicit request ordering from GitHub, not runner arrival order.
# Exit 0 current, 3 superseded, other nonzero fail closed.
preview_current_request() {
  local rows newest
  [[ -n "${PREVIEW_CONTROL_TOKEN:-}" && "${GITHUB_RUN_ID:-}" =~ ^[0-9]+$ &&
     "${GITHUB_RUN_NUMBER:-}" =~ ^[0-9]+$ && "${GITHUB_RUN_ATTEMPT:-}" =~ ^[0-9]+$ ]] || return 2
  rows="$(GH_TOKEN="$PREVIEW_CONTROL_TOKEN" gh api --paginate \
    "repos/$GITHUB_REPOSITORY/actions/workflows/pr-preview.yml/runs?event=pull_request_target&per_page=100" \
    | jq -r --arg owner "$GITHUB_REPOSITORY_OWNER" '.workflow_runs[] | select(.actor.login == $owner and (.display_title | startswith("TV preview request "))) | [.run_number,.run_attempt,.id] | @tsv')" || return 2
  newest="$(printf '%s\n' "$rows" | sort -t )"
  [[ "$newest" =~ ^[0-9]+$'\t'[0-9]+$'\t'[0-9]+$ ]] || return 2
  if [[ "$newest" == "$GITHUB_RUN_NUMBER"$'\t'"$GITHUB_RUN_ATTEMPT"$'\t'"$GITHUB_RUN_ID" ]]; then return 0; fi
  # The API may not yet show this run; do not treat an older result as authority.
  if (( ${newest%%$'\t'*} > GITHUB_RUN_NUMBER )); then return 3; fi
  if (( ${newest%%$'\t'*} == GITHUB_RUN_NUMBER )); then
    local rest="${newest#*$'\t'}"
    if (( ${rest%%$'\t'*} > GITHUB_RUN_ATTEMPT )); then return 3; fi
  fi
  return 2
}

# Sourced by the control scripts. Standalone use gates a workflow step.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  set -euo pipefail
  rc=0
  preview_current_request || rc=$?
  case "$rc" in
    0) printf 'current=true\n' >>"$GITHUB_OUTPUT" ;;
    3) printf 'current=false\n' >>"$GITHUB_OUTPUT"; echo "Superseded by a newer explicit request." ;;
    *) echo "Cannot establish request ordering; refusing to mutate Codespaces." >&2; exit 1 ;;
  esac
fi
\t' -k1,1nr -k2,2nr | sed -n '1p')"
  [[ "$newest" =~ ^[0-9]+$'\t'[0-9]+$'\t'[0-9]+$ ]] || return 2
  if [[ "$newest" == "$GITHUB_RUN_NUMBER"$'\t'"$GITHUB_RUN_ATTEMPT"$'\t'"$GITHUB_RUN_ID" ]]; then return 0; fi
  # The API may not yet show this run; do not treat an older result as authority.
  if (( ${newest%%$'\t'*} > GITHUB_RUN_NUMBER )); then return 3; fi
  if (( ${newest%%$'\t'*} == GITHUB_RUN_NUMBER )); then
    local rest="${newest#*$'\t'}"
    if (( ${rest%%$'\t'*} > GITHUB_RUN_ATTEMPT )); then return 3; fi
  fi
  return 2
}

# Sourced by the control scripts. Standalone use gates a workflow step.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  set -euo pipefail
  rc=0
  preview_current_request || rc=$?
  case "$rc" in
    0) printf 'current=true\n' >>"$GITHUB_OUTPUT" ;;
    3) printf 'current=false\n' >>"$GITHUB_OUTPUT"; echo "Superseded by a newer explicit request." ;;
    *) echo "Cannot establish request ordering; refusing to mutate Codespaces." >&2; exit 1 ;;
  esac
fi

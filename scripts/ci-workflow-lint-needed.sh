#!/usr/bin/env bash
# Print true/false: lint workflow/config changes in the exact tested tree.
# PR base is the tested merge's base; push base is the event's before SHA
# (not HEAD^: a push may contain multiple commits or replace history).
# main-push starts at the latest successful compatible main CI run, so a
# cancelled predecessor cannot hide a prior workflow/config edit.
# Unknown events or unavailable revisions conservatively enable lint.
set -eu
event="$1"
base="${2:-}"
paths=(.github/workflows .github/actionlint.yaml .github/actionlint.yml)
main_push_needed() {
  local -a commits
  local repo="${GITHUB_REPOSITORY:-}" candidate run baseline parents oldest commit changed
  [[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || return 0
  candidate="$(timeout -k 2 10 gh api -X GET "repos/$repo/actions/workflows/ci.yml/runs" \
    -f branch=main -f event=push -f status=success -F per_page=1 \
    --jq '.workflow_runs[0] | select(.event == "push" and .head_branch == "main" and .conclusion == "success") | [.id, .head_sha] | @tsv')" || return 0
  [[ "$candidate" =~ ^([1-9][0-9]*)$'\t'([0-9a-f]{40})$ ]] || return 0
  run="${BASH_REMATCH[1]}"; baseline="${BASH_REMATCH[2]}"
  [[ "$(timeout -k 2 10 gh api "repos/$repo/actions/runs/$run/jobs?filter=latest&per_page=100" \
    --jq 'any(.jobs[]; .name == "Select jobs for this change" and .conclusion == "success" and any(.steps[]; .name == "Main cumulative workflow lint contract v1" and .conclusion == "success"))')" == true ]] || return 0

  # Verify the exact first-parent chain before trusting this baseline. Limit API
  # outage/history-rewrite work and enable lint if the range is too large.
  [[ "$(git rev-parse HEAD)" != "$baseline" ]] || return 1
  parents="$(git rev-list --max-count=129 --first-parent "$baseline..HEAD")" || return 0
  [[ -n "$parents" ]] || return 0
  # macOS still ships Bash 3.2: no mapfile or negative subscripts.
  commits=()
  while IFS= read -r commit; do
    commits+=("$commit")
  done <<<"$parents"
  (( ${#commits[@]} <= 128 )) || return 0
  oldest="${commits[${#commits[@]}-1]}"
  [[ "$(git rev-parse "$oldest^1")" == "$baseline" ]] || return 0
  for commit in "${commits[@]}"; do
    changed="$(git diff --name-only --no-renames "$commit^1" "$commit" -- "${paths[@]}")" || return 0
    [[ -z "$changed" ]] || return 0
  done
  return 1
}

case "$event" in
  main-push)
    if main_push_needed; then echo true; else echo false; fi
    ;;
  pull_request|push)
    if [[ ! "$base" =~ ^[0-9a-f]{40}$ || "$base" == 0000000000000000000000000000000000000000 ]]; then
      echo true
      exit 0
    fi
    if ! changed="$(git diff --name-only --no-renames "$base" HEAD -- "${paths[@]}")"; then
      echo true
    elif [[ -n "$changed" ]]; then
      echo true
    else
      echo false
    fi
    ;;
  *) echo true ;;
esac

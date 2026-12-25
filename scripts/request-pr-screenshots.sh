#!/usr/bin/env bash
# Trusted metadata controller; never checks out or executes PR code.
set -euo pipefail
repo="$GITHUB_REPOSITORY"
pr="$PR"
[[ "$pr" =~ ^[0-9]+$ ]]
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
output() { printf '%s=%s\n' "$1" "$2" >> "$GITHUB_OUTPUT"; }
# Retry only read-only GitHub GETs on brief upstream failures. Never replay a mutation.
read_github() {
  local attempt rc
  for attempt in 1 2 3; do
    if gh api --method GET "$@" > "$work/github-read.out" 2> "$work/github-read.err"; then
      cat "$work/github-read.out"
      return 0
    else
      rc=$?
    fi
    if (( attempt == 3 )) || ! grep -Eq '^gh: HTTP (502|503|504)([[:space:][:punct:]]|$)' "$work/github-read.err"; then
      cat "$work/github-read.err" >&2
      return "$rc"
    fi
    sleep "$attempt"
  done
}
read_github "repos/$repo/pulls/$pr" > "$work/pr.json"
if ! jq -e --arg repo "$repo" --arg branch "$DEFAULT_BRANCH" '.state == "open" and .head.repo.full_name == $repo and .base.ref == $branch' "$work/pr.json" >/dev/null; then exit 0; fi
head="$(jq -er .head.sha "$work/pr.json")"
[[ "$head" =~ ^[0-9a-f]{40}$ ]]
jq -r '.body // ""' "$work/pr.json" > "$work/body"
action="$(jq -r .action "$GITHUB_EVENT_PATH")"
if [[ "$GITHUB_EVENT_NAME" == workflow_dispatch ]]; then
  action=manual
elif [[ "$GITHUB_EVENT_NAME" == issue_comment ]]; then
  actor="$(jq -er .comment.user.login "$GITHUB_EVENT_PATH")"
  [[ "$actor" =~ ^[A-Za-z0-9-]+$ ]] || exit 0
  permission="$(read_github "repos/$repo/collaborators/$actor/permission" --jq .permission)"
  case "$permission" in admin|maintain|write) ;; *) exit 0 ;; esac
  command="$(jq -er .comment.body "$GITHUB_EVENT_PATH")"
  case "$command" in
    "/screenshots --head "*)
      guarded="${command#/screenshots --head }"
      expected="${guarded%% *}"
      [[ "$expected" =~ ^[0-9a-f]{40}$ && "$expected" == "$head" && "$guarded" == "$expected "* ]] || exit 0
      spec="${guarded#* }"
      [[ -n "$spec" ]] || exit 0
      ;;
    /screenshots) ;;
    "/screenshots "*) spec="${command#/screenshots }" ;;
    *) exit 0 ;;
  esac
elif [[ "$action" == edited || "$action" == synchronize || "$action" == opened || "$action" == reopened ]]; then
  # The latest-only workflow queue can replace a pending synchronize with a
  # later body edit, or receive webhooks out of order. Always reconcile the
  # currently open PR's exact live HEAD and selector, never the event snapshot.
  # Identical active/published selections below remain no-ops.
  if [[ "$action" == edited ]] && ! jq -e '.changes.body != null' "$GITHUB_EVENT_PATH" >/dev/null; then exit 0; fi
else
  exit 0
fi
if [[ "${1:-}" == inspect ]]; then output needed true; exit 0; fi
if [[ ${spec+x} ]]; then
  python3 scripts/pr-screenshots.py set-body --body "$work/body" --spec "$spec" --repo "$repo" --revision "$head" > "$work/new-body"
  # Avoid overwriting a concurrent PR body edit or requesting an obsolete head.
  read_github "repos/$repo/pulls/$pr" > "$work/current.json"
  jq -e --arg h "$head" --slurpfile original "$work/pr.json" '.state == "open" and .head.sha == $h and (.body // "") == ($original[0].body // "")' "$work/current.json" >/dev/null || exit 0
  gh api -X PATCH "repos/$repo/pulls/$pr" -f body="$(cat "$work/new-body")" >/dev/null
fi
dir="$RUNNER_TEMP/pr-head-plan"
mkdir -p "$dir"
rc=0
views="$(python3 scripts/pr-screenshots.py head-plan --repo "$repo" --pr "$pr" --head "$head" --dir "$dir")" || rc=$?
[[ "$rc" != 3 ]] || exit 0
[[ "$rc" == 0 ]] || exit "$rc"
output count "$(jq -er '.views | length' "$dir/plan.json")"
existing="$(read_github --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")) )][0] // empty')"
if [[ -z "$views" && -z "$existing" ]] && [[ "$(jq '.unmapped | length' "$dir/plan.json")" == 0 ]]; then exit 0; fi
key="$(jq -er .key "$dir/plan.json")"
# Selection identity excludes optional execution acceleration, never HEAD or
# requested views. The full plan key/digest still guard the render reservation.
selection_key="$(jq -cS 'del(.key, .merge)' "$dir/plan.json" | sha256sum | cut -d' ' -f1)"
[[ "$selection_key" =~ ^[0-9a-f]{64}$ ]]
# An automatic duplicate must not invalidate published evidence or supersede an
# active renderer for the same immutable selection. Explicit commands and manual
# dispatch remain an intentional refresh. An edited body with the same failed
# selection is not a request to repeat that failure; other failed/unknown runs
# remain retryable.
if [[ "$GITHUB_EVENT_NAME" == pull_request_target && -n "$existing" ]]; then
  previous="$(jq -er .body <<<"$existing")"
  if [[ "$previous" == *"### UI evidence · PR #$pr · $head"$'\n'* &&
        "$previous" == *"<!-- pr-screenshot-selection: $selection_key -->"* ]]; then
    if [[ "$previous" == *'**Status: Published**'* || "$previous" == *'**Status: No screenshots**'* ]]; then
      echo "Current selection already published; no automatic refresh."
      exit 0
    fi
    if [[ "$action" == edited && "$previous" == *$'\n'"<!-- pr-screenshot-refresh -->"$'\n'"**Status: Failed** · Screenshot refresh failed."* ]]; then
      echo "Current selection already failed; body-only edit does not retry. Use an explicit screenshot request or push a fix."
      exit 0
    fi
    prior_run="$(sed -nE 's/^<!-- pr-screenshot-run: ([0-9]+) -->$/\1/p' <<<"$previous")"
    if [[ "$previous" == *'**Status: Pending**'* && "$prior_run" =~ ^[1-9][0-9]*$ && "$prior_run" != "$GITHUB_RUN_ID" ]]; then
      if prior="$(read_github "repos/$repo/actions/runs/$prior_run")" &&
        jq -e '(.status == "queued" or .status == "in_progress" or .status == "requested" or .status == "waiting" or .status == "pending") and .path == ".github/workflows/pr-screenshots.yml"' <<<"$prior" >/dev/null; then
        echo "Current selection already has an active request; no automatic refresh."
        exit 0
      fi
    fi
  fi
fi
# Preserve only evidence for the same immutable HEAD and visual selection.
# A changed optional merge candidate must not discard previous images.
refresh_marker='<!-- pr-screenshot-refresh -->'
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"<!-- pr-screenshot-selection: $selection_key -->"$'\n'"<!-- pr-screenshot-target: $key -->"$'\n'"<!-- pr-screenshot-run: $GITHUB_RUN_ID -->"
if [[ -n "$existing" ]]; then
  previous="$(jq -er .body <<<"$existing")"
  previous="${previous%%$'\n'$refresh_marker*}"
  if [[ "$previous" == *"### UI evidence · PR #$pr · $head"$'\n'* &&
        ( "$previous" == *"<!-- pr-screenshot-selection: $selection_key -->"* ||
          ( "$previous" != *"<!-- pr-screenshot-selection: "* && "$previous" == *"<!-- pr-screenshot-target: $key -->"* ) ) &&
        "$previous" == *$'\n'"!["* ]]; then
    # Retain original source and image links, but replace reservation markers.
    pending="$(sed -E '/^<!-- pr-screenshot-(run|target|selection): /d; s/^\*\*Status: Published\*\*$/\*\*Previous evidence: Published\*\*/' <<<"$previous")"
    pending+=$'\n'"<!-- pr-screenshot-selection: $selection_key -->"$'\n'"<!-- pr-screenshot-target: $key -->"$'\n'"<!-- pr-screenshot-run: $GITHUB_RUN_ID -->"
  fi
fi
pending+=$'\n'"$refresh_marker"$'\n'"**Status: Pending** · Screenshot refresh pending. [Screenshot run](https://github.com/$repo/actions/runs/$GITHUB_RUN_ID). Retained images, if any, are from a previous successful capture of this HEAD and visual selection; its source revision is shown above."
if [[ -n "$existing" ]]; then
  gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$pending" >/dev/null
else
  gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$pending" >/dev/null
fi
# Only the trusted previous reservation is eligible for cancellation; the
# workflow cancels it after the replacement plan artifact is safely retained.
if [[ -n "$existing" ]]; then
  old_run="$(sed -nE 's/^<!-- pr-screenshot-run: ([0-9]+) -->$/\1/p' <<<"$(jq -er .body <<<"$existing")")"
  if [[ "$old_run" =~ ^[1-9][0-9]*$ && "$old_run" != "$GITHUB_RUN_ID" ]]; then
    output superseded_run "$old_run"
  fi
fi
output head "$head"
output digest "$(sha256sum "$dir/plan.json" | cut -d' ' -f1)"
output refresh true
if [[ -n "$views" ]]; then output capture true; fi
if jq -e '.merge != null' "$dir/plan.json" >/dev/null; then
  output merge_revision "$(jq -er .merge.revision "$dir/plan.json")"
  output merge_base "$(jq -er .merge.base "$dir/plan.json")"
  output bundle_run "$(jq -er .merge.run "$dir/plan.json")"
fi

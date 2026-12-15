#!/usr/bin/env bash
# Runs only on the trusted default branch. No PR code, arbitrary commands or secrets.
set -euo pipefail
repo="$GITHUB_REPOSITORY"
pr="$PR"
[[ "$pr" =~ ^[0-9]+$ ]]
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
gh api "repos/$repo/pulls/$pr" > "$work/pr.json"
if ! jq -e --arg repo "$repo" '.state == "open" and .head.repo.full_name == $repo' "$work/pr.json" >/dev/null; then
  echo "Ignore closed or fork PR."
  exit 0
fi
head="$(jq -er .head.sha "$work/pr.json")"
jq -r '.body // ""' "$work/pr.json" > "$work/body"
event_action="$(jq -r .action "$GITHUB_EVENT_PATH")"
if [[ "$GITHUB_EVENT_NAME" == issue_comment ]]; then
  # Association is only a cheap initial filter; verify actual write permission.
  actor="$(jq -er .comment.user.login "$GITHUB_EVENT_PATH")"
  [[ "$actor" =~ ^[A-Za-z0-9-]+$ ]] || exit 0
  permission="$(gh api "repos/$repo/collaborators/$actor/permission" --jq .permission)"
  case "$permission" in admin|maintain|write) ;; *) echo "Ignore non-writer."; exit 0 ;; esac
  command="$(jq -er .comment.body "$GITHUB_EVENT_PATH")"
  case "$command" in
    /screenshots) ;;
    "/screenshots "*)
      spec="${command#/screenshots }"
      # The Python parser validates a closed catalogue; never interpret command text as code.
      python3 scripts/pr-screenshots.py set-body --body "$work/body" --spec "$spec" > "$work/new-body"
      gh api -X PATCH "repos/$repo/pulls/$pr" -f body="$(cat "$work/new-body")" >/dev/null
      ;;
    *) exit 0 ;;
  esac
elif [[ "$event_action" == edited ]]; then
  jq -r '.changes.body.from // ""' "$GITHUB_EVENT_PATH" > "$work/old-body"
  old="$(python3 scripts/pr-screenshots.py field --body "$work/old-body" || true)"
  new="$(python3 scripts/pr-screenshots.py field --body "$work/body")"
  [[ "$old" != "$new" ]] || exit 0
fi

# Hide stale images immediately; only the publisher may put images back.
existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c \
  '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Current screenshots pending. Previous captures are not evidence for this request."
if [[ -n "$existing" ]]; then
  if [[ "$event_action" == synchronize ]] && jq -e --arg head "$head" '.body | contains($head)' <<<"$existing" >/dev/null; then
    # Current CI may already have published while this control job queued.
    exit 0
  fi
  id="$(jq -er .id <<<"$existing")"
  gh api -X PATCH "repos/$repo/issues/comments/$id" -f body="$pending" >/dev/null
elif [[ "$event_action" != synchronize ]]; then
  gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$pending" >/dev/null
fi
# A new commit has its own normal CI run, no extra build.
[[ "$event_action" != synchronize ]] || exit 0

# Reuse the current PR CI run and its exact built JAR/Wasm artifacts.
# A rerun reads the *live* PR body in ci.yml, not the original event body.
run=""
for attempt in $(seq 1 12); do
  run="$(gh api "repos/$repo/actions/workflows/ci.yml/runs?event=pull_request&head_sha=$head&per_page=100" |
    jq -r --argjson pr "$pr" '[.workflow_runs[] | select(any(.pull_requests[]?; .number == $pr))][0].id // empty')"
  [[ -z "$run" ]] || break
  sleep 5
done
[[ -n "$run" ]] || { echo "No CI run for the current PR head." >&2; exit 1; }
# GitHub only permits a rerun once the original run has completed.
while [[ "$(gh api "repos/$repo/actions/runs/$run" --jq .status)" != completed ]]; do
  [[ "$(gh api "repos/$repo/pulls/$pr" --jq .head.sha)" == "$head" ]] || exit 0
  sleep 30
done
[[ "$(gh api "repos/$repo/pulls/$pr" --jq .head.sha)" == "$head" ]] || exit 0
job="$(gh api --paginate --slurp "repos/$repo/actions/runs/$run/jobs?filter=latest&per_page=100" |
  jq -r '[.[] .jobs[] | select(.name == "Web E2E (chromium)" and .conclusion == "success")][0].id // empty')"
bundles="$(gh api --paginate --slurp "repos/$repo/actions/runs/$run/artifacts?per_page=100" |
  jq -r '[.[] .artifacts[] | select(.expired == false and (.name == "web-e2e-backend-jar" or .name == "web-e2e-wasm-dist"))] | length')"
if [[ -n "$job" && "$bundles" == 2 ]]; then
  # Only the browser job and dependent publisher; no JVM/native jobs or recompilation.
  gh api -X POST "repos/$repo/actions/jobs/$job/rerun" >/dev/null
else
  # E.g. first request on a non-UI PR, failed browser, or expired (one-day) build artifacts.
  gh api -X POST "repos/$repo/actions/runs/$run/rerun" >/dev/null
fi
echo "Requested current screenshot evidence from CI run $run."

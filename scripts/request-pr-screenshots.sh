#!/usr/bin/env bash
# Trusted metadata controller; no checkout or execution of PR code.
set -euo pipefail
repo="$GITHUB_REPOSITORY"
pr="$PR"
[[ "$pr" =~ ^[0-9]+$ ]]
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
output() { printf '%s=%s\n' "$1" "$2" >> "$GITHUB_OUTPUT"; }
tip() {
  local ref="$1" encoded
  git check-ref-format "refs/heads/$ref" || return 1
  encoded="$(jq -rn --arg ref "$ref" '$ref | @uri')"
  gh api "repos/$repo/git/ref/heads/$encoded" |
    jq -er --arg ref "refs/heads/$ref" 'select(.ref == $ref and .object.type == "commit") | .object.sha | select(test("^[0-9a-f]{40}$"))'
}
gh api "repos/$repo/pulls/$pr" > "$work/pr.json"
if ! jq -e --arg repo "$repo" '.state == "open" and .head.repo.full_name == $repo' "$work/pr.json" >/dev/null; then exit 0; fi
head="$(jq -er .head.sha "$work/pr.json")"
base="$(jq -er .base.sha "$work/pr.json")"
jq -r '.body // ""' "$work/pr.json" > "$work/body"
action="$(jq -r .action "$GITHUB_EVENT_PATH")"
if [[ "$GITHUB_EVENT_NAME" == workflow_dispatch ]]; then
  action=retry
  expected_head="$(jq -er .inputs.head "$GITHUB_EVENT_PATH")"
  previous_base="$(jq -er .inputs.previous_base "$GITHUB_EVENT_PATH")"
  expected_spec="$(jq -er .inputs.spec "$GITHUB_EVENT_PATH")"
  [[ "$(jq -er .inputs.attempt "$GITHUB_EVENT_PATH")" == 1 && "$expected_head" == "$head" && "$previous_base" =~ ^[0-9a-f]{40}$ ]] || exit 0
  [[ "$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")" == "$expected_spec" ]] || exit 0
elif [[ "$GITHUB_EVENT_NAME" == issue_comment ]]; then
  actor="$(jq -er .comment.user.login "$GITHUB_EVENT_PATH")"
  [[ "$actor" =~ ^[A-Za-z0-9-]+$ ]] || exit 0
  permission="$(gh api "repos/$repo/collaborators/$actor/permission" --jq .permission)"
  case "$permission" in admin|maintain|write) ;; *) exit 0 ;; esac
  command="$(jq -er .comment.body "$GITHUB_EVENT_PATH")"
  case "$command" in
    /screenshots) ;;
    "/screenshots "*)
      spec="${command#/screenshots }"
      ;;
    *) exit 0 ;;
  esac
elif [[ "$action" == edited ]]; then
  jq -r '.changes.body.from // ""' "$GITHUB_EVENT_PATH" > "$work/old-body"
  jq -r '.pull_request.body // ""' "$GITHUB_EVENT_PATH" > "$work/event-body"
  old="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/old-body" || true)"
  new="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")"
  event_spec="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/event-body")"
  [[ "$old" != "$new" && "$event_spec" == "$new" ]] || exit 0
elif [[ "$action" != synchronize ]]; then
  exit 0
fi
# Non-qualifying edits never contend for the shared comment lock.
if [[ "${1:-}" == inspect ]]; then output needed true; exit 0; fi
# Resolve the live merge revision, not the historical workflow event.
initial_selector="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")"
report_blocked() {
  local status="$1" reason="$2" current_base existing message
  gh api "repos/$repo/pulls/$pr" > "$work/blocked.json"
  jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/blocked.json" >/dev/null || return 0
  [[ "$(tip "$(jq -er .head.ref "$work/blocked.json")")" == "$head" ]] || return 0
  jq -r '.body // ""' "$work/blocked.json" > "$work/blocked-body"
  [[ "$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/blocked-body")" == "$initial_selector" ]] || return 0
  current_base="$(tip "$(jq -er .base.ref "$work/blocked.json")")"
  existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
  # Do not destroy an already published result for this head/base.
  if [[ -n "$existing" ]] && jq -e --arg h "$head" --arg b "$current_base" '.body | contains($h) and contains("Base: " + $b + " · Tested revision: ") and contains("Selection: ")' <<<"$existing" >/dev/null; then
    echo "Preserving previously published evidence; blocked refresh did not replace it."
    return 0
  fi
  message="<!-- pr-evidence -->"gh api "repos/$repo/pulls/$pr" > "$work/current.json"
if ! jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null; then exit 0; fi
if [[ "$action" == synchronize ]]; then
  base="$(tip "$(jq -er .base.ref "$work/current.json")")"
  revision="$(jq -r '.merge_commit_sha // ""' "$work/current.json")"
else
  rc=0
  identity="$(python3 scripts/pr-screenshots.py resolve --repo "$repo" --pr "$pr" --head "$head")" || rc=$?
  case "$rc" in
    0) ;;
    3) exit 0 ;;
    4)
      echo "::warning::Screenshot request blocked by a confirmed merge conflict."
      report_blocked Conflicting "Resolve the PR conflicts and run /screenshots again."
      exit 0 ;;
    5)
      echo "::warning::Screenshot request pending after bounded automatic retries."
      report_blocked Pending "GitHub has not prepared a consistent test merge. Run /screenshots again once the merge is ready."
      exit 0 ;;
    *) exit "$rc" ;;
  esac
  base="$(jq -er .base <<<"$identity")"
  revision="$(jq -er .revision <<<"$identity")"
fi
if [[ "$action" == retry ]]; then
  [[ "$base" != "$previous_base" ]] || exit 0
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  [[ "$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")" == "$expected_spec" ]] || exit 0
fi
if [[ -v spec ]]; then
  # The exact test merge can introduce groups not yet known to the trusted main engine.
  gh api "repos/$repo/pulls/$pr" > "$work/current.json"
  jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null || exit 0
  jq -r '.body // ""' "$work/current.json" > "$work/body"
  python3 scripts/pr-screenshots.py set-body --body "$work/body" --spec "$spec" --repo "$repo" --revision "$revision" > "$work/new-body"
  gh api -X PATCH "repos/$repo/pulls/$pr" -f body="$(cat "$work/new-body")" >/dev/null
fi
existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
if [[ "$action" == retry ]]; then
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$expected_spec")"
  if [[ -n "$existing" ]] && jq -e --arg marker "<!-- pr-screenshot-target: $target -->" --arg revision "$revision" '.body | (contains($marker) and contains("Tested revision: " + $revision))' <<<"$existing" >/dev/null; then
    echo "Current screenshot target already pending or published."
    exit 0
  fi
fi
if [[ "$action" == synchronize ]]; then
  # Current CI owns generation. Never hide evidence already published for this exact merge.
  [[ -n "$existing" ]] || exit 0
  if [[ -n "$revision" ]] && jq -e --arg rev "$revision" --arg base "$base" '.body | contains("Base: " + $base + " · Tested revision: " + $rev)' <<<"$existing" >/dev/null; then exit 0; fi
fi
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Base: $base · **Status: Pending** · Current screenshots pending (render queued or waiting for CI). Previous captures are not evidence for this request."
if [[ "$action" != synchronize ]]; then
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  selector="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")"
  if [[ "$action" == retry && "$selector" != "$expected_spec" ]]; then exit 0; fi
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$selector")"
  pending+=$'\n'"Tested revision: $revision"$'\n'"<!-- pr-screenshot-target: $target -->"
fi
if [[ -n "$existing" ]]; then
  gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$pending" >/dev/null
elif [[ "$action" != synchronize ]]; then
  gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$pending" >/dev/null
fi
[[ "$action" != synchronize ]] || exit 0
output head "$head"
output base "$base"
output revision "$revision"
output refresh true
\n'"### UI evidence · PR #$pr · $head"gh api "repos/$repo/pulls/$pr" > "$work/current.json"
if ! jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null; then exit 0; fi
if [[ "$action" == synchronize ]]; then
  base="$(tip "$(jq -er .base.ref "$work/current.json")")"
  revision="$(jq -r '.merge_commit_sha // ""' "$work/current.json")"
else
  rc=0
  identity="$(python3 scripts/pr-screenshots.py resolve --repo "$repo" --pr "$pr" --head "$head")" || rc=$?
  [[ "$rc" != 3 ]] || exit 0
  [[ "$rc" == 0 ]] || exit "$rc"
  base="$(jq -er .base <<<"$identity")"
  revision="$(jq -er .revision <<<"$identity")"
fi
if [[ "$action" == retry ]]; then
  [[ "$base" != "$previous_base" ]] || exit 0
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  [[ "$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")" == "$expected_spec" ]] || exit 0
fi
if [[ -v spec ]]; then
  # The exact test merge can introduce groups not yet known to the trusted main engine.
  gh api "repos/$repo/pulls/$pr" > "$work/current.json"
  jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null || exit 0
  jq -r '.body // ""' "$work/current.json" > "$work/body"
  python3 scripts/pr-screenshots.py set-body --body "$work/body" --spec "$spec" --repo "$repo" --revision "$revision" > "$work/new-body"
  gh api -X PATCH "repos/$repo/pulls/$pr" -f body="$(cat "$work/new-body")" >/dev/null
fi
existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
if [[ "$action" == retry ]]; then
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$expected_spec")"
  if [[ -n "$existing" ]] && jq -e --arg marker "<!-- pr-screenshot-target: $target -->" --arg revision "$revision" '.body | (contains($marker) and contains("Tested revision: " + $revision))' <<<"$existing" >/dev/null; then
    echo "Current screenshot target already pending or published."
    exit 0
  fi
fi
if [[ "$action" == synchronize ]]; then
  # Current CI owns generation. Never hide evidence already published for this exact merge.
  [[ -n "$existing" ]] || exit 0
  if [[ -n "$revision" ]] && jq -e --arg rev "$revision" --arg base "$base" '.body | contains("Base: " + $base + " · Tested revision: " + $rev)' <<<"$existing" >/dev/null; then exit 0; fi
fi
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Base: $base · Current screenshots pending. Previous captures are not evidence for this request."
if [[ "$action" != synchronize ]]; then
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  selector="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")"
  if [[ "$action" == retry && "$selector" != "$expected_spec" ]]; then exit 0; fi
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$selector")"
  pending+=$'\n'"Tested revision: $revision"$'\n'"<!-- pr-screenshot-target: $target -->"
fi
if [[ -n "$existing" ]]; then
  gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$pending" >/dev/null
elif [[ "$action" != synchronize ]]; then
  gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$pending" >/dev/null
fi
[[ "$action" != synchronize ]] || exit 0
output head "$head"
output base "$base"
output revision "$revision"
output refresh true
\n'"Base: $current_base · **Status: $status**"gh api "repos/$repo/pulls/$pr" > "$work/current.json"
if ! jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null; then exit 0; fi
if [[ "$action" == synchronize ]]; then
  base="$(tip "$(jq -er .base.ref "$work/current.json")")"
  revision="$(jq -r '.merge_commit_sha // ""' "$work/current.json")"
else
  rc=0
  identity="$(python3 scripts/pr-screenshots.py resolve --repo "$repo" --pr "$pr" --head "$head")" || rc=$?
  [[ "$rc" != 3 ]] || exit 0
  [[ "$rc" == 0 ]] || exit "$rc"
  base="$(jq -er .base <<<"$identity")"
  revision="$(jq -er .revision <<<"$identity")"
fi
if [[ "$action" == retry ]]; then
  [[ "$base" != "$previous_base" ]] || exit 0
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  [[ "$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")" == "$expected_spec" ]] || exit 0
fi
if [[ -v spec ]]; then
  # The exact test merge can introduce groups not yet known to the trusted main engine.
  gh api "repos/$repo/pulls/$pr" > "$work/current.json"
  jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null || exit 0
  jq -r '.body // ""' "$work/current.json" > "$work/body"
  python3 scripts/pr-screenshots.py set-body --body "$work/body" --spec "$spec" --repo "$repo" --revision "$revision" > "$work/new-body"
  gh api -X PATCH "repos/$repo/pulls/$pr" -f body="$(cat "$work/new-body")" >/dev/null
fi
existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
if [[ "$action" == retry ]]; then
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$expected_spec")"
  if [[ -n "$existing" ]] && jq -e --arg marker "<!-- pr-screenshot-target: $target -->" --arg revision "$revision" '.body | (contains($marker) and contains("Tested revision: " + $revision))' <<<"$existing" >/dev/null; then
    echo "Current screenshot target already pending or published."
    exit 0
  fi
fi
if [[ "$action" == synchronize ]]; then
  # Current CI owns generation. Never hide evidence already published for this exact merge.
  [[ -n "$existing" ]] || exit 0
  if [[ -n "$revision" ]] && jq -e --arg rev "$revision" --arg base "$base" '.body | contains("Base: " + $base + " · Tested revision: " + $rev)' <<<"$existing" >/dev/null; then exit 0; fi
fi
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Base: $base · Current screenshots pending. Previous captures are not evidence for this request."
if [[ "$action" != synchronize ]]; then
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  selector="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")"
  if [[ "$action" == retry && "$selector" != "$expected_spec" ]]; then exit 0; fi
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$selector")"
  pending+=$'\n'"Tested revision: $revision"$'\n'"<!-- pr-screenshot-target: $target -->"
fi
if [[ -n "$existing" ]]; then
  gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$pending" >/dev/null
elif [[ "$action" != synchronize ]]; then
  gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$pending" >/dev/null
fi
[[ "$action" != synchronize ]] || exit 0
output head "$head"
output base "$base"
output revision "$revision"
output refresh true
\n'"$reason Previous captures are not evidence for this request. This is not visual approval."
  if [[ -v spec ]]; then message+=gh api "repos/$repo/pulls/$pr" > "$work/current.json"
if ! jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null; then exit 0; fi
if [[ "$action" == synchronize ]]; then
  base="$(tip "$(jq -er .base.ref "$work/current.json")")"
  revision="$(jq -r '.merge_commit_sha // ""' "$work/current.json")"
else
  rc=0
  identity="$(python3 scripts/pr-screenshots.py resolve --repo "$repo" --pr "$pr" --head "$head")" || rc=$?
  [[ "$rc" != 3 ]] || exit 0
  [[ "$rc" == 0 ]] || exit "$rc"
  base="$(jq -er .base <<<"$identity")"
  revision="$(jq -er .revision <<<"$identity")"
fi
if [[ "$action" == retry ]]; then
  [[ "$base" != "$previous_base" ]] || exit 0
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  [[ "$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")" == "$expected_spec" ]] || exit 0
fi
if [[ -v spec ]]; then
  # The exact test merge can introduce groups not yet known to the trusted main engine.
  gh api "repos/$repo/pulls/$pr" > "$work/current.json"
  jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null || exit 0
  jq -r '.body // ""' "$work/current.json" > "$work/body"
  python3 scripts/pr-screenshots.py set-body --body "$work/body" --spec "$spec" --repo "$repo" --revision "$revision" > "$work/new-body"
  gh api -X PATCH "repos/$repo/pulls/$pr" -f body="$(cat "$work/new-body")" >/dev/null
fi
existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
if [[ "$action" == retry ]]; then
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$expected_spec")"
  if [[ -n "$existing" ]] && jq -e --arg marker "<!-- pr-screenshot-target: $target -->" --arg revision "$revision" '.body | (contains($marker) and contains("Tested revision: " + $revision))' <<<"$existing" >/dev/null; then
    echo "Current screenshot target already pending or published."
    exit 0
  fi
fi
if [[ "$action" == synchronize ]]; then
  # Current CI owns generation. Never hide evidence already published for this exact merge.
  [[ -n "$existing" ]] || exit 0
  if [[ -n "$revision" ]] && jq -e --arg rev "$revision" --arg base "$base" '.body | contains("Base: " + $base + " · Tested revision: " + $rev)' <<<"$existing" >/dev/null; then exit 0; fi
fi
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Base: $base · Current screenshots pending. Previous captures are not evidence for this request."
if [[ "$action" != synchronize ]]; then
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  selector="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")"
  if [[ "$action" == retry && "$selector" != "$expected_spec" ]]; then exit 0; fi
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$selector")"
  pending+=$'\n'"Tested revision: $revision"$'\n'"<!-- pr-screenshot-target: $target -->"
fi
if [[ -n "$existing" ]]; then
  gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$pending" >/dev/null
elif [[ "$action" != synchronize ]]; then
  gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$pending" >/dev/null
fi
[[ "$action" != synchronize ]] || exit 0
output head "$head"
output base "$base"
output revision "$revision"
output refresh true
\n'"The requested selector was not applied; repeat the command once the merge is ready."; fi
  if [[ -n "$existing" ]]; then
    gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$message" >/dev/null
  else
    gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$message" >/dev/null
  fi
}
gh api "repos/$repo/pulls/$pr" > "$work/current.json"
if ! jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null; then exit 0; fi
if [[ "$action" == synchronize ]]; then
  base="$(tip "$(jq -er .base.ref "$work/current.json")")"
  revision="$(jq -r '.merge_commit_sha // ""' "$work/current.json")"
else
  rc=0
  identity="$(python3 scripts/pr-screenshots.py resolve --repo "$repo" --pr "$pr" --head "$head")" || rc=$?
  [[ "$rc" != 3 ]] || exit 0
  [[ "$rc" == 0 ]] || exit "$rc"
  base="$(jq -er .base <<<"$identity")"
  revision="$(jq -er .revision <<<"$identity")"
fi
if [[ "$action" == retry ]]; then
  [[ "$base" != "$previous_base" ]] || exit 0
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  [[ "$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")" == "$expected_spec" ]] || exit 0
fi
if [[ -v spec ]]; then
  # The exact test merge can introduce groups not yet known to the trusted main engine.
  gh api "repos/$repo/pulls/$pr" > "$work/current.json"
  jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null || exit 0
  jq -r '.body // ""' "$work/current.json" > "$work/body"
  python3 scripts/pr-screenshots.py set-body --body "$work/body" --spec "$spec" --repo "$repo" --revision "$revision" > "$work/new-body"
  gh api -X PATCH "repos/$repo/pulls/$pr" -f body="$(cat "$work/new-body")" >/dev/null
fi
existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
if [[ "$action" == retry ]]; then
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$expected_spec")"
  if [[ -n "$existing" ]] && jq -e --arg marker "<!-- pr-screenshot-target: $target -->" --arg revision "$revision" '.body | (contains($marker) and contains("Tested revision: " + $revision))' <<<"$existing" >/dev/null; then
    echo "Current screenshot target already pending or published."
    exit 0
  fi
fi
if [[ "$action" == synchronize ]]; then
  # Current CI owns generation. Never hide evidence already published for this exact merge.
  [[ -n "$existing" ]] || exit 0
  if [[ -n "$revision" ]] && jq -e --arg rev "$revision" --arg base "$base" '.body | contains("Base: " + $base + " · Tested revision: " + $rev)' <<<"$existing" >/dev/null; then exit 0; fi
fi
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Base: $base · Current screenshots pending. Previous captures are not evidence for this request."
if [[ "$action" != synchronize ]]; then
  gh api "repos/$repo/pulls/$pr" --jq '.body // ""' > "$work/body"
  selector="$(python3 scripts/pr-screenshots.py field --syntax-only --body "$work/body")"
  if [[ "$action" == retry && "$selector" != "$expected_spec" ]]; then exit 0; fi
  target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$selector")"
  pending+=$'\n'"Tested revision: $revision"$'\n'"<!-- pr-screenshot-target: $target -->"
fi
if [[ -n "$existing" ]]; then
  gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$pending" >/dev/null
elif [[ "$action" != synchronize ]]; then
  gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$pending" >/dev/null
fi
[[ "$action" != synchronize ]] || exit 0
output head "$head"
output base "$base"
output revision "$revision"
output refresh true

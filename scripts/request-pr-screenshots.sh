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
if [[ "$GITHUB_EVENT_NAME" == issue_comment ]]; then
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
gh api "repos/$repo/pulls/$pr" > "$work/current.json"
if ! jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null; then exit 0; fi
base="$(tip "$(jq -er .base.ref "$work/current.json")")"
revision="$(jq -r '.merge_commit_sha // ""' "$work/current.json")"
if [[ "$action" != synchronize ]]; then
  # The PR response can advertise a newer test merge before its base SHA has caught up.
  # Never queue a revision unless the immutable Git object proves the exact pair.
  resolved=false
  for attempt in $(seq 1 10); do
    gh api "repos/$repo/pulls/$pr" > "$work/current.json"
    jq -e --arg h "$head" --arg repo "$repo" '.state == "open" and .head.sha == $h and .head.repo.full_name == $repo' "$work/current.json" >/dev/null || exit 0
    # PR.base.sha can remain stale even after the test merge was regenerated.
    # The actual branch refs and the immutable merge parents are authoritative.
    live_head="$(tip "$(jq -er .head.ref "$work/current.json")")"
    [[ "$live_head" == "$head" ]] || exit 0
    base="$(tip "$(jq -er .base.ref "$work/current.json")")"
    revision="$(jq -r '.merge_commit_sha // ""' "$work/current.json")"
    if [[ "$base" =~ ^[0-9a-f]{40}$ && "$revision" =~ ^[0-9a-f]{40}$ ]] &&
       jq -e '.mergeable == true' "$work/current.json" >/dev/null &&
       gh api "repos/$repo/git/commits/$revision" > "$work/commit.json" &&
       jq -e --arg r "$revision" --arg b "$base" --arg h "$head" '.sha == $r and [.parents[].sha] == [$b, $h]' "$work/commit.json" >/dev/null; then
      resolved=true
      break
    fi
    echo "Waiting for a consistent test merge (attempt $attempt): base=$base revision=$revision"
    if [[ "$attempt" != 10 ]]; then sleep 2; fi
  done
  "$resolved" || { echo "No consistent test merge for PR #$pr. GitHub may be recomputing the merge or the PR has conflicts." >&2; exit 1; }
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
if [[ "$action" == synchronize ]]; then
  # Current CI owns generation. Never hide evidence already published for this exact merge.
  [[ -n "$existing" ]] || exit 0
  if [[ -n "$revision" ]] && jq -e --arg rev "$revision" --arg base "$base" '.body | contains("Base: " + $base + " · Tested revision: " + $rev)' <<<"$existing" >/dev/null; then exit 0; fi
fi
pending="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Base: $base · Current screenshots pending. Previous captures are not evidence for this request."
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

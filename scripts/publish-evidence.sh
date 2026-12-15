#!/usr/bin/env bash
# Publishes UI evidence screenshots to the orphan `pr-evidence` branch and keeps one PR comment current.
#   scripts/publish-evidence.sh <dir-with-artifacts> <pr-number> [<sha>]
# Selects exact view names from the PR body marker <!-- pr-evidence-views: name, name -->, pushes them as
# TV-xxx/<sha7>-<view>.png and posts/updates the `<!-- pr-evidence -->` comment. Used by CI and for local runs.
# Env: REPO (default: the origin repo), GH_TOKEN (default: `gh auth token`), TITLE (default: the PR title via gh).
set -eu
dir="${1:?usage: $0 <artifacts-dir> <pr-number> [sha]}"; pr="${2:?pr number}"
repo="${REPO:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}"
token="${GH_TOKEN:-$(gh auth token)}"
title="${TITLE:-$(gh api "repos/$repo/pulls/$pr" --jq .title)}"
full_sha="${3:-$(git rev-parse HEAD)}"
sha="${full_sha:0:7}"
current_head="$(gh api "repos/$repo/pulls/$pr" --jq .head.sha)"
if [ "$current_head" != "$full_sha" ]; then echo "Skipping stale evidence for $full_sha."; exit 0; fi
pr_body="$(gh api "repos/$repo/pulls/$pr" --jq '.body // ""')"
# No selection means no inline images. All smoke tests and complete CI artifacts remain unchanged.
selection_error=0
selected="$(printf '%s' "$pr_body" | python3 "$(dirname "$0")/select-evidence-views.py" "$dir")" || selection_error=1
shots=()
if [ "$selection_error" -eq 0 ] && [ -n "$selected" ]; then mapfile -t shots <<< "$selected"; fi
tv="$(printf '%s' "$title" | grep -oE 'TV-[0-9]+' | head -n 1 || true)"; tv="${tv:-PR-$pr}"
body="<!-- pr-evidence -->"$'\n'"### UI evidence for \`$sha\` (captured by the web E2E, chromium)"$'\n'
if [ "$selection_error" -ne 0 ]; then
  body+=$'\n'"Selected views are missing or invalid; inspect the CI log and correct the PR evidence selection."$'\n'
elif [ "${#shots[@]}" -eq 0 ]; then
  body+=$'\n'"No inline views selected. Set exact view names in the PR body; full browser evidence remains in CI artifacts."$'\n'
else
  url="https://x-access-token:${token}@github.com/${repo}.git"
  work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
  git clone -q --depth 1 --branch pr-evidence "$url" "$work/ev" 2>/dev/null || {
    git init -q -b pr-evidence "$work/ev"; git -C "$work/ev" remote add origin "$url"
  }
  mkdir -p "$work/ev/$tv"
  for f in "${shots[@]}"; do
    name="$(basename "$f" .png)"
    cp "$f" "$work/ev/$tv/$sha-$name.png"
    body+=$'\n'"**$name**"$'\n'"![$name](https://github.com/$repo/blob/pr-evidence/$tv/$sha-$name.png?raw=true)"$'\n'
  done
  git -C "$work/ev" config user.name "${GIT_AUTHOR_NAME:-evidence-bot}"
  git -C "$work/ev" config user.email "${GIT_AUTHOR_EMAIL:-evidence-bot@users.noreply.github.com}"
  git -C "$work/ev" add "$tv"
  if ! git -C "$work/ev" diff --cached --quiet; then git -C "$work/ev" commit -q -m "evidence($tv): $sha"; fi
  pushed=0
  for attempt in 1 2 3; do
    if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=1; break; fi
    git -C "$work/ev" pull -q --rebase origin pr-evidence
  done
  [ "$pushed" -eq 1 ] || { echo "Evidence push failed." >&2; exit 1; }
fi
if [ "$(gh api "repos/$repo/pulls/$pr" --jq .head.sha)" != "$full_sha" ]; then
  echo "Skipping stale comment for $full_sha."; exit 0
fi
existing="$(gh api "repos/$repo/issues/$pr/comments?per_page=100" --jq '[.[] | select(.body | startswith("<!-- pr-evidence -->"))][0].id // empty')"
if [ -n "$existing" ]; then gh api -X PATCH "repos/$repo/issues/comments/$existing" -f body="$body" >/dev/null
else gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$body" >/dev/null; fi
echo "Published ${#shots[@]} screenshot(s) for $tv at $sha."
exit "$selection_error"

#!/usr/bin/env bash
# Publish only selected UI evidence for a PR's current head; never reuse another PR's images.
# scripts/publish-evidence.sh <artifacts-dir> <pr-number> [full-head-sha]
set -euo pipefail
dir="${1:?artifacts directory required}"; pr="${2:?PR number required}"
repo="${REPO:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}"
token="${GH_TOKEN:-$(gh auth token)}"
full_sha="${3:-$(git rev-parse HEAD)}"
[[ "$pr" =~ ^[0-9]+$ && "$full_sha" =~ ^[0-9a-f]{40}$ ]] || { echo "Invalid PR or SHA." >&2; exit 1; }
sha="${full_sha:0:12}"
folder="PR-$pr"
current() { [ "$(gh api "repos/$repo/pulls/$pr" --jq .head.sha)" = "$full_sha" ]; }
if ! current; then echo "Skipping stale evidence for $full_sha."; exit 0; fi
pr_body="$(gh api "repos/$repo/pulls/$pr" --jq '.body // ""')"
selection_error=0
selected="$(printf '%s' "$pr_body" | python3 "$(dirname "$0")/select-evidence-views.py" "$dir")" || selection_error=1
shots=()
if [ "$selection_error" -eq 0 ] && [ -n "$selected" ]; then mapfile -t shots <<< "$selected"; fi
# Paginate comments; don't create noisy comments for non-opted-in PRs.
existing="$(gh api --paginate "repos/$repo/issues/$pr/comments?per_page=100" --jq '.[] | select(.body | startswith("<!-- pr-evidence -->")) | .id' | sed -n '1p')"
body="<!-- pr-evidence -->"$'\n'"### UI evidence for \`$sha\` (captured by the web E2E, chromium)"$'\n'
if [ "$selection_error" -ne 0 ]; then
  body+=$'\n'"Selected views are missing, ambiguous or invalid; inspect the CI log and correct the PR evidence selection."$'\n'
elif [ "${#shots[@]}" -eq 0 ]; then
  if [ -z "$existing" ]; then echo "No inline views selected; full artifacts remain available."; exit 0; fi
  body+=$'\n'"No inline views selected for this revision. Set exact view names in the PR body; full browser evidence remains in CI artifacts."$'\n'
else
  work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
  url="https://x-access-token:${token}@github.com/${repo}.git"
  git init -q "$work/ev"
  git -C "$work/ev" remote add origin "$url"
  git -C "$work/ev" config user.name "${GIT_AUTHOR_NAME:-evidence-bot}"
  git -C "$work/ev" config user.email "${GIT_AUTHOR_EMAIL:-evidence-bot@users.noreply.github.com}"
  pushed=0
  for attempt in 1 2 3 4 5; do
    if ! current; then echo "Skipping stale evidence for $full_sha."; exit 0; fi
    # Distinguish an absent branch from failed authentication/network access.
    if remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)" && [ -z "$remote" ]; then
      if ! git -C "$work/ev" rev-parse --verify HEAD >/dev/null 2>&1; then
        git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
      fi
    elif [ -n "$remote" ]; then
      git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
      git -C "$work/ev" checkout -q --detach FETCH_HEAD
    else
      echo "Unable to resolve remote evidence branch." >&2; exit 1
    fi
    mkdir -p "$work/ev/$folder"
    for f in "${shots[@]}"; do
      name="$(basename "$f" .png)"
      cp "$f" "$work/ev/$folder/$sha-$name.png"
    done
    git -C "$work/ev" add "$folder"
    if ! git -C "$work/ev" diff --cached --quiet; then git -C "$work/ev" commit -q -m "evidence($folder): $sha"; fi
    if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=1; break; fi
    git -C "$work/ev" reset --hard -q HEAD
    sleep "$attempt"
  done
  [ "$pushed" -eq 1 ] || { echo "Evidence push failed." >&2; exit 1; }
  for f in "${shots[@]}"; do
    name="$(basename "$f" .png)"
    body+=$'\n'"**$name**"$'\n'"![$name](https://github.com/$repo/blob/pr-evidence/$folder/$sha-$name.png?raw=true)"$'\n'
  done
fi
# Recheck both the head and the selection, in case the PR was edited during publishing.
if ! current || [ "$(gh api "repos/$repo/pulls/$pr" --jq '.body // ""')" != "$pr_body" ]; then
  echo "Skipping stale comment; PR head or description changed."; exit 0
fi
if [ -n "$existing" ]; then gh api -X PATCH "repos/$repo/issues/comments/$existing" -f body="$body" >/dev/null
else gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$body" >/dev/null; fi
echo "Published ${#shots[@]} screenshot(s) for $folder at $sha."
exit "$selection_error"

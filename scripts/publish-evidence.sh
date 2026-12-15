#!/usr/bin/env bash
# Publishes UI evidence screenshots to the orphan `pr-evidence` branch and keeps one PR comment current.
#   scripts/publish-evidence.sh <dir-with-artifacts> <pr-number> [<sha>]
# Finds */evidence/*.png under <dir> (written by captureEvidence() in the web E2E tests), pushes them as
# TV-xxx/<sha7>-<view>.png and posts/updates the `<!-- pr-evidence -->` comment. Used by CI and for local runs.
# Env: REPO (default: the origin repo), GH_TOKEN (default: `gh auth token`), TITLE (default: the PR title via gh).
set -eu
dir="${1:?usage: $0 <artifacts-dir> <pr-number> [sha]}"; pr="${2:?pr number}"
repo="${REPO:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}"
token="${GH_TOKEN:-$(gh auth token)}"
title="${TITLE:-$(gh api "repos/$repo/pulls/$pr" --jq .title)}"
sha="$(printf '%s' "${3:-$(git rev-parse HEAD)}" | cut -c1-7)"
# One file per view name: the same PNG can appear under several artifact paths.
mapfile -t shots < <(find "$dir" -path '*/evidence/*.png' | sort | awk -F/ '!seen[$NF]++')
# Explicit checkpoint IDs are PR metadata, not edits to the test suite. Until the
# full PR-scoped selector lands, leave legacy behaviour unchanged without a field.
pr_body="$(gh api "repos/$repo/pulls/$pr" --jq '.body // ""')"
mapfile -t fields < <(printf '%s\n' "$pr_body" | tr -d '\r' | sed -n 's/^[[:space:]]*Screenshots:[[:space:]]*//p')
if [ "${#fields[@]}" -gt 1 ]; then echo "Use only one Screenshots: field." >&2; exit 1; fi
spec="${fields[0]:-auto}"
if [ "$spec" != auto ]; then
  if [ "$spec" = none ]; then
    shots=()
  else
    IFS=',' read -r -a requested <<< "$spec"
    selected=()
    for entry in "${requested[@]}"; do
      name="$(printf '%s' "$entry" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
      [[ "$name" =~ ^[a-z0-9][a-z0-9-]*$ ]] || { echo "Use exact screenshot checkpoint IDs: $name" >&2; exit 1; }
      found=""
      for f in "${shots[@]}"; do
        if [ "$(basename "$f" .png)" = "$name" ]; then found="$f"; break; fi
      done
      [ -n "$found" ] || { echo "Missing requested screenshot: $name" >&2; exit 1; }
      if [[ ! " ${selected[*]} " == *" $found "* ]]; then selected+=("$found"); fi
    done
    shots=("${selected[@]}")
  fi
fi
if [ "${#shots[@]}" -eq 0 ]; then
  if [ "$spec" = none ]; then
    existing="$(gh api "repos/$repo/issues/$pr/comments?per_page=100" --jq '[.[] | select(.body | startswith("<!-- pr-evidence -->"))][0].id // empty')"
    if [ -n "$existing" ]; then
      gh api -X PATCH "repos/$repo/issues/comments/$existing" -f body="<!-- pr-evidence -->"
tv="$(printf '%s' "$title" | grep -oE 'TV-[0-9]+' | head -n 1 || true)"; tv="${tv:-PR-$pr}"
url="https://x-access-token:${token}@github.com/${repo}.git"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
git clone -q --depth 1 --branch pr-evidence "$url" "$work/ev" 2>/dev/null || {
  git init -q -b pr-evidence "$work/ev"; git -C "$work/ev" remote add origin "$url"
}
mkdir -p "$work/ev/$tv"
body="<!-- pr-evidence -->"$'\n'"### UI evidence for \`$sha\` (captured by the web E2E, chromium)"$'\n'
for f in "${shots[@]}"; do
  name="$(basename "$f" .png)"
  cp "$f" "$work/ev/$tv/$sha-$name.png"
  body+=$'\n'"**$name**"$'\n'"![$name](https://github.com/$repo/blob/pr-evidence/$tv/$sha-$name.png?raw=true)"$'\n'
done
git -C "$work/ev" config user.name "${GIT_AUTHOR_NAME:-evidence-bot}"
git -C "$work/ev" config user.email "${GIT_AUTHOR_EMAIL:-evidence-bot@users.noreply.github.com}"
git -C "$work/ev" add "$tv"; git -C "$work/ev" commit -q -m "evidence($tv): $sha"
for attempt in 1 2 3; do
  git -C "$work/ev" push -q origin HEAD:pr-evidence && break
  git -C "$work/ev" pull -q --rebase origin pr-evidence
done
existing="$(gh api "repos/$repo/issues/$pr/comments?per_page=100" --jq '[.[] | select(.body | startswith("<!-- pr-evidence -->"))][0].id // empty')"
if [ -n "$existing" ]; then gh api -X PATCH "repos/$repo/issues/comments/$existing" -f body="$body" >/dev/null
else gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$body" >/dev/null; fi
echo "Published ${#shots[@]} screenshot(s) for $tv at $sha."
\n'"No screenshots requested for `$sha`." >/dev/null
    fi
  fi
  echo "No requested evidence screenshots under $dir."
  exit 0
fi
tv="$(printf '%s' "$title" | grep -oE 'TV-[0-9]+' | head -n 1 || true)"; tv="${tv:-PR-$pr}"
url="https://x-access-token:${token}@github.com/${repo}.git"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
git clone -q --depth 1 --branch pr-evidence "$url" "$work/ev" 2>/dev/null || {
  git init -q -b pr-evidence "$work/ev"; git -C "$work/ev" remote add origin "$url"
}
mkdir -p "$work/ev/$tv"
body="<!-- pr-evidence -->"$'\n'"### UI evidence for \`$sha\` (captured by the web E2E, chromium)"$'\n'
for f in "${shots[@]}"; do
  name="$(basename "$f" .png)"
  cp "$f" "$work/ev/$tv/$sha-$name.png"
  body+=$'\n'"**$name**"$'\n'"![$name](https://github.com/$repo/blob/pr-evidence/$tv/$sha-$name.png?raw=true)"$'\n'
done
git -C "$work/ev" config user.name "${GIT_AUTHOR_NAME:-evidence-bot}"
git -C "$work/ev" config user.email "${GIT_AUTHOR_EMAIL:-evidence-bot@users.noreply.github.com}"
git -C "$work/ev" add "$tv"; git -C "$work/ev" commit -q -m "evidence($tv): $sha"
for attempt in 1 2 3; do
  git -C "$work/ev" push -q origin HEAD:pr-evidence && break
  git -C "$work/ev" pull -q --rebase origin pr-evidence
done
existing="$(gh api "repos/$repo/issues/$pr/comments?per_page=100" --jq '[.[] | select(.body | startswith("<!-- pr-evidence -->"))][0].id // empty')"
if [ -n "$existing" ]; then gh api -X PATCH "repos/$repo/issues/comments/$existing" -f body="$body" >/dev/null
else gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$body" >/dev/null; fi
echo "Published ${#shots[@]} screenshot(s) for $tv at $sha."

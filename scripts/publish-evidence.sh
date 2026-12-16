#!/usr/bin/env bash
# Publish only the validated current PR plan, never the diagnostic/test artifact tree.
set -euo pipefail
dir="$(realpath "$1")"
pr="$2"
head="$3"
revision="$4"
base="$5"
repo="$REPO"
[[ "$pr" =~ ^[0-9]+$ && "$head" =~ ^[0-9a-f]{40}$ && "$revision" =~ ^[0-9a-f]{40}$ ]]
# Cache only immutable registry data; live PR state is checked each time.
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
export SCREENSHOT_REGISTRY_CACHE="$work/registry"
mkdir -m 700 "$SCREENSHOT_REGISTRY_CACHE"
retry() {
  [[ "${SCREENSHOT_RETRY_ENABLED:-false}" == true ]] || return 0
  python3 scripts/pr-screenshots.py retry --repo "$repo" --pr "$pr" --head "$head" --base "$base" \
    --plan "$dir/plan.json" --attempt "${SCREENSHOT_RETRY_ATTEMPT:-0}" --default-branch "$SCREENSHOT_DEFAULT_BRANCH"
}
# Failed or malformed captures must never be published. Report failure only
# after independently revalidating the immutable plan and live PR selection.
report_failure() {
  local reason="$1" rc=0 existing key message
  python3 scripts/pr-screenshots.py check-plan --repo "$repo" --pr "$pr" --head "$head" --base "$base" --revision "$revision" --dir "$dir" || rc=$?
  if [[ "$rc" == 3 ]]; then retry; return 0; fi
  [[ "$rc" == 0 ]] || return "$rc"
  key="$(jq -er .key "$dir/plan.json")"
  [[ "$key" =~ ^[0-9a-f]{16}$ ]]
  existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
  # A failed refresh must not replace valid evidence for the very same plan.
  if [[ -n "$existing" ]] && jq -e --arg h "$head" --arg b "$base" --arg rev "$revision" --arg k "$key" '.body | contains($h) and contains("Base: " + $b + " · Tested revision: " + $rev + " · Selection: " + $k)' <<<"$existing" >/dev/null; then
    echo "Preserving evidence already published for the exact failed refresh."
    return 0
  fi
  message="<!-- pr-evidence -->"$'\n'"### UI evidence · PR #$pr · $head"$'\n'"Base: $base · Tested revision: $revision · **Status: Failed**"$'\n'"$reason [CI run](https://github.com/$repo/actions/runs/$GITHUB_RUN_ID). No new evidence was published. This is not visual approval."
  rc=0
  python3 scripts/pr-screenshots.py check-plan --repo "$repo" --pr "$pr" --head "$head" --base "$base" --revision "$revision" --dir "$dir" || rc=$?
  if [[ "$rc" == 3 ]]; then retry; return 0; fi
  [[ "$rc" == 0 ]] || return "$rc"
  if [[ -n "$existing" ]]; then
    gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$message" >/dev/null
  else
    gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$message" >/dev/null
  fi
}
if [[ "${SCREENSHOT_RENDER_SUCCEEDED:-true}" != true ]]; then
  report_failure "Screenshot rendering did not succeed."
  echo "Render did not succeed; not publishing partial evidence."
  exit 0
fi
check() {
  local rc=0
  python3 scripts/pr-screenshots.py check --repo "$repo" --pr "$pr" --head "$head" --base "$base" --revision "$revision" --dir "$dir" || rc=$?
  if [[ "$rc" == 3 ]]; then echo "Obsolete screenshot plan; not publishing."; retry; exit 0; fi
  if [[ "$rc" != 0 ]]; then
    report_failure "Screenshot artifact validation failed."
    exit "$rc"
  fi
}
check
key="$(jq -er .key "$dir/plan.json")"
[[ "$key" =~ ^[0-9a-f]{16}$ ]]
prefix="PR-$pr/$head/$revision/$key"
marker='<!-- pr-evidence -->'
comment_id() {
  gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -r \
    '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0].id // empty'
}
comment() {
  local existing
  existing="$(comment_id)"
  check
  if [[ -n "$existing" ]]; then
    gh api -X PATCH "repos/$repo/issues/comments/$existing" -f body="$1" >/dev/null
  else
    gh api -X POST "repos/$repo/issues/$pr/comments" -f body="$1" >/dev/null
  fi
}
mapfile -t views < <(jq -r '.views[]' "$dir/plan.json")
body="$marker"$'\n'"### UI evidence · PR #$pr · $head"$'\n'
body+="Base: $base · Tested revision: $revision · Selection: $key · [CI run](https://github.com/$repo/actions/runs/$GITHUB_RUN_ID)"$'\n'
selector="$(jq -er .spec "$dir/plan.json")"
target="$(python3 scripts/pr-screenshots.py target-key --pr "$pr" --head "$head" --base "$base" --spec "$selector")"
body+="<!-- pr-screenshot-target: $target -->"
if (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    comment "$body"
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
body+=for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'
if (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    comment "$body"$'\n'"No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'"**Status: No screenshots** · No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'
if (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    comment "$body"$'\n'"No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'"**Status: Published**"for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'
if (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    comment "$body"$'\n'"No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'"**Status: No screenshots** · No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'
if (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    comment "$body"$'\n'"No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'
if (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    comment "$body"$'\n'"No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'"**Status: No screenshots** · No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."
\n'
if (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    comment "$body"$'\n'"No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
gh auth setup-git
url="https://github.com/$repo.git"
git init -q "$work/ev"
git -C "$work/ev" remote add origin "$url"
git -C "$work/ev" config user.name "github-actions[bot]"
git -C "$work/ev" config user.email "41898282+github-actions[bot]@users.noreply.github.com"
pushed=false
for attempt in 1 2 3 4 5; do
  check
  remote="$(git -C "$work/ev" ls-remote --heads origin refs/heads/pr-evidence)"
  if [[ -n "$remote" ]]; then
    git -C "$work/ev" fetch -q --depth=1 origin refs/heads/pr-evidence
    git -C "$work/ev" checkout -q --detach FETCH_HEAD
  else
    git -C "$work/ev" symbolic-ref HEAD refs/heads/evidence-root
  fi
  mkdir -p "$work/ev/$prefix"
  find "$work/ev/PR-$pr" -mindepth 1 -maxdepth 1 -type d ! -name "$head" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$revision" -exec rm -rf {} +
  find "$work/ev/PR-$pr/$head/$revision" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  git -C "$work/ev" add "PR-$pr"
  if ! git -C "$work/ev" diff --cached --quiet; then
    git -C "$work/ev" commit -q -m "evidence(PR-$pr): $head/$key"
  fi
  check
  if git -C "$work/ev" push -q origin HEAD:pr-evidence; then pushed=true; break; fi
  git -C "$work/ev" reset --hard -q HEAD
  sleep "$attempt"
done
"$pushed" || { echo "Evidence push failed" >&2; exit 1; }
image_commit="$(git -C "$work/ev" rev-parse HEAD)"
for view in "${views[@]}"; do
  body+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
done
check
comment "$body"
echo "Published requested screenshots for PR #$pr at $head/$key."

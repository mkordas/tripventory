#!/usr/bin/env bash
# Publish only the validated current PR plan, never the diagnostic/test artifact tree.
set -euo pipefail
dir="$(realpath "$1")"
pr="$2"
head="$3"
digest="$4"
source_mode="${5:-head}"
repo="$REPO"
[[ "$source_mode" == head || "$source_mode" == merge ]]
[[ "$pr" =~ ^[0-9]+$ && "$head" =~ ^[0-9a-f]{40}$ && "$digest" =~ ^[0-9a-f]{64}$ ]]
if [[ -n "${ORIGINAL_PLAN_DIR:-}" || -n "${ORIGINAL_PLAN_DIGEST:-}" ]]; then
  [[ "$source_mode" == merge && -n "${ORIGINAL_PLAN_DIR:-}" && -n "${ORIGINAL_PLAN_DIGEST:-}" ]]
  python3 scripts/pr-screenshots.py verify-late-plan --original-dir "$ORIGINAL_PLAN_DIR" \
    --original-digest "$ORIGINAL_PLAN_DIGEST" --dir "$dir" --digest "$digest"
fi
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
check() {
  local rc=0 current attempt
  # Only the read-only guard may retry. A stale plan or any write uses its existing path.
  for attempt in 1 2; do
    rc=0
    python3 scripts/pr-screenshots.py head-check --repo "$repo" --pr "$pr" --head "$head" --digest "$digest" --dir "$dir" --source "$source_mode" "$@" 2>"$work/head-check.err" || rc=$?
    if [[ "$attempt" == 1 && "$rc" != 0 && "$rc" != 3 ]] &&
       grep -Eq '^gh: HTTP (502|503|504)([ :].*)?$' "$work/head-check.err"; then
      cat "$work/head-check.err" >&2
      echo "Retrying the screenshot metadata check once after a transient GitHub error." >&2
      sleep 1
    else
      cat "$work/head-check.err" >&2
      break
    fi
  done
  if [[ "$rc" == 3 ]]; then echo "Obsolete screenshot plan; not publishing."; exit 0; fi
  [[ "$rc" == 0 ]] || exit "$rc"
  # A newer request for the same HEAD/selector may have a different frozen plan.
  # Only the run currently reserved by the trusted controller may publish.
  current="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -r '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0].body // empty')"
  if [[ "$current" != *"<!-- pr-screenshot-run: $GITHUB_RUN_ID -->"* ]]; then
    echo "Obsolete screenshot request; a newer request superseded this run."
    exit 0
  fi
}

# A terminal failure receives only the trusted request plan, never partial
# render artifacts. The same lock and current-plan checks guard status writes.
if [[ "${SCREENSHOT_RENDER_SUCCEEDED:-false}" != true ]]; then
  check --metadata-only
  key="$(jq -er .key "$dir/plan.json")"
  [[ "$key" =~ ^[0-9a-f]{16}$ ]]
  existing="$(gh api --paginate --slurp "repos/$repo/issues/$pr/comments?per_page=100" | jq -c '[.[][] | select(.user.login == "github-actions[bot]" and (.body | startswith("<!-- pr-evidence -->")))][0] // empty')"
  [[ -n "$existing" ]] || exit 0
  previous="$(jq -er .body <<<"$existing")"
  refresh_marker='<!-- pr-screenshot-refresh -->'
  [[ "$previous" == *"<!-- pr-screenshot-target: $key -->"* &&
     "$previous" == *"<!-- pr-screenshot-run: $GITHUB_RUN_ID -->"* &&
     "$previous" == *$'\n'"$refresh_marker"$'\n'"**Status: Pending**"* ]] || exit 0
  body="${previous%%$'\n'$refresh_marker*}"
  body+=$'\n'"$refresh_marker"$'\n'"**Status: Failed** · Screenshot refresh failed. [Screenshot run](https://github.com/$repo/actions/runs/$GITHUB_RUN_ID). No new evidence was published; retained images, if any, are from a previous successful capture of this HEAD and visual selection; its source revision is shown above. This is not visual approval."
  check --metadata-only
  gh api -X PATCH "repos/$repo/issues/comments/$(jq -er .id <<<"$existing")" -f body="$body" >/dev/null
  echo "Render or publication failed; no partial evidence published."
  if [[ "${SCREENSHOT_TERMINAL_FAILURE:-false}" == true ]]; then exit 1; fi
  exit 0
fi
check
key="$(jq -er .key "$dir/plan.json")"
[[ "$key" =~ ^[0-9a-f]{16}$ ]]
# Selection identity excludes optional execution acceleration, never HEAD or
# requested views. The full plan key/digest still guard the render reservation.
selection_key="$(jq -cS 'del(.key, .merge)' "$dir/plan.json" | sha256sum | cut -d' ' -f1)"
[[ "$selection_key" =~ ^[0-9a-f]{64}$ ]]
prefix="PR-$pr/$head/$key"
revision="$head"
if [[ "$source_mode" == merge ]]; then revision="$(jq -er .merge.revision "$dir/plan.json")"; fi
[[ "$revision" =~ ^[0-9a-f]{40}$ ]]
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
# Compact reviewer index; never serialize image bytes or mutable URLs.
manifest() {
  local commit="$1" hashes='{}' view
  if [[ -n "$commit" ]]; then
    hashes="$(for view in "${views[@]}"; do
      printf '%s\t%s\n' "$view" "$(sha256sum "$dir/$view.png" | cut -d' ' -f1)"
    done | jq -Rn '[inputs | split("\t") | {key: .[0], value: .[1]}] | from_entries')"
  fi
  # Long explicit lists can repeat every checkpoint ID in the comment.
  local spec_hash
  spec_hash="$(jq -jr .spec "$dir/plan.json" | sha256sum | cut -d' ' -f1)"
  jq -c --arg spec_hash "$spec_hash" --arg commit "$commit" --arg source "$source_mode" --arg revision "$revision" \
    --arg selection "$selection_key" --argjson hashes "$hashes" \
    '{schema: 1, pr, head, spec, key, selection: $selection, source: $source, revision: $revision,
      commit: (if $commit == "" then null else $commit end), unmapped: (.unmapped | length),
      views: [.views[] as $id | {id: $id, viewport: .viewports[$id], sha256: $hashes[$id]}]}
     | if (.spec | length) > 4096 then del(.spec) | .spec_sha256 = $spec_hash else . end' "$dir/plan.json"
}
body="$marker"$'\n'"### UI evidence · PR #$pr · $head"$'\n'
if [[ "$source_mode" == merge ]]; then
  base="$(jq -er .merge.base "$dir/plan.json")"
  bundle_run="$(jq -er .merge.run "$dir/plan.json")"
  body+="Integrated preview: $revision · PR HEAD: $head · Base at capture: $base · [Reused CI bundle](https://github.com/$repo/actions/runs/$bundle_run)"$'\n'
else
  body+="Tested branch HEAD: $head"$'\n'
fi
body+="Selection: $key · [Screenshot run](https://github.com/$repo/actions/runs/$GITHUB_RUN_ID)"$'\n'
body+="<!-- pr-screenshot-selection: $selection_key -->"$'\n'
body+="<!-- pr-screenshot-target: $key -->"$'\n'
body+="<!-- pr-screenshot-run: $GITHUB_RUN_ID -->"$'\n'
if [[ "$source_mode" == merge ]]; then
  body+="Integrated snapshot only; main may have advanced since capture. Integration CI remains authoritative."$'\n'
else
  body+="Branch preview only; integration CI separately tests the proposed merge."$'\n'
fi
if jq -e '.unmapped | length > 0' "$dir/plan.json" >/dev/null; then
  body+=$'\n'"**Visual coverage incomplete:** automatic mapping did not cover every changed UI path. Specify affected views or add a reusable scenario. This is not a design pass."$'\n'
fi
if ((${#views[@]} == 0)); then
  if [[ -n "$(comment_id)" ]] || (($(jq '.unmapped | length' "$dir/plan.json") > 0)); then
    check
    index="$(manifest '')"
    body+="<!-- pr-screenshot-manifest: $index -->"$'\n'
    comment "$body"$'\n'"**Status: No screenshots** · No screenshots requested for this revision. This is not visual approval."
  fi
  exit 0
fi
# A small mutable locator points API-only reviewers to the existing authoritative
# comment. It is not evidence; consumers still validate current HEAD/selector/status.
locator_id="$(comment_id)"
[[ "$locator_id" =~ ^[1-9][0-9]*$ ]]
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
  find "$work/ev/PR-$pr/$head" -mindepth 1 -maxdepth 1 -type d ! -name "$key" -exec rm -rf {} +
  for view in "${views[@]}"; do
    cp "$dir/$view.png" "$work/ev/$prefix/$view.png"
  done
  cp "$dir/plan.json" "$work/ev/$prefix/plan.json"
  jq -n --argjson pr "$pr" --argjson comment_id "$locator_id" \
    '{schema: 1, pr: $pr, comment_id: $comment_id}' > "$work/ev/PR-$pr/review.json"
  jq -n --arg mode "$source_mode" --arg revision "$revision" '{mode: $mode, revision: $revision}' > "$work/ev/$prefix/source.json"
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
index="$(manifest "$image_commit")"
body+="<!-- pr-screenshot-manifest: $index -->"$'\n'
body+=$'\n'"**Status: Published**"$'\n'
# Leave room for the refresh marker under GitHub's 65,536-character comment
# limit. Keep the complete manifest and use one immutable directory link if needed.
gallery=''
for view in "${views[@]}"; do
  gallery+=$'\n'"**$view**"$'\n'"![$view](https://github.com/$repo/blob/$image_commit/$prefix/$view.png?raw=true)"$'\n'
  if (( ${#body} + ${#gallery} > 64000 )); then
    gallery=$'\n'"[View all ${#views[@]} screenshots](https://github.com/$repo/tree/$image_commit/$prefix)"$'\n'
    break
  fi
done
check
comment "$body$gallery"
echo "Published requested screenshots for PR #$pr at $head/$key."

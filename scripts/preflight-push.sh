#!/usr/bin/env bash
# One continuing shell operation: never publish without this exact HEAD's terminal preflight success.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd -P)"
cd "$root"
[[ $# == 1 && "$1" =~ ^tv-[0-9]+-[a-zA-Z0-9._/-]+$ ]] || { echo 'Usage: preflight-push.sh <claimed-branch>' >&2; exit 2; }
branch="$1"
[[ "$(git branch --show-current)" == "$branch" ]] || { echo 'Wrong claimed branch; not pushing.' >&2; exit 2; }
# Use the same credential-preserving effective fetch AND push guard as /next.
validate_origin() { python3 -I scripts/next-packet.py --validate-claim-origin; }
validate_origin || exit 2
export GH_HOST=github.com GH_REPO=github.com/mkordas/tripventory GITHUB_REPOSITORY=mkordas/tripventory
remote_claim() {
  git ls-remote --exit-code origin "refs/heads/$branch" 2>/dev/null || {
    echo 'Cannot verify remote claim; not pushing.' >&2; return 2;
  }
}
head="$(git rev-parse --verify HEAD)"
remote="$(remote_claim)"
[[ "$remote" =~ ^[0-9a-f]{40}[[:space:]]refs/heads/ ]] || exit 2
remote_head="${remote%%[[:space:]]*}"
open_claim() {
  local open
  open="$(gh api --paginate -X GET repos/mkordas/tripventory/pulls -f state=open -f "head=mkordas:$branch" -F per_page=100 --jq '.[] | select(.state == "open" and .base.ref == "main" and .head.repo.full_name == "mkordas/tripventory" and .base.repo.full_name == "mkordas/tripventory") | [.number,.head.ref,.head.sha] | @tsv')" || return 1
  local number="${open%%$'\t'*}"
  [[ "$number" =~ ^[1-9][0-9]*$ && "$number" == "${TRIPVENTORY_EXPECT_PR:-$number}" ]] || return 1
  [[ "$open" == "$number"$'\t'"$branch"$'\t'"$remote_head" ]] || return 1
  TRIPVENTORY_EXPECT_PR="$number"
}
open_claim || { echo 'No verified open claim for the remote head; not pushing.' >&2; exit 2; }
git merge-base --is-ancestor "$remote_head" "$head" || { echo 'Claim branch advanced independently; not pushing.' >&2; exit 2; }
rc=0
bash scripts/preflight.sh --summary-only --ci-only || rc=$?
printf 'PREFLIGHT_EXIT=%s HEAD=%s\n' "$rc" "$head"
(( rc == 0 )) || exit "$rc"
[[ "$(git rev-parse --verify HEAD)" == "$head" && "$(git branch --show-current)" == "$branch" && -z "$(git status --porcelain --untracked-files=normal)" ]] || { echo 'Checkout changed; not pushing.' >&2; exit 2; }
validate_origin || exit 2
[[ "$(remote_claim)" == "$remote" ]] || { echo 'Claim branch changed during preflight; not pushing.' >&2; exit 2; }
open_claim || { echo 'Open claim changed during preflight; not pushing.' >&2; exit 2; }
# Normal fast-forward push only; never force or replay after an ambiguous result.
python3 -I scripts/next-packet.py --safe-claim-transport push origin "$head:refs/heads/$branch"
printf 'PUSHED_HEAD=%s\n' "$head"

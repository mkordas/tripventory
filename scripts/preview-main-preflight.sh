#!/usr/bin/env bash
# Secretless preflight. This makes no changes to any deployment environment.
set -euo pipefail

usage() {
  printf '%s\n' 'Usage: scripts/preview-main-preflight.sh [-h|--help]' \
    'Without arguments, verify the owner dispatch and exact protected-main checkout. Does not deploy.'
}

if (( $# > 0 )); then
  if (( $# == 1 )) && [[ "$1" == "-h" || "$1" == "--help" ]]; then
    usage
    exit 0
  fi
  usage >&2
  exit 2
fi

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"

# The workflow checks out the public repository at the dispatch SHA, with no
# credentials left in Git config. Refresh main independently; never use a PR ref.
git fetch --quiet --no-tags --no-recurse-submodules origin refs/heads/main
main_sha="$(git rev-parse --verify FETCH_HEAD^{commit})"
main_tree="$(git rev-parse --verify "${main_sha}^{tree}")"
checkout_sha="$(git rev-parse --verify HEAD^{commit})"
checkout_tree="$(git rev-parse --verify "${checkout_sha}^{tree}")"

bash scripts/preview-main-admission.sh "$main_sha" "$main_tree" "$checkout_sha" "$checkout_tree"
printf '%s\n' 'PASS: owner dispatch and exact protected-main checkout admitted.' \
  'CARTO is OFF. No preview runtime or secret has been accessed.' \
  'Before deployment: qualify TV-888 and implement TV-802; protect a separate main-only environment and runtime; restrict a dedicated CARTO browser key to the exact preview hostname.'

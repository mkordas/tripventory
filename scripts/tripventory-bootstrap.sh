#!/bin/sh
# Install this file as ~/.local/bin/tripventory-next. Keep policy in the repo.
set -eu

repo="$HOME/GitHub/tripventory"
fail() { printf 'Tripventory: %s\n' "$*" >&2; exit 1; }

# Resolve the local clone in a clean Git environment even from another worktree.
repo_git() {
  /usr/bin/env -i HOME="$HOME" GIT_CONFIG_NOSYSTEM=1 GIT_CONFIG_GLOBAL=/dev/null \
    GIT_NO_REPLACE_OBJECTS=1 GIT_NO_LAZY_FETCH=1 /usr/bin/git -C "$repo" "$@"
}
origin=$(repo_git config --local --get remote.origin.url) || fail 'Nie można odczytać origin z lokalnego repozytorium.'
case "$origin" in
  https://github.com/mkordas/tripventory|https://github.com/mkordas/tripventory.git|git@github.com:mkordas/tripventory|git@github.com:mkordas/tripventory.git|ssh://git@github.com/mkordas/tripventory|ssh://git@github.com/mkordas/tripventory.git) ;;
  *) fail 'Origin nie jest kanonicznym repozytorium Tripventory.' ;;
esac
revision=$(repo_git rev-parse --verify 'refs/remotes/origin/main^{commit}') ||
  fail 'Brak lokalnego origin/main. Zaktualizuj go w zaufanym klonie.'
runner=$(repo_git cat-file blob "$revision:scripts/next-local.zsh") ||
  fail 'Nie można odczytać runnera z lokalnego origin/main.'
[ -n "$runner" ] || fail 'Runner z lokalnego origin/main jest pusty.'
/bin/zsh -f -n -c "$runner" || fail 'Runner z lokalnego origin/main ma niepoprawną składnię.'

# A caller's working-tree override must not leak into the canonical runner.
unset GIT_DIR GIT_WORK_TREE GIT_COMMON_DIR GIT_INDEX_FILE GIT_OBJECT_DIRECTORY GIT_ALTERNATE_OBJECT_DIRECTORIES
exec /bin/zsh -f -c "$runner" "$0" "$@"

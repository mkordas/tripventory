#!/usr/bin/env bash
# Full claim through local Git and a deterministic gh stub; never touches GitHub.
set -eu
if [ "$#" = 0 ]; then
  for scenario in normal direct retry missing wrong-head earlier-claim post-uncertain; do
    bash "$0" "$scenario"
  done
  exit 0
fi
export CLAIM_SCENARIO="$1"
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
unset TRIPVENTORY_CLAIM_AGENT TRIPVENTORY_CLAIM_MODEL TRIPVENTORY_CLAIM_TIER \
  TRIPVENTORY_CLAIM_REASONING_EFFORT TRIPVENTORY_CLAIM_SESSION_ID CODEX_THREAD_ID CLAUDECODE CURSOR_AGENT \
  TRIPVENTORY_CLAIM_PR_NUMBER_ONLY BACKLOG_FILE STATUS_DIR OPEN_PRS_TEXT SKIP_GH
git init -q --bare --initial-branch=main "$tmp/origin"
git init -q --initial-branch=main "$tmp/work"
cd "$tmp/work"
git config user.name "Claim test"
git config user.email "claim-test@example.invalid"
git config commit.gpgsign false
mkdir -p scripts docs/implementation/status "$tmp/bin"
cp "$root/scripts/backlog-item.sh" "$root/scripts/next-packet.py" scripts/
printf '**Status:** PLANNED\n**Remaining acceptance:** #81 @ %040d — Exercise the claim fixture.\n' 1 >docs/implementation/status/TV-900.md
cat >docs/implementation/NEXT_BACKLOG.md <<'EOF'
### TV-900 - Claim integration
**PLANNED** · Med · S · Lanes: test/claim
EOF
git add .
git commit -qm base
git remote add origin "$tmp/origin"
git push -qu origin main
export CLAIM_TEST_DIR="$tmp"
cat >"$tmp/bin/gh" <<'EOF'
#!/usr/bin/env bash
set -eu
case " $* " in
  *" -X GET "*)
    if [ -f "$CLAIM_TEST_DIR/pr-body" ]; then
      grep -Fq '@tsv' <<<"$*" || exit 98
      count="$(cat "$CLAIM_TEST_DIR/get-count" 2>/dev/null || echo 0)"
      printf '%s\n' "$((count+1))" >"$CLAIM_TEST_DIR/get-count"
      case "$CLAIM_SCENARIO:$count" in retry:0) exit 1 ;; missing:*) exit 0 ;; esac
      head="$(git rev-parse HEAD)"
      if [ "$CLAIM_SCENARIO" = wrong-head ]; then head="$(git rev-parse HEAD^)"; fi
      if [ "$CLAIM_SCENARIO" = earlier-claim ]; then
        printf '6\ttv-900-earlier\t%s\tmain\ttrue\ttrue\tEarlier (TV-900)\n' "$head"
      fi
      printf '7\ttv-900-test\t%s\tmain\ttrue\ttrue\tClaim integration (TV-900)\n' "$head"
    fi
    ;;
  *" -X POST "*)
    [ ! -e "$CLAIM_TEST_DIR/pr-body" ] || exit 97
    for arg in "$@"; do
      case "$arg" in body=*) printf '%s\n' "${arg#body=}" >"$CLAIM_TEST_DIR/pr-body";; esac
    done
    test -s "$CLAIM_TEST_DIR/pr-body"
    if [ "$CLAIM_SCENARIO" = post-uncertain ]; then exit 1; fi
    printf 'https://github.example/pull/7\n'
    ;;
  *" -X PATCH "*) touch "$CLAIM_TEST_DIR/pr-closed" ;;
  *) exit 99 ;;
esac
EOF
# Reject unscoped claim commits in this fixture, then execute real Git.
export CLAIM_REAL_GIT="$(command -v git)"
cat >"$tmp/bin/git" <<'EOF'
#!/usr/bin/env bash
# Keep the real claim on the throwaway bare repo; emulate only the new
# effective GitHub identity check, and only for this known fixture remote.
if [[ "${1-}" == -C && "${2-}" == "$(cd "$CLAIM_TEST_DIR/work" && pwd -P)" &&
      "${3-}" == remote && "${4-}" == get-url ]]; then
  [[ "$("$CLAIM_REAL_GIT" -C "$2" config --get remote.origin.url)" == "$CLAIM_TEST_DIR/origin" ]] || exit 95
  printf '%s\n' 'https://github.com/mkordas/tripventory.git'
  exit 0
fi
case " $* " in
  *" commit "*" chore(workflow): claim "*)
    if [[ "${1-} ${2-} ${3-} ${4-}" != "-c maintenance.auto=false -c gc.auto=0" ]]; then
      echo "claim commit did not suppress maintenance" >&2
      exit 96
    fi
    ;;
esac
"$CLAIM_REAL_GIT" "$@"
EOF
chmod +x "$tmp/bin/gh" "$tmp/bin/git"
export PATH="$tmp/bin:$PATH"

# Rejected input must not create either a local/remote feature branch or a PR.
if TRIPVENTORY_CLAIM_SESSION_ID='private-opaque-session' bash scripts/backlog-item.sh --claim TV-900 test; then
  echo "FAIL invalid metadata claimed"; exit 1
else
  [ "$?" = 2 ]
fi
[ "$(git branch --show-current)" = main ]
[ -z "$(git branch --list tv-900-test)" ]
[ -z "$(git ls-remote --heads origin refs/heads/tv-900-test)" ]
[ ! -e "$tmp/pr-body" ]

export TRIPVENTORY_CLAIM_AGENT='Codex'
export TRIPVENTORY_CLAIM_MODEL='GPT-6.3-Astra'
export TRIPVENTORY_CLAIM_REASONING_EFFORT='High'
export TRIPVENTORY_CLAIM_TIER=med
export CODEX_THREAD_ID=12345678-1234-1234-1234-123456789abc
rc=0
mode=--claim
if [ "$CLAIM_SCENARIO" = direct ]; then
  mode=--claim-direct
  export TRIPVENTORY_CLAIM_MODEL='opaque-test-label-not-public'
  export TRIPVENTORY_CLAIM_REASONING_EFFORT='unsupported-test-effort'
fi
case "$CLAIM_SCENARIO" in
  retry|missing)
    TRIPVENTORY_CLAIM_PR_NUMBER_ONLY=1 bash scripts/backlog-item.sh "$mode" TV-900 test \
      >"$tmp/receipt" 2>"$tmp/output" || rc=$?
    if [ "$rc" = 0 ]; then
      printf '7\n' | cmp -s - "$tmp/receipt"
    else
      [ ! -s "$tmp/receipt" ]
    fi
    ;;
  *) bash scripts/backlog-item.sh "$mode" TV-900 test >"$tmp/output" 2>&1 || rc=$? ;;
esac
cat "$tmp/output"
# Claim never needs to modify shared branch tracking config.
[ -z "$(git config --local --get-regexp '^branch\.tv-900-test\.' || true)" ]
if [ "$CLAIM_SCENARIO" = post-uncertain ]; then
  [ "$rc" = 3 ]
  grep -Fq 'Draft creation result unverified' "$tmp/output"
  grep -Fq 'do not retry either claim command' "$tmp/output"
  if grep -Eq '^(Draft created|Claimed|Publish the implementation:)' "$tmp/output"; then exit 1; fi
  [ ! -e "$tmp/get-count" ] && [ ! -e "$tmp/pr-closed" ]
  [ "$(git rev-parse HEAD)" = "$(git ls-remote origin refs/heads/tv-900-test | cut -f1)" ]
  exit 0
fi
if [ "$rc" != 0 ] && grep -Eq '^(Draft created|Claimed|Publish the implementation:)' "$tmp/output"; then
  echo "Unconfirmed claim looked successful"; exit 1
fi
case "$CLAIM_SCENARIO" in
  normal|direct) [ "$rc" = 0 ] && [ "$(cat "$tmp/get-count")" = 1 ] || exit 1 ;;
  retry) [ "$rc" = 0 ] && [ "$(cat "$tmp/get-count")" = 2 ] || exit 1 ;;
  missing|wrong-head)
    [ "$rc" = 3 ] && [ "$(cat "$tmp/get-count")" = 2 ] || exit 1
    grep -Fq 'Do not retry --claim' "$tmp/output"
    [ ! -e "$tmp/pr-closed" ]
    [ "$(git rev-parse HEAD)" = "$(git ls-remote origin refs/heads/tv-900-test | cut -f1)" ]
    exit 0 ;;
  earlier-claim)
    [ "$rc" = 4 ] && [ "$(cat "$tmp/get-count")" = 1 ] || exit 1
    [ -e "$tmp/pr-closed" ]
    [ -z "$(git ls-remote --heads origin refs/heads/tv-900-test)" ]
    exit 0 ;;
  *) exit 1 ;;
esac
grep -Fq 'Draft created for TV-900: https://github.example/pull/7' "$tmp/output"
grep -Fxq 'Publish the implementation: git push origin HEAD:refs/heads/tv-900-test' "$tmp/output"
status=docs/implementation/status/TV-900.md
metadata="$(sed -n '/^## Claim metadata$/,$p' "$status")"
if [ "$CLAIM_SCENARIO" = direct ]; then
  grep -Fq -- '- model: `unknown`' "$status"
  grep -Fq -- '- reasoning_effort: `unknown`' "$status"
  if grep -Eq 'opaque-test-label-not-public|unsupported-test-effort' "$status" "$tmp/pr-body" "$tmp/output"; then exit 1; fi
fi
[ "$(sed -n '/^## Claim metadata$/,$p' "$tmp/pr-body")" = "$metadata" ]
[ "$(git log -1 --format=%B | sed -n '/^## Claim metadata$/,$p')" = "$metadata" ]
[ "$(git rev-parse HEAD)" = "$(git ls-remote origin refs/heads/tv-900-test | cut -f1)" ]
if grep -Fq "$CODEX_THREAD_ID" "$status" "$tmp/pr-body"; then exit 1; fi
if git log -1 --format=%B | grep -Fq "$CODEX_THREAD_ID"; then exit 1; fi
bash "$root/scripts/check-pr-body.sh" "$tmp/pr-body" origin/main
printf '# TV-900 status\n\n**Status:** IMPLEMENTED\n\n%s\n' "$metadata" >"$status"
git add "$status"
git commit -qm implemented
# The printed refspec also works for direct clients with no tracking branch.
git push -q origin HEAD:refs/heads/tv-900-test
[ "$(git rev-parse HEAD)" = "$(git ls-remote origin refs/heads/tv-900-test | cut -f1)" ]
[ -z "$(git config --local --get-regexp '^branch\.tv-900-test\.' || true)" ]
bash "$root/scripts/check-pr-body.sh" "$tmp/pr-body" origin/main
printf '## What you can try\nFinal description\n' >"$tmp/bad-body"
if bash "$root/scripts/check-pr-body.sh" "$tmp/bad-body" origin/main; then exit 1; fi
printf '# TV-900 status\n\n**Status:** IMPLEMENTED\n' >"$status"
git add "$status"
git commit -qm missing-metadata
if bash "$root/scripts/check-pr-body.sh" "$tmp/pr-body" origin/main; then exit 1; fi
echo "OK full claim integration"

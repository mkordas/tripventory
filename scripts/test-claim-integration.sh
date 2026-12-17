#!/usr/bin/env bash
# Full claim through local Git and a deterministic gh stub; never touches GitHub.
set -eu
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
unset TRIPVENTORY_CLAIM_AGENT TRIPVENTORY_CLAIM_MODEL TRIPVENTORY_CLAIM_TIER \
  TRIPVENTORY_CLAIM_REASONING_EFFORT TRIPVENTORY_CLAIM_SESSION_ID CODEX_THREAD_ID CLAUDECODE CURSOR_AGENT \
  BACKLOG_FILE STATUS_DIR OPEN_PRS_TEXT SKIP_GH
git init -q --bare --initial-branch=main "$tmp/origin"
git init -q --initial-branch=main "$tmp/work"
cd "$tmp/work"
git config user.name "Claim test"
git config user.email "claim-test@example.invalid"
git config commit.gpgsign false
mkdir -p scripts docs/implementation/status "$tmp/bin"
cp "$root/scripts/backlog-item.sh" scripts/
printf '**Status:** PLANNED\n' >docs/implementation/status/TV-900.md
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
      printf '#7 Claim integration (TV-900) tv-900-test\n'
    fi
    ;;
  *" -X POST "*)
    for arg in "$@"; do
      case "$arg" in body=*) printf '%s\n' "${arg#body=}" >"$CLAIM_TEST_DIR/pr-body";; esac
    done
    test -s "$CLAIM_TEST_DIR/pr-body"
    printf 'https://github.example/pull/7\n'
    ;;
  *) exit 99 ;;
esac
EOF
chmod +x "$tmp/bin/gh"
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
export TRIPVENTORY_CLAIM_MODEL='GPT-6.2'
export TRIPVENTORY_CLAIM_REASONING_EFFORT='High'
export TRIPVENTORY_CLAIM_TIER=med
export CODEX_THREAD_ID=12345678-1234-1234-1234-123456789abc
bash scripts/backlog-item.sh --claim TV-900 test
status=docs/implementation/status/TV-900.md
metadata="$(sed -n '/^## Claim metadata$/,$p' "$status")"
[ "$(sed -n '/^## Claim metadata$/,$p' "$tmp/pr-body")" = "$metadata" ]
[ "$(git log -1 --format=%B | sed -n '/^## Claim metadata$/,$p')" = "$metadata" ]
[ "$(git rev-parse HEAD)" = "$(git ls-remote origin refs/heads/tv-900-test | cut -f1)" ]
if grep -Fq "$CODEX_THREAD_ID" "$status" "$tmp/pr-body"; then exit 1; fi
if git log -1 --format=%B | grep -Fq "$CODEX_THREAD_ID"; then exit 1; fi
bash "$root/scripts/check-pr-body.sh" "$tmp/pr-body" origin/main
printf '# TV-900 status\n\n**Status:** IMPLEMENTED\n\n%s\n' "$metadata" >"$status"
git add "$status"
git commit -qm implemented
bash "$root/scripts/check-pr-body.sh" "$tmp/pr-body" origin/main
printf '## What you can try\nFinal description\n' >"$tmp/bad-body"
if bash "$root/scripts/check-pr-body.sh" "$tmp/bad-body" origin/main; then exit 1; fi
printf '# TV-900 status\n\n**Status:** IMPLEMENTED\n' >"$status"
git add "$status"
git commit -qm missing-metadata
if bash "$root/scripts/check-pr-body.sh" "$tmp/pr-body" origin/main; then exit 1; fi
echo "OK full claim integration"

#!/usr/bin/env bash
# Table test for scripts/check-pr-body.sh.
set -u
root="$(cd "$(dirname "$0")/.." && pwd)"; t="$(mktemp -d)"; fail=0
case_() { # name expected(0|1) body files
  printf '%s' "$3" >"$t/b"; printf '%s' "$4" >"$t/f"
  bash "$root/scripts/check-pr-body.sh" "$t/b" --files "$t/f" >/dev/null 2>&1; rc=$?
  if [ "$rc" = "$2" ]; then echo "ok   $1"; else echo "FAIL $1: expected $2 got $rc"; fail=1; fi
}
ui='composeApp/src/commonMain/kotlin/io/x/A.kt'; be='backend/src/main/kotlin/A.kt'
case_ "backend ok"         0 $'## What you can try\nx\n' "$be"
case_ "missing heading"    1 $'## Summary\nx\n' "$be"
case_ "leading comment ok" 0 $'<!-- t -->\n## What you can try\nx\n' "$be"
case_ "ui automatic"       0 $'## What you can try\nx\n' "$ui"
case_ "ui with image"      0 $'## What you can try\nx\n![a](https://x/y.png)\n' "$ui"
case_ "ui pending"         0 $'## What you can try\nVisual gate: pending (cannot run the app here)\n' "$ui"
case_ "ui explicit"        0 $'## What you can try\nScreenshots: flight-detail mobile\n' "$ui"
case_ "ui invalid view"    1 $'## What you can try\nScreenshots: unknown-view\n' "$ui"
case_ "duplicate selector" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' "$ui"
case_ "declared capture requires selector" 1  must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"
## What you can try\nx\n## Screenshots / visual preview\nPending CI screenshot capture for the new settings view.\n' "$ui"
case_ "declared capture accepts named view" 0  must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"
## What you can try\nx\n## Screenshots / visual preview\nPending CI screenshot capture for the new settings view.\nScreenshots: flight-detail mobile\n' "$ui"
case_ "declared capture rejects auto" 1  must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"
## What you can try\nx\n## Screenshots / visual preview\nPending CI screenshot capture for the new settings view.\nScreenshots: auto\n' "$ui"
case_ "declared capture rejects none" 1  must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"
## What you can try\nx\n## Screenshots / visual preview\nPending CI screenshot capture for the new settings view.\nScreenshots: none\n' "$ui"
case_ "V0 remains optional" 0  must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"
## What you can try\nx\n## Screenshots / visual preview\nV0: no UI change.\n' "$be"
case_ "outside section is not a declaration" 0  must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"
## What you can try\nx\n## Screenshots / visual preview\nV0: backend only.\n## Summary\nPending CI screenshot capture from an old PR.\n' "$be"
case_ "substring is not a declaration" 0  must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"
## What you can try\nx\n## Screenshots / visual preview\nNot pending CI screenshot capture.\nPending CI screenshot captureguide example.\n' "$be"
# Pre-publication filter on stdin must use the same format grammar without requiring a fake files list.
case_stdin() {
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s' "$submitted" | bash "$root/scripts/check-pr-body.sh" - "$@" >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
case_stdin "format-only stdin heading" 0 $'## What you can try\nx\n' --format-only
grep -Fq 'claim provenance not checked' "$t/output" || fail=1
case_stdin "format-only stdin rejects Summary" 1 $'## Summary\nx\n' --format-only
case_stdin "format-only stdin rejects duplicate screenshot override" 1 $'## What you can try\nScreenshots: overview\nScreenshots: flights\n' --format-only
case_stdin "format-only rejects extra args" 2 $'## What you can try\nx\n' --format-only extra
trap 'rm -rf "$t"' EXIT

# Use real local Git ancestry; no remotes, CI events, or network writes.
repo="$t/repo"
mkdir -p "$repo/docs/implementation/status"
git -C "$repo" init -q -b main || exit 1
git -C "$repo" config user.name "Body Fixture"
git -C "$repo" config user.email "fixture@example.invalid"
git -C "$repo" commit --allow-empty -qm 'base' || exit 1
fixture_base="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -qb feature || exit 1
status="$repo/docs/implementation/status/TV-392.md"
preamble=$'## What you can try\n\nExample change.\n\n'
claim_block='## Claim metadata
- agent: `codex`
- model: `withheld`
- tier: `med`
- reasoning_effort: `medium`
- session_id: `tv-claim-0123456789abcdef0123456789abcdef`'
case_history() { # name expected body args...
  local name="$1" expected="$2" submitted="$3" rc
  shift 3
  printf '%s\n' "$submitted" > "$t/b"
  (cd "$repo" && bash "$root/scripts/check-pr-body.sh" "$t/b" "$@") >"$t/output" 2>&1
  rc=$?
  if [ "$rc" = "$expected" ]; then echo "ok   $name"; else
    echo "FAIL $name: expected $expected got $rc"; cat "$t/output"; fail=1
  fi
}
save_status() {
  mkdir -p "$(dirname "$status")" || exit 1
  printf '# TV-392 status\n\n**Status:** %s\n\n%s\n' "$1" "$2" > "$status"
  git -C "$repo" add "$status"
}
save_status "IN_PROGRESS (claimed 2026-12-17)" ""
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' || exit 1
case_history "legacy claim without metadata" 0 "$preamble" "$fixture_base"
case_history "unattested metadata is not accepted" 1 "$preamble$claim_block" "$fixture_base"
# Replace the throwaway legacy commit with a real structured claim in this fixture.
git -C "$repo" reset -q --hard "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$claim_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
claim_sha="$(git -C "$repo" rev-parse HEAD)"
# Reading a body from stdin alone must not skip immutable claim provenance.
if printf '%s' "$preamble" | (cd "$repo" && bash "$root/scripts/check-pr-body.sh" - "$fixture_base") >"$t/output" 2>&1; then
  echo "FAIL stdin full mode accepted missing claim metadata"; fail=1
else
  echo "ok   stdin full validator rejects missing claim metadata"
fi
case_history "initial structured claim" 0 "$preamble$claim_block" "$fixture_base"
case_history "missing body metadata gives a safe source hint" 1 "$preamble" "$fixture_base"
if ! grep -Fq "copy only the '## Claim metadata' block from docs/implementation/status/TV-392.md at the PR head" "$t/output" ||
   grep -Eq 'tv-claim-[0-9a-f]{32}|^- (agent|model|tier):' "$t/output"; then
  echo "FAIL claim hint must identify its verified source without revealing values"
  fail=1
fi
case_history "missing body metadata" 1 "$preamble" "$fixture_base"
case_history "changed body metadata" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
case_history "routed model named in body is refused" 1 "$preamble${claim_block/withheld/example}" "$fixture_base"
case_history "duplicate body metadata" 1 "$preamble$claim_block"$'\n\n'"$claim_block" "$fixture_base"
case_history "raw session identifier is rejected" 1 "$preamble${claim_block/tv-claim-/raw-session-}" "$fixture_base"

save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'implementation' || exit 1
implementation_sha="$(git -C "$repo" rev-parse HEAD)"
case_history "implemented claim retains provenance" 0 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'accidental provenance edit' || exit 1
case_history "status metadata no longer matches claim" 1 "$preamble$claim_block" "$fixture_base"
case_history "explicit event head ignores checkout HEAD" 0 "$preamble$claim_block" "$fixture_base" --head "$implementation_sha"

git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
git -C "$repo" rm -q "$status" && git -C "$repo" commit -qm 'accidental status removal' || exit 1
case_history "missing status file on head" 1 "$preamble$claim_block" "$fixture_base"
# Legacy claims can redact only the public model field in both copies.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
old_block="${claim_block/withheld/legacy-model}"
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
case_history "pre-rollout named claim stays valid unchanged" 0 "$preamble$old_block" "$fixture_base"
case_history "pre-rollout body cannot rewrite model" 1 "$preamble$claim_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'changed model in status' || exit 1
case_history "legacy redaction rejects unchanged public body" 1 "$preamble$old_block" "$fixture_base"
case_history "legacy joint model-only redaction" 0 "$preamble$claim_block" "$fixture_base"
redacted_sha="$(git -C "$repo" rev-parse HEAD)"
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to restore a previously redacted legacy model' || exit 1
case_history "joint edits cannot restore a redacted legacy model" 1 "$preamble$old_block" "$fixture_base"
case_history "unmasking status cannot suggest copying it into the PR body" 1 "$preamble" "$fixture_base"
if ! grep -Fq "Public claim model cannot be restored after redaction" "$t/output" ||
   grep -Fq "copy only" "$t/output"; then
  echo "FAIL invalid public status must never produce the copy hint"
  fail=1
fi
git -C "$repo" commit --allow-empty -qm 'unrelated work after unmask attempt' || exit 1
case_history "unrelated work cannot erase legacy redaction" 1 "$preamble$old_block" "$fixture_base"
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'return to the valid redacted state' || exit 1
case_history "previous invalid restore does not block a corrected public claim" 0 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$redacted_sha" || exit 1
save_status "IMPLEMENTED" "${claim_block/tier: \`med\`/tier: \`low\`}"
git -C "$repo" commit -qm 'redacted model and unrelated field edit' || exit 1
case_history "joint redaction cannot change tier" 1 "$preamble${claim_block/tier: \`med\`/tier: \`low\`}" "$fixture_base"
save_status "IMPLEMENTED" "${old_block/legacy-model/replacement-model}"
git -C "$repo" commit -qm 'substituted model name' || exit 1
case_history "legacy named model cannot be substituted" 1 "$preamble${old_block/legacy-model/replacement-model}" "$fixture_base"
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$claim_block" || exit 1
case_history "joint redaction cannot repair initial provenance" 1 "$preamble$claim_block" "$fixture_base"
git -C "$repo" checkout -q --detach "$claim_sha" || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'attempt to disclose masked model' || exit 1
case_history "joint edits cannot unmask an originally withheld model" 1 "$preamble$old_block" "$fixture_base"


# A redaction committed on a side branch must survive a later restore and merge.
git -C "$repo" checkout -q --detach "$fixture_base" || exit 1
save_status "IN_PROGRESS (claimed 2026-12-17)" "$old_block"
git -C "$repo" commit -qm 'chore(workflow): claim TV-392 (TV-392)' -m "$old_block" || exit 1
side_claim_sha="$(git -C "$repo" rev-parse HEAD)"
git -C "$repo" checkout -q -b side-redaction || exit 1
save_status "IMPLEMENTED" "$claim_block"
git -C "$repo" commit -qm 'redact legacy model on side branch' || exit 1
save_status "IMPLEMENTED" "$old_block"
git -C "$repo" commit -qm 'restore legacy model on side branch' || exit 1
git -C "$repo" checkout -q --detach "$side_claim_sha" || exit 1
git -C "$repo" merge -q --no-ff --no-edit side-redaction || exit 1
case_history "side-branch redaction cannot be restored by merge" 1 "$preamble$old_block" "$fixture_base"

exit "$fail"

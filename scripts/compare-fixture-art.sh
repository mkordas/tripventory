#!/usr/bin/env bash
# Diagnostic only. Never changes the renderer identity, review records or validator verdict.
set -euo pipefail

if [[ $# != 3 || ! "$1" =~ ^[0-9a-f]{40}$ || ! "$2" =~ ^[0-9a-f]{40}$ ]]; then
  echo "Usage: $0 <tested-base-sha> <tested-revision-sha> <output-dir>" >&2
  exit 2
fi
root="$(git rev-parse --show-toplevel)"
base="$1"
revision="$2"
mkdir -p "$3"
out="$(cd "$3" && pwd)"
if [[ "$(git -C "$root" rev-parse HEAD)" != "$revision" ]]; then
  echo "Working tree is not the tested revision" >&2
  exit 2
fi
if ! git -C "$root" merge-base --is-ancestor "$base" "$revision"; then
  echo "Tested base must be an ancestor of the tested revision" >&2
  exit 2
fi
tmp="$(mktemp -d)"
baseline="$tmp/base"
cleanup() {
  git -C "$root" worktree remove --force "$baseline" 2>/dev/null || true
  rm -rf "$tmp"
}
trap cleanup EXIT
git -C "$root" worktree add --detach "$baseline" "$base"

{
  printf 'base=%s\nrevision=%s\nshard=fixtures/01\n' "$base" "$revision"
  echo "Diagnostic evidence only; not a new G3/G4 review."
} > "$out/report.txt"

# Fail closed when the baseline is not itself reviewed and valid.
if ! (cd "$baseline" && bash scripts/place-art.sh validate --shard fixtures/01) > "$out/base-validation.log" 2>&1; then
  echo "result=BASE_NOT_VALIDATED" >> "$out/report.txt"
  cat "$out/base-validation.log"
  exit 1
fi

# Both builds use their own checked-out sources and local Gradle output.
(cd "$baseline" && bash scripts/place-art.sh sheet --shard fixtures/01 --out "$out/base.png")
(cd "$root" && bash scripts/place-art.sh sheet --shard fixtures/01 --out "$out/revision.png")

# Byte equality is a conservative test: differences in either pixels or encoding
# fail rather than treating a perceptual approximation as evidence.
(
  cd "$out"
  sha256sum base.png revision.png > sha256.txt
)
if cmp -s "$out/base.png" "$out/revision.png"; then
  echo "result=IDENTICAL_PNG_BYTES" >> "$out/report.txt"
else
  echo "result=DIFFERENT_PNG_BYTES" >> "$out/report.txt"
  cat "$out/report.txt"
  exit 1
fi
cat "$out/report.txt"

# Changes to a committed fixture continuity proof must independently reproduce
# the approved baseline and match the actual current comparison.
if [[ "${PROOF_CHANGED:-false}" == "true" && -f "$root/catalogue-art/fixtures/renderer-equivalence.json" ]]; then
  python3 - "$root" "$base" "$out" <<'PY'
import hashlib, json, pathlib, subprocess, sys
root, base, out = pathlib.Path(sys.argv[1]), sys.argv[2], pathlib.Path(sys.argv[3])
proof = json.loads((root / "catalogue-art/fixtures/renderer-equivalence.json").read_text())
assert proof["validatedBase"] == base, "Proof baseline differs from tested PR base"
assert "renderer=" + proof["reviewedRendererVersion"] in (out / "base-validation.log").read_text()
assert hashlib.sha256((out / "base.png").read_bytes()).hexdigest() == proof["sheetSha256"]
for key, blob in proof["reviewGitBlobs"].items():
    path = f"catalogue-art/fixtures/artwork-reviews/fixtures/01/{key}.json"
    actual = subprocess.check_output(["git", "-C", str(root), "rev-parse", f"{base}:{path}"], text=True).strip()
    assert actual == blob, f"Original reviewed evidence differs: {key}"
print("Committed fixture proof independently reproduced.")
PY
fi

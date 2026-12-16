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

# Record whole-sheet differences even for intentional changes.
(cd "$out" && sha256sum base.png revision.png > sha256.txt)

proof="$root/catalogue-art/fixtures/renderer-equivalence.json"
if [[ "${PROOF_CHANGED:-false}" == "true" ]]; then
  if [[ ! -f "$proof" ]]; then
    echo "result=MISSING_CHANGED_FIXTURE_PROOF" >> "$out/report.txt"
    cat "$out/report.txt"
    exit 1
  fi
  # The extension of an existing proof must reproduce the already validated
  # baseline in full before any individual row can retain its review.
  python3 "$root/scripts/fixture_sheet_rows.py" "$out/base.png" "$baseline/catalogue-art/fixtures/registry/fixtures-01.tsv" > "$out/base-rows.tsv"
  python3 "$root/scripts/fixture_sheet_rows.py" "$out/revision.png" "$root/catalogue-art/fixtures/registry/fixtures-01.tsv" > "$out/revision-rows.tsv"
  python3 - "$root" "$base" "$out" <<'PY'
import hashlib, json, pathlib, subprocess, sys
root, base, out = pathlib.Path(sys.argv[1]), sys.argv[2], pathlib.Path(sys.argv[3])
path = "catalogue-art/fixtures/renderer-equivalence.json"
proof = json.loads((root / path).read_text())
prior = subprocess.run(["git", "-C", str(root), "show", f"{base}:{path}"],
                       capture_output=True, text=True)
def blob(key):
    path = f"catalogue-art/fixtures/artwork-reviews/fixtures/01/{key}.json"
    return subprocess.check_output(["git", "-C", str(root), "rev-parse", f"{base}:{path}"], text=True).strip()
log = (out / "base-validation.log").read_text()
base_sha = hashlib.sha256((out / "base.png").read_bytes()).hexdigest()
if prior.returncode == 0:
    previous = json.loads(prior.stdout)
    assert "rowSha256" not in previous, "An existing per-row proof cannot be rewritten by this migration"
    assert {k: v for k, v in proof.items() if k != "rowSha256"} == previous, "Original proof is immutable"
    assert "renderer=" + previous["activeRendererVersion"] in log
    assert base_sha == previous["sheetSha256"], "Baseline must reproduce the original complete reviewed sheet"
    def hashes(name):
        return dict(line.split("\t") for line in (out / name).read_text().splitlines())
    base_rows, current_rows = hashes("base-rows.tsv"), hashes("revision-rows.tsv")
    assert proof["rowSha256"] == base_rows, "Row hashes must come from the original verified sheet"
    assert set(base_rows) == set(previous["reviewGitBlobs"])
    for key, expected in previous["reviewGitBlobs"].items():
        assert blob(key) == expected, f"Original reviewed evidence differs: {key}"
    registry = (root / "catalogue-art/fixtures/registry/fixtures-01.tsv").read_text().splitlines()
    for line in registry:
        fields = line.split("\t")
        if len(fields) < 7 or fields[4] != "REVIEWED":
            continue
        key = fields[0]
        assert key in base_rows and current_rows.get(key) == base_rows[key], f"Reviewed row changed: {key}"
        review = root / f"catalogue-art/fixtures/artwork-reviews/fixtures/01/{key}.json"
        actual = subprocess.check_output(["git", "hash-object", str(review)], text=True).strip()
        assert actual == previous["reviewGitBlobs"][key], f"Reviewed evidence changed: {key}"
    print("Original proof and every retained reviewed row independently reproduced.")
else:
    # Preserve the original strict full-sheet protocol for a new v1 proof.
    assert "rowSha256" not in proof, "Per-row migration requires a validated prior proof"
    assert proof["validatedBase"] == base
    assert "renderer=" + proof["reviewedRendererVersion"] in log
    assert base_sha == proof["sheetSha256"]
    assert (out / "base.png").read_bytes() == (out / "revision.png").read_bytes()
    for key, expected in proof["reviewGitBlobs"].items():
        assert blob(key) == expected
    print("Committed fixture proof independently reproduced.")
PY
  echo "result=VERIFIED_FIXTURE_PROOF" >> "$out/report.txt"
elif cmp -s "$out/base.png" "$out/revision.png"; then
  echo "result=IDENTICAL_PNG_BYTES" >> "$out/report.txt"
else
  echo "result=DIFFERENT_PNG_BYTES" >> "$out/report.txt"
  # An unmatched comparison must remain red. Only the verified migration
  # branch above can accept differences in intentionally redrawn rows.
  cat "$out/report.txt"
  exit 1
fi
cat "$out/report.txt"

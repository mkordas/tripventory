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
if command -v sha256sum >/dev/null 2>&1; then
  sha256_command=(sha256sum)
else
  # Stock macOS ships shasum rather than GNU coreutils.
  sha256_command=(shasum -a 256)
fi
(cd "$out" && "${sha256_command[@]}" base.png revision.png > sha256.txt)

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
    def hashes(name):
        return dict(line.split("\t") for line in (out / name).read_text().splitlines())
    base_rows, current_rows = hashes("base-rows.tsv"), hashes("revision-rows.tsv")
    if "rowSha256" not in previous:
        # Original one-time migration: reconstruct every row from the exact old sheet.
        assert {k: v for k, v in proof.items() if k != "rowSha256"} == previous, "Original proof is immutable"
        assert "renderer=" + previous["activeRendererVersion"] in log
        assert base_sha == previous["sheetSha256"], "Baseline must reproduce the original complete reviewed sheet"
        assert proof["rowSha256"] == base_rows, "Row hashes must come from the original verified sheet"
        assert set(base_rows) == set(previous["reviewGitBlobs"])
        for key, expected in previous["reviewGitBlobs"].items():
            assert blob(key) == expected, f"Original reviewed evidence differs: {key}"
    else:
        # Later renderer upgrades append one transition without rewriting any historical evidence.
        import re
        assert {k: v for k, v in proof.items() if k != "rendererTransitions"} == {
            k: v for k, v in previous.items() if k != "rendererTransitions"
        }, "Original proof and row bindings are immutable"
        old = previous.get("rendererTransitions", [])
        new = proof.get("rendererTransitions", [])
        assert len(new) == len(old) + 1 and new[:-1] == old, "Append exactly one renderer transition"
        before = old[-1]["toRendererVersion"] if old else previous["activeRendererVersion"]
        transition = new[-1]
        assert set(transition) == {"fromRendererVersion", "toRendererVersion", "validatedBase",
                                   "comparedRevision", "workflowRunId", "artifactId"}
        assert transition["fromRendererVersion"] == before
        assert "renderer=" + before in log, "Trusted baseline must validate under the preceding renderer"
        assert all(re.fullmatch(r"[0-9a-f]{40}", transition[k])
                   for k in ("validatedBase", "comparedRevision"))
        assert all(type(transition[k]) is int and transition[k] > 0
                   for k in ("workflowRunId", "artifactId"))
        subprocess.run(["git", "-C", str(root), "merge-base", "--is-ancestor",
                        transition["validatedBase"], base], check=True)
        # Recompute the exact Kotlin renderer identity, including dependency bytes.
        def git_blob(data):
            return hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()
        dirs = ("composeApp/src/commonMain/kotlin/io/tripventory/compose/art",
                "shared/src/commonMain/kotlin/io/tripventory/shared/art")
        dependency = "gradle/libs.versions.toml"
        sources = [p for d in dirs for p in (root / d).rglob("*.kt") if p.is_file()]
        sources.append(root / dependency)
        manifest = "\n".join(f"{p.relative_to(root).as_posix()}:{git_blob(p.read_bytes())}"
                             for p in sorted(sources, key=lambda p: p.relative_to(root).as_posix()))
        active = "tv-place-art-v2-" + git_blob(manifest.encode())

        # Bind historical metadata to real repository objects, not just plausible hashes.
        historical = transition["comparedRevision"]
        def git(*args):
            return subprocess.check_output(["git", "-C", str(root), *args], text=True).strip()
        if subprocess.run(["git", "-C", str(root), "cat-file", "-e", historical + "^{commit}"],
                          capture_output=True).returncode:
            subprocess.run(["git", "-C", str(root), "fetch", "--no-tags", "origin", historical], check=True)
        parents = git("show", "-s", "--format=%P", historical).split()
        assert len(parents) == 2 and parents[0] == transition["validatedBase"], "Historical merge must bind its exact base"
        subprocess.run(["git", "-C", str(root), "merge-base", "--is-ancestor", parents[1], "HEAD"], check=True)
        def renderer_at(revision):
            entries = git("ls-tree", "-r", revision, "--", *dirs, dependency)
            blobs = {}
            for line in entries.splitlines():
                meta, name = line.split("\t", 1)
                if name.endswith(".kt") or name == dependency:
                    blobs[name] = meta.split()[2]
            assert dependency in blobs and all(any(p.startswith(d + "/") for p in blobs) for d in dirs)
            payload = "\n".join(f"{p}:{blobs[p]}" for p in sorted(blobs))
            return "tv-place-art-v2-" + git_blob(payload.encode())
        assert renderer_at(transition["validatedBase"]) == before
        assert renderer_at(historical) == active

        # A fresh independent comparison is authoritative. When executing in GitHub
        # Actions, also verify the claimed historical artifact and successful job.
        import os
        if os.environ.get("GITHUB_ACTIONS") == "true":
            repository = os.environ["GITHUB_REPOSITORY"]
            def api(endpoint):
                return json.loads(subprocess.check_output(["gh", "api", endpoint], text=True))
            artifact = api(f"repos/{repository}/actions/artifacts/{transition['artifactId']}")
            assert artifact["name"] == "place-art-render-equivalence"
            assert artifact["workflow_run"]["id"] == transition["workflowRunId"]
            assert artifact["workflow_run"]["head_sha"] == parents[1]
            jobs = api(f"repos/{repository}/actions/runs/{transition['workflowRunId']}/jobs?per_page=100")
            assert any(j["name"] == "Place-art render equivalence evidence" and
                       j["conclusion"] == "success" for j in jobs["jobs"])

        assert transition["toRendererVersion"] == active and active != before
        assert active not in {previous["reviewedRendererVersion"], previous["activeRendererVersion"],
                              *(t["toRendererVersion"] for t in old)}
        assert (out / "base.png").read_bytes() == (out / "revision.png").read_bytes(), "Renderer upgrade must reproduce the complete baseline sheet"
        assert proof["rowSha256"].keys() == proof["reviewGitBlobs"].keys()
        print("Append-only renderer transition independently reproduced:", before, "->", active)
    registry = (root / "catalogue-art/fixtures/registry/fixtures-01.tsv").read_text().splitlines()
    reviewed_count = 0
    for line in registry:
        fields = line.split("\t")
        if len(fields) < 7 or fields[4] != "REVIEWED":
            continue
        key = fields[0]
        reviewed_count += 1
        assert key in base_rows and current_rows.get(key) == base_rows[key], f"Reviewed row changed: {key}"
        assert base_rows[key] == proof["rowSha256"].get(key), f"Historical reviewed pixels differ: {key}"
        assert blob(key) == previous["reviewGitBlobs"].get(key), f"Baseline review changed: {key}"
        review = root / f"catalogue-art/fixtures/artwork-reviews/fixtures/01/{key}.json"
        actual = subprocess.check_output(["git", "hash-object", str(review)], text=True).strip()
        assert actual == previous["reviewGitBlobs"][key], f"Reviewed evidence changed: {key}"
    assert reviewed_count > 0, "At least one reviewed row must be retained"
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

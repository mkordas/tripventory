#!/usr/bin/env python3
"""Verify the shipped signature edition against its historical owner approval."""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

SOURCE = Path("catalogue-art/places/production")
LEGACY = Path("catalogue-art/places/fixtures")
PACK = Path("composeApp/src/commonMain/composeResources/files/art")
APPROVAL = SOURCE / "owner-approved.json"
RENDERS = SOURCE / "dark-render-sha256.tsv"
ANCHOR = "f07bd49a4cdba4cad806983b68f3fff9ac5382ba"
APPROVED_PACK_KEYS = {"sight-eiffel-tower", "sight-matterhorn", "unesco-0252"}


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], stderr=subprocess.DEVNULL)


def verify_blob(root, approved_blob, shipped_path, historic_path):
    path = root / shipped_path
    if not path.is_file() or path.is_symlink() or path.resolve() != path:
        raise ValueError(f"{shipped_path} must be a regular file in its canonical directory")
    data = path.read_bytes()
    actual = hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()
    historic = git(root, "rev-parse", f"{ANCHOR}:{historic_path}").decode().strip()
    if approved_blob != historic or actual != historic:
        raise ValueError(f"{shipped_path} differs from the original owner-approved Git blob {historic}")


def check(root, base_ref):
    if base_ref and git(root, "ls-tree", "--name-only", base_ref, str(APPROVAL)).strip():
        for path in (APPROVAL, RENDERS):
            if (root / path).read_bytes() != git(root, "show", f"{base_ref}:{path}"):
                raise ValueError(f"{path} differs from trusted main; a new owner approval is required")

    approval = json.loads((root / APPROVAL).read_text(encoding="utf-8"))
    if (approval["schemaVersion"], approval["direction"], approval["approval"]) != (
        1, "Concept #3", {"pullRequest": 249, "relatedPullRequest": 243, "mergeCommit": ANCHOR}
    ):
        raise ValueError("Approval provenance must match the original owner decision in PR #249")

    rows = approval["artwork"]
    if len(rows) != len(APPROVED_PACK_KEYS) or {row["packKey"] for row in rows} != APPROVED_PACK_KEYS:
        raise ValueError("Approval must cover exactly the three original pack entries")

    approved_sources = set()
    reserved_names = set()
    for row in rows:
        key = row["packKey"]
        expected = ("sight-taj-mahal", ["unesco-0252", "unesco-252"]) if key == "unesco-0252" else (key, [])
        if (row["canonicalKey"], row["aliases"]) != expected:
            raise ValueError(f"Incorrect canonical key or aliases for {key}")
        source = SOURCE / f"{key}.svg"
        approved_sources.add(source)
        reserved_names.update([key, row["canonicalKey"], *row["aliases"]])
        verify_blob(root, row["svgGitBlob"], source, LEGACY / source.name)

    for path in (root / SOURCE.parent).rglob("*"):
        if path.suffix.lower() != ".svg":
            continue
        relative = path.relative_to(root)
        if (relative.is_relative_to(SOURCE) or path.stem in reserved_names) and relative not in approved_sources:
            raise ValueError(f"Unapproved production drawing or duplicate alias: {relative}")

    files = approval["packGitBlobs"]
    if set(files) != {"places-00.bin", "places-index.bin"} or set(p.name for p in (root / PACK).iterdir()) != set(files):
        raise ValueError("Bundled art resources must contain exactly the approved pack and index")
    for name, blob in files.items():
        verify_blob(root, blob, PACK / name, PACK / name)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-ref", help="Trusted base for comparing the owner approval and pixel baseline")
    args = parser.parse_args()
    try:
        root = Path.cwd().resolve()
        check(root, args.base_ref)
    except (KeyError, OSError, ValueError, subprocess.CalledProcessError) as error:
        print(f"Approved place art verification failed: {error}", file=sys.stderr)
        return 1
    print("Owner-approved SVGs, aliases and packaged bytes match PR #249.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

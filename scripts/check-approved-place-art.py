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

# Owner accepted all 24 illustrations, including the two revisions from #1264.
# Pin the additional sources to the reviewed tree, independently of the PR checkout.
GOLDEN_ANCHOR = "f4b26d7adccce7106e752e332191d7eb32294e6d"
GOLDEN_ADDITIONS = (
    "non-unesco/05/sight-notre-dame-paris.svg",
    "non-unesco/05/sight-santorini.svg",
    "non-unesco/08/sight-iguazu-falls.svg",
    "unesco-cultural/03/sight-petra.svg",
    "unesco-cultural/05/sight-uluru.svg",
    "unesco-cultural/06/unesco-1194.svg",
    "unesco-cultural/08/sight-fuji.svg",
    "unesco-cultural/09/sight-angkor-wat.svg",
    "unesco-cultural/11/unesco-1363.svg",
    "unesco-cultural/13/sight-cologne-cathedral.svg",
    "unesco-cultural/13/sight-prague-castle.svg",
    "unesco-cultural/15/sight-sagrada-familia.svg",
    "unesco-cultural/17/sight-acropolis.svg",
    "unesco-cultural/18/sight-dubrovnik-old-town.svg",
    "unesco-cultural/19/sight-colosseum.svg",
    "unesco-cultural/26/sight-machu-picchu.svg",
    "unesco-natural/02/sight-victoria-falls.svg",
    "unesco-natural/04/sight-ha-long-bay.svg",
    "unesco-natural/05/sight-grand-canyon.svg",
    "unesco-natural/05/sight-skocjan-caves.svg",
    "unesco-natural/05/sight-yosemite.svg",
)
GOLDEN_PACK = {
    "places-00.bin": "92d1c9a75ec8229b305377129e6bbe5fe3c6b9e1",
    "places-index.bin": "eaf21550ca7bd76dc2594cacda4103463ec757a1",
}


# PR #1269, final owner approval G5-04. Pin both the source list and
# the exact output of the production compiler before promotion.
EDITION = SOURCE / "edition.tsv"
EDITION_SHA256 = "29603825a542b4490137d6eedf831c75e89c3b67c6f38a902dfa763e08aaccd0"
ATLAS_PACK = {
    "places-00.bin": "00200bfa1ca72ca9c67ab8d698b5593538294d0599a05b84f376b496eb2a4227",
    "places-01.bin": "cb388531a40dcab00361aa733ac4a67a880fc99d6bae8a5bc2e24428339191fb",
    "places-02.bin": "04a0bafbea6c3dce080a92a18a72d09884c98ed0d27154886583ef610c3eab00",
    "places-03.bin": "173faf1ca298c0c0e6550b0392ac48aa6a82df4819905c79862fa9b0608b1b56",
    "places-index.bin": "c10fa1f2a6313f846a869adae7ed42a7d23a144223244dc6febd489517a26b53",
}


def verify_sha256(root, path, digest):
    file = root / path
    if not file.is_file() or file.resolve() != file or hashlib.sha256(file.read_bytes()).hexdigest() != digest:
        raise ValueError(f"{path} differs from the approved Living Atlas edition")


def verify_atlas(root):
    verify_sha256(root, EDITION, EDITION_SHA256)
    sources = {}
    for line in (root / EDITION).read_text(encoding="utf-8").splitlines():
        name, digest = line.split("\t")
        if name in sources:
            raise ValueError(f"Duplicate Living Atlas source: {name}")
        verify_sha256(root, SOURCE.parent / name, digest)
        sources[name] = digest
    # The Living Atlas supersedes the earlier 24-key top-level bundle without
    # replacing its owner's approved drawings. Independently tie the exact 21
    # golden additions in the shipped edition back to the reviewed Git anchor.
    for name in GOLDEN_ADDITIONS:
        if name not in sources:
            raise ValueError(f"Living Atlas omits approved golden drawing: {name}")
        path = SOURCE.parent / name
        blob = git(root, "rev-parse", f"{GOLDEN_ANCHOR}:{path}").decode().strip()
        verify_blob(root, blob, path)
    if {p.name for p in (root / PACK).iterdir()} != set(ATLAS_PACK):
        raise ValueError("Expected the complete Living Atlas pack and index")
    for name, digest in ATLAS_PACK.items():
        verify_sha256(root, PACK / name, digest)


def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], stderr=subprocess.DEVNULL)


def verify_blob(root, approved_blob, shipped_path, historic_path=None):
    path = root / shipped_path
    if not path.is_file() or path.is_symlink() or path.resolve() != path:
        raise ValueError(f"{shipped_path} must be a regular file in its canonical directory")
    data = path.read_bytes()
    actual = hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()
    historic = approved_blob
    if historic_path is not None:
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

    # The base verifier runs before a PR can ship the new pack. Allow the
    # historical edition until promotion, then reject partial or total rollback.
    additions = [(SOURCE / Path(name).name, SOURCE.parent / name) for name in GOLDEN_ADDITIONS]
    promoted = any((root / dest).exists() for dest, _ in additions)
    if base_ref and git(root, "ls-tree", "--name-only", base_ref, str(additions[0][0])).strip():
        promoted = True
    if promoted:
        for dest, original in additions:
            blob = git(root, "rev-parse", f"{GOLDEN_ANCHOR}:{original}").decode().strip()
            verify_blob(root, blob, dest)
            approved_sources.add(dest)

    for path in (root / SOURCE.parent).rglob("*"):
        if path.suffix.lower() != ".svg":
            continue
        relative = path.relative_to(root)
        if (relative.is_relative_to(SOURCE) or path.stem in reserved_names) and relative not in approved_sources:
            raise ValueError(f"Unapproved production drawing or duplicate alias: {relative}")

    if (root / EDITION).exists() or (base_ref and git(root, "ls-tree", "--name-only", base_ref, str(EDITION)).strip()):
        verify_atlas(root)
        return

    files = approval["packGitBlobs"]
    if set(files) != {"places-00.bin", "places-index.bin"} or set(p.name for p in (root / PACK).iterdir()) != set(files):
        raise ValueError("Bundled art resources must contain exactly the approved pack and index")
    for name, blob in files.items():
        if promoted:
            verify_blob(root, GOLDEN_PACK[name], PACK / name)
        else:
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
    print("Owner-approved SVGs, aliases and packaged bytes match the approved edition.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

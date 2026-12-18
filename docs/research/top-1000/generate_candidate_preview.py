#!/usr/bin/env python3
"""Materialize the read-only, unranked Explore research preview from the audited resolver."""
import argparse
from pathlib import Path

from audit_coordinates import CATALOGUE, ROOT, load_catalogue, resolve, reviewed_identity_relations, unique_rows
from validate import inspect_shortlist, read_rows

OUTPUT = CATALOGUE.parent / "candidate-preview.tsv"
HEADER = ("id", "name", "countries", "category", "latitude", "longitude", "canonical_identity", "aliases")


def generate(root=ROOT, catalogue_dir=CATALOGUE):
    errors, _, _, _, _ = inspect_shortlist(root)
    if errors:
        raise ValueError("; ".join(errors))
    pool = read_rows(root / "candidates.tsv") | read_rows(root / "reserve.tsv")
    shortlist = read_rows(root / "shortlist.tsv")
    catalogue = load_catalogue(catalogue_dir)
    mappings = unique_rows(root / "coordinate-mappings.tsv", "id",
                           ("id", "target", "source", "reason"))
    additions = unique_rows(root / "new-coordinates.tsv", "id",
                            ("id", "latitude", "longitude", "source"))
    resolved = resolve(pool, catalogue, mappings, additions,
                       reviewed_identity_relations(root, mappings, catalogue))
    rows = ["\t".join(HEADER)]
    identities = set()
    for key, row in sorted(shortlist.items()):
        if key not in resolved:
            raise ValueError(f"Missing preview coordinate: {key}")
        p = resolved[key]
        identity = p.entity_identity if p.entity_identity.startswith(("curated:", "unesco:")) else ""
        if identity:
            if identity in identities:
                raise ValueError(f"Duplicate preview identity: {identity}")
            identities.add(identity)
        rows.append("\t".join((key, row[1], row[2], row[3], f"{p.latitude:.8f}",
                               f"{p.longitude:.8f}", identity, row[5])))
    return "\n".join(rows) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Reject a stale or edited derived manifest")
    args = parser.parse_args()
    generated = generate()
    if args.check:
        if OUTPUT.read_text(encoding="utf-8") != generated:
            raise SystemExit("Candidate preview is stale; run generate_candidate_preview.py")
    else:
        OUTPUT.write_text(generated, encoding="utf-8")


if __name__ == "__main__":
    main()

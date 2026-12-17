#!/usr/bin/env python3
"""Explicit evidence and territory review gate for research editions, not runtime visits."""
import argparse
from collections import Counter
import json
import sys

from audit_coordinates import ROOT, CATALOGUE, load_catalogue, repository_report
from validate import inspect_shortlist, read_rows, experience_keys, experience_collisions


def review(pool, shortlist, catalogue, verified, territories, groups):
    if not isinstance(verified, dict) or not isinstance(territories, dict):
        raise ValueError("Review ledgers must be JSON objects keyed by nomination ID")
    for key, row in pool.items():
        if row[4].startswith("catalogue:"):
            direct = "curated:" + key
            if direct not in catalogue and not (key.startswith("unesco-")
                    and "unesco:" + key[7:] in catalogue):
                raise ValueError(f"Unknown catalogue source: {key}")
    stale = []
    for key, entry in verified.items():
        if key not in pool or not isinstance(entry, dict) or set(entry) != {
                "status", "name", "countries", "category", "source", "reason"}:
            raise ValueError(f"Invalid source review: {key}")
        row = pool[key]
        if (entry["status"] != "VERIFIED_IDENTITY" or
                not isinstance(entry["reason"], str) or not entry["reason"].strip() or
                entry["source"] == "nomination:editorial"):
            raise ValueError(f"Invalid verified evidence: {key}")
        if [entry[field] for field in ("name", "countries", "category", "source")] != list(row[1:5]):
            stale.append(key)
    for key, entry in territories.items():
        if key not in pool or not isinstance(entry, dict) or set(entry) != {
                "status", "countries", "reason", "source"}:
            raise ValueError(f"Invalid territory review: {key}")
        if (entry["status"] != "PENDING" or not all(isinstance(entry[f], str) and entry[f].strip()
                for f in ("countries", "reason", "source"))):
            raise ValueError(f"Invalid pending territory review: {key}")
        if entry["countries"] != pool[key][2]:
            raise ValueError(f"Territory hold must be revisited after country change: {key}")
    aliases = experience_keys(pool, groups)
    valid = set(verified) - set(stale)
    missing = sorted(set(shortlist) - valid)
    return {
        "shortlist_size": len(shortlist), "pool_size": len(pool),
        "classified": sum(bool(r[-1]) for r in shortlist.values()),
        "scored": sum(all(r[6:11]) for r in shortlist.values()),
        "source_counts": dict(sorted(Counter("editorial_only" if r[4] == "nomination:editorial"
                            else "catalogue" if r[4].startswith("catalogue:") else "https"
                            for r in shortlist.values()).items())),
        "verified_source_count": len(set(shortlist) & valid),
        "missing_source_reviews": missing, "stale_source_reviews": sorted(stale),
        "pending_territory_reviews": sorted(set(shortlist) & territories.keys()),
        "same_experience_collisions": experience_collisions(shortlist, aliases),
    }


def repository_review(root=ROOT, catalogue_dir=CATALOGUE):
    errors, _, _, _, _ = inspect_shortlist(root)
    if errors:
        raise ValueError("; ".join(errors))
    pool = read_rows(root / "candidates.tsv") | read_rows(root / "reserve.tsv")
    shortlist = read_rows(root / "shortlist.tsv")
    def load(name):
        return json.loads((root / name).read_text(encoding="utf-8"))
    return review(pool, shortlist, load_catalogue(catalogue_dir), load("verified-sources.json"),
                  load("territory-review.json"), load("same-experience-review.json"))


def require_publication_ready(report):
    # Owner decision (2026-12-17): independent per-source certification is
    # optional research metadata, not an edition gate. Source syntax and
    # catalogue reference existence are still validated; territory and identity
    # conflicts must be resolved. The edition generator still requires sources.
    blocked = {field: len(report[field]) for field in (
        "pending_territory_reviews", "same_experience_collisions") if report[field]}
    if blocked:
        raise ValueError(f"Publication territory or identity review incomplete: {blocked}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--require-ready", action="store_true")
    parser.add_argument("--summary", action="store_true", help="Print counts rather than ID queues")
    args = parser.parse_args()
    try:
        report = repository_review()
        if args.summary:
            output = {key: len(value) if isinstance(value, list) else value
                      for key, value in report.items()}
            coords = repository_report()
            output.update({key: coords[key] for key in ("shortlist_resolved", "pending_selected_pairs",
                                                        "approved_pairs")})
        else:
            output = report
        print(json.dumps(output, indent=2))
        if args.require_ready:
            require_publication_ready(report)
    except (OSError, ValueError, KeyError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Explicit evidence and territory review gate for research editions, not runtime visits."""
import argparse
from collections import Counter
import json
import sys

from audit_coordinates import (ROOT, CATALOGUE, load_catalogue, repository_report,
                               coordinate_blockers, unique_rows, tsv)
from audit_duplicates import repository_audit, publication_conflict
from validate_subattractions import validate as validate_children, pending_children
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
    catalogue = load_catalogue(catalogue_dir)
    report = review(pool, shortlist, catalogue, load("verified-sources.json"),
                    load("territory-review.json"), load("same-experience-review.json"))
    validate_children(root, catalogue_dir.parent)
    verify_canonical_migrations(root, catalogue, catalogue_dir)
    duplicates = repository_audit(root, catalogue_dir)
    return complete_review(report, repository_report(root, catalogue_dir),
                           duplicates, pending_children(root),
                           pending_migrations(root, catalogue, duplicates))


def verify_canonical_migrations(root, catalogue, catalogue_dir):
    """Do not clear migration holds merely by deleting the pending roster."""
    applied = unique_rows(root / "canonical-migrations.tsv", "curated_slug",
                          ("curated_slug", "unesco_ref", "relation", "reason"))
    pending = unique_rows(root / "pending-canonical-migrations.tsv", "curated_slug")
    if applied.keys() & pending.keys():
        raise ValueError("Canonical migration cannot be both applied and pending")
    related = {(r["slug"], r["unesco_ref"]) for r in tsv(catalogue_dir / "unesco-curated-related.tsv")}
    for slug, row in applied.items():
        ref = row["unesco_ref"]
        if row["relation"] == "UNESCO_CANONICAL":
            verify_unesco_survivor(root, catalogue, catalogue_dir, slug, ref, row["reason"])
            continue
        curated = catalogue.get("curated:" + slug)
        prop = catalogue.get("unesco:" + ref)
        if curated is None or prop is None or not row["reason"]:
            raise ValueError(f"Unknown applied canonical migration: {slug}")
        if row["relation"] == "SAME_ENTITY":
            if curated.entity_identity != prop.entity_identity:
                raise ValueError(f"Applied canonical identity not active: {slug}")
        elif row["relation"] == "RELATED_ONLY":
            if curated.entity_identity == prop.entity_identity or (slug, ref) not in related:
                raise ValueError(f"Applied non-identity heritage association not active: {slug}")
        else:
            raise ValueError(f"Invalid applied canonical migration: {slug}")
    return sorted(applied)


def verify_unesco_survivor(root, catalogue, catalogue_dir, slug, ref, reason):
    """The property is the only place: no curated twin, retired research key, one achievement parent."""
    identity = "unesco:" + ref
    owner = "unesco-" + ref
    if identity not in catalogue or not reason:
        raise ValueError(f"Unknown applied canonical migration: {slug}")
    if "curated:" + slug in catalogue or any(
            key.startswith("curated:") and p.entity_identity == identity for key, p in catalogue.items()):
        raise ValueError(f"UNESCO canonical identity has a curated twin: {slug}")
    pool = read_rows(root / "candidates.tsv") | read_rows(root / "reserve.tsv")
    if slug in pool or owner not in pool:
        raise ValueError(f"Research key does not resolve to the UNESCO property: {slug}")
    # Read the roster itself: the catalogue omits achievements without a map point.
    parents = [r["parent_slug"] for r in tsv(catalogue_dir.parent / "attraction-achievements.tsv")
               if r["achievement_slug"] == slug]
    if parents != [owner]:
        raise ValueError(f"Achievement must belong only to the UNESCO property: {slug} has {parents}")


def pending_migrations(root, catalogue, duplicates):
    """The reviewed migration ledger is an explicit hold, not an active identity map."""
    entries = unique_rows(root / "pending-canonical-migrations.tsv", "curated_slug",
                          ("curated_slug", "unesco_ref", "relation", "reason"))
    decisions = {(r["left_id"], r["right_id"]): r["decision"] for r in duplicates["pairs"]}
    for slug, entry in entries.items():
        if ("curated:" + slug not in catalogue or "unesco:" + entry["unesco_ref"] not in catalogue
                or entry["relation"] not in {"SAME_ENTITY", "RELATED_ONLY"} or not entry["reason"]):
            raise ValueError(f"Invalid pending canonical migration: {slug}")
        pair = ("runtime:curated:" + slug, "runtime:unesco:" + entry["unesco_ref"])
        decision = decisions.get(pair)
        # A proposed same-entity binding must remain an explicit duplicate
        # until the active production records have actually been reconciled.
        if entry["relation"] == "SAME_ENTITY" and decision != "DUPLICATE":
            raise ValueError(f"Same-entity migration lacks matching DUPLICATE decision: {slug}")
        if entry["relation"] == "RELATED_ONLY" and decision == "DUPLICATE":
            raise ValueError(f"Related-only migration contradicts DUPLICATE decision: {slug}")
    return sorted(entries)


def complete_review(report, coordinates, duplicates, children, migrations):
    """Use the same publication contract for diagnostics and edition generation."""
    conflicts = [r for r in duplicates["pairs"] if publication_conflict(r)]
    # Independent source certification is optional. Actual source references,
    # classification, scores, territory and identity review remain required.
    counts = {
        "unclassified": report["shortlist_size"] - report["classified"],
        "unscored": report["shortlist_size"] - report["scored"],
        "editorial_only": report["source_counts"].get("editorial_only", 0),
        "pending_territory_reviews": len(report["pending_territory_reviews"]),
        "same_experience_collisions": len(report["same_experience_collisions"]),
        **coordinate_blockers(coordinates),
        "duplicate_publication_conflicts": len(conflicts),
        "pending_subattractions": len(children),
        "pending_canonical_migrations": len(migrations),
    }
    return {
        **report,
        **{key: coordinates[key] for key in ("shortlist_resolved", "pending_selected_pairs",
                                             "approved_pairs", "missing_shortlist",
                                             "selected_identity_conflicts", "stale_approvals")},
        "duplicate_publication_conflicts": [
            {"left_id": r["left_id"], "right_id": r["right_id"], "decision": r["decision"],
             "scope": r["scope"], "priority": r["priority"]} for r in conflicts],
        "pending_subattractions": children,
        "pending_canonical_migrations": migrations,
        "publication_blockers": {key: count for key, count in counts.items() if count},
    }


def require_publication_ready(report):
    if "publication_blockers" not in report:
        raise ValueError("Complete publication review required")
    if report["publication_blockers"]:
        raise ValueError(f"Publication review incomplete: {report['publication_blockers']}")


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

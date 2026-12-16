#!/usr/bin/env python3
"""Read-only collection coverage audit, including known nominations outside the shortlist."""
import json
from pathlib import Path
import sys

from generate_collections import matches, validate_definitions
from validate import TAG_ANCESTORS, expand_tags, inspect_shortlist, read_rows

ROOT = Path(__file__).parent
CAPACITY_ONLY = {"world-top-5000"}


def audit(shortlist, pool, definitions):
    validate_definitions(definitions)
    if any(pool.get(key) != row for key, row in shortlist.items()):
        raise ValueError("Shortlist differs from nomination pool")
    outside = {key: row for key, row in pool.items() if key not in shortlist}
    rows = list(shortlist.values())
    outside_rows = list(outside.values())
    result = []
    for definition in definitions:
        f = definition["filter"]
        selected = sum(matches(row, f) for row in rows)
        additional = sum(matches(row, f) for row in outside_rows)
        target = definition["limit"]
        gap = max(0, target - selected)
        result.append({
            "id": definition["id"],
            "target": target,
            "shortlist_matches": selected,
            "outside_known_matches": additional,
            "shortlist_gap": gap,
            "gap_after_known_pool_matches": max(0, gap - additional),
            "capacity_only": definition["id"] in CAPACITY_ONLY,
        })
    result.sort(key=lambda c: (-c["shortlist_gap"], c["id"]))
    gaps = [c for c in result if c["shortlist_gap"] and not c["capacity_only"]]
    used_tags = set().union(*(expand_tags(row[-1]) for row in rows))
    redundant = []
    for row in rows:
        direct = row[-1].split("|") if row[-1] not in ("", "-") else []
        if any(tag in TAG_ANCESTORS[other] for tag in direct for other in direct if tag != other):
            redundant.append(row[0])
    return {
        "shortlist_size": len(rows),
        "nomination_pool_size": len(pool),
        "unclassified_shortlist_ids": sorted(row[0] for row in rows if not row[-1]),
        "unclassified_outside_shortlist": sum(not row[-1] for row in outside_rows),
        "unscored_shortlist": sum(not all(row[6:11]) for row in rows),
        "editorial_only_shortlist": sum(row[4] == "nomination:editorial" for row in rows),
        "unused_effective_tags": sorted(set(TAG_ANCESTORS) - used_tags),
        "redundant_direct_tag_rows": sorted(redundant),
        "collection_count": len(result),
        "underfilled_excluding_capacity": len(gaps),
        "gaps_covered_by_known_outside_matches": sum(not c["gap_after_known_pool_matches"] for c in gaps),
        "gaps_remaining_after_known_outside_matches": sum(bool(c["gap_after_known_pool_matches"]) for c in gaps),
        "collections": result,
    }


def main():
    errors, _, _, _, _ = inspect_shortlist(ROOT)
    if errors:
        print("ERROR: " + "; ".join(errors), file=sys.stderr)
        return 1
    definitions = json.loads((ROOT / "collection-definitions.json").read_text(encoding="utf-8"))
    pool = read_rows(ROOT / "candidates.tsv") | read_rows(ROOT / "reserve.tsv")
    shortlist = read_rows(ROOT / "shortlist.tsv")
    print(json.dumps(audit(shortlist, pool, definitions), indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())

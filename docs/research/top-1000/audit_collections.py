#!/usr/bin/env python3
"""Read-only collection coverage audit, including known nominations outside the shortlist."""
import argparse
from collections import defaultdict
from itertools import combinations
import json
from pathlib import Path
import sys

from generate_collections import matches, validate_definitions
from validate import TAG_ANCESTORS, expand_tags, inspect_shortlist, normalized, read_rows

ROOT = Path(__file__).parent
CAPACITY_ONLY = {"world-top-5000"}


def possible_duplicate_names(pool):
    """Report exact normalized-name overlaps, not automatic entity merges."""
    names = defaultdict(list)
    for row in pool.values():
        names[normalized(row[1])].append(row)
    pairs = []
    for group in names.values():
        for left, right in combinations(sorted(group, key=lambda row: row[0]), 2):
            if set(left[2].split("|")) & set(right[2].split("|")):
                pairs.append([left[0], right[0]])
    return sorted(pairs)


def audit(shortlist, pool, definitions, include_review_queue=False):
    validate_definitions(definitions)
    if any(pool.get(key) != row for key, row in shortlist.items()):
        raise ValueError("Shortlist differs from nomination pool")
    outside = {key: row for key, row in pool.items() if key not in shortlist}
    rows = list(shortlist.values())
    outside_rows = list(outside.values())
    result = []
    duplicate_pairs = possible_duplicate_names(pool)
    duplicate_peers = defaultdict(set)
    for left, right in duplicate_pairs:
        duplicate_peers[left].add(right)
        duplicate_peers[right].add(left)
    review_queue = []
    for definition in definitions:
        f = definition["filter"]
        selected = sum(matches(row, f) for row in rows)
        outside_matches = [row for row in outside_rows if matches(row, f)]
        additional = len(outside_matches)
        target = definition["limit"]
        gap = max(0, target - selected)
        if include_review_queue and gap and definition["id"] not in CAPACITY_ONLY:
            # Evidence-reference availability is a workflow priority, not a quality rank.
            ordered = sorted(outside_matches, key=lambda row: (
                row[4] == "nomination:editorial", row[0]))
            review_queue.append({
                "collection_id": definition["id"],
                "shortlist_gap": gap,
                "known_matches": [{
                    "id": row[0],
                    "name": row[1],
                    "countries": row[2],
                    "source": row[4],
                    "possible_same_name_ids": sorted(duplicate_peers[row[0]]),
                } for row in ordered],
            })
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
    pool_used = set().union(*(expand_tags(row[-1]) for row in pool.values()))
    report = {
        "shortlist_size": len(rows),
        "nomination_pool_size": len(pool),
        "classified_pool_size": sum(bool(row[-1]) for row in pool.values()),
        "pool_unused_effective_tags": sorted(set(TAG_ANCESTORS) - pool_used),
        "possible_duplicate_name_pairs": duplicate_pairs,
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
    if include_review_queue:
        report["review_queue"] = sorted(review_queue, key=lambda entry: entry["collection_id"])
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--review-queue", action="store_true",
                        help="include outside nomination IDs for each underfilled collection")
    args = parser.parse_args()
    errors, _, _, _, _ = inspect_shortlist(ROOT)
    if errors:
        print("ERROR: " + "; ".join(errors), file=sys.stderr)
        return 1
    definitions = json.loads((ROOT / "collection-definitions.json").read_text(encoding="utf-8"))
    pool = read_rows(ROOT / "candidates.tsv") | read_rows(ROOT / "reserve.tsv")
    shortlist = read_rows(ROOT / "shortlist.tsv")
    print(json.dumps(audit(shortlist, pool, definitions, args.review_queue), indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())

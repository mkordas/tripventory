#!/usr/bin/env python3
"""Build a research-only preview or a complete, explicitly versioned edition."""
import argparse
import json
from decimal import Decimal
from pathlib import Path
import sys

from validate import (CATEGORIES, TAG_DEFINITIONS, SLUG, SCORE_PATTERN, TOTAL_DECIMAL_PLACES,
                      expand_tags, inspect_shortlist, read_rows, total, experience_keys,
                      experience_collisions)

ROOT = Path(__file__).parent


def validate_definitions(definitions):
    seen = set()
    for d in definitions:
        if set(d) != {"id", "name", "limit", "filter"}:
            raise ValueError("Invalid collection definition fields")
        key = d["id"]
        if not SLUG.fullmatch(key) or key in seen:
            raise ValueError(f"Invalid or duplicate collection ID: {key}")
        seen.add(key)
        if not isinstance(d["name"], str) or not d["name"].strip():
            raise ValueError(f"Missing collection name: {key}")
        if type(d["limit"]) is not int or not 1 <= d["limit"] <= 5000:
            raise ValueError(f"Invalid limit: {key}")
        f = d["filter"]
        if set(f) - {"categories", "tags_any", "tags_all", "countries", "match"}:
            raise ValueError(f"Unknown filter: {key}")
        if f.get("match", "all") not in {"all", "any"}:
            raise ValueError(f"Invalid filter mode: {key}")
        for field in ("categories", "tags_any", "tags_all", "countries"):
            if field not in f:
                continue
            values = f[field]
            if not isinstance(values, list) or not values or any(not isinstance(v, str) for v in values) or len(set(values)) != len(values):
                raise ValueError(f"Invalid {field}: {key}")
            if field == "categories" and set(values) - CATEGORIES:
                raise ValueError(f"Unknown category: {key}")
            if field.startswith("tags") and set(values) - TAG_DEFINITIONS.keys():
                raise ValueError(f"Unknown tag: {key}")
            if field == "countries" and any(len(v) != 3 or not v.isascii() or not v.isalpha() or not v.isupper() for v in values):
                raise ValueError(f"Invalid territory: {key}")


def matches(row, f):
    tags = expand_tags(row[-1])
    checks = []
    if "categories" in f:
        checks.append(row[3] in f["categories"])
    if "tags_any" in f:
        checks.append(bool(tags & set(f["tags_any"])))
    if "tags_all" in f:
        checks.append(set(f["tags_all"]) <= tags)
    # Country restriction always intersects thematic eligibility.
    if "countries" in f and not (set(row[2].split("|")) & set(f["countries"])):
        return False
    return not checks or (any(checks) if f.get("match") == "any" else all(checks))


def build(rows, definitions, edition=None, aliases=None):
    validate_definitions(definitions)
    rows = list(rows)
    if any(any(r[6:11]) and not all(SCORE_PATTERN.fullmatch(s) for s in r[6:11])
           for r in rows):
        raise ValueError("All five scores must be 0.00..10.00 in hundredths")
    collisions = experience_collisions([r[0] for r in rows], aliases or {})
    if len({r[0] for r in rows}) != len(rows):
        raise ValueError("Duplicate ranking ID")
    unclassified = sum(not r[-1] for r in rows)
    unscored = sum(not all(r[6:11]) for r in rows)
    unsourced = sum(r[4] == "nomination:editorial" for r in rows)
    if edition is not None:
        if not SLUG.fullmatch(edition):
            raise ValueError("Edition must be a stable lowercase slug")
        if collisions:
            raise ValueError("Unresolved same-experience collisions: " + ", ".join(collisions))
        if unclassified or unscored or unsourced:
            raise ValueError("Edition requires classification, all scores and sources for every selected row")
    collections = []
    for d in definitions:
        eligible = [r for r in rows if matches(r, d["filter"])]
        ranked = sorted(
            ((total([Decimal(v) for v in r[6:11]]), r[0]) for r in eligible
             if all(r[6:11]) and r[4] != "nomination:editorial"),
            key=lambda item: (-item[0], item[1]),
        )
        ready = not (unclassified or unscored or unsourced or collisions) and len(ranked) >= d["limit"]
        # Never publish an incomplete Top N. Preview may show tentative ranked IDs.
        items = [{"id": key, "score": f"{score:.{TOTAL_DECIMAL_PLACES}f}"} for score, key in ranked[:d["limit"]]]
        collections.append({
            "id": d["id"], "name": d["name"], "limit": d["limit"],
            "eligible": len(eligible), "ranked": len(ranked),
            "status": "ready" if ready else "incomplete",
            "members": items if edition is None or ready else [],
        })
    return {"edition": edition, "preview": edition is None,
            "unclassified": unclassified, "unscored": unscored,
            "unsourced": unsourced, "same_experience_collisions": collisions,
            "collections": collections}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--edition", help="Explicit edition ID; omitted means preview")
    parser.add_argument("--output", type=Path, help="New output file (never overwrite)")
    args = parser.parse_args()
    if args.edition and not args.output:
        parser.error("--edition requires --output")
    try:
        errors, _, _, _, _ = inspect_shortlist(ROOT, bool(args.edition))
        if errors:
            raise ValueError("; ".join(errors))
        pool = read_rows(ROOT / "candidates.tsv") | read_rows(ROOT / "reserve.tsv")
        shortlist = read_rows(ROOT / "shortlist.tsv")
        groups = json.loads((ROOT / "same-experience-review.json").read_text(encoding="utf-8"))
        aliases = experience_keys(pool, groups)
        if args.edition:
            from audit_coordinates import repository_report, require_ready
            from publication_review import repository_review, require_publication_ready
            require_publication_ready(repository_review())
            require_ready(repository_report())
            from audit_duplicates import repository_audit, require_no_high_priority
            require_no_high_priority(repository_audit())
            from validate_subattractions import validate as validate_children, require_published_children
            validate_children()
            require_published_children()
        definitions = json.loads((ROOT / "collection-definitions.json").read_text(encoding="utf-8"))
        result = build(shortlist.values(), definitions, args.edition, aliases)
        payload = json.dumps(result, indent=2, ensure_ascii=False) + "\n"
        if args.output:
            with args.output.open("x", encoding="utf-8") as stream:
                stream.write(payload)
        else:
            print(payload, end="")
    except (OSError, ValueError, TypeError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

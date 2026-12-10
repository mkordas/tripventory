#!/usr/bin/env python3
"""Validate the editorial achievement catalogue without publishing draft records."""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SLUG = re.compile(r"[a-z0-9]+(?:-[a-z0-9]+)*")


def validate(data, parents):
    if data.get("schemaVersion") != 1 or data.get("status") != "EDITORIAL_DRAFT":
        raise ValueError("Unsupported achievement catalogue version or status")
    rows = data.get("achievements")
    if not isinstance(rows, list) or not rows:
        raise ValueError("Expected a nonempty achievements list")
    seen = set()
    for row in rows:
        parent = row.get("parentSlug")
        slug = row.get("achievementSlug")
        if not isinstance(parent, str) or parent not in parents:
            raise ValueError(f"Unknown parent: {parent}")
        if not isinstance(slug, str) or not SLUG.fullmatch(slug):
            raise ValueError(f"Invalid achievement slug: {slug}")
        key = (parent, slug)
        if key in seen:
            raise ValueError(f"Duplicate achievement: {key}")
        seen.add(key)
        if row.get("confirmation") != "MANUAL":
            raise ValueError(f"Achievement must be manually confirmed: {key}")
        criterion = row.get("criterion")
        if not isinstance(criterion, dict) or not isinstance(criterion.get("en"), str) or not criterion["en"].strip():
            raise ValueError(f"Missing English criterion: {key}")
    return len(seen)


def main():
    parents = set()
    for path in (ROOT / "backend/src/main/resources/catalogue/sets").glob("*.tsv"):
        lines = path.read_text(encoding="utf-8").splitlines()
        if lines and lines[0].split("\t")[0] == "slug":
            parents.update(line.split("\t")[0] for line in lines[1:] if line.strip())
    data = json.loads((ROOT / "scripts/data/attraction-achievements-draft.json").read_text(encoding="utf-8"))
    print(f"Validated {validate(data, parents)} draft achievements")


if __name__ == "__main__":
    main()

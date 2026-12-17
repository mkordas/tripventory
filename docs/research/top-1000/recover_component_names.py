#!/usr/bin/env python3
"""Recover names from cached UNESCO DataHub records without changing any coordinates."""
import argparse
from collections import defaultdict, Counter
import csv
import json
import math
from pathlib import Path
import re
import sys

from audit_coordinates import CATALOGUE, ROOT, tsv


def records(cache):
    for path in sorted(cache.glob("whc001-*.json")):
        page = json.loads(path.read_text(encoding="utf-8"))
        for raw in page["results"]:
            if isinstance(raw.get("record"), dict):
                raw = raw["record"].get("fields", raw["record"])
            elif isinstance(raw.get("fields"), dict):
                raw = raw["fields"]
            yield raw


def components(raw):
    value = raw.get("components_list")
    if isinstance(value, str):
        try:
            value = json.loads(value)
        except json.JSONDecodeError:
            return []
    return value if isinstance(value, list) else []


def distance_m(a, b, x, y):
    p, q = math.radians(a), math.radians(x)
    delta_lat = q - p
    delta_lon = math.radians(y - b)
    h = math.sin(delta_lat / 2) ** 2 + math.cos(p) * math.cos(q) * math.sin(delta_lon / 2) ** 2
    return 2 * 6371008.8 * math.asin(min(1, math.sqrt(max(0, h))))


def reconcile(raw_records, pinned, reviewed):
    by_property = defaultdict(list)
    for row in pinned:
        by_property[row["unesco_ref"]].append(row)
    proposals = defaultdict(set)
    counts = Counter()
    seen = set()
    for raw in raw_records:
        ref = str(raw.get("id_no", "")).strip()
        if not ref.isdigit() or ref in seen:
            raise ValueError(f"Invalid or duplicate property ID: {ref}")
        seen.add(ref)
        for obj in components(raw):
            if not isinstance(obj, dict):
                continue
            name = " ".join(str(obj.get("name") or "").split())
            source_id = " ".join(str(obj.get("ref") or "").split())
            if not name or not source_id:
                counts["unnamed"] += 1
                continue
            try:
                a = float(obj.get("latitude", obj.get("lat")))
                b = float(obj.get("longitude", obj.get("lon")))
            except (TypeError, ValueError):
                counts["invalid_source_point"] += 1
                continue
            if not (math.isfinite(a) and math.isfinite(b) and -90 <= a <= 90 and -180 <= b <= 180):
                counts["invalid_source_point"] += 1
                continue
            hits = [r for r in by_property[ref] if distance_m(a, b, float(r["latitude"]), float(r["longitude"])) <= 3]
            if len(hits) != 1:
                counts["no_unique_pinned_point"] += 1
                continue
            key = hits[0]["component_ref"]
            proposals[key].add((source_id, name))
    result = {r["component_ref"]: r for r in reviewed}
    if len(result) != len(reviewed):
        raise ValueError("Duplicate reviewed component keys")
    pinned_keys = {r["component_ref"] for r in pinned}
    if not result.keys() <= pinned_keys:
        raise ValueError("Stale reviewed component keys")
    for key, names in sorted(proposals.items()):
        if key in result:
            counts["preserved_reviewed"] += 1
            continue
        if len(names) != 1:
            counts["conflicting_names"] += 1
            continue
        source_id, name = next(iter(names))
        result[key] = {"component_ref": key, "source_component_ref": source_id,
                       "name": name, "source": "https://data.unesco.org/explore/assets/whc001/"}
        counts["added"] += 1
    counts["properties_seen"] = len(seen)
    counts["named_pinned_components"] = len(result)
    counts["pinned_components"] = len(pinned_keys)
    return [result[k] for k in sorted(result)], dict(sorted(counts.items()))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", required=True, type=Path, help="Cached whc001-*.json pages from existing UNESCO sync")
    parser.add_argument("--output", required=True, type=Path, help="Review TSV; does not modify authoritative coordinates")
    args = parser.parse_args()
    if not list(args.cache.glob("whc001-*.json")):
        parser.error("No cached whc001 pages found")
    pinned = list(tsv(CATALOGUE / "unesco-components.tsv"))
    reviewed = list(tsv(ROOT / "unesco-component-names.tsv"))
    result, report = reconcile(records(args.cache), pinned, reviewed)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=("component_ref", "source_component_ref", "name", "source"),
                                delimiter="\t", lineterminator="\n", quoting=csv.QUOTE_NONE)
        writer.writeheader()
        writer.writerows(result)
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()

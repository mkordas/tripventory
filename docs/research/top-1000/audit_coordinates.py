#!/usr/bin/env python3
"""Resolve existing catalogue coordinates and review geographic proximity, without copying points."""
import argparse
import csv
from collections import Counter, defaultdict
from dataclasses import dataclass, replace
from itertools import product
import json
import math
from pathlib import Path
import re
import sys
from urllib.parse import urlsplit

from validate import inspect_shortlist, read_rows

ROOT = Path(__file__).parent
CATALOGUE = ROOT.parents[2] / "backend/src/main/resources/catalogue/sets"
EARTH_RADIUS_M = 6371008.8
MAX_DISTANCE_M = 5000
CELL = 2 * math.sin(MAX_DISTANCE_M / (2 * EARTH_RADIUS_M))
NEIGHBORS = tuple(product((-1, 0, 1), repeat=3))


@dataclass(frozen=True)
class Point:
    latitude: float
    longitude: float
    countries: frozenset
    identity: str
    source: str
    # The anchor may be a component or representative feature of another place.
    canonical_identity: str | None = None

    @property
    def entity_identity(self):
        return self.canonical_identity or self.identity


def tsv(path, fields=None):
    with path.open(encoding="utf-8", newline="") as stream:
        reader = csv.DictReader((line for line in stream if not line.startswith("#")),
                                delimiter="\t", quoting=csv.QUOTE_NONE)
        if fields is not None and reader.fieldnames != list(fields):
            raise ValueError(f"{path.name}: invalid header")
        for row in reader:
            if None in row or any(v is None or v != v.strip() for v in row.values()):
                raise ValueError(f"{path.name}: invalid row")
            yield row


def unique_rows(path, key, fields=None):
    result = {}
    for row in tsv(path, fields):
        value = row[key]
        if not value or value in result:
            raise ValueError(f"{path.name}: empty or duplicate key {value}")
        result[value] = row
    return result


def https(value):
    parsed = urlsplit(value)
    return parsed.scheme == "https" and bool(parsed.hostname) and not any(c.isspace() for c in value)


def point(lat, lon, countries, identity, source):
    lat, lon = float(lat), float(lon)
    if not (math.isfinite(lat) and math.isfinite(lon) and -90 <= lat <= 90 and -180 <= lon <= 180):
        raise ValueError(f"Invalid coordinate for {identity}")
    return Point(lat, lon, frozenset(countries.split("|")), identity, source)


def load_catalogue(directory):
    """Use manifest-declared curated sets, then explicit UNESCO property/component identities."""
    manifest = json.loads((directory / "manifest.json").read_text(encoding="utf-8"))
    curated = {}
    for entry in manifest["sets"]:
        path = directory.parent / entry["file"]
        for row in tsv(path):
            key = row["slug"]
            p = point(row["latitude"], row["longitude"], row["countries"],
                      "curated:" + key, "catalogue:" + key)
            if key in curated and curated[key] != p:
                raise ValueError(f"Conflicting curated coordinates: {key}")
            curated[key] = p
    standalone_file = directory.parent / "standalone-sights.tsv"
    if standalone_file.exists():
        for key, row in unique_rows(standalone_file, "slug").items():
            if key in curated or re.fullmatch(r"unesco-[0-9]+", key):
                raise ValueError(f"Standalone attraction duplicates existing identity: {key}")
            curated[key] = point(row["latitude"], row["longitude"], row["countries"],
                                 "curated:" + key, "standalone:" + key)
    properties = {}
    for ref, row in unique_rows(directory / "unesco-sites.tsv", "unesco_ref").items():
        properties[ref] = point(row["latitude"], row["longitude"], row["country_codes"],
                                "unesco:" + ref, "unesco:" + ref)
    components = {}
    for row in tsv(directory / "unesco-components.tsv"):
        ref, component = row["unesco_ref"], row["component_ref"]
        if component in components or ref not in properties:
            raise ValueError(f"Invalid UNESCO component: {component}")
        parent = properties[ref]
        components[component] = point(row["latitude"], row["longitude"],
                                      "|".join(sorted(parent.countries)),
                                      "component:" + component, "component:" + component)
    linked = set()
    links = dict(unique_rows(directory / "unesco-curated-map.tsv", "slug"))
    primary = directory / "unesco-primary.tsv"
    if primary.exists():
        links |= unique_rows(primary, "slug")
    for slug, row in links.items():
        ref = row["unesco_ref"]
        if slug not in curated or ref not in properties or ref in linked:
            raise ValueError(f"Invalid curated UNESCO mapping: {slug}")
        linked.add(ref)
        p = curated[slug]
        # A reviewed canonical map is distinct from a geographic association.
        # It never overwrites either source's coordinates or country set.
        curated[slug] = Point(p.latitude, p.longitude, p.countries, "unesco:" + ref, p.source)
    achievements = {}
    achievement_file = directory.parent / "attraction-achievements.tsv"
    if achievement_file.exists():
        for row in tsv(achievement_file):
            parent, slug = row["parent_slug"], row["achievement_slug"]
            if not row["latitude"] and not row["longitude"]:
                continue
            parent_point = curated.get(parent)
            if parent_point is None and parent.startswith("unesco-"):
                parent_point = properties.get(parent[7:])
            if parent_point is None:
                raise ValueError(f"Unknown achievement parent: {parent}")
            key = parent + "/" + slug
            if key in achievements:
                raise ValueError(f"Duplicate achievement point: {key}")
            countries = "|".join(sorted(parent_point.countries))
            achievements[key] = point(row["latitude"], row["longitude"], countries,
                                      "achievement:" + key, "achievement:" + key)
    return {**{"achievement:" + k: v for k, v in achievements.items()},
            **{"curated:" + k: v for k, v in curated.items()},
            **{"unesco:" + k: v for k, v in properties.items()},
            **{"component:" + k: v for k, v in components.items()}}


def reviewed_identity_relations(root, mappings, catalogue):
    """Explicit semantic decisions, separate from coordinate provenance."""
    path = root / "identity-relations.tsv"
    if not path.exists():
        return {}
    result = {}
    for key, row in unique_rows(path, "id",
                                ("id", "target", "relation", "source", "reason")).items():
        target = row["target"]
        mapping = mappings.get(key)
        if (row["relation"] != "SAME_ENTITY" or mapping is None
                or mapping["target"] != target or mapping["source"] != row["source"]
                or not https(row["source"]) or not row["reason"] or target not in catalogue):
            raise ValueError(f"Invalid reviewed identity relation: {key}")
        result[key] = target
    return result


def resolve(pool, catalogue, mappings, additions, reviewed_identities=None):
    """Only explicit identities are accepted. A source URL alone is never a mapping."""
    reviewed_identities = reviewed_identities or {}
    for key in set(mappings) | set(additions) | set(reviewed_identities):
        if key not in pool:
            raise ValueError(f"Coordinate entry has unknown nomination: {key}")
    resolved = {}
    for key, row in sorted(pool.items()):
        direct = "curated:" + key
        if direct not in catalogue and re.fullmatch(r"unesco-[0-9]+", key):
            direct = "unesco:" + key[7:]
            if direct not in catalogue:
                raise ValueError(f"Missing UNESCO property for canonical ID: {key}")
        existing = catalogue.get(direct)
        if key in mappings:
            m = mappings[key]
            if existing is not None or not https(m["source"]) or not m["reason"]:
                raise ValueError(f"Redundant or undocumented coordinate mapping: {key}")
            existing = catalogue.get(m["target"])
            if existing is None:
                raise ValueError(f"Unknown coordinate target: {m['target']}")
        if key in additions:
            a = additions[key]
            if not https(a["source"]):
                raise ValueError(f"Missing coordinate source: {key}")
            evidence = point(a["latitude"], a["longitude"], row[2], "research:" + key, a["source"])
            if existing is not None:
                # The historical source/anchor ledger survives promotion into the runtime catalogue.
                if (existing.source != "standalone:" + key or
                        (existing.latitude, existing.longitude, existing.countries) !=
                        (evidence.latitude, evidence.longitude, evidence.countries)):
                    raise ValueError(f"Redundant or conflicting coordinates: {key}")
                existing = Point(existing.latitude, existing.longitude, existing.countries,
                                 existing.identity, evidence.source)
            else:
                existing = evidence
        if existing is not None:
            countries = frozenset(row[2].split("|"))
            # UNESCO component records do not have individual territory codes;
            # explicit component mappings may narrow (not expand) their property.
            # Achievements inherit their parent's territory set too. A narrower
            # territory is allowed only with an explicit, individually reviewed
            # child-territory assertion in the mapping, not by name or proximity.
            reviewed_child = (existing.identity.startswith("achievement:") and key in mappings
                              and mappings[key]["reason"].startswith("Reviewed achievement territory: "))
            compatible = (countries <= existing.countries if existing.identity.startswith("component:")
                          or reviewed_child else countries == existing.countries)
            if not compatible:
                raise ValueError(f"Coordinate country mismatch: {key}")
            # Coordinate reuse alone is not an identity decision.
            if key in reviewed_identities:
                if key not in mappings or reviewed_identities[key] != mappings[key]["target"]:
                    raise ValueError(f"Reviewed identity target differs from anchor: {key}")
                resolved[key] = existing
            else:
                resolved[key] = (replace(existing, canonical_identity="research:" + key)
                                 if key in mappings else existing)
    return resolved


def xyz(p):
    lat, lon = math.radians(p.latitude), math.radians(p.longitude)
    return (math.cos(lat) * math.cos(lon), math.cos(lat) * math.sin(lon), math.sin(lat))


def distance(a, b):
    # Unit-sphere chord distance, numerically stable near zero and at the dateline.
    chord = math.dist(a, b)
    return 2 * EARTH_RADIUS_M * math.asin(min(1.0, chord / 2))


def proximity_pairs(resolved, max_distance_m=MAX_DISTANCE_M):
    """3D spatial hash: 27 neighboring cells, exact spherical distance check."""
    if not 0 < max_distance_m <= 20000:
        raise ValueError("Radius must be in (0, 20000] metres")
    cell_size = 2 * math.sin(max_distance_m / (2 * EARTH_RADIUS_M))
    grid = defaultdict(list)
    for key, p in sorted(resolved.items()):
        vector = xyz(p)
        cell = tuple(math.floor(v / cell_size) for v in vector)
        for offset in NEIGHBORS:
            neighbor = tuple(a + b for a, b in zip(cell, offset))
            for other, other_vector in grid[neighbor]:
                meters = distance(vector, other_vector)
                if meters <= max_distance_m:
                    yield other, key, meters
        grid[cell].append((key, vector))


def read_approvals(path, pool):
    approvals = {}
    for row in tsv(path, ("left_id", "right_id", "decision", "reason")):
        pair = row["left_id"], row["right_id"]
        if (pair[0] >= pair[1] or pair in approvals or any(k not in pool for k in pair)
                or row["decision"] != "APPROVED_DISTINCT" or not row["reason"]):
            raise ValueError(f"Invalid or duplicate proximity approval: {pair}")
        approvals[pair] = row["reason"]
    return approvals


def production_ids(directory, catalogue):
    """Stable audit IDs for every production row, including unpinned milestones."""
    ids = {"runtime:" + key for key in catalogue}
    achievement_file = directory.parent / "attraction-achievements.tsv"
    if achievement_file.exists():
        ids.update("runtime:achievement:" + r["parent_slug"] + "/" + r["achievement_slug"]
                   for r in tsv(achievement_file))
    return ids


def load_decisions(path, pool, runtime_ids=(), fingerprints=None):
    """One ledger for nomination and production pairs. Runtime decisions pin both inputs."""
    decisions = {}
    valid_ids = set(pool) | set(runtime_ids)
    base_fields = {"left_id", "right_id", "decision", "reason"}
    fingerprint_fields = {"left_fingerprint", "right_fingerprint"}
    for row in tsv(path):
        pair = row["left_id"], row["right_id"]
        if (set(row) not in (base_fields, base_fields | fingerprint_fields)
                or pair[0] >= pair[1] or pair in decisions or not set(pair) <= valid_ids
                or row["decision"] not in {"DISTINCT", "DUPLICATE", "SCOPE_OVERLAP"} or not row["reason"]):
            raise ValueError(f"Invalid duplicate decision: {pair}")
        pinned = [row.get("left_fingerprint", ""), row.get("right_fingerprint", "")]
        if any(key in runtime_ids for key in pair) or any(pinned):
            if not all(re.fullmatch(r"[0-9a-f]{64}", digest) for digest in pinned):
                raise ValueError(f"Missing duplicate decision fingerprint: {pair}")
            if fingerprints is not None and pinned != [fingerprints[key] for key in pair]:
                raise ValueError(f"Stale duplicate decision: {pair}")
        decisions[pair] = row["decision"], row["reason"]
    return decisions

def audit(pool, shortlist, resolved, approvals, additional_distinct=None):
    selected = set(shortlist)
    distinct = set(approvals) | set(additional_distinct or ())
    nearby = []
    observed = set()
    identities = defaultdict(list)
    for key, p in resolved.items():
        identities[p.entity_identity].append(key)
    identity_conflicts = [sorted(ids) for ids in identities.values()
                          if len(selected.intersection(ids)) > 1]
    for pair in distinct:
        if (pair[0] in resolved and pair[1] in resolved
                and resolved[pair[0]].entity_identity == resolved[pair[1]].entity_identity):
            raise ValueError(f"Cannot approve identical catalogue identity as distinct: {pair}")
    for left, right, meters in proximity_pairs(resolved):
        pair = left, right
        observed.add(pair)
        same = resolved[left].entity_identity == resolved[right].entity_identity
        if pair in distinct:
            continue
        if left not in selected and right not in selected:
            continue
        nearby.append({"left_id": left, "right_id": right,
                       "distance_m": round(meters, 2),
                       "severity": "IDENTICAL_IDENTITY" if same else
                       "CRITICAL" if meters <= 100 else "REVIEW" if meters <= 1000 else "CONTEXT",
                       "both_selected": left in selected and right in selected})
    nearby.sort(key=lambda r: (not r["both_selected"], r["distance_m"], r["left_id"], r["right_id"]))
    # An approval that no longer corresponds to two nearby resolved points must be revisited.
    stale = sorted(set(approvals) - observed)
    return {"pool_size": len(pool), "pool_resolved": len(resolved),
            "shortlist_size": len(selected), "shortlist_resolved": len(selected & resolved.keys()),
            "shortlist_sources": dict(sorted(Counter(
                resolved[key].source.split(":")[0] for key in selected & resolved.keys()).items())),
            "missing_shortlist": sorted(selected - resolved.keys()),
            "missing_pool": sorted(pool.keys() - resolved.keys()),
            "selected_identity_conflicts": sorted(identity_conflicts),
            "pending_selected_pairs": sum(r["both_selected"] for r in nearby),
            "pending_selected_by_severity": dict(sorted(Counter(
                r["severity"] for r in nearby if r["both_selected"]).items())),
            "review_pairs": nearby, "approved_pairs": len(distinct & observed),
            "stale_approvals": stale}


def repository_report(root=ROOT, catalogue_dir=CATALOGUE):
    candidates, reserve, shortlist = (read_rows(root / name) for name in
                                     ("candidates.tsv", "reserve.tsv", "shortlist.tsv"))
    if candidates.keys() & reserve.keys():
        raise ValueError("Overlapping nomination IDs")
    pool = candidates | reserve
    if any(pool.get(k) != row for k, row in shortlist.items()):
        raise ValueError("Shortlist differs from nomination pool")
    mappings = unique_rows(root / "coordinate-mappings.tsv", "id",
                           ("id", "target", "source", "reason"))
    additions = unique_rows(root / "new-coordinates.tsv", "id",
                            ("id", "latitude", "longitude", "source"))
    catalogue = load_catalogue(catalogue_dir)
    resolved = resolve(pool, catalogue, mappings, additions,
                       reviewed_identity_relations(root, mappings, catalogue))
    decisions_path = root / "duplicate-decisions.tsv"
    decisions = load_decisions(decisions_path, pool, production_ids(catalogue_dir, catalogue)) if decisions_path.exists() else {}
    distinct = {pair for pair, (decision, _) in decisions.items()
                if decision == "DISTINCT" and set(pair) <= pool.keys()}
    report = audit(pool, shortlist, resolved, read_approvals(root / "approved-proximity-pairs.tsv", pool), distinct)
    report["coordinate_mappings"] = len(mappings)
    report["new_coordinates"] = len(additions)
    return report


def coordinate_blockers(report):
    return {key: count for key, count in {
        "missing_shortlist_coordinates": len(report["missing_shortlist"]),
        "selected_identity_conflicts": len(report["selected_identity_conflicts"]),
        "pending_selected_pairs": report["pending_selected_pairs"],
        "stale_coordinate_approvals": len(report["stale_approvals"]),
    }.items() if count}


def require_ready(report):
    if coordinate_blockers(report):
        raise ValueError("Coordinate review incomplete; run audit_coordinates.py before publishing")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--require-ready", action="store_true", help="Reject incomplete publication review")
    args = parser.parse_args()
    try:
        errors, _, _, _, _ = inspect_shortlist(ROOT)
        if errors:
            raise ValueError("; ".join(errors))
        report = repository_report()
        print(json.dumps(report, indent=2))
        if args.require_ready:
            require_ready(report)
    except (OSError, ValueError, KeyError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

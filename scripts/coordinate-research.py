#!/usr/bin/env python3
"""Offline, read-only research preparation. No discovery, approvals or catalogue edits."""
import argparse
from collections import Counter
import csv
import importlib.util
import json
import os
from pathlib import Path, PurePosixPath
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
CAT = Path("backend/src/main/resources/catalogue")
SHARDS = {"a-f": ("a", "f"), "g-o": ("g", "o"), "p-z": ("p", "z")}
STATES = {"UNVERIFIED", "SOURCE_MATCHED", "VERIFIED"}
TOLERANCE = 2000


def load_helper(filename):
    spec = importlib.util.spec_from_file_location(filename, Path(__file__).with_name(filename))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


VALIDATOR = load_helper("validate-coordinate-provenance.py")
DOCTOR = load_helper("data-doctor.py")


def ledger(root):
    data = json.loads((root / "scripts/data/coordinate-provenance.json").read_text(encoding="utf-8"))
    if data["targetCrs"] != "EPSG:4326" or data["schemaVersion"] != 1:
        raise ValueError("Unsupported coordinate ledger")
    return data["records"]


def inventory(root, shard):
    records = ledger(root)
    low, high = SHARDS[shard]
    names = DOCTOR.properties(root / CAT / "sets-i18n/en.properties")
    manifest = json.loads((root / CAT / "sets/manifest.json").read_text(encoding="utf-8"))
    catalogue = {}
    for entry in manifest["sets"]:
        path = PurePosixPath(entry["file"])
        if path.is_absolute() or ".." in path.parts or path.parts[:1] != ("sets",):
            raise ValueError("Invalid catalogue set path")
        for row in DOCTOR.tsv(root / CAT / path):
            slug = row["slug"]
            if not slug or not low <= slug[0] <= high:
                continue
            record = records[slug]
            if record["coordinates"] != {key: row[key] for key in ("latitude", "longitude")}:
                raise ValueError(f"{slug}: stale coordinate snapshot")
            summary = catalogue.setdefault(slug, (set(), set()))
            summary[0].add(row["category"])
            summary[1].update(row["countries"].split("|"))
    expected = {slug for slug in records if slug and low <= slug[0] <= high}
    if expected != set(catalogue):
        raise ValueError("Catalogue and ledger shard membership differ")
    counts = Counter()
    rows = []
    for slug in sorted(expected):
        record = records[slug]
        state = record["verification"]["status"]
        if state not in STATES:
            raise ValueError(f"{slug}: invalid status")
        counts[state] += 1
        if state != "UNVERIFIED":
            continue
        coords = record["coordinates"]
        categories, countries = catalogue[slug]
        rows.append((slug, names[f"{slug}.name"], "|".join(sorted(categories)),
                     "|".join(sorted(countries)), coords["latitude"], coords["longitude"],
                     record["pointDecision"]["role"], record["elevationMeters"],
                     len(record.get("candidateSources", []))))
    return counts, rows


def compare(records, candidates):
    """Match only explicitly named slugs; distance is not semantic or source approval."""
    for candidate in candidates:
        slug = candidate["slug"]
        source = candidate["sourceId"]
        if not isinstance(source, str) or not re.fullmatch(r"[A-Za-z0-9._:/?&=+#%-]{1,200}", source):
            raise ValueError("Invalid source ID (use a stable public identifier)")
        # Do not silently substitute a nearby place or an unknown slug.
        point = records[slug]["coordinates"]
        lat, lon = candidate["latitude"], candidate["longitude"]
        if (isinstance(lat, bool) or isinstance(lon, bool) or
                not VALIDATOR.valid_coordinate_pair(lat, lon) or
                not VALIDATOR.valid_coordinate_pair(point["latitude"], point["longitude"])):
            raise ValueError(f"{slug}: invalid coordinate")
        distance = VALIDATOR.distance_meters(point, candidate)
        yield {"slug": slug, "sourceId": source, "latitude": lat, "longitude": lon,
               "distanceMeters": round(distance, 1), "outsideTolerance": distance > TOLERANCE}


def wikidata_candidates(mapping, response):
    """Use only previously discovered entity IDs; retain every usable Earth P625."""
    entities = response["entities"]
    for slug, qid in sorted(mapping.items()):
        if not isinstance(qid, str) or not re.fullmatch(r"Q[1-9][0-9]*", qid):
            raise ValueError("Expected an explicitly reviewed Wikidata entity ID")
        entity = entities.get(qid, {})
        claims = entity.get("claims", {}).get("P625", [])
        found = False
        for index, claim in enumerate(claims):
            rank = claim.get("rank")
            value = claim.get("mainsnak", {}).get("datavalue", {}).get("value", {})
            if (rank not in {"normal", "preferred"} or not isinstance(value, dict) or
                    value.get("globe") not in {"http://www.wikidata.org/entity/Q2", "https://www.wikidata.org/entity/Q2"}):
                continue
            if (isinstance(value.get("latitude"), bool) or isinstance(value.get("longitude"), bool) or
                    not VALIDATOR.valid_coordinate_pair(value.get("latitude"), value.get("longitude"))):
                continue
            found = True
            yield {"slug": slug, "sourceId": qid, "latitude": value["latitude"],
                   "longitude": value["longitude"], "rank": rank, "statementIndex": index,
                   "referenceCount": len(claim.get("references", []))}
        if not found:
            yield {"slug": slug, "sourceId": qid, "gap": "NO_USABLE_EARTH_P625"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    inv = commands.add_parser("inventory", help="one TSV for unresolved rows; print only counts")
    inv.add_argument("shard", choices=SHARDS)
    cmp = commands.add_parser("compare", help="compare explicit slug/sourceId/latitude/longitude JSON rows")
    cmp.add_argument("candidates", type=Path)
    wd = commands.add_parser("wikidata", help="compare all usable P625 claims from an already cached response")
    wd.add_argument("mapping", type=Path, help="JSON object mapping reviewed slugs to QIDs")
    wd.add_argument("response", type=Path, help="cached wbgetentities JSON")
    for command in (inv, cmp, wd):
        command.add_argument("--output", required=True, type=Path, help="new private scratch file (never overwrite)")
    args = parser.parse_args()
    try:
        if args.command == "inventory":
            counts, rows = inventory(ROOT, args.shard)
            with os.fdopen(os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as out:
                writer = csv.writer(out, delimiter="\t", lineterminator="\n")
                writer.writerow(("slug", "name", "category", "countries", "latitude", "longitude",
                                 "role", "elevation_m", "candidate_count"))
                writer.writerows(rows)
            print(f"{args.shard}: " + ", ".join(f"{key}={counts[key]}" for key in sorted(STATES)))
        else:
            records = ledger(ROOT)
            if args.command == "compare":
                rows = list(compare(records, DOCTOR.document(args.candidates)))
            else:
                rows = []
                for item in wikidata_candidates(DOCTOR.document(args.mapping), DOCTOR.document(args.response)):
                    if item["slug"] not in records:
                        raise ValueError("Unknown mapped slug")
                    rows.append(item if "gap" in item else {**item, **next(compare(records, [item]))})
            with os.fdopen(os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as out:
                for row in rows:
                    out.write(json.dumps(row, ensure_ascii=False) + "\n")
            print(f"Candidates: {len(rows)}; review identity, point role, actual references, licence and datum. No status changed.")
        return 0
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as exc:
        # Cached public responses are untrusted; do not dump their contents.
        print(f"Research preparation failed ({type(exc).__name__}); check inputs.", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())

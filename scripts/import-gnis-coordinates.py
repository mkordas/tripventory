#!/usr/bin/env python3
"""Stage GNIS Domestic Names coordinates for explicit identity crosswalks.

Local pipe-delimited national/state TXT snapshot only; no network, catalogue
writes, elevation inference, fuzzy matching or automatic verification.
"""
import argparse
import hashlib
import importlib.util
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = "https://www.usgs.gov/us-board-on-geographic-names/download-gnis-data"
FORMAT = "https://prd-tnm.s3.amazonaws.com/StagedProducts/GeographicNames/GNIS_file_format.pdf"
HEADER = ("feature_id feature_name feature_class state_name state_numeric county_name county_numeric "
          "map_name date_created date_edited bgn_type bgn_authority bgn_date prim_lat_dms prim_long_dms "
          "prim_lat_dec prim_long_dec source_lat_dms source_long_dms source_lat_dec source_long_dec").split()
# Previously reviewed identities only. Changed official names or classes need review.
DEFAULT_CROSSWALK = {
    "denali": {"id": "1414314", "name": "Mount McKinley", "class": "Summit", "state": "02"},
    "mauna-kea": {"id": "366215", "name": "Mauna Kea", "class": "Summit", "state": "15"},
    "mount-st-helens": {"id": "1525360", "name": "Mount Saint Helens", "class": "Summit", "state": "53"},
    "yosemite-falls": {"id": "252230", "name": "Yosemite Falls", "class": "Falls", "state": "06"},
    "oahu": {"id": "359508", "name": "Oʻahu", "class": "Island", "state": "15"},
}
ROLES = {"Summit": "SUMMIT", "Falls": "FEATURE_POINT", "Cave": "FEATURE_POINT",
         "Arch": "FEATURE_POINT", "Island": "REPRESENTATIVE_POINT"}
SPEC = importlib.util.spec_from_file_location("coordinate_validator", Path(__file__).with_name("validate-coordinate-provenance.py"))
VALIDATOR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VALIDATOR)


def check_crosswalk(crosswalk):
    if not isinstance(crosswalk, dict) or not crosswalk:
        raise ValueError("Crosswalk must be a non-empty object")
    ids = set()
    for slug, spec in crosswalk.items():
        if not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", slug) or not isinstance(spec, dict):
            raise ValueError("Invalid crosswalk entry")
        if set(spec) != {"id", "name", "class", "state"} or not all(isinstance(v, str) for v in spec.values()):
            raise ValueError(f"{slug}: explicit id, name, class and state required")
        if (not re.fullmatch(r"[1-9][0-9]{0,9}", spec["id"]) or not spec["name"].strip()
                or spec["class"] not in ROLES or not re.fullmatch(r"[0-9]{2}", spec["state"])):
            raise ValueError(f"{slug}: invalid identity or unsupported class")
        if spec["id"] in ids:
            raise ValueError("Duplicate crosswalk feature ID")
        ids.add(spec["id"])
    return ids


def stage(stream, ledger, retrieved_at, crosswalk=DEFAULT_CROSSWALK):
    """Stream exact bytes once, retaining only selected GNIS rows."""
    if not VALIDATOR.valid_iso_date(retrieved_at):
        raise ValueError("retrieved_at must be YYYY-MM-DD")
    if ledger.get("schemaVersion") != 1 or ledger.get("targetCrs") != "EPSG:4326":
        raise ValueError("Unsupported coordinate ledger")
    wanted = check_crosswalk(crosswalk)
    digest = hashlib.sha256()
    first = stream.readline()
    digest.update(first)
    header = first.decode("utf-8-sig").rstrip("\r\n").split("|")
    if [field.lower() for field in header] != HEADER:
        raise ValueError("Unsupported GNIS Domestic Names TXT header")
    rows = {}
    count = 0
    for raw in stream:
        digest.update(raw)
        line = raw.decode("utf-8").rstrip("\r\n")
        fields = line.split("|")
        if len(fields) != len(HEADER) or not re.fullmatch(r"[1-9][0-9]{0,9}", fields[0]):
            raise ValueError(f"Malformed GNIS row at line {count + 2}")
        count += 1
        if fields[0] not in wanted:
            continue
        if fields[0] in rows:
            raise ValueError(f"Duplicate selected feature ID {fields[0]}")
        rows[fields[0]] = dict(zip(HEADER, fields))
    if wanted != set(rows):
        raise ValueError("Missing selected feature IDs: " + ", ".join(sorted(wanted - set(rows))))
    results = {}
    for slug, spec in sorted(crosswalk.items()):
        row = rows[spec["id"]]
        if (row["feature_name"] != spec["name"] or row["feature_class"] != spec["class"]
                or row["state_numeric"].zfill(2) != spec["state"]
                or row["feature_name"].lower().endswith("(historical)")):
            raise ValueError(f"{slug}: source identity changed or historical feature")
        entry = ledger["records"].get(slug)
        if not entry or entry["pointDecision"]["role"] != ROLES[spec["class"]]:
            raise ValueError(f"{slug}: catalogue missing or point role incompatible")
        verification = entry["verification"]
        if verification["status"] not in {"UNVERIFIED", "SOURCE_MATCHED", "VERIFIED"}:
            raise ValueError(f"{slug}: unknown verification state")
        current = entry["coordinates"]
        lat, lon = row["prim_lat_dec"], row["prim_long_dec"]
        if (not VALIDATOR.valid_coordinate_pair(lat, lon) or (float(lat) == 0 and float(lon) == 0)
                or row["prim_lat_dms"].lower() == "unknown" or row["prim_long_dms"].lower() == "unknown"
                or not VALIDATOR.valid_coordinate_pair(current["latitude"], current["longitude"])):
            raise ValueError(f"{slug}: missing or invalid primary coordinate")
        coordinates = {"latitude": lat, "longitude": lon}
        distance = VALIDATOR.distance_meters(current, coordinates)
        # A nominal screening distance is not survey accuracy or reviewer sign-off.
        previous = verification.get("source") or {}
        same_source = previous.get("system") == "USGS_GNIS" and previous.get("featureId") == spec["id"]
        previous_coords = previous.get("coordinates") if same_source else None
        delta = (VALIDATOR.distance_meters(previous_coords, coordinates) if previous_coords else None)
        candidate = {
            "system": "USGS_GNIS",
            "featureId": spec["id"],
            "url": "https://edits.nationalmap.gov/apps/gaz-domestic/public/search/names/" + spec["id"],
            "crs": "EPSG:4269",
            "retrievedAt": retrieved_at,
            "coordinates": coordinates,
            "distanceMetersFromCatalogue": round(distance, 1),
            "candidateStatus": "OUTSIDE_TOLERANCE" if distance > 10 else "SEMANTIC_REVIEW_REQUIRED",
            "pointRole": ROLES[spec["class"]],
            "coordinateTransform": "Nominal NAD83/WGS84 comparison for screening; no datum transformation applied. Review appropriate EPSG operation and precision before adopting.",
            "license": {"name": "U.S. Geological Survey National Map data, public domain",
                        "url": "https://www.usgs.gov/science/faqs/information-systems",
                        "attribution": "U.S. Geological Survey, GNIS Domestic Names.",
                        "shareAlike": False},
            "note": "Explicit ID/name/class/state match; primary coordinate only. Ten-metre screening threshold is not approval. No elevation inferred.",
        }
        errors = []
        VALIDATOR.validate_candidate_sources(slug, [candidate], "EPSG:4326", current, errors)
        if errors:
            raise ValueError("; ".join(errors))
        results[slug] = {
            "sourceName": row["feature_name"], "sourceClass": row["feature_class"],
            "sourceStateNumeric": row["state_numeric"], "sourceDateEdited": row["date_edited"],
            "catalogueCoordinates": current, "existingVerification": verification["status"],
            "sameExistingSource": same_source,
            "distanceFromPreviousSourceMeters": round(delta, 1) if delta is not None else None,
            "candidate": candidate,
        }
    return {"sourceUrl": SOURCE, "formatUrl": FORMAT, "snapshotSha256": digest.hexdigest(),
            "retrievedAt": retrieved_at, "sourceRowCount": count, "reviewOnly": True, "records": results}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path, help="Extracted GNIS Domestic Names TXT file (not ZIP)")
    parser.add_argument("--retrieved-at", required=True, help="Actual snapshot retrieval date")
    parser.add_argument("--ledger", type=Path, default=ROOT / "scripts/data/coordinate-provenance.json")
    parser.add_argument("--crosswalk", type=Path, help="Reviewed JSON slug to {id,name,class,state} mapping")
    args = parser.parse_args()
    try:
        crosswalk = json.loads(args.crosswalk.read_text(encoding="utf-8")) if args.crosswalk else DEFAULT_CROSSWALK
        ledger = json.loads(args.ledger.read_text(encoding="utf-8"))
        with args.snapshot.open("rb") as stream:
            result = stage(stream, ledger, args.retrieved_at, crosswalk)
    except (OSError, ValueError, KeyError, TypeError) as exc:
        parser.exit(1, f"ERROR: {exc}\n")
    print(json.dumps(result, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

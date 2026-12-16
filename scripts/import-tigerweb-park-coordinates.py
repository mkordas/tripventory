#!/usr/bin/env python3
"""Stage US Census TIGERweb park coordinate candidates from a saved BAS27 HTML table.

Read-only: prints JSON to stdout; never changes the catalogue or provenance ledger.
An explicit crosswalk is required. Statistical internal points are not visitor pins.
"""
import argparse
import hashlib
import importlib.util
import json
from html.parser import HTMLParser
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE = "https://tigerweb.geo.census.gov/tigerwebmain/Files/bas27/tigerweb_bas27_nat_parks_us.html"
VINTAGE = "National Parks - Current/BAS27 - Data as of November 30, 2026"
HEADER = "MTFCC OID LNDMRKNS BASENAME NAME LSADC FUNCSTAT AREALAND AREAWATER CENTLAT CENTLON INTPTLAT INTPTLON".split()
CROSSWALK = {
    "arches": ("110481139348", "Arches Natl Pk"),
    "denali-national-park": ("1103617746547", "Denali National Park and Preserve"),
    "everglades": ("1104762276822", "Everglades Natl Pk"),
    "glacier-national-park": ("1103682459996", "Glacier Natl Pk"),
    "grand-canyon": ("1101845963264", "Grand Canyon Natl Pk"),
    "yellowstone": ("1102215199136", "Yellowstone Natl Pk"),
    "yosemite": ("1103689899165", "Yosemite Natl Pk"),
    "zion": ("1101521244623", "Zion Natl Pk"),
}
SPEC = importlib.util.spec_from_file_location("coordinate_validator", Path(__file__).with_name("validate-coordinate-provenance.py"))
VALIDATOR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VALIDATOR)


class TableParser(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.tables = []
        self.table = None
        self.row = None
        self.cell = None
        self.text = []

    def handle_starttag(self, tag, attrs):
        if tag == "table":
            if self.table is not None:
                raise ValueError("Nested tables are unsupported")
            self.table = []
        elif tag == "tr" and self.table is not None:
            self.row = []
        elif tag in ("td", "th") and self.row is not None:
            if any(k in ("rowspan", "colspan") and v != "1" for k, v in attrs):
                raise ValueError("Spanned cells are unsupported")
            self.cell = []

    def handle_data(self, data):
        self.text.append(data)
        if self.cell is not None:
            self.cell.append(data)

    def handle_endtag(self, tag):
        if tag in ("td", "th") and self.cell is not None:
            self.row.append(" ".join("".join(self.cell).split()))
            self.cell = None
        elif tag == "tr" and self.row is not None:
            self.table.append(self.row)
            self.row = None
        elif tag == "table" and self.table is not None:
            self.tables.append(self.table)
            self.table = None


def stage(snapshot, ledger, retrieved_at, crosswalk=CROSSWALK):
    if not VALIDATOR.valid_iso_date(retrieved_at):
        raise ValueError("retrieved_at must be YYYY-MM-DD")
    if ledger.get("schemaVersion") != 1 or ledger.get("targetCrs") != "EPSG:4326":
        raise ValueError("Unsupported coordinate ledger")
    if not crosswalk or len({pair[0] for pair in crosswalk.values()}) != len(crosswalk):
        raise ValueError("Empty or duplicate crosswalk")
    parser = TableParser()
    parser.feed(snapshot.decode("utf-8-sig"))
    parser.close()
    if VINTAGE not in " ".join(" ".join(parser.text).split()):
        raise ValueError("Unexpected source vintage")
    tables = [table for table in parser.tables if table and table[0] == HEADER]
    if len(tables) != 1:
        raise ValueError("Expected exactly one table with the BAS27 header")
    by_id = {}
    for cells in tables[0][1:]:
        if len(cells) != len(HEADER):
            raise ValueError("Malformed source row")
        row = dict(zip(HEADER, cells))
        if not row["OID"].isdigit() or row["OID"] in by_id:
            raise ValueError("Missing or duplicate source OID")
        by_id[row["OID"]] = row
    output = {}
    for slug, (oid, expected_name) in sorted(crosswalk.items()):
        row = by_id.get(oid)
        if row is None or row["NAME"] != expected_name or row["MTFCC"] != "K2181":
            raise ValueError(f"{slug}: source identity mismatch")
        entry = ledger["records"].get(slug)
        if not entry or entry["verification"]["status"] != "UNVERIFIED" or entry["pointDecision"]["role"] != "REPRESENTATIVE_POINT":
            raise ValueError(f"{slug}: unexpected catalogue state or point role")
        current = entry["coordinates"]
        lat, lon = row["INTPTLAT"], row["INTPTLON"]
        if not VALIDATOR.valid_coordinate_pair(lat, lon) or not VALIDATOR.valid_coordinate_pair(current["latitude"], current["longitude"]):
            raise ValueError(f"{slug}: invalid coordinate")
        coordinates = {"latitude": lat.lstrip("+"), "longitude": lon.lstrip("+")}
        candidate = {
            "system": "US_CENSUS_TIGERWEB",
            "featureId": "BAS27_OID_" + oid,
            "url": SOURCE,
            "crs": "UNSPECIFIED",
            "retrievedAt": retrieved_at,
            "coordinates": coordinates,
            "distanceMetersFromCatalogue": round(VALIDATOR.distance_meters(current, coordinates), 1),
            "candidateStatus": "SEMANTIC_REVIEW_REQUIRED",
            "pointRole": "REPRESENTATIVE_POINT",
            "coordinateTransform": "Not applied: datum of published internal-point attributes is unspecified; nominal distance only.",
            "license": {
                "name": "U.S. Census Bureau federal geographic data; statistical-use disclaimers apply",
                "url": "https://www.census.gov/about/policies/open-government/open-data.html",
                "attribution": "U.S. Census Bureau, TIGERweb National Parks, Current/BAS27, November 30, 2026.",
                "shareAlike": False,
            },
            "note": "Published INTPTLAT/INTPTLON, not centroid or visitor/check-in point. Review datum and point role before adoption.",
        }
        errors = []
        VALIDATOR.validate_candidate_sources(slug, [candidate], "EPSG:4326", current, errors)
        if errors:
            raise ValueError("; ".join(errors))
        output[slug] = {"catalogueCoordinates": current, "candidate": candidate}
    return {
        "sourceUrl": SOURCE,
        "sourceVintage": VINTAGE,
        "snapshotSha256": hashlib.sha256(snapshot).hexdigest(),
        "retrievedAt": retrieved_at,
        "sourceRowCount": len(by_id),
        "reviewOnly": True,
        "records": output,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path, help="Local copy of the exact BAS27 HTML source")
    parser.add_argument("--retrieved-at", required=True, help="Actual snapshot retrieval date")
    parser.add_argument("--ledger", type=Path, default=ROOT / "scripts/data/coordinate-provenance.json")
    args = parser.parse_args()
    try:
        if args.snapshot.stat().st_size > 20 * 1024 * 1024:
            raise ValueError("Snapshot exceeds 20 MiB")
        result = stage(args.snapshot.read_bytes(), json.loads(args.ledger.read_text(encoding="utf-8")), args.retrieved_at)
    except (OSError, ValueError, KeyError, TypeError) as exc:
        parser.exit(1, f"ERROR: {exc}\n")
    print(json.dumps(result, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

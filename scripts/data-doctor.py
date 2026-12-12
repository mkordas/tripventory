#!/usr/bin/env python3
"""Offline cross-catalogue quality audit. Never changes data or contacts an upstream source."""
import argparse
import collections
import csv
import datetime
import json
import math
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOCALES = ("en", "pl", "de", "es", "fr", "it", "pt")
CAT = Path("backend/src/main/resources/catalogue")
CLIENT = Path("composeApp/src/commonMain/composeResources/files")


def properties(path):
    result = {}
    for number, line in enumerate(path.read_text(encoding="utf-8-sig").splitlines(), 1):
        line = line.lstrip()
        if not line or line.startswith(("#", "!")):
            continue
        parts = re.split(r"(?<!\\)[=:]", line, maxsplit=1)
        if len(parts) != 2 or not parts[0].strip():
            raise ValueError(f"{path}:{number}: invalid properties entry")
        key, value = parts[0].strip(), parts[1].strip()
        if key in result:
            raise ValueError(f"{path}:{number}: duplicate key {key}")
        result[key] = value
    return result


def tsv(path):
    lines = [line for line in path.read_text(encoding="utf-8-sig").splitlines()
             if line.strip() and not line.startswith("#")]
    if not lines:
        raise ValueError(f"{path}: missing header")
    reader = csv.DictReader(lines, delimiter="\t", quoting=csv.QUOTE_NONE)
    rows = list(reader)
    if len(set(reader.fieldnames)) != len(reader.fieldnames):
        raise ValueError(f"{path}: duplicate header")
    if any(None in row or None in row.values() for row in rows):
        raise ValueError(f"{path}: inconsistent column count")
    return rows


def document(path):
    return json.loads(path.read_text(encoding="utf-8"))


def point_ok(row):
    try:
        lat, lon = float(row["latitude"]), float(row["longitude"])
        return math.isfinite(lat) and math.isfinite(lon) and -90 <= lat <= 90 and -180 <= lon <= 180
    except (ValueError, TypeError):
        return False


def audit(root, as_of):
    cat = root / CAT
    findings = []
    metrics = {}

    def record(code, condition, message, review=False):
        if not condition:
            findings.append({"severity": "REVIEW" if review else "ERROR", "code": code, "message": message})

    def unique(rows, key, code):
        keys = [key(row) for row in rows]
        duplicates = [str(k) for k, n in collections.Counter(keys).items() if n > 1]
        record(code, not duplicates, "Duplicate identities: " + ", ".join(duplicates[:20]))
        return set(keys)

    def locale_keys(folder, expected, code, allow_extra=False):
        for lang in LOCALES:
            pack = properties(cat / folder / f"{lang}.properties")
            missing = expected - {k for k, v in pack.items() if v}
            extra = set(pack) - expected
            record(code, not missing, f"{lang}: {len(missing)} missing/blank keys: {sorted(missing)[:10]}")
            if not allow_extra:
                record(code, not extra, f"{lang}: {len(extra)} unexpected keys: {sorted(extra)[:10]}")

    iso = document(cat / "iso-territories.json")["territories"]
    iso2 = unique(iso, lambda r: r["isoAlpha2"], "ISO_ALPHA2")
    iso3 = unique(iso, lambda r: r["isoAlpha3"], "ISO_ALPHA3")
    record("ISO_COUNT", len(iso2) == len(iso3) == 249, f"Expected ISO-249, got {len(iso2)}/{len(iso3)}")
    territories = properties(cat / "territories-i18n/en.properties")
    locale_keys("territories-i18n", set(territories), "TERRITORY_LOCALE")
    for lang in LOCALES:
        back = cat / "territories-i18n" / f"{lang}.properties"
        front = root / CLIENT / "territories" / f"{lang}.properties"
        record("TERRITORY_CLIENT_DRIFT", back.read_bytes() == front.read_bytes(), f"{lang}: client and server differ")

    population = properties(cat / "country-population.properties")
    arrivals = properties(cat / "tourist-arrivals.properties")
    shares = properties(cat / "tourist-leisure-share.properties")
    safety = properties(cat / "travel-safety.properties")
    metrics["population_records"] = len(population)
    metrics["arrival_records"] = len(arrivals)
    metrics["explicit_leisure_shares"] = len(set(shares) - {"DEFAULT"})
    metrics["explicit_safety_ratings"] = len(safety)
    record("COUNTRY_METRIC_KEYS", set(population) == set(arrivals), "Population and arrivals use different country keys")
    record("COUNTRY_ISO_COVERAGE", iso2 <= set(population), f"Missing ISO metrics: {sorted(iso2 - set(population))}")
    for key, values, maximum in (("POPULATION", population, None), ("ARRIVALS", arrivals, None),
                                 ("LEISURE_SHARE", shares, 100), ("SAFETY", safety, 7)):
        for name, value in values.items():
            n = int(value)
            record(key, n >= (1 if key == "SAFETY" else 0) and (maximum is None or n <= maximum),
                   f"{name}: invalid value {n}")
    record("SAFETY_DEFAULT", "DEFAULT" not in safety, "Unknown safety must not become a positive rating")
    record("COUNTRY_STAT_KEY", (set(shares) - {"DEFAULT"}) | set(safety) <= set(arrivals),
           "Leisure or safety record references an unknown country")
    record("LEISURE_ESTIMATES", not (set(arrivals) - set(shares)),
           f"{len(set(arrivals) - set(shares))} territories rely on a default leisure share", review=True)
    record("COUNTRY_METRIC_PROVENANCE", False,
           "Population, arrivals, leisure and safety snapshots lack per-record observation dates and citations", review=True)

    capitals = tsv(cat / "sets/world-capitals.tsv")
    top_cities = tsv(cat / "sets/top-cities.tsv")
    unique(capitals, lambda r: r["iso3"], "CAPITAL_DUPLICATE")
    unique(top_cities, lambda r: (r["iso3"], r["city"]), "CITY_DUPLICATE")
    record("CAPITAL_COUNT", len(capitals) == 195, f"Expected 195, got {len(capitals)}")
    record("TOP_CITY_COUNT", len(top_cities) == 250, f"Expected 250, got {len(top_cities)}")
    record("CITY_COUNTRY", all(r["iso3"] in iso3 for r in capitals + top_cities), "Unknown ISO3 in city sets")
    record("CITY_IDENTITY", False, "Resolve all 445 city-set rows against the pinned GeoNames snapshot; names are not identities", review=True)

    manifest = document(cat / "sets/manifest.json")["sets"]
    unique(manifest, lambda r: r["code"], "SET_CODE")
    unique(manifest, lambda r: r["id"], "SET_ID")
    places = {}
    counts = {}
    for spec in manifest:
        rows = tsv(cat / spec["file"])
        counts[spec["code"]] = len(rows)
        unique(rows, lambda r: r["slug"], "SIGHT_DUPLICATE")
        record("SET_COUNT", len(rows) == spec["expectedCount"], f'{spec["code"]}: manifest differs from rows')
        record("SET_RANK", [int(r["rank"]) for r in rows] == list(range(1, len(rows) + 1)), spec["code"])
        for row in rows:
            slug = row["slug"]
            record("SIGHT_POINT", point_ok(row), slug)
            record("SIGHT_COUNTRY", set(row["countries"].split("|")) <= iso3, slug)
            facts = tuple(row[k] for k in ("category", "countries", "latitude", "longitude", "elevation_m"))
            record("SHARED_SIGHT_FACTS", slug not in places or places[slug] == facts, slug)
            places[slug] = facts
    metrics["world_set_counts"] = counts
    metrics["distinct_sights"] = len(places)
    locale_keys("sets-i18n", {f"{s}.name" for s in places}, "SIGHT_NAME", allow_extra=True)
    english = properties(cat / "sets-i18n/en.properties")
    metrics["world_set_missing_descriptions"] = {}
    for lang in LOCALES:
        pack = properties(cat / "sets-i18n" / f"{lang}.properties")
        missing = {k for k in english if k.endswith(".description") and not pack.get(k)}
        metrics["world_set_missing_descriptions"][lang] = len(missing)
        record("SIGHT_DESCRIPTION", not missing, f"{lang}: {len(missing)} English fallback descriptions", review=True)
    provenance = document(root / "scripts/data/coordinate-provenance.json")["records"]
    record("COORDINATE_COVERAGE", set(provenance) == set(places), "Coordinate sidecar does not match canonical sights")
    states = collections.Counter(r["verification"]["status"] for r in provenance.values())
    metrics["coordinate_status"] = dict(states)
    record("COORDINATE_VERIFICATION", states.get("VERIFIED", 0) == len(places),
           f"{len(places) - states.get('VERIFIED', 0)} coordinates lack final verification", review=True)
    metrics["unreviewed_elevations"] = sum(bool(r.get("elevationMeters")) and not r.get("elevationSource") for r in provenance.values())
    record("ELEVATION_PROVENANCE", not metrics["unreviewed_elevations"], f"{metrics['unreviewed_elevations']} elevations lack a source", review=True)

    subs = tsv(cat / "attraction-achievements.tsv")
    keys = unique(subs, lambda r: (r["parent_slug"], r["achievement_slug"]), "SUB_ACHIEVEMENT_ID")
    for row in subs:
        record("SUB_PARENT", row["parent_slug"] in places, row["parent_slug"])
        blank = not row["latitude"] and not row["longitude"]
        record("SUB_POINT", blank or point_ok(row), f'{row["parent_slug"]}.{row["achievement_slug"]}')
    locale_keys("attraction-achievements-i18n",
                {f"{parent}.{slug}.{suffix}" for parent, slug in keys for suffix in ("title", "criterion")},
                "SUB_ACHIEVEMENT_LOCALE")
    metrics["sub_achievements"] = len(subs)
    metrics["sub_achievements_without_coordinates"] = sum(not r["latitude"] for r in subs)
    record("SUB_COORDINATE_PROVENANCE", False, "Sub-achievement coordinates have no per-record source sidecar", review=True)

    unesco = tsv(cat / "sets/unesco-sites.tsv")
    components = tsv(cat / "sets/unesco-components.tsv")
    refs = unique(unesco, lambda r: r["unesco_ref"], "UNESCO_ID")
    unique(components, lambda r: (r["unesco_ref"], r["component_ref"]), "UNESCO_COMPONENT_ID")
    component_counts = collections.Counter(r["unesco_ref"] for r in components)
    for row in unesco:
        record("UNESCO_COUNTRY", set(row["country_codes"].split("|")) <= (iso3 | {"KOSOVO"}), row["unesco_ref"])
        record("UNESCO_POINT", point_ok(row), row["unesco_ref"])
        record("UNESCO_COMPONENT_COUNT", int(row["component_count"]) == component_counts[row["unesco_ref"]], row["unesco_ref"])
    for row in components:
        record("UNESCO_COMPONENT", row["unesco_ref"] in refs and point_ok(row), row["component_ref"])
    meta = properties(cat / "sets/unesco-source.properties")
    record("UNESCO_SNAPSHOT", len(refs) == int(meta["record_count"]) == int(meta["official_record_count"]), "Snapshot counts disagree")
    record("UNESCO_ATTRIBUTION", all(meta.get(k) for k in ("publisher", "source_url", "license", "attribution")), "Missing source metadata")
    site_countries = {row["unesco_ref"]: row["country_codes"] for row in unesco}
    for item in meta["geographic_country_overrides"].split(","):
        ref, expected = item.split(":", 1)
        record("UNESCO_GEOGRAPHIC_OVERRIDE", site_countries.get(ref) == expected, f"{ref}: expected {expected}")
    locale_keys("sets/unesco-i18n", {f"unesco.{ref}.name" for ref in refs}, "UNESCO_LOCALE")
    mapping = tsv(cat / "sets/unesco-curated-map.tsv")
    unique(mapping, lambda r: r["slug"], "UNESCO_MAP_SLUG")
    unique(mapping, lambda r: r["unesco_ref"], "UNESCO_MAP_REF")
    record("UNESCO_MAP_TARGET", all(r["slug"] in places and r["unesco_ref"] in refs for r in mapping), "Orphaned UNESCO mapping")
    metrics.update(unesco_sites=len(refs), unesco_components=len(components), unesco_curated_links=len(mapping))
    record("UNESCO_LICENSE_REVIEW", False, "Document the distribution/ShareAlike decision before release", review=True)

    achievements = document(cat / "achievements.json")
    sets = {r["id"]: r for r in achievements["sets"]}
    unique(achievements["sets"], lambda r: r["id"], "ACHIEVEMENT_SET")
    unique(achievements["families"], lambda r: r["id"], "ACHIEVEMENT_FAMILY")
    locale_keys("achievements-i18n", {r["titleKey"] for r in achievements["families"]}, "ACHIEVEMENT_LOCALE")
    record("UNESCO_ACHIEVEMENT_TOTAL", sets["UNESCO_SITES"]["total"] == len(refs), "UNESCO achievement total differs from catalogue")
    icons = counts["WORLD_ICONS_250"]
    target = sets["WORLD_ICONS_250"]["total"]
    record("ICONS_TARGET", icons == target, f"World Icons: {icons}/{target} available; preserve the fixed collection size")
    record("CAPITAL_ACHIEVEMENT_SCOPE", sets["NATIONAL_CAPITALS"]["total"] == 193, "UN-193 achievement scope differs from OD-11 city set")
    metrics["world_icons_target"] = target

    passengers = tsv(cat / "airport-passengers.tsv")
    unique(passengers, lambda r: r["iata"], "PASSENGER_IATA")
    record("PASSENGER_EMPTY", bool(passengers), "Passenger snapshot is empty")
    for row in passengers:
        record("PASSENGER_ROW", bool(re.fullmatch(r"[A-Z0-9]{3}", row["iata"])) and int(row["passengers"]) > 0
               and 1990 <= int(row["year"]) <= as_of.year and bool(row["source"]), row["iata"])
    metrics["airport_passenger_records"] = len(passengers)
    metrics["airport_passenger_years"] = dict(collections.Counter(int(r["year"]) for r in passengers))
    stale = sum(int(r["year"]) < as_of.year - 3 for r in passengers)
    very_low = sum(int(r["passengers"]) <= 10 for r in passengers)
    metrics["airport_passenger_stale"] = stale
    metrics["airport_passenger_at_most_ten"] = very_low
    record("PASSENGER_FRESHNESS", not stale, f"{stale} passenger figures are more than three calendar years old", review=True)
    record("PASSENGER_LOW_OUTLIERS", not very_low, f"{very_low} figures have at most ten annual passengers; verify metric and service", review=True)
    record("PASSENGER_PROVENANCE", False, "Wikidata query date is not a measurement source, scope or airport identity", review=True)

    aircraft = tsv(cat / "aircraft-types.tsv")
    airlines = tsv(cat / "airlines.tsv")
    unique(aircraft, lambda r: r["icao"], "AIRCRAFT_ID")
    unique(airlines, lambda r: (r["icao"], r["active_from"]), "AIRLINE_ID")
    record("AVIATION_EMPTY", bool(aircraft) and bool(airlines), "Empty aviation catalogue")
    metrics.update(aircraft_types=len(aircraft), airlines=len(airlines))
    record("AIRCRAFT_PROVENANCE", all(r["source"].startswith("https://") for r in aircraft),
           "Aircraft counts lack per-type primary source URLs and measurement dates", review=True)
    record("AIRLINE_COVERAGE", False, "Airlines are an editorial subset, not a complete global operator/code history", review=True)
    vault = tsv(cat / "airport-historic-vault.tsv")
    lineage = tsv(cat / "airport-historical-codes.tsv")
    approaches = tsv(cat / "airport-special-approaches.tsv")
    unique(vault, lambda r: r["ident"], "VAULT_ID")
    unique(lineage, lambda r: (r["iata"], r["ident"], r["name"], r["valid_from"]), "LINEAGE_ID")
    unique(approaches, lambda r: r["ident"], "APPROACH_ID")
    metrics.update(vault_airports=len(vault), historic_code_rows=len(lineage), special_approaches=len(approaches))
    record("HISTORIC_COVERAGE", False, "Verify additional historical airports, dated code holdings and approach traits against primary sources", review=True)
    return {"as_of": as_of.isoformat(), "metrics": metrics, "findings": findings}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--as-of", type=datetime.date.fromisoformat, default=datetime.date.today())
    parser.add_argument("--strict", action="store_true", help="Fail on unresolved review findings as well as structural errors")
    parser.add_argument("--json", action="store_true", help="Emit machine-readable metrics and findings")
    args = parser.parse_args()
    try:
        report = audit(args.root, args.as_of)
    except (OSError, ValueError, KeyError, TypeError) as error:
        print(f"Data Doctor could not read the catalogue: {error}", file=sys.stderr)
        return 2
    if args.json:
        print(json.dumps(report, indent=2, ensure_ascii=False))
    else:
        print(f"Tripventory Data Doctor | {report['as_of']}")
        for key, value in report["metrics"].items():
            print(f"  {key}: {value}")
        for item in report["findings"]:
            print(f"{item['severity']} {item['code']}: {item['message']}")
        print(f"{sum(f['severity'] == 'ERROR' for f in report['findings'])} errors; "
              f"{sum(f['severity'] == 'REVIEW' for f in report['findings'])} review findings")
    return int(any(f["severity"] == "ERROR" or args.strict for f in report["findings"]))


if __name__ == "__main__":
    sys.exit(main())

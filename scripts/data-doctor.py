#!/usr/bin/env python3
"""Offline cross-catalogue quality audit. Never changes data or contacts an upstream source."""
import argparse
import collections
import csv
import datetime
import hashlib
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


def country_metric_evidence_errors(rows, catalogues):
    """Check that each claimed source is bound to the exact shipped figure."""
    errors = []
    seen = set()
    allowed = {"OFFICIAL", "OFFICIAL_ROUNDED", "OFFICIAL_DERIVED", "OFFICIAL_PROVISIONAL", "OFFICIAL_ESTIMATE", "NO_PERMANENT_RESIDENTS"}
    for row in rows:
        metric, key = row["metric"], row["key"]
        identity = (metric, key)
        if identity in seen:
            errors.append(f"{metric}/{key}: duplicate provenance")
        seen.add(identity)
        if catalogues.get(metric, {}).get(key) != row["value"]:
            errors.append(f"{metric}/{key}: value differs from catalogue or key is unknown")
        if row["status"] not in allowed or not row["scope"].strip() or not re.fullmatch(r"https://[^\s]+", row["source"]):
            errors.append(f"{metric}/{key}: invalid evidence metadata")
        try:
            reviewed = datetime.date.fromisoformat(row["reviewed_on"])
            period = row["period"]
            if period == "undated":
                if row["status"] != "NO_PERMANENT_RESIDENTS":
                    raise ValueError("undated numerical observation")
            else:
                observed = datetime.date(int(period), 12, 31) if re.fullmatch(r"[0-9]{4}", period) else datetime.date.fromisoformat(period)
                if observed > reviewed:
                    raise ValueError("observation after review")
        except ValueError:
            errors.append(f"{metric}/{key}: invalid observation/review date")
        if row["status"] == "NO_PERMANENT_RESIDENTS" and (metric != "POPULATION" or row["value"] != "0"):
            errors.append(f"{metric}/{key}: invalid no-permanent-residents claim")
    return errors


def coordinate_evidence_errors(places, records):
    """Check that the sidecar still describes the shipped feature, not a stale coordinate.

    Source-matched points remain distinct from final reviewer approval. This is
    an offline consistency check, not an external geographic verification.
    """
    errors = []
    for slug, facts in places.items():
        record = records.get(slug)
        if record is None:
            continue  # Coverage is checked separately.
        coordinates = record.get("coordinates") or {}
        if not point_ok({"latitude": coordinates.get("latitude"), "longitude": coordinates.get("longitude")}):
            errors.append(f"{slug}: invalid sidecar point")
            continue
        if (float(coordinates["latitude"]), float(coordinates["longitude"])) != (float(facts[2]), float(facts[3])):
            errors.append(f"{slug}: sidecar point differs from catalogue")
        if str(record.get("elevationMeters") if record.get("elevationMeters") is not None else "") != facts[4]:
            errors.append(f"{slug}: sidecar elevation differs from catalogue")
        verification = record.get("verification") or {}
        status = verification.get("status")
        if status not in {"UNVERIFIED", "SOURCE_MATCHED", "VERIFIED"}:
            errors.append(f"{slug}: invalid coordinate evidence status")
        if status in {"SOURCE_MATCHED", "VERIFIED"}:
            source = verification.get("source") or {}
            source_point = source.get("coordinates") or {}
            tolerance = source.get("matchToleranceMeters")
            if (not source.get("system") or not source.get("featureId")
                    or not re.fullmatch(r"https://[^\s]+", source.get("url") or "")
                    or not source.get("crs")
                    or not point_ok({"latitude": source_point.get("latitude"), "longitude": source_point.get("longitude")})
                    or type(tolerance) not in (int, float) or not math.isfinite(tolerance) or tolerance <= 0):
                errors.append(f"{slug}: incomplete matched coordinate evidence")
            elif source["crs"] in {"EPSG:4326", "EPSG:4269", "EPSG:6668"}:
                if source["crs"] != "EPSG:4326" and not source.get("coordinateTransform"):
                    errors.append(f"{slug}: missing datum transform documentation")
                lat1, lon1 = map(math.radians, (float(facts[2]), float(facts[3])))
                lat2, lon2 = map(math.radians, (float(source_point["latitude"]), float(source_point["longitude"])))
                h = math.sin((lat2 - lat1) / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
                distance = 6_371_008.8 * 2 * math.asin(math.sqrt(min(1, max(0, h))))
                # NAD83/JGD2011 coordinate comparison here is a consistency check on the
                # documented near-identity transformation, not a new CRS conversion.
                if distance > tolerance:
                    errors.append(f"{slug}: source point exceeds recorded tolerance")
            else:
                errors.append(f"{slug}: unsupported matched source CRS")
        elevation = record.get("elevationSource") or {}
        if elevation.get("status") == "SOURCE_MATCHED":
            if (type(elevation.get("valueMeters")) is not int
                    or str(elevation["valueMeters"]) != facts[4]
                    or not re.fullmatch(r"https://[^\s]+", elevation.get("url") or "")
                    or elevation.get("semantics") != record.get("elevationSemantics")):
                errors.append(f"{slug}: elevation evidence differs from catalogue or has incomplete metadata")
    return errors


# The founder's own photographs (TV-1301). The review reference records his release of that exact file.
OWN_PHOTO_LICENSE = "© Michał Kordas"
OWN_PHOTO_SOURCE = "https://www.instagram.com/michal_k_photos/"


def carries_metadata(data):
    """True for a JPEG with an EXIF, XMP, IPTC or comment segment before its image data."""
    position = 2
    while position + 4 <= len(data) and data[position] == 0xFF and data[position + 1] != 0xDA:
        if data[position + 1] in (0xE1, 0xED, 0xFE):
            return True
        position += 2 + int.from_bytes(data[position + 2:position + 4], "big")
    return False


def approved_photo_errors(folder):
    """Check shipped, bounded JPEG bytes and required human review/attribution metadata."""
    rows = tsv(folder / "approved.tsv")
    errors = []
    ids, expected_files = set(), set()
    allowed_licenses = {
        "CC0": "https://creativecommons.org/publicdomain/zero/1.0/",
        "Public domain": "https://creativecommons.org/publicdomain/mark/1.0/",
        **{f"CC {kind} {version}": f"https://creativecommons.org/licenses/{kind.lower()}/{version}/"
           for kind in ("BY", "BY-SA") for version in ("2.0", "3.0", "4.0")},
        OWN_PHOTO_LICENSE: OWN_PHOTO_SOURCE,
    }
    if len(rows) > 64:
        errors.append("Bundled approved-photo catalog is limited to 64 thumbnails")
    for row in rows:
        identity, digest = row["entity_id"], row["sha256"]
        if not re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}", identity) or identity in ids:
            errors.append(f"{identity}: invalid/duplicate canonical UUID")
        ids.add(identity)
        if not re.fullmatch(r"[a-f0-9]{64}", digest):
            errors.append(f"{identity}: invalid SHA-256")
            continue
        if not all(v.strip() and len(v) <= 2048 for v in row.values()) or allowed_licenses.get(row["license"]) != row["license_url"]:
            errors.append(f"{identity}: missing attribution, review or permitted licence")
        if row["license"] == OWN_PHOTO_LICENSE:
            if row["creator"] != OWN_PHOTO_LICENSE.removeprefix("© ") or row["source_url"] != OWN_PHOTO_SOURCE:
                errors.append(f"{identity}: an own photo must name its author and source")
        elif not re.fullmatch(r"https://commons\.wikimedia\.org/wiki/File:[^\s]+", row["source_url"]):
            errors.append(f"{identity}: invalid Commons file source")
        name = f"{digest}.jpg"
        expected_files.add(name)
        file = folder / name
        if not file.is_file():
            errors.append(f"{identity}: missing approved thumbnail")
            continue
        data = file.read_bytes()
        if len(data) > 160 * 1024 or hashlib.sha256(data).hexdigest() != digest:
            errors.append(f"{identity}: oversized or wrong hash")
        # Validate JPEG frame dimensions without decoding a potentially oversized image.
        size = jpeg_dimensions(data)
        if size is None or any(not 1 <= v <= 768 for v in size):
            errors.append(f"{identity}: not a supported bounded JPEG")
        if row["license"] == OWN_PHOTO_LICENSE and carries_metadata(data):
            errors.append(f"{identity}: embedded metadata can hold a location and must be removed")
    if set(p.name for p in folder.iterdir() if p.name != "approved.tsv") != expected_files:
        errors.append("Photo folder contains unregistered or missing assets")
    if sum((folder / f).stat().st_size for f in expected_files if (folder / f).is_file()) > 8 * 1024 * 1024:
        errors.append("Bundled approved-photo byte budget exceeds 8 MiB")
    return errors


def jpeg_dimensions(data):
    if not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9"):
        return None
    pos = 2
    while pos + 4 < len(data):
        if data[pos] != 255:
            return None
        while pos < len(data) and data[pos] == 255:
            pos += 1
        if pos + 2 >= len(data):
            return None
        marker = data[pos]
        pos += 1
        length = int.from_bytes(data[pos:pos+2], "big")
        if length < 2 or pos + length > len(data):
            return None
        if marker in (0xC0, 0xC2):
            if length < 8:
                return None
            return (int.from_bytes(data[pos+3:pos+5], "big"), int.from_bytes(data[pos+5:pos+7], "big"))
        if marker == 0xDA:
            return None
        pos += length
    return None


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

    for error in approved_photo_errors(root / CLIENT / "place-photos"):
        record("APPROVED_PLACE_PHOTO", False, error)

    iso = document(cat / "iso-territories.json")["territories"]
    iso2 = unique(iso, lambda r: r["isoAlpha2"], "ISO_ALPHA2")
    iso3 = unique(iso, lambda r: r["isoAlpha3"], "ISO_ALPHA3")
    record("ISO_COUNT", len(iso2) == len(iso3) == 249, f"Expected ISO-249, got {len(iso2)}/{len(iso3)}")
    map_keys = unique(iso, lambda r: r["mapKey"], "ISO_MAP_KEY")
    record("ISO_CODE_FORMAT", all(re.fullmatch(r"[A-Z]{2}", r["isoAlpha2"])
           and re.fullmatch(r"[A-Z]{3}", r["isoAlpha3"]) for r in iso), "Invalid assigned ISO code")
    for row in iso:
        record("TERRITORY_CENTER", point_ok({"latitude": row["centerLatitude"],
               "longitude": row["centerLongitude"]}), row["isoAlpha3"])
    classifications = properties(cat / "country-classifications.properties")
    def members(key):
        raw = classifications[key].split(",")
        record("CLASSIFICATION_DUPLICATE", len(raw) == len(set(raw)), key)
        return set(raw)
    operational = members("non_iso.operational")
    non_members = members("un.non_member.iso2")
    observers = members("un.observer.iso2")
    record("ISO_DECLARED_COUNT", int(classifications["iso.total_assigned_entries"]) == len(iso2), "ISO total drift")
    record("NON_ISO_DISJOINT", not (operational & iso2), "Operational codes must not be assigned ISO codes")
    record("UN_MEMBERSHIP", non_members <= iso2 and len(iso2 - non_members) == 193
           and observers == {"VA", "PS"} and observers <= non_members, "UN-193 / two observers scope")
    for key in classifications:
        if key.endswith(".iso2"):
            record("CLASSIFICATION_COUNTRY", members(key) <= (iso2 | operational), key)
        if key.startswith("unit_kind.override."):
            record("UNIT_KIND_COUNTRY", key.rsplit(".", 1)[1] in (iso2 | operational), key)
    parents = properties(cat / "territory-sovereigns.properties")
    record("TERRITORY_PARENT_SCOPE", set(parents) == members("dependent.iso2") | members("associated_state.iso2"),
           "Parent display map must cover dependent and associated territories")
    for child, parent in parents.items():
        record("TERRITORY_PARENT", child in iso2 and parent in iso2 and child != parent, f"{child} -> {parent}")
        visited = {child}
        while parent in parents and parent not in visited:
            visited.add(parent)
            parent = parents[parent]
        record("TERRITORY_PARENT_CYCLE", parent not in visited, child)
    special = document(cat / "special-territory-rules.json")["rules"]
    special_keys = unique(special, lambda r: r["territoryKey"], "SPECIAL_TERRITORY_KEY")
    for rule in special:
        record("SPECIAL_TERRITORY_COUNTRY", rule["countryAlpha2"] in (iso2 | operational), rule["territoryKey"])
        if "polygon" in rule:
            ring = rule["polygon"]
            record("SPECIAL_TERRITORY_POLYGON", len(ring) >= 4 and ring[0] == ring[-1]
                   and all(point_ok({"latitude": p[1], "longitude": p[0]}) for p in ring), rule["territoryKey"])
        if "near" in rule:
            record("SPECIAL_TERRITORY_NEAR", point_ok(rule["near"]) and rule["near"]["radiusDegrees"] > 0, rule["territoryKey"])
        if "boundingBox" in rule:
            b = rule["boundingBox"]
            record("SPECIAL_TERRITORY_BOUNDS", -90 <= b["minLat"] <= b["maxLat"] <= 90
                   and -180 <= b["minLon"] <= b["maxLon"] <= 180, rule["territoryKey"])
    record("SPECIAL_TERRITORY_DISJOINT", not (special_keys & map_keys), "Expanded keys must be distinct from ISO map keys")
    territories = properties(cat / "territories-i18n/en.properties")
    record("TERRITORY_NAME_SCOPE", set(territories) == map_keys | special_keys, "Missing or unexpected territory names")
    metrics["iso_territories"] = len(iso2)
    metrics["expanded_territories"] = len(special_keys)
    metrics["territory_names"] = len(territories)
    metrics["un_members"] = len(iso2 - non_members)
    metrics["un_observers"] = len(observers)
    metrics["territory_parent_links"] = len(parents)
    airport_rules = tsv(cat / "constituent-airport-rules.tsv")
    unique(airport_rules, lambda r: (r["iso_country"], r["match_type"], r["match_value"]), "CONSTITUENT_AIRPORT_RULE")
    special_parents = {r["territoryKey"]: r["countryAlpha2"] for r in special}
    for row in airport_rules:
        kind, value = row["match_type"], row["match_value"]
        valid = (kind == "DEFAULT" and value == "*") or (kind == "ICAO_PREFIX" and bool(re.fullmatch(r"[A-Z]{1,3}", value))) or (kind == "ICAO" and bool(re.fullmatch(r"[A-Z]{4}", value))) or (kind == "IATA" and bool(re.fullmatch(r"[A-Z0-9]{3}", value)))
        record("CONSTITUENT_AIRPORT_MATCH", valid, str(row))
        record("CONSTITUENT_AIRPORT_PARENT", special_parents.get(row["constituent_map_key"]) == row["iso_country"], str(row))
    metrics["constituent_airport_rules"] = len(airport_rules)
    error_keys = set(properties(cat / "errors-i18n/en.properties"))
    locale_keys("errors-i18n", error_keys, "ERROR_LOCALE")
    ui_dir = root / CLIENT / "i18n"
    ui_keys = set(properties(ui_dir / "en.properties"))
    for lang in LOCALES:
        ui_pack = properties(ui_dir / f"{lang}.properties")
        record("UI_LOCALE_SCOPE", set(ui_pack) == ui_keys, f"{lang}: missing or extra interface keys")
    metrics["ui_locale_keys"] = len(ui_keys)
    metrics["error_locale_keys"] = len(error_keys)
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
    record("COUNTRY_METRIC_SCOPE", set(population) == iso2 | special_keys, "Country metrics must cover the exact ISO and expanded territory scope")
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
    evidence_catalogues = {"POPULATION": population, "ARRIVALS": arrivals, "LEISURE_SHARE": {k: v for k, v in shares.items() if k != "DEFAULT"}, "SAFETY": safety}
    evidence = tsv(root / "scripts/data/country-metric-provenance.tsv")
    evidence_errors = country_metric_evidence_errors(evidence, evidence_catalogues)
    record("COUNTRY_METRIC_EVIDENCE", not evidence_errors, "; ".join(evidence_errors))
    proven = {(row["metric"], row["key"]) for row in evidence}
    for metric, figures in evidence_catalogues.items():
        covered = sum((metric, key) in proven for key in figures)
        metrics[f"{metric.lower()}_sourced_records"] = covered
        missing_keys = sorted(key for key in figures if (metric, key) not in proven)
        missing = len(missing_keys)
        if metric == "POPULATION":
            metrics["population_unsourced_keys"] = missing_keys
        record("COUNTRY_METRIC_PROVENANCE", missing == 0,
               f"{metric}: {missing}/{len(figures)} records without reviewed per-record evidence", review=True)

    capitals = tsv(cat / "sets/world-capitals.tsv")
    top_cities = tsv(cat / "sets/top-cities.tsv")
    unique(capitals, lambda r: r["iso3"], "CAPITAL_DUPLICATE")
    unique(top_cities, lambda r: (r["iso3"], r["city"]), "CITY_DUPLICATE")
    record("CAPITAL_COUNT", len(capitals) == 195, f"Expected 195, got {len(capitals)}")
    expected_capitals = {r["isoAlpha3"] for r in iso if r["isoAlpha2"] not in non_members or r["isoAlpha2"] in observers}
    record("CAPITAL_SCOPE", {r["iso3"] for r in capitals} == expected_capitals, "Capital list must cover UN-193 and both observers exactly")
    metrics["capitals"] = len(capitals)
    metrics["top_cities"] = len(top_cities)
    microstates = document(cat / "sets/microstates.json")["entries"]
    unique(microstates, lambda r: r["iso3"], "MICROSTATE_ID")
    for row in microstates:
        enclave = row["kind"] in {"ENCLAVE", "MICROSTATE_ENCLAVE"}
        record("MICROSTATE_KIND", row["kind"] in {"MICROSTATE", "ENCLAVE", "MICROSTATE_ENCLAVE"}, row["iso3"])
        record("MICROSTATE_COUNTRY", row["iso3"] in iso3 and
               (row.get("enclaveOf") in iso3 and row["enclaveOf"] != row["iso3"] if enclave else not row.get("enclaveOf")), row["iso3"])
    record("ENCLAVE_SCOPE", {r["iso3"] for r in microstates if r["kind"] in {"ENCLAVE", "MICROSTATE_ENCLAVE"}}
           == {"VAT", "SMR", "LSO"}, "All three enclaved sovereign states must be represented")
    metrics["microstate_enclave_entries"] = len(microstates)
    record("TOP_CITY_COUNT", len(top_cities) == 250, f"Expected 250, got {len(top_cities)}")
    record("CITY_COUNTRY", all(r["iso3"] in iso3 for r in capitals + top_cities), "Unknown ISO3 in city sets")
    capital_ids = [r.get("geoname_id", "").strip() for r in capitals]
    review_rows = tsv(cat / "sets/city-identity-review.tsv") if (cat / "sets/city-identity-review.tsv").exists() else []
    invalid = [r["iso3"] for r, geoname_id in zip(capitals, capital_ids)
               if not re.fullmatch(r"[1-9][0-9]*", geoname_id)]
    record("CAPITAL_GEONAMES_ID", not invalid,
           f"Missing or invalid GeoNames ids: {', '.join(invalid)}" if invalid else f"{len(capital_ids)}/{len(capitals)} capitals resolved")
    record("CAPITAL_GEONAMES_ID_UNIQUE", len(set(capital_ids)) == len(capital_ids),
           "National capitals must not reuse a GeoNames id")
    metrics["capitals_with_geoname_id"] = len(capitals) - len(invalid)
    metrics["capital_identity_review_rows"] = len(review_rows)
    top_city_rows = top_cities
    top_city_ids = [row.get("geoname_id", "").strip() for row in top_city_rows]
    top_city_ids = ["" if geoname_id == "PENDING" else geoname_id for geoname_id in top_city_ids]
    review_keys = {
        (row["iso3"], row["capital"]) for row in review_rows
        if row["status"] in {"ambiguous", "unmatched"} and not row["chosen_geoname_id"].strip()
    }
    invalid_top_city_ids = [
        (row["iso3"], row["city"])
        for row, geoname_id in zip(top_cities, top_city_ids)
        if geoname_id and not re.fullmatch(r"[1-9][0-9]*", geoname_id)
    ]
    unreviewed_missing = [
        (row["iso3"], row["city"])
        for row, geoname_id in zip(top_cities, top_city_ids)
        if not geoname_id and (row["iso3"], row["city"]) not in review_keys
    ]
    resolved_top_city_ids = [geoname_id for geoname_id in top_city_ids if re.fullmatch(r"[1-9][0-9]*", geoname_id)]
    reviewed_count = len(top_city_rows) - len(resolved_top_city_ids)
    record("TOP_CITY_GEONAMES_ID", not invalid_top_city_ids and not unreviewed_missing,
           ("Missing GeoNames id or review entry: " + ", ".join(f"{iso3} {city}" for iso3, city in unreviewed_missing))
           if unreviewed_missing else f"{len(resolved_top_city_ids)}/{len(top_city_rows)} top-city rows resolved; {reviewed_count} reviewed")
    record("TOP_CITY_GEONAMES_ID_UNIQUE", len(set(resolved_top_city_ids)) == len(resolved_top_city_ids),
           "Top Cities must not reuse a GeoNames id")
    metrics["top_cities_with_geoname_id"] = len(resolved_top_city_ids)
    record("CITY_IDENTITY", not invalid_top_city_ids and not unreviewed_missing,
           ("Missing GeoNames id or review entry: " + ", ".join(f"{iso3} {city}" for iso3, city in unreviewed_missing))
           if unreviewed_missing else "All city rows carry a GeoNames id or explicit review entry")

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
    classic = {"everest", "k2", "kangchenjunga", "lhotse", "makalu", "cho-oyu", "dhaulagiri",
               "manaslu", "nanga-parbat", "annapurna", "gasherbrum-i", "broad-peak", "gasherbrum-ii", "shishapangma"}
    eight_thousanders = {slug for slug, facts in places.items()
                         if facts[0] == "PEAK" and facts[4] and int(facts[4]) >= 8000}
    record("EIGHT_THOUSANDER_SCOPE", eight_thousanders == classic,
           f"Missing classic UIAA peaks: {sorted(classic - eight_thousanders)}; extra: {sorted(eight_thousanders - classic)}")
    metrics["classic_eight_thousanders"] = len(eight_thousanders & classic)
    locale_keys("sets-i18n", {f"{s}.name" for s in places}, "SIGHT_NAME", allow_extra=True)
    english = properties(cat / "sets-i18n/en.properties")
    locale_keys("sets-i18n", set(english), "WORLD_SET_LOCALE_SCOPE")
    metrics["world_set_missing_descriptions"] = {}
    for lang in LOCALES:
        pack = properties(cat / "sets-i18n" / f"{lang}.properties")
        missing = {k for k in english if k.endswith(".description") and not pack.get(k)}
        metrics["world_set_missing_descriptions"][lang] = len(missing)
        record("SIGHT_DESCRIPTION", not missing, f"{lang}: {len(missing)} missing localized descriptions")
    provenance = document(root / "scripts/data/coordinate-provenance.json")["records"]
    record("COORDINATE_COVERAGE", set(provenance) == set(places), "Coordinate sidecar does not match canonical sights")
    states = collections.Counter(r["verification"]["status"] for r in provenance.values())
    metrics["coordinate_status"] = dict(states)
    coordinate_errors = coordinate_evidence_errors(places, provenance)
    record("COORDINATE_EVIDENCE_MATCH", not coordinate_errors, "; ".join(coordinate_errors))
    metrics["coordinate_source_matched_records"] = states.get("SOURCE_MATCHED", 0) + states.get("VERIFIED", 0)
    metrics["coordinate_sidecar_consistent_records"] = len(set(provenance) & set(places)) - len({error.split(":", 1)[0] for error in coordinate_errors})
    record("COORDINATE_VERIFICATION", states.get("VERIFIED", 0) == len(places),
           f"{len(places) - states.get('VERIFIED', 0)} coordinates lack final verification", review=True)
    metrics["unreviewed_elevations"] = sum(bool(r.get("elevationMeters")) and
        r.get("elevationSource", {}).get("status") != "SOURCE_MATCHED" for r in provenance.values())
    record("ELEVATION_PROVENANCE", not metrics["unreviewed_elevations"], f"{metrics['unreviewed_elevations']} elevations lack matched source evidence", review=True)

    standalone = tsv(cat / "standalone-sights.tsv")
    standalone_slugs = unique(standalone, lambda r: r["slug"], "STANDALONE_SIGHT_ID")
    record("STANDALONE_SIGHT_SCOPE", not (set(standalone_slugs) & set(places)), "Standalone sights must not duplicate ranked sets")
    for row in standalone:
        record("STANDALONE_SIGHT_POINT", point_ok(row), row["slug"])
    locale_keys("standalone-sights-i18n",
                {f"{slug}.{field}" for slug in standalone_slugs for field in ("name", "description")},
                "STANDALONE_SIGHT_LOCALE")
    metrics["standalone_sights"] = len(standalone)
    unesco_parents = {"unesco-" + r["unesco_ref"] for r in tsv(cat / "sets/unesco-sites.tsv")}
    subs = tsv(cat / "attraction-achievements.tsv")
    keys = unique(subs, lambda r: (r["parent_slug"], r["achievement_slug"]), "SUB_ACHIEVEMENT_ID")
    for row in subs:
        record("SUB_PARENT", row["parent_slug"] in places or row["parent_slug"] in standalone_slugs or row["parent_slug"] in unesco_parents, row["parent_slug"])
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
    unique(components, lambda r: r["component_ref"], "UNESCO_COMPONENT_ID")
    component_counts = collections.Counter(r["unesco_ref"] for r in components)
    for row in unesco:
        record("UNESCO_COUNTRY", set(row["country_codes"].split("|")) <= (iso3 | {"KOSOVO"}), row["unesco_ref"])
        record("UNESCO_POINT", point_ok(row), row["unesco_ref"])
        record("UNESCO_COMPONENT_COUNT", int(row["component_count"]) == component_counts[row["unesco_ref"]], row["unesco_ref"])
    # Independent official count: do not certify a self-consistent empty serial property.
    western_front_refs = {row["component_ref"] for row in components if row["unesco_ref"] == "1567"}
    record("UNESCO_COMPONENT_EXTERNAL_COUNT", component_counts["1567"] == 139 and
           western_front_refs == {f"1567-{index:03d}" for index in range(1, 140)},
           "UNESCO 1567: WHC/23/45.COM/8B, pp.150-154 defines 139 component IDs")
    for row in components:
        record("UNESCO_COMPONENT", row["unesco_ref"] in refs and point_ok(row) and
               bool(re.fullmatch(re.escape(row["unesco_ref"]) + r"-[0-9]+", row["component_ref"])), row["component_ref"])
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
    record("UNESCO_LICENSE_REVIEW", False, "Verify deployed UNESCO attribution, change notice and ShareAlike for each distribution surface", review=True)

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
    unique(passengers, lambda r: (r["iata"], r["metric"]), "PASSENGER_IATA_METRIC")
    record("PASSENGER_METRIC", all(r["metric"] in {"TOTAL_PASSENGERS", "ENPLANEMENTS"} for r in passengers),
           "every passenger row names a known metric (total passengers or enplanements)")
    record("PASSENGER_BASEL_ALIASES", not any(r["iata"] in {"MLH", "EAP"} for r in passengers),
           "Basel-Mulhouse has one physical passenger count, keyed by BSL/LFSB")
    record("PASSENGER_EMPTY", bool(passengers), "Passenger snapshot is empty")
    for row in passengers:
        record("PASSENGER_ROW", bool(re.fullmatch(r"[A-Z0-9]{3}", row["iata"])) and int(row["passengers"]) >= 0
               and (int(row["passengers"]) != 0 or bool(re.fullmatch(r"https://[^\s]+", row["source"])))
               and 1990 <= int(row["year"]) <= as_of.year and bool(row["source"]), row["iata"])
    for kind, metric in (("passenger", "TOTAL_PASSENGERS"), ("enplanement", "ENPLANEMENTS")):
        figures = [r for r in passengers if r["metric"] == metric]
        prefix = f"airport_{kind}_"
        metrics[prefix + "records"] = len(figures)
        metrics[prefix + "years"] = dict(collections.Counter(int(r["year"]) for r in figures))
        metrics[prefix + "documented_zero_rows"] = sum(int(r["passengers"]) == 0 for r in figures)
        stale = sum(int(r["year"]) < as_of.year - 3 for r in figures)
        metrics[prefix + "stale"] = stale
        record(kind.upper() + "_FRESHNESS", not stale, f"{stale} {kind} figures are more than three calendar years old", review=True)
        direct = sum(bool(re.fullmatch(r"https://[^\s]+", r["source"])) for r in figures)
        metrics[prefix + "direct_source_rows"] = direct
        metrics[prefix + "without_direct_source"] = len(figures) - direct
        record(kind.upper() + "_PROVENANCE", direct == len(figures),
               f"{len(figures) - direct} {kind} rows lack a direct report URL", review=True)
    very_low = sum(0 < int(r["passengers"]) <= 10 for r in passengers if r["metric"] == "TOTAL_PASSENGERS")
    metrics["airport_passenger_at_most_ten"] = very_low
    record("PASSENGER_LOW_OUTLIERS", not very_low, f"{very_low} positive total figures have at most ten annual passengers; verify metric and service", review=True)
    eurostat_prefix = "https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/avia_paoa?"
    eurostat = {r["iata"]: r for r in passengers if r["source"].startswith(eurostat_prefix)}
    evidence = tsv(root / "scripts/data/eurostat-airport-provenance.tsv")
    unique(evidence, lambda r: r["iata"], "EUROSTAT_EVIDENCE_IATA")
    unique(evidence, lambda r: r["reporting_airport"].split("_")[-1], "EUROSTAT_EVIDENCE_ICAO")
    record("EUROSTAT_EVIDENCE_KEYS", set(eurostat) == {r["iata"] for r in evidence}, "Eurostat evidence must cover exactly the shipped Eurostat rows")
    for r in evidence:
        expected = eurostat_prefix + "lang=EN&freq=A&unit=PAS&schedule=TOTAL&tra_meas=PAS_CRD&tra_cov=TOTAL&time=" + r["year"] + "&rep_airp=" + r["reporting_airport"]
        record("EUROSTAT_EVIDENCE_ROW", all(eurostat.get(r["iata"], {}).get(key) == r[key] for key in ("passengers", "year", "source"))
               and r["source"] == expected and bool(re.fullmatch(r"[A-Z]{2}_[A-Z]{4}", r["reporting_airport"]))
               and all(re.fullmatch(r"[0-9a-f]{64}", r[key]) for key in ("snapshot_sha256", "airport_snapshot_sha256"))
               and bool(r["source_updated"]) and bool(re.fullmatch(r"\d{4}-\d{2}-\d{2}", r["retrieved_on"])), r["iata"])
    metrics["airport_passenger_eurostat_rows"] = len(eurostat)

    approved_scores = tsv(cat / "approved-sight-score-seeds.tsv")
    unique(approved_scores, lambda r: r["place_key"], "APPROVED_SIGHT_SCORE_KEY")
    # The repository seed is authoritative, not fixed to its initial size.
    record("SIGHT_SCORE_OPERATOR_IMPORT", not (root / "scripts/import-reviewed-sight-scores.sql").exists(),
           "Operator sight-score import script must not ship beside repository seeds")
    metrics["approved_sight_score_seeds"] = len(approved_scores)

    aircraft = tsv(cat / "aircraft-types.tsv")
    airlines = tsv(cat / "airlines.tsv")
    unique(aircraft, lambda r: r["icao"], "AIRCRAFT_ID")
    unique(airlines, lambda r: (r["icao"], r["active_from"]), "AIRLINE_ID")
    record("AVIATION_EMPTY", bool(aircraft) and bool(airlines), "Empty aviation catalogue")
    metrics.update(aircraft_types=len(aircraft), airlines=len(airlines))
    by_icao = {r["icao"]: r for r in aircraft}
    record("AIRCRAFT_ORIGINAL_737", all(by_icao.get(code, {}).get("model") == model and
           by_icao.get(code, {}).get("produced") == count for code, model, count in
           (("B731", "737-100", "30"), ("B732", "737-200", "1114"))), "Original 737 variants must remain distinct")
    airline_client = properties(root / "catalogue-art/airlines/airlines.properties")
    missing_airline_codes = sorted(set(airline_client) - {r["iata"] for r in airlines})
    metrics["client_airline_codes_without_backend"] = len(missing_airline_codes)
    record("AIRLINE_CLIENT_COVERAGE", not missing_airline_codes,
           "Client codes missing canonical airline records: " + ", ".join(missing_airline_codes), review=True)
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

    # The client lookups use separate IATA and supplemental ICAO names plus legacy aircraft aliases; they are not
    # interchangeable with the server's ICAO-keyed aircraft and operator histories.
    for stem, pattern in (("aircraft-types", r"[A-Z0-9]{3,4}"), ("airlines", r"[A-Z0-9]{2}"), ("airline-icao-names", r"[A-Z]{3}")):
        lookup_root = root / CLIENT / "catalogue" if stem == "aircraft-types" else root / "catalogue-art/airlines"
        lookup = properties(lookup_root / f"{stem}.properties")
        record("CLIENT_AVIATION_LOOKUP", all(re.fullmatch(pattern, k) and v for k, v in lookup.items()), stem)
        metrics[f"client_{stem.replace('-', '_')}_names"] = len(lookup)

    # Demo fixtures deliberately include imported base airports/cities and synthetic
    # passenger estimates. They are integrity-tested, not official source evidence.
    def demo_rows(stem, min_columns, max_columns=None):
        path = cat / "local-demo" / f"{stem}.tsv"
        rows = [line.split("\t") for line in path.read_text(encoding="utf-8").splitlines()
                if line.strip() and not line.startswith("#")]
        for row in rows:
            if not min_columns <= len(row) <= (max_columns or min_columns):
                raise ValueError(f"{path}: wrong column count: {row}")
        metrics[stem.replace("-", "_")] = len(rows)
        return rows
    demo_places = demo_rows("demo-places", 9, 10)
    demo_extra = demo_rows("demo-extra-airports", 11)
    demo_flights = demo_rows("demo-flights", 5, 6)
    demo_visits = demo_rows("demo-visits", 6)
    demo_roads = demo_rows("demo-road-trips", 8)
    cities = {r[0] for r in demo_places} | {"Kraków", "Frankfurt", "Paris"}
    unique(demo_places, lambda r: (r[0], r[1]), "DEMO_CITY_ID")
    for row in demo_places:
        record("DEMO_PLACE", bool(row[0]) and row[1] in (iso2 | operational | special_keys)
               and point_ok({"latitude": row[2], "longitude": row[3]}), row[0])
    demo_airports = [r[4] for r in demo_places if r[4]] + [r[2] for r in demo_extra]
    record("DEMO_AIRPORT_ID", len(set(demo_airports)) == len(demo_airports), "Duplicate demo airport codes")
    for row in demo_extra:
        record("DEMO_EXTRA_AIRPORT", row[1] in iso2 and bool(re.fullmatch(r"[A-Z]{3}", row[2]))
               and bool(re.fullmatch(r"[A-Z]{4}", row[3])) and
               point_ok({"latitude": row[5], "longitude": row[6]}) and row[10] in {"true", "false"}, row[2])
    available_airports = set(demo_airports) | {"KRK", "FRA", "CDG"}
    for row in demo_flights:
        if not re.fullmatch(r"\+\d+d", row[0]):
            datetime.date.fromisoformat(row[0])
        datetime.time.fromisoformat(row[1])
        record("DEMO_FLIGHT", row[2] in available_airports and row[3] in available_airports and
               row[2] != row[3] and bool(row[4]) and
               (len(row) == 5 or bool(re.fullmatch(r"[A-Z0-9]{2,4}", row[5]))), str(row))
    for row in demo_visits:
        record("DEMO_VISIT", (row[0] == "C" and row[1] in (iso2 | operational | special_keys)) or
               (row[0] == "K" and row[1] in cities), str(row))
        for value in row[3:5]:
            if value:
                datetime.date.fromisoformat(value)
    for row in demo_roads:
        record("DEMO_ROAD_DATES", datetime.date.fromisoformat(row[1]) <= datetime.date.fromisoformat(row[2]), str(row[:3]))
        record("DEMO_ROAD_STOPS", all(stop.strip().removesuffix(":transit") in cities for stop in row[7].split(";") if stop.strip()), str(row))
    record("MAP_GEOMETRY", False, "Binary geometry format/runtime tests do not establish external boundary accuracy", review=True)
    return {"as_of": as_of.isoformat(), "metrics": metrics, "findings": findings}


def quality_floor_errors(metrics, baseline):
    """Minimum verified source coverage. Corrections may lower floors only with explicit reviewed baseline changes."""
    floors = baseline.get("minimum_counts")
    if not isinstance(floors, dict) or not floors:
        raise ValueError("quality baseline must contain minimum_counts")
    failures = []
    for key, floor in sorted(floors.items()):
        if type(floor) is not int or floor < 0:
            raise ValueError("invalid quality floor " + key)
        actual = metrics.get(key)
        if type(actual) is not int or actual < floor:
            failures.append(f"{key}: {actual!r} below required {floor}")
    return failures


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--as-of", type=datetime.date.fromisoformat, default=datetime.date.today())
    parser.add_argument("--strict", action="store_true", help="Fail on unresolved review findings as well as structural errors")
    parser.add_argument("--json", action="store_true", help="Emit machine-readable metrics and findings")
    parser.add_argument("--baseline", type=Path, help="Enforce reviewed minimum source coverage")
    args = parser.parse_args()
    try:
        report = audit(args.root, args.as_of)
        if args.baseline:
            baseline = json.loads(args.baseline.read_text(encoding="utf-8"))
            for message in quality_floor_errors(report["metrics"], baseline):
                report["findings"].append({"severity": "ERROR", "code": "QUALITY_FLOOR", "message": message})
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

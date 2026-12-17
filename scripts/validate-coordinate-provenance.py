#!/usr/bin/env python3
"""Validate the curated World Sets coordinate-provenance sidecar.

Default mode validates coverage, coordinate snapshots, memberships and metadata shape.
Use --require-verified for a release gate; it intentionally fails while any record remains
UNVERIFIED. No network calls are made.
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import re
import sys
from datetime import date
from pathlib import Path, PurePosixPath
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "backend/src/main/resources/catalogue/sets/manifest.json"
SIDECAR = ROOT / "scripts/data/coordinate-provenance.json"
ALLOWED_ROLES = {
    "SUMMIT", "ENTRANCE", "VIEWPOINT", "ACCESS_POINT", "FEATURE_POINT",
    "REPRESENTATIVE_POINT", "OFFICIAL_SITE_POINT", "CASCADE_POINT",
    "LABEL_POINT", "UNREVIEWED",
}
ALLOWED_DERIVATIONS = {
    "DIRECT_SOURCE_POINT", "POINT_ON_SURFACE", "OFFICIAL_VISITOR_POINT",
    "MANUAL_REVIEWED_ADJUSTMENT",
}
ALLOWED_CANDIDATE_STATUSES = {"SEMANTIC_REVIEW_REQUIRED", "OUTSIDE_TOLERANCE", "NAME_CONFLICT"}
ALLOWED_CANDIDATE_POINT_ROLES = ALLOWED_ROLES | {"WEATHER_STATION", "LOWEST_POINT", "UNSPECIFIED", "NOT_PUBLISHED"}
ALLOWED_ELEVATION_SEMANTICS = {"POINT_ELEVATION", "FEATURE_MINIMUM", "FEATURE_MAXIMUM", "FEATURE_RANGE", "FEATURE_MINIMUM_CANDIDATE", "UNREVIEWED"}

ALLOWED_POINT_DECISION_STATUSES = {"EDITORIAL_SELECTION", "SOURCE_SELECTED"}
ALLOWED_ELEVATION_SOURCE_STATUSES = {"SOURCE_MATCHED", "CANDIDATE"}
ALLOWED_ELEVATION_RIGHTS_STATUSES = {"US_GOVERNMENT_PUBLIC_DOMAIN", "JAPAN_PUBLIC_DATA_LICENSE_1_0", "NOT_ASSESSED", "REQUIRES_PERMISSION"}


def fail(errors: list[str], message: str) -> None:
    errors.append(message)


def valid_iso_date(value: object) -> bool:
    if not isinstance(value, str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", value):
        return False
    try:
        date.fromisoformat(value)
        return True
    except ValueError:
        return False


def valid_coordinate_pair(latitude: object, longitude: object) -> bool:
    try:
        lat = float(latitude)
        lon = float(longitude)
    except (TypeError, ValueError):
        return False
    return math.isfinite(lat) and math.isfinite(lon) and -90 <= lat <= 90 and -180 <= lon <= 180


def distance_meters(first: dict[str, object], second: dict[str, object]) -> float:
    """Great-circle distance between two latitude/longitude pairs."""
    lat1, lon1 = math.radians(float(first["latitude"])), math.radians(float(first["longitude"]))
    lat2, lon2 = math.radians(float(second["latitude"])), math.radians(float(second["longitude"]))
    delta_lat = lat2 - lat1
    delta_lon = lon2 - lon1
    haversine = math.sin(delta_lat / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin(delta_lon / 2) ** 2
    return 6_371_008.8 * 2 * math.asin(min(1.0, math.sqrt(haversine)))


def load_catalogue(errors: list[str]) -> tuple[dict[str, dict[str, object]], dict[str, set[str]], dict[str, str | None]]:
    try:
        manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        fail(errors, f"Cannot read catalogue manifest: {exc}")
        return {}, {}, {}

    records: dict[str, dict[str, object]] = {}
    memberships: dict[str, set[str]] = {}
    elevations: dict[str, str | None] = {}
    for item in manifest.get("sets", []):
        collection_code = item.get("code")
        relative = PurePosixPath(str(item.get("file", "")))
        if relative.is_absolute() or ".." in relative.parts or not relative.parts or relative.parts[0] != "sets":
            fail(errors, f"Unsafe or invalid set path for {collection_code!r}: {relative}")
            continue
        path = ROOT / "backend/src/main/resources/catalogue" / Path(*relative.parts)
        try:
            with path.open(encoding="utf-8", newline="") as stream:
                reader = csv.DictReader(stream, delimiter="\t")
                required = {"slug", "latitude", "longitude", "elevation_m"}
                if not required.issubset(set(reader.fieldnames or [])):
                    fail(errors, f"{path}: missing required TSV columns {sorted(required)}")
                    continue
                seen_in_set: set[str] = set()
                for row in reader:
                    slug = row["slug"]
                    if not slug:
                        fail(errors, f"{path}: empty slug")
                        continue
                    if slug in seen_in_set:
                        fail(errors, f"{path}: duplicate slug {slug}")
                        continue
                    seen_in_set.add(slug)
                    lat, lon = row["latitude"], row["longitude"]
                    if not valid_coordinate_pair(lat, lon):
                        fail(errors, f"{path}: invalid coordinate pair for {slug}: {lat}, {lon}")
                        continue
                    current = {"latitude": lat, "longitude": lon}
                    raw_elevation = row.get("elevation_m", "").strip()
                    elevation = raw_elevation if raw_elevation else None
                    if elevation is not None:
                        try:
                            int(elevation)
                        except ValueError:
                            fail(errors, f"{path}: elevation_m must be an integer for {slug}, got {elevation!r}")
                    prior = records.get(slug)
                    if prior and prior != current:
                        fail(errors, f"{slug}: coordinate values differ between World Sets")
                    else:
                        records[slug] = current
                    if slug in elevations and elevations[slug] != elevation:
                        fail(errors, f"{slug}: elevation_m differs between World Sets")
                    else:
                        elevations[slug] = elevation
                    memberships.setdefault(slug, set()).add(path.name)
        except OSError as exc:
            fail(errors, f"Cannot read {path}: {exc}")
    return records, memberships, elevations



def validate_point_decision(slug: str, decision: object, errors: list[str]) -> None:
    """Validate the editorial point role separately from source-verification state."""
    if not isinstance(decision, dict):
        fail(errors, f"{slug}: pointDecision must be an object")
        return
    for field in ("status", "role", "label", "rationale", "decidedAt"):
        if not isinstance(decision.get(field), str) or not decision[field].strip():
            fail(errors, f"{slug}: pointDecision is missing non-empty {field}")
    status = decision.get("status")
    if isinstance(status, str) and status not in ALLOWED_POINT_DECISION_STATUSES:
        fail(errors, f"{slug}: unsupported pointDecision.status {status!r}")
    role = decision.get("role")
    if isinstance(role, str) and (role not in ALLOWED_ROLES or role == "UNREVIEWED"):
        fail(errors, f"{slug}: pointDecision.role must be a reviewed point role")
    if not valid_iso_date(decision.get("decidedAt")):
        fail(errors, f"{slug}: pointDecision.decidedAt must be YYYY-MM-DD")


def validate_elevation_source(
    slug: str,
    source: object,
    catalogue_elevation: object,
    elevation_semantics: object,
    errors: list[str],
) -> None:
    """Validate elevation evidence independently from horizontal coordinate evidence."""
    if not isinstance(source, dict):
        fail(errors, f"{slug}: elevationSource must be an object")
        return
    for field in ("status", "system", "featureId", "url", "retrievedAt", "valueMeters",
                  "semantics", "attribution", "rightsStatus", "note"):
        if source.get(field) is None or (isinstance(source.get(field), str) and not source[field].strip()):
            fail(errors, f"{slug}: elevationSource is missing non-empty {field}")
    status = source.get("status")
    if not isinstance(status, str) or status not in ALLOWED_ELEVATION_SOURCE_STATUSES:
        fail(errors, f"{slug}: unsupported elevationSource.status {status!r}")
    system = source.get("system")
    if isinstance(system, str) and not re.fullmatch(r"[A-Z][A-Z0-9_]{1,63}", system):
        fail(errors, f"{slug}: elevationSource.system must be a stable uppercase identifier")
    parsed = urlparse(str(source.get("url", "")))
    if parsed.scheme != "https" or not parsed.netloc:
        fail(errors, f"{slug}: elevationSource.url must be an absolute HTTPS URL")
    if not valid_iso_date(source.get("retrievedAt")):
        fail(errors, f"{slug}: elevationSource.retrievedAt must be YYYY-MM-DD")
    try:
        value = float(source.get("valueMeters"))
        expected = float(catalogue_elevation)
        if not math.isfinite(value) or abs(value - expected) > 0.01:
            raise ValueError
    except (TypeError, ValueError):
        fail(errors, f"{slug}: elevationSource.valueMeters must match the catalogue elevation within 0.01 m")
    semantics = source.get("semantics")
    if not isinstance(semantics, str) or semantics not in ALLOWED_ELEVATION_SEMANTICS - {"UNREVIEWED", "FEATURE_MINIMUM_CANDIDATE"}:
        fail(errors, f"{slug}: elevationSource.semantics must be a resolved elevation semantic")
    if semantics != elevation_semantics:
        fail(errors, f"{slug}: elevationSource.semantics must match elevationSemantics")
    rights = source.get("rightsStatus")
    if not isinstance(rights, str) or rights not in ALLOWED_ELEVATION_RIGHTS_STATUSES:
        fail(errors, f"{slug}: elevationSource.rightsStatus is unsupported")


def validate_candidate_sources(slug: str, candidates: object, target_crs: str, catalogue_coordinates: dict[str, object], errors: list[str]) -> None:
    """Validate recorded source candidates without treating them as coordinate approval."""
    if not isinstance(candidates, list):
        fail(errors, f"{slug}: candidateSources must be an array")
        return
    for index, candidate in enumerate(candidates):
        prefix = f"{slug}: candidateSources[{index}]"
        if not isinstance(candidate, dict):
            fail(errors, f"{prefix} must be an object")
            continue
        for field in ("system", "featureId", "url", "crs", "retrievedAt", "candidateStatus", "pointRole", "note"):
            if not isinstance(candidate.get(field), str) or not candidate[field].strip():
                fail(errors, f"{prefix} is missing non-empty {field}")
        candidate_role = candidate.get("pointRole")
        if isinstance(candidate_role, str) and candidate_role not in ALLOWED_CANDIDATE_POINT_ROLES:
            fail(errors, f"{prefix} has an unsupported pointRole {candidate_role!r}")
        system = candidate.get("system")
        if isinstance(system, str) and not re.fullmatch(r"[A-Z][A-Z0-9_]{1,63}", system):
            fail(errors, f"{prefix}.system must be a stable uppercase identifier")
        parsed = urlparse(str(candidate.get("url", "")))
        if parsed.scheme != "https" or not parsed.netloc:
            fail(errors, f"{prefix}.url must be an absolute HTTPS URL")
        if not valid_iso_date(candidate.get("retrievedAt")):
            fail(errors, f"{prefix}.retrievedAt must be YYYY-MM-DD")
        candidate_status = candidate.get("candidateStatus")
        if not isinstance(candidate_status, str) or candidate_status not in ALLOWED_CANDIDATE_STATUSES:
            fail(errors, f"{prefix} has an unsupported candidateStatus")
        source_crs = str(candidate.get("crs", "")).strip().upper()
        target_reference = target_crs.strip().upper()
        wgs84_aliases = {"EPSG:4326", "WGS84"}
        same_crs = source_crs == target_reference or (
            source_crs in wgs84_aliases and target_reference in wgs84_aliases
        )
        if not same_crs and not (
            isinstance(candidate.get("coordinateTransform"), str) and candidate["coordinateTransform"].strip()
        ):
            fail(errors, f"{prefix}: candidate source CRS differs from target CRS and no coordinateTransform is recorded")
        license_info = candidate.get("license")
        if not isinstance(license_info, dict):
            fail(errors, f"{prefix}: candidate source must document its data licence")
        else:
            for field in ("name", "url", "attribution"):
                if not isinstance(license_info.get(field), str) or not license_info[field].strip():
                    fail(errors, f"{prefix}: candidate license is missing non-empty {field}")
            license_url = urlparse(str(license_info.get("url", "")))
            if license_url.scheme != "https" or not license_url.netloc:
                fail(errors, f"{prefix}: candidate license.url must be an absolute HTTPS URL")
            if not isinstance(license_info.get("shareAlike"), bool):
                fail(errors, f"{prefix}: candidate license.shareAlike must be an explicit boolean")
        coordinates = candidate.get("coordinates")
        if not isinstance(coordinates, dict) or not valid_coordinate_pair(
            coordinates.get("latitude") if isinstance(coordinates, dict) else None,
            coordinates.get("longitude") if isinstance(coordinates, dict) else None,
        ):
            fail(errors, f"{prefix}.coordinates must be a valid latitude/longitude pair")
            continue
        candidate_elevation = candidate.get("elevationMeters")
        if candidate_elevation is not None:
            try:
                elevation_value = float(candidate_elevation)
                if not math.isfinite(elevation_value):
                    raise ValueError
            except (TypeError, ValueError):
                fail(errors, f"{prefix}.elevationMeters must be a finite number when supplied")
        try:
            declared_distance = float(candidate.get("distanceMetersFromCatalogue"))
            if not math.isfinite(declared_distance) or declared_distance < 0:
                raise ValueError
        except (TypeError, ValueError):
            fail(errors, f"{prefix}.distanceMetersFromCatalogue must be a non-negative finite number")
        else:
            measured_distance = distance_meters(coordinates, catalogue_coordinates)
            if abs(measured_distance - declared_distance) > 1.0:
                fail(errors, f"{prefix} records {declared_distance:.1f}m separation but measured separation is {measured_distance:.1f}m")


def validate_source(slug: str, verification: dict[str, object], target_crs: str, catalogue_coordinates: dict[str, object], errors: list[str]) -> None:
    source = verification.get("source")
    if not isinstance(source, dict):
        fail(errors, f"{slug}: SOURCE_MATCHED/VERIFIED record must contain a source object")
        return
    for field in ("system", "featureId", "url", "crs", "retrievedAt", "derivation"):
        if not isinstance(source.get(field), str) or not source[field].strip():
            fail(errors, f"{slug}: source is missing non-empty {field}")
    if isinstance(source.get("system"), str) and not re.fullmatch(r"[A-Z][A-Z0-9_]{1,63}", source["system"]):
        fail(errors, f"{slug}: source.system must be a stable uppercase identifier")
    parsed = urlparse(str(source.get("url", "")))
    if parsed.scheme != "https" or not parsed.netloc:
        fail(errors, f"{slug}: source.url must be an absolute HTTPS URL")
    if not valid_iso_date(source.get("retrievedAt")):
        fail(errors, f"{slug}: source.retrievedAt must be YYYY-MM-DD")
    derivation = source.get("derivation")
    if not isinstance(derivation, str) or derivation not in ALLOWED_DERIVATIONS:
        fail(errors, f"{slug}: unsupported source.derivation {derivation!r}")
        return
    source_crs = str(source.get("crs", "")).strip().upper()
    target_reference = target_crs.strip().upper()
    wgs84_aliases = {"EPSG:4326", "WGS84"}
    same_crs = source_crs == target_reference or (
        source_crs in wgs84_aliases and target_reference in wgs84_aliases
    )
    if not same_crs and not (
        isinstance(source.get("coordinateTransform"), str) and source["coordinateTransform"].strip()
    ):
        fail(errors, f"{slug}: source CRS differs from target CRS and no coordinateTransform is recorded")
    license_info = source.get("license")
    if not isinstance(license_info, dict):
        fail(errors, f"{slug}: SOURCE_MATCHED/VERIFIED source must document its data licence")
    else:
        for field in ("name", "url", "attribution"):
            if not isinstance(license_info.get(field), str) or not license_info[field].strip():
                fail(errors, f"{slug}: source.license is missing non-empty {field}")
        license_url = urlparse(str(license_info.get("url", "")))
        if license_url.scheme != "https" or not license_url.netloc:
            fail(errors, f"{slug}: source.license.url must be an absolute HTTPS URL")
        if not isinstance(license_info.get("shareAlike"), bool):
            fail(errors, f"{slug}: source.license.shareAlike must be an explicit boolean")
    source_coordinates = source.get("coordinates")
    if derivation == "POINT_ON_SURFACE":
        geometry = source.get("geometry")
        if not isinstance(geometry, dict):
            fail(errors, f"{slug}: POINT_ON_SURFACE requires source.geometry evidence")
        else:
            geometry_url = urlparse(str(geometry.get("url", "")))
            if geometry_url.scheme != "https" or not geometry_url.netloc:
                fail(errors, f"{slug}: source.geometry.url must be an absolute HTTPS URL")
            geometry_type = geometry.get("type")
            if not isinstance(geometry_type, str) or geometry_type not in {"Polygon", "MultiPolygon"}:
                fail(errors, f"{slug}: source.geometry.type must be Polygon or MultiPolygon")
            geometry_hash = geometry.get("sha256")
            if not isinstance(geometry_hash, str) or not re.fullmatch(r"[a-fA-F0-9]{64}", geometry_hash):
                fail(errors, f"{slug}: source.geometry.sha256 must be a 64-character SHA-256 digest")
            if geometry.get("method") != "POSTGIS_ST_POINTONSURFACE":
                fail(errors, f"{slug}: source.geometry.method must be POSTGIS_ST_POINTONSURFACE")
        if source_coordinates is not None or source.get("matchToleranceMeters") is not None:
            fail(errors, f"{slug}: POINT_ON_SURFACE must reference source.geometry, not a source point/tolerance")
    else:
        if source_coordinates is None:
            fail(errors, f"{slug}: selected derivation requires the original source coordinate")
        elif not isinstance(source_coordinates, dict) or not valid_coordinate_pair(
            source_coordinates.get("latitude"), source_coordinates.get("longitude")
        ):
            fail(errors, f"{slug}: source.coordinates must be a valid latitude/longitude pair")
        else:
            tolerance = source.get("matchToleranceMeters")
            try:
                tolerance_value = float(tolerance)
                if not math.isfinite(tolerance_value) or tolerance_value <= 0:
                    raise ValueError
            except (TypeError, ValueError):
                fail(errors, f"{slug}: source.matchToleranceMeters must be a positive finite number")
            else:
                separation = distance_meters(source_coordinates, catalogue_coordinates)
                if separation > tolerance_value:
                    fail(errors, f"{slug}: catalogue point is {separation:.1f}m from source point, beyond the {tolerance_value:.1f}m match tolerance")
    if source.get("derivation") == "MANUAL_REVIEWED_ADJUSTMENT":
        if not isinstance(source.get("adjustmentNote"), str) or not source["adjustmentNote"].strip():
            fail(errors, f"{slug}: manual coordinate adjustment requires adjustmentNote")
    precision = source.get("precisionMeters")
    if precision is not None:
        try:
            number = float(precision)
            if not math.isfinite(number) or number <= 0:
                raise ValueError
        except (TypeError, ValueError):
            fail(errors, f"{slug}: source.precisionMeters must be a positive finite number")


def validate(root: Path, require_verified: bool = False) -> tuple[list[str], int, int, int]:
    global ROOT, MANIFEST, SIDECAR
    ROOT = root
    MANIFEST = ROOT / "backend/src/main/resources/catalogue/sets/manifest.json"
    SIDECAR = ROOT / "scripts/data/coordinate-provenance.json"
    errors: list[str] = []
    catalogue, memberships, elevations = load_catalogue(errors)
    try:
        sidecar = json.loads(SIDECAR.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        fail(errors, f"Cannot read coordinate provenance sidecar: {exc}")
        return errors, 0, 0, len(catalogue)

    if not isinstance(sidecar, dict):
        fail(errors, "coordinate-provenance.json root must be an object")
        return errors, 0, 0, len(catalogue)
    if sidecar.get("schemaVersion") != 1:
        fail(errors, "coordinate-provenance.json must declare schemaVersion=1")
    if sidecar.get("targetCrs") != "EPSG:4326":
        fail(errors, "coordinate-provenance.json targetCrs must be EPSG:4326 (PostGIS storage SRID)")
    side_records = sidecar.get("records")
    if not isinstance(side_records, dict):
        fail(errors, "coordinate-provenance.json must contain a records object")
        return errors, 0, 0, len(catalogue)

    missing = sorted(set(catalogue) - set(side_records))
    stale = sorted(set(side_records) - set(catalogue))
    if missing:
        fail(errors, f"Sidecar is missing {len(missing)} catalogue slugs: {', '.join(missing[:12])}")
    if stale:
        fail(errors, f"Sidecar has {len(stale)} unknown slugs: {', '.join(stale[:12])}")

    verified = 0
    source_matched = 0
    unverified = 0
    for slug in sorted(set(catalogue) & set(side_records)):
        entry = side_records[slug]
        if not isinstance(entry, dict):
            fail(errors, f"{slug}: sidecar entry must be an object")
            continue
        coords = entry.get("coordinates")
        if not isinstance(coords, dict):
            fail(errors, f"{slug}: missing coordinate snapshot")
        elif coords != catalogue[slug]:
            fail(errors, f"{slug}: coordinate snapshot is stale; update the review record after checking the new point")
        if "elevationMeters" not in entry:
            fail(errors, f"{slug}: missing elevation_m snapshot")
        elif entry.get("elevationMeters") != elevations.get(slug):
            fail(errors, f"{slug}: elevation_m snapshot is stale; review point/elevation semantics before updating it")
        elevation_semantics = entry.get("elevationSemantics")
        if elevations.get(slug) is None:
            if elevation_semantics is not None:
                fail(errors, f"{slug}: elevationSemantics must be null when catalogue elevation_m is empty")
        elif not isinstance(elevation_semantics, str) or elevation_semantics not in ALLOWED_ELEVATION_SEMANTICS:
            fail(errors, f"{slug}: non-null elevation_m requires a valid elevationSemantics value")
        actual_memberships = sorted(memberships[slug])
        declared_memberships = entry.get("sets")
        if not isinstance(declared_memberships, list) or sorted(declared_memberships) != actual_memberships:
            fail(errors, f"{slug}: set membership snapshot does not match the TSV catalogue")

        if "pointDecision" not in entry:
            fail(errors, f"{slug}: missing explicit pointDecision for the primary attraction pin")
        else:
            validate_point_decision(slug, entry["pointDecision"], errors)
        if "elevationSource" in entry:
            validate_elevation_source(slug, entry["elevationSource"], elevations.get(slug), elevation_semantics, errors)
        elif elevations.get(slug) is not None and elevation_semantics not in (None, "UNREVIEWED", "FEATURE_MINIMUM_CANDIDATE"):
            fail(errors, f"{slug}: resolved elevationSemantics requires an elevationSource record")

        if "candidateSources" in entry:
            validate_candidate_sources(slug, entry["candidateSources"], str(sidecar.get("targetCrs", "")), catalogue[slug], errors)
        verification = entry.get("verification")
        if not isinstance(verification, dict):
            fail(errors, f"{slug}: missing verification object")
            continue
        status = verification.get("status")
        role = verification.get("pointRole")
        if not isinstance(status, str):
            fail(errors, f"{slug}: verification.status must be a string")
            continue
        if not isinstance(role, str) or role not in ALLOWED_ROLES:
            fail(errors, f"{slug}: invalid pointRole {role!r}")
        if status == "UNVERIFIED":
            unverified += 1
            if role != "UNREVIEWED":
                fail(errors, f"{slug}: UNVERIFIED record must use pointRole UNREVIEWED")
            if verification.get("source") is not None or verification.get("verifiedAt") is not None or verification.get("reviewedBy") is not None or verification.get("matchedAt") is not None or verification.get("matchedBy") is not None:
                fail(errors, f"{slug}: UNVERIFIED record cannot claim source/reviewer/match dates")
            if not isinstance(verification.get("reviewNote"), str) or not verification["reviewNote"].strip():
                fail(errors, f"{slug}: UNVERIFIED record needs a reviewNote explaining the gap")
        elif status in {"SOURCE_MATCHED", "VERIFIED"}:
            if status == "SOURCE_MATCHED":
                source_matched += 1
            else:
                verified += 1
            if role == "UNREVIEWED":
                fail(errors, f"{slug}: {status} record must declare a reviewed pointRole")
            validate_source(slug, verification, str(sidecar.get("targetCrs", "")), catalogue[slug], errors)
            if not isinstance(verification.get("reviewNote"), str) or not verification["reviewNote"].strip():
                fail(errors, f"{slug}: {status} record needs a reviewNote")
            if status == "SOURCE_MATCHED":
                if not valid_iso_date(verification.get("matchedAt")):
                    fail(errors, f"{slug}: SOURCE_MATCHED record needs matchedAt (YYYY-MM-DD)")
                if not isinstance(verification.get("matchedBy"), str) or not verification["matchedBy"].strip():
                    fail(errors, f"{slug}: SOURCE_MATCHED record needs matchedBy")
                if verification.get("verifiedAt") is not None or verification.get("reviewedBy") is not None:
                    fail(errors, f"{slug}: SOURCE_MATCHED record cannot claim final reviewer verification")
            else:
                if not valid_iso_date(verification.get("verifiedAt")):
                    fail(errors, f"{slug}: VERIFIED record needs verifiedAt (YYYY-MM-DD)")
                if not isinstance(verification.get("reviewedBy"), str) or not verification["reviewedBy"].strip():
                    fail(errors, f"{slug}: VERIFIED record needs reviewedBy")
        else:
            fail(errors, f"{slug}: status must be VERIFIED, SOURCE_MATCHED or UNVERIFIED, got {status!r}")

    if require_verified and (unverified or source_matched):
        fail(errors, f"Release gate: {unverified} coordinate records are UNVERIFIED and {source_matched} are SOURCE_MATCHED but not fully reviewed")
    return errors, verified, source_matched, unverified


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--require-verified", action="store_true",
                        help="fail unless every catalogue coordinate has a complete VERIFIED source record")
    args = parser.parse_args()
    errors, verified, source_matched, unverified = validate(ROOT, args.require_verified)
    total = verified + source_matched + unverified
    print(f"Coordinate provenance: {verified} VERIFIED, {source_matched} SOURCE_MATCHED, {unverified} UNVERIFIED, {total} tracked")
    if errors:
        for error in errors:
            print(f"ERROR: {error}", file=sys.stderr)
        return 1
    if source_matched or unverified:
        print("WARNING: some coordinates have identified source evidence but have not received final reviewer sign-off.")
    else:
        print("OK: every coordinate has a complete source and review record.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

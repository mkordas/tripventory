#!/usr/bin/env python3
"""Validate Place Experience Intelligence shards and report global coverage metrics.

Read-only: never edits catalogue files, ratings, or databases.
"""
from __future__ import annotations

import argparse
import csv
import datetime
import hashlib
import math
import uuid
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"
LOCALES = ("de", "en", "es", "fr", "it", "pl", "pt")
MAX_SHARD_BYTES = 512 * 1024
MAX_TEXT_LEN = 140

PROFILE_HEADER = [
    "place_key", "best_months", "avoid_months", "best_time_of_day", "typical_duration_min",
    "reliability", "detour_worthiness", "signature_experience", "pro_tip", "best_viewpoint",
    "source", "verified_on",
]
EXTENDED_PROFILE_HEADER = PROFILE_HEADER + ["variant_id", "variant_kind"]
LABELED_PROFILE_HEADER = EXTENDED_PROFILE_HEADER + ["variant_label"]
EDITORIAL_PROFILE_HEADER = LABELED_PROFILE_HEADER + ["editorial_duration_min"]
FACTOR_HEADER = ["place_key", "factor", "polarity", "severity", "detail_key", "source", "verified_on"]
EXTENDED_FACTOR_HEADER = FACTOR_HEADER + ["fact_state", "measurement"]
VARIANT_FACTOR_HEADER = EXTENDED_FACTOR_HEADER + ["variant_id"]
ALTERNATIVE_HEADER = ["place_key", "alternative_place_key", "reason", "note_key", "source", "verified_on"]
VARIANT_KINDS = {"EXTERIOR_VIEW", "STANDARD_ENTRY", "SUMMIT_OR_CLIMB", "SPECIAL_ACCESS", "EXTENDED_ROUTE"}
VARIANT_LABELS = {"ARENA_ACCESS", "AMPHITHEATRE_ENTRY", "FOUNTAIN_BASIN_ENTRY", "PUBLIC_SQUARE_VIEW", "STAIRS_SECOND_FLOOR", "SUMMIT_LIFT", "STAIRS_THEN_LIFT", "SECOND_FLOOR_LIFT"}
ALTERNATIVE_REASONS = {
    "LOWER_CROWDS",
    "BETTER_VALUE",
    "EASIER_BOOKING",
    "OFF_SEASON_BACKUP",
    "STEP_FREE_OPTION",
    "BETTER_PHOTOGRAPHY",
    "SIMILAR_EXPERIENCE",
    "LESS_TOURISTIC",
    "EASIER_ACCESS",
    "WEATHER_BACKUP",
    "SHORTER_VISIT",
}
ALTERNATIVE_FRESHNESS_MONTHS = 24
IDENTITIES_HEADER = ["place_key", "geo_entity_id"]

PLACE_KEY_RE = re.compile(r"^(curated|unesco|sight):[a-z0-9]+(?:-[a-z0-9]+)*$")
UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
MONTH_TOKEN_RE = re.compile(r"^(\d{1,2})(?:-(\d{1,2}))?$")
DURATION_RE = re.compile(r"^([1-9][0-9]*)-([1-9][0-9]*)$")

TIMES_OF_DAY = {"DAWN", "OPENING", "MORNING", "MIDDAY", "AFTERNOON", "GOLDEN_HOUR", "NIGHT", "ANY"}
RELIABILITIES = {"CONSISTENT", "SEASONAL", "WEATHER_DEPENDENT", "RARE_CONDITIONS"}
DETOUR_LEVELS = {"WORLD_JOURNEY", "MAJOR_DETOUR", "WORTH_A_STOP", "IF_PASSING_BY", "SKIP_OR_NICHE"}
POLARITIES = {"ENHANCES", "CONDITION", "DIMINISHES"}
SEVERITIES = {"LOW", "MODERATE", "HIGH", "CRITICAL"}
FACTOR_FRESHNESS = {
    "VALUE_FOR_MONEY": 6, "RESERVATION_DEMAND": 6, "AVAILABILITY_CAP": 6,
    "CROWD_PRESSURE": 12, "GUIDE_POLICY": 12, "TIME_LIMIT_INSIDE": 6,
    "PHOTO_DRONE_POLICY": 6, "INTERPRETATION_QUALITY": 12,
    "WEATHER_VISIBILITY": 36, "SEASONAL_VARIABILITY": 36,
    "LIGHT_TIMING_SENSITIVITY": 36, "WILDLIFE_PROBABILITY": 36,
    "PHYSICAL_DEMAND": 36, "WHEELCHAIR_MOBILITY": 12,
    "ALTITUDE_EXPOSURE": 60, "TRANSPORT_REACHABILITY": 12,
    "COMMERCIALIZATION_TOUTS": 12, "CLEANLINESS_AND_NOISE": 12,
    "AUTHENTICITY_INTEGRITY": 36, "RENOVATION_CLOSURE": 3,
    "SAFETY_LOGISTICS": 6, "SUITABILITY_PACE": 36,
    "ADMISSION_PRICE": 3,
    "ADVANCE_BOOKING_REQUIRED": 6,
    "QUEUE_TIME": 6,
    "PHOTOGRAPHY_POLICY": 6,
    "FILMING_POLICY": 6,
    "DRONE_POLICY": 6,
    "TRIPOD_POLICY": 6,
    "STEP_FREE_ACCESS": 12,
    "ELEVATION_GAIN": 36,
    "CLEANLINESS": 12,
    "NOISE": 12,
    "SCAM_RISK": 6,
    "DRESS_CODE": 12,
    "WEEKLY_CLOSURE": 6,
    "HEAT_EXPOSURE": 24,
    "WATER_FLOW": 24,
    "AIR_QUALITY": 6,
    "PUBLIC_TRANSPORT": 12,
    "BAG_POLICY": 6,
    "PERMIT_REQUIRED": 6,
    "LANGUAGE_ACCESS": 12,
    "TOILET_ACCESS": 12,
    "PET_POLICY": 6,
    "CHILD_SUITABILITY": 12,
    "TIMED_ENTRY_REQUIRED": 6,
    "TICKETS_SELL_OUT": 6,
    "BOOKING_LEAD_TIME": 6,
    "TICKET_LOTTERY": 6,
    "FREE_ENTRY": 3,
    "GUIDE_COST": 3,
    "TRANSPORT_COST": 3,
    "PARKING_COST": 3,
    "PAID_EXTRAS": 3,
    "TOURIST_PRICING": 3,
    "DYNAMIC_PRICING": 3,
    "HIDDEN_FEES": 3,
    "POOR_VALUE": 6,
    "FRIDAY_CLOSURE": 6,
    "SHORT_OPENING_HOURS": 6,
    "SEASONAL_CLOSURE": 12,
    "UNPREDICTABLE_CLOSURE": 3,
    "PERSISTENT_CROWDS": 12,
    "MIDDAY_CROWDS": 12,
    "QUIET_ATMOSPHERE": 12,
    "PHOTO_QUEUE": 12,
    "VIEW_OBSTRUCTION": 12,
    "GUIDE_REQUIRED": 12,
    "GUIDE_OPTIONAL": 12,
    "GUIDE_EXCELLENT": 12,
    "AUDIOGUIDE_INCLUDED": 12,
    "RUSHED_GUIDE": 12,
    "GROUP_ONLY": 12,
    "FIXED_ROUTE": 12,
    "NO_FREE_ROAM": 12,
    "NO_PRIVACY": 12,
    "PARTIAL_ACCESS": 12,
    "EXTERIOR_ONLY": 12,
    "CORE_ACCESS_RESTRICTED": 6,
    "ACCESS_ELIGIBILITY_RESTRICTED": 6,
    "PHOTO_PROHIBITED": 6,
    "PHOTO_RESTRICTED": 6,
    "VIDEO_PROHIBITED": 6,
    "DRONE_PROHIBITED": 6,
    "TRIPOD_PROHIBITED": 6,
    "FLASH_PROHIBITED": 6,
    "PRO_EQUIPMENT_RESTRICTED": 6,
    "GLASS_REFLECTIONS": 36,
    "AGE_RESTRICTION": 12,
    "HEALTH_RESTRICTION": 12,
    "ID_REQUIRED": 6,
    "CLOUD_RISK": 36,
    "FOG_RISK": 36,
    "RAIN_RISK": 36,
    "WIND_RISK": 36,
    "COLD_EXPOSURE": 24,
    "STORM_RISK": 36,
    "WEATHER_SENSITIVE": 36,
    "WATER_SPRAY": 36,
    "TIDE_DEPENDENT": 36,
    "WAVE_RISK": 36,
    "BLOOM_DEPENDENT": 36,
    "SNOW_DEPENDENT": 36,
    "FALL_COLOR_DEPENDENT": 36,
    "LONG_WALK": 36,
    "MANY_STAIRS": 36,
    "TECHNICAL_CLIMB": 36,
    "EXPOSED_PATH": 36,
    "REMOTE_LOCATION": 36,
    "ROUGH_ROAD": 12,
    "FOUR_WHEEL_DRIVE_REQUIRED": 12,
    "NO_PUBLIC_TRANSPORT": 12,
    "RAIL_ACCESS": 12,
    "FREE_SHUTTLE": 6,
    "CAR_FREE_ZONE": 12,
    "DIFFICULT_PARKING": 12,
    "LONG_TRANSFER": 12,
    "LITTER": 12,
    "BAD_ODOR": 12,
    "WATER_POLLUTION": 12,
    "TRAFFIC_NOISE": 12,
    "PICKPOCKET_RISK": 6,
    "AGGRESSIVE_TOUTS": 6,
    "NO_SHADE": 36,
    "NO_DRINKING_WATER": 12,
    "INSECT_NUISANCE": 24,
    "SLIPPERY_SURFACE": 24,
    "LIMITED_RESCUE_ACCESS": 12,
    "SCAFFOLDING": 3,
    "PARTIAL_RENOVATION": 3,
    "DEGRADED_CONDITION": 12,
    "OVERCOMMERCIALIZED": 12,
    "REPLICA": 60,
    "STAGED_SHOW": 12,
    "FORCED_SHOPPING": 6,
    "POOR_LIGHTING": 12,
    "DISTANT_VIEW": 36,
    "VISUAL_CLUTTER": 12,
    "PHOTO_ALLOWED": 6,
    "PHOTO_PROHIBITED_CORE": 6,
    "VIDEO_ALLOWED": 6,
    "FULL_ACCESS": 12,
    "FREE_ROAM": 12,
    "PARTIAL_STEP_FREE_ACCESS": 12,
    "QUIET_HOUR_WINDOW": 6,
    "ADMISSION_CHARGE_WINDOW": 3,
    "LIFT_BOOKING_OPENS_AHEAD": 3,
    "STAIRS_BOOKING_OPENS_AHEAD": 3,
    "WEATHER_ACCESS_LIMITED": 36,
    "WATER_FLOW_VARIABILITY": 24,
    "SEASONAL_VIEW_RESTRICTION": 24,
    "AUDIOGUIDE_LANGUAGES": 12,
}

# Keep in lockstep with ExperienceFactorCode.acceptsMeasurement in shared API.
MEASURABLE_FACTORS_BY_UNIT = {
    "CURRENCY_MINOR": {"ADMISSION_PRICE", "GUIDE_COST", "TRANSPORT_COST", "PARKING_COST", "PAID_EXTRAS", "HIDDEN_FEES"},
    "MINUTES": {"TIME_LIMIT_INSIDE", "QUEUE_TIME", "LONG_TRANSFER", "LONG_WALK", "BOOKING_LEAD_TIME"},
    "DAYS": {"BOOKING_LEAD_TIME", "LIFT_BOOKING_OPENS_AHEAD", "STAIRS_BOOKING_OPENS_AHEAD"},
    "METRES": {"ELEVATION_GAIN", "ALTITUDE_EXPOSURE", "LONG_WALK"},
    "COUNT": {"MANY_STAIRS", "AUDIOGUIDE_LANGUAGES", "AVAILABILITY_CAP"},
    "LOCAL_MINUTE_OF_DAY": {"QUIET_HOUR_WINDOW", "ADMISSION_CHARGE_WINDOW"},
    "PERCENT": {"WILDLIFE_PROBABILITY"},
}



class ExperienceError(ValueError):
    pass


@dataclass(frozen=True)
class CataloguePlace:
    key: str
    rank: int
    category: str
    countries: tuple[str, ...]
    top1000: bool


def canonical_uuid(key: str) -> str:
    namespace, slug = key.split(":", 1)
    seed = f"UNESCO_WHC:SITE:{slug}" if namespace == "unesco" else f"TRIPVENTORY_SIGHT:{slug}"
    digest = hashlib.md5(seed.encode("utf-8"), usedforsecurity=False).digest()
    return str(uuid.UUID(bytes=digest, version=3) if namespace == "unesco" else uuid.UUID(bytes=digest))


def parse_properties(path: Path) -> dict[str, str]:
    out: dict[str, str] = {}
    for lineno, line in enumerate(path.read_text(encoding="utf-8-sig").splitlines(), 1):
        stripped = line.lstrip()
        if not stripped or stripped.startswith(("#", "!")):
            continue
        if "=" not in line:
            raise ExperienceError(f"{path.name}:{lineno}: expected key=value")
        key, val = line.split("=", 1)
        key = key.strip()
        if not key or key in out:
            raise ExperienceError(f"{path.name}:{lineno}: empty or duplicate key '{key}'")
        out[key] = val
    return out


def month_mask(spec: str, where: str) -> int:
    if not spec:
        return 0
    mask = 0
    for token in spec.split(","):
        m = MONTH_TOKEN_RE.match(token.strip())
        if not m:
            raise ExperienceError(f"{where}: invalid month range '{token}'")
        start = int(m.group(1))
        end = int(m.group(2)) if m.group(2) else start
        if not (1 <= start <= 12 and 1 <= end <= 12):
            raise ExperienceError(f"{where}: month out of range 1..12 in '{token}'")
        cur = start
        while True:
            bit = 1 << (cur - 1)
            if mask & bit:
                raise ExperienceError(f"{where}: overlapping month in '{spec}'")
            mask |= bit
            if cur == end:
                break
            cur = 1 if cur == 12 else cur + 1
    return mask


def check_sources(raw: str, where: str) -> list[str]:
    if not raw.strip():
        raise ExperienceError(f"{where}: source is required")
    urls = raw.split("|")
    for url in urls:
        parsed = urlparse(url)
        if parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password:
            raise ExperienceError(f"{where}: invalid https source '{url}'")
    return urls


def check_date(raw: str, today: datetime.date, where: str) -> datetime.date:
    try:
        date = datetime.date.fromisoformat(raw)
    except ValueError as exc:
        raise ExperienceError(f"{where}: invalid ISO date '{raw}'") from exc
    if date > today:
        raise ExperienceError(f"{where}: verified_on {date} is after {today}")
    return date


def read_tsv(path: Path, expected_header: list[str]) -> list[list[str]]:
    if path.stat().st_size > MAX_SHARD_BYTES:
        raise ExperienceError(f"{path.name}: exceeds 512 KB limit")
    lines = [line for line in path.read_text(encoding="utf-8-sig").splitlines() if line and not line.startswith("#")]
    if not lines:
        raise ExperienceError(f"{path.name}: empty TSV")
    rows = list(csv.reader(lines, delimiter="\t", quoting=csv.QUOTE_NONE))
    if rows[0] != expected_header:
        raise ExperienceError(f"{path.name}: header mismatch, expected {expected_header}")
    for idx, row in enumerate(rows[1:], start=2):
        # A final empty cell is represented by a tab, not whitespace to trim.
        # These shards opt out of Git's blank-at-eol rule; still reject spaces
        # at the end of the last populated cell, and never repair data in place.
        if lines[idx - 1].rstrip("\t").endswith(" "):
            raise ExperienceError(f"{path.name}:{idx}: trailing space in TSV field")
        if len(row) != len(expected_header):
            raise ExperienceError(f"{path.name}:{idx}: expected {len(expected_header)} columns, got {len(row)}")
    return rows[1:]


def _m49_continent(region: str, subregion: str) -> str | None:
    if region == "002":
        return "AF"
    if region == "142":
        return "AS"
    if region == "150":
        return "EU"
    if region == "009":
        return "OC"
    if region == "010":
        return "AN"
    if region == "019":
        return "SA" if subregion == "005" else "NA"
    return None


def load_catalogue_population(catalogue_root: Path) -> tuple[dict[str, CataloguePlace], dict[str, str]]:
    """Load reviewed canonical attractions and the country-to-continent index."""
    continents_by_code: dict[str, str] = {}
    iso_path = catalogue_root / "iso-territories.json"
    m49_path = catalogue_root / "continents-m49.json"
    if iso_path.is_file() and m49_path.is_file():
        iso_data = json.loads(iso_path.read_text(encoding="utf-8"))
        m49_data = json.loads(m49_path.read_text(encoding="utf-8"))
        alpha3_to_cont: dict[str, str] = {}
        for entry in m49_data.get("territories", []):
            a3 = (entry.get("isoAlpha3") or "").upper()
            cont = _m49_continent(entry.get("m49Region") or "", entry.get("m49Subregion") or "")
            if a3 and cont:
                alpha3_to_cont[a3] = cont
                continents_by_code[a3] = cont
        for entry in iso_data.get("territories", []):
            a2 = (entry.get("isoAlpha2") or "").upper()
            a3 = (entry.get("isoAlpha3") or "").upper()
            cont = alpha3_to_cont.get(a3)
            if a2 and cont:
                continents_by_code[a2] = cont
    places: dict[str, CataloguePlace] = {}
    sets_dir = catalogue_root / "sets"
    curated_by_ref: dict[str, str] = {}
    if sets_dir.is_dir():
        map_path = sets_dir / "unesco-curated-map.tsv"
        map_lines = [
            ln for ln in map_path.read_text(encoding="utf-8-sig").splitlines()
            if ln and not ln.startswith("#")
        ] if map_path.is_file() else []
        if map_lines:
            reader = csv.DictReader(map_lines, delimiter="\t")
            if reader.fieldnames == ["slug", "unesco_ref", "note"]:
                for row in reader:
                    ref = row.get("unesco_ref") or ""
                    slug = row.get("slug") or ""
                    if ref.isdigit() and slug:
                        curated_by_ref[ref] = f"curated:{slug}"

    sight_headers = {"slug", "rank", "category", "countries"}
    for tsv in sorted(sets_dir.glob("*.tsv")) if sets_dir.is_dir() else []:
        if tsv.name.startswith("unesco-") or tsv.name in {"top-cities.tsv", "world-capitals.tsv"}:
            continue
        lines = [ln for ln in tsv.read_text(encoding="utf-8-sig").splitlines() if ln and not ln.startswith("#")]
        if not lines:
            continue
        reader = csv.DictReader(lines, delimiter="\t")
        if not reader.fieldnames or not sight_headers.issubset(reader.fieldnames):
            continue
        for row in reader:
            slug = row.get("slug") or ""
            if not slug:
                continue
            rank = int(row["rank"]) if (row.get("rank") or "").isdigit() else 1_000_000
            key = f"curated:{slug}"
            countries = tuple(cc.strip().upper() for cc in re.split(r"[|,]", row.get("countries") or "") if cc.strip())
            if key not in places:
                places[key] = CataloguePlace(
                    key, rank, row.get("category") or "UNKNOWN", countries, False,
                )

    standalone_path = catalogue_root / "standalone-sights.tsv"
    standalone_slugs: set[str] = set()
    if standalone_path.is_file():
        lines = [ln for ln in standalone_path.read_text(encoding="utf-8-sig").splitlines() if ln and not ln.startswith("#")]
        if lines:
            reader = csv.DictReader(lines, delimiter="\t")
            if reader.fieldnames and sight_headers.issubset(reader.fieldnames):
                for row in reader:
                    slug = row.get("slug") or ""
                    if not slug:
                        continue
                    standalone_slugs.add(slug)
                    rank = int(row["rank"]) if (row.get("rank") or "").isdigit() else 1_000_000
                    key = f"curated:{slug}"
                    countries = tuple(
                        cc.strip().upper() for cc in re.split(r"[|,]", row.get("countries") or "") if cc.strip()
                    )
                    if key not in places:
                        places[key] = CataloguePlace(
                            key, rank, row.get("category") or "UNKNOWN", countries, False,
                        )

    unesco_path = sets_dir / "unesco-sites.tsv" if sets_dir.is_dir() else None
    if unesco_path and unesco_path.is_file():
        lines = [ln for ln in unesco_path.read_text(encoding="utf-8-sig").splitlines() if ln and not ln.startswith("#")]
        if lines:
            reader = csv.DictReader(lines, delimiter="\t")
            if reader.fieldnames and {"unesco_ref", "country_codes"}.issubset(reader.fieldnames):
                for row in reader:
                    ref = row.get("unesco_ref") or row.get("ref") or ""
                    if not ref:
                        continue
                    key = curated_by_ref.get(ref, f"unesco:{ref}")
                    countries = tuple(
                        cc.strip().upper() for cc in re.split(r"[|,]", row.get("country_codes") or "") if cc.strip()
                    )
                    if key not in places:
                        places[key] = CataloguePlace(key, 1_000_000, "LANDMARK", countries, False)

    # Static planning counterpart of the runtime current_sight_score view. The authored
    # score files cannot establish database lifecycle; do not pretend unrated rows are ranked.
    ranked: dict[str, int] = {}
    seeds_paths = [catalogue_root / "approved-sight-score-seeds.tsv",
                   *sorted((catalogue_root / "sight-score-seeds").glob("*.tsv")),
                   catalogue_root / "standalone-score-anchors.tsv"]
    for seeds_path in seeds_paths:
        if not seeds_path.is_file():
            continue
        lines = [ln for ln in seeds_path.read_text(encoding="utf-8-sig").splitlines() if ln and not ln.startswith("#")]
        reader = csv.DictReader(lines, delimiter="\t")
        dimensions = ("wow", "uniqueness", "significance", "atmosphere", "experience")
        if not reader.fieldnames or not {"place_key", *dimensions}.issubset(reader.fieldnames):
            raise ExperienceError(f"{seeds_path.name}: missing reviewed score columns")
        for row in reader:
            key = row.get("place_key") or ""
            namespace, slug = key.split(":", 1) if ":" in key else ("", "")
            if namespace in {"candidate", "sight"} and slug in standalone_slugs:
                key = f"curated:{slug}"
            elif namespace == "unesco" and slug in curated_by_ref:
                key = curated_by_ref[slug]
            if key in places:
                ranked[key] = sum(int(row[dimension]) * weight
                                  for dimension, weight in zip(dimensions, (30, 25, 20, 15, 10)))
    top1000_keys = set(sorted(ranked, key=lambda key: (-ranked[key], canonical_uuid(key)))[:1000])

    population = {
        key: CataloguePlace(place.key, place.rank, place.category, place.countries, key in top1000_keys)
        for key, place in places.items()
    }
    return population, continents_by_code


def build_research_plan(
    population: dict[str, CataloguePlace],
    fresh_places: set[str],
) -> dict[str, object]:
    """Build deterministic, disjoint batches toward 95% fresh canonical coverage."""
    total = len(population)
    covered = len(population.keys() & fresh_places)
    target = math.ceil(total * 0.95)
    remaining_to_target = max(0, target - covered)

    category_totals: dict[str, int] = {}
    category_fresh: dict[str, int] = {}
    country_totals: dict[str, int] = {}
    country_fresh: dict[str, int] = {}
    for key, place in population.items():
        category_totals[place.category] = category_totals.get(place.category, 0) + 1
        for country in set(place.countries):
            country_totals[country] = country_totals.get(country, 0) + 1
        if key in fresh_places:
            category_fresh[place.category] = category_fresh.get(place.category, 0) + 1
            for country in set(place.countries):
                country_fresh[country] = country_fresh.get(country, 0) + 1

    missing = sorted((
        place for key, place in population.items()
        if key not in fresh_places
    ), key=lambda place: (
        0 if place.top1000 else 1,
        category_fresh.get(place.category, 0) / category_totals[place.category],
        min((country_fresh.get(country, 0) / country_totals[country] for country in place.countries), default=1.0),
        place.rank,
        place.key,
    ))[:remaining_to_target]

    batch_keys: list[list[str]] = []
    index = 0
    while index < len(missing):
        remaining = len(missing) - index
        if remaining < 15:
            break
        if remaining <= 25:
            size = remaining
        elif remaining < 30:
            size = 25
        elif remaining <= 50:
            size = (remaining + 1) // 2
        else:
            size = 20
        batch_keys.append([place.key for place in missing[index:index + size]])
        index += size

    return {
        "target_place_count": target,
        "planned_place_count": sum(len(batch) for batch in batch_keys),
        "deferred_place_count": len(missing) - sum(len(batch) for batch in batch_keys),
        "batches": [
            {"batch": f"experience-low-{index:03d}", "place_keys": keys, "structured_only": True}
            for index, keys in enumerate(batch_keys, start=1)
        ],
    }


def subtract_months(today: datetime.date, months: int) -> datetime.date:
    import calendar
    month_index = today.year * 12 + today.month - 1 - months
    year, month_zero = divmod(month_index, 12)
    month = month_zero + 1
    return datetime.date(year, month, min(today.day, calendar.monthrange(year, month)[1]))


def add_months(date: datetime.date, months: int) -> datetime.date:
    result = subtract_months(date, -months)
    # Match LocalDate.minusMonths exactly, including month-end clamping.
    while subtract_months(result + datetime.timedelta(days=1), months) <= date:
        result += datetime.timedelta(days=1)
    return result


def first_line_header(path: Path) -> list[str]:
    lines = path.read_text(encoding="utf-8-sig").splitlines()
    if not lines:
        raise ExperienceError(f"{path.name}: empty TSV")
    return lines[0].split("\t")


def validate_measurement(raw: str, where: str) -> None:
    parts = raw.split(":")
    if len(parts) not in (3, 5) or parts[0] not in {"MINUTES", "DAYS", "METRES", "PERCENT", "CURRENCY_MINOR", "LOCAL_MINUTE_OF_DAY", "COUNT"}:
        raise ExperienceError(f"{where}: invalid measurement")
    try:
        minimum, maximum = int(parts[1]), int(parts[2])
    except ValueError as exc:
        raise ExperienceError(f"{where}: invalid measurement range") from exc
    if not 0 <= minimum <= maximum <= 1_000_000_000 or (parts[0] == "PERCENT" and maximum > 100) or (parts[0] == "LOCAL_MINUTE_OF_DAY" and maximum > 1440):
        raise ExperienceError(f"{where}: invalid measurement range")
    if parts[0] == "CURRENCY_MINOR":
        if len(parts) != 5 or re.fullmatch(r"[A-Z]{3}", parts[3]) is None or parts[4] not in {"0", "1", "2", "3"}:
            raise ExperienceError(f"{where}: measurement currency required")
    elif len(parts) != 3:
        raise ExperienceError(f"{where}: unexpected measurement currency")


def validate(catalogue_root: Path = CAT, today: datetime.date | None = None) -> dict:
    today = today or datetime.date.today()
    identities_path = catalogue_root / "experience-identities.tsv"
    exp_dir = catalogue_root / "experience"
    fac_dir = catalogue_root / "experience-factors"
    alt_dir = catalogue_root / "experience-alternatives"
    i18n_dir = catalogue_root / "experience-i18n"

    if not identities_path.is_file():
        raise ExperienceError(f"Missing {identities_path}")
    bindings: dict[str, str] = {}
    seen_uuids: set[str] = set()
    for key, uid in read_tsv(identities_path, IDENTITIES_HEADER):
        if not PLACE_KEY_RE.match(key):
            raise ExperienceError(f"experience-identities.tsv: invalid place_key '{key}'")
        if not UUID_RE.match(uid):
            raise ExperienceError(f"experience-identities.tsv: invalid canonical UUID '{uid}'")
        if key in bindings or uid in seen_uuids:
            raise ExperienceError(f"experience-identities.tsv: duplicate key or UUID ({key}, {uid})")
        # Match the two existing catalogue loaders, including Java nameUUIDFromBytes version bits.
        if canonical_uuid(key) != uid:
            raise ExperienceError(f"experience-identities.tsv: canonical identity mismatch for {key}")
        bindings[key] = uid
        seen_uuids.add(uid)

    profile_files = sorted(exp_dir.glob("*.tsv")) if exp_dir.is_dir() else []
    factor_files = sorted(fac_dir.glob("*.tsv")) if fac_dir.is_dir() else []
    alternative_files = sorted(alt_dir.glob("*.tsv")) if alt_dir.is_dir() else []
    shard_names = sorted({p.stem for p in profile_files} | {p.stem for p in factor_files} | {p.stem for p in alternative_files})
    if not shard_names:
        raise ExperienceError("No experience shards found")

    seen_alternatives: set[tuple[str, str]] = set()
    key_owners: dict[str, str] = {}
    seen_profiles: set[str] = set()
    seen_factors: set[tuple[str, str]] = set()
    variant_profiles: set[str] = set()
    variant_factors: set[str] = set()
    place_shards: dict[str, set[str]] = {}
    factor_counts: dict[str, int] = {}
    fresh_places: set[str] = set()
    local_copy_places: set[str] = set()
    structured_only_shards: list[str] = []
    expiring: list[dict] = []
    fresh_by_factor: dict[str, set[str]] = {}
    fresh_by_field: dict[str, set[str]] = {}
    fresh_profiles = 0
    fresh_factors = 0
    total_factors = 0
    total_alternatives = 0

    for shard in shard_names:
        shard_i18n = i18n_dir / shard
        present_locales = [loc for loc in LOCALES if (shard_i18n / f"{loc}.properties").is_file()]
        en_keys = set()
        if present_locales:
            if len(present_locales) != len(LOCALES):
                raise ExperienceError(f"{shard}: partial locale packs; provide all seven or none")
            en_keys = set(parse_properties(shard_i18n / "en.properties"))
            for loc in LOCALES:
                loc_map = parse_properties(shard_i18n / f"{loc}.properties")
                if set(loc_map) != en_keys:
                    raise ExperienceError(f"{shard}/{loc}.properties: keys differ from en.properties")
                for k, v in loc_map.items():
                    if not v.strip() or len(v) > MAX_TEXT_LEN:
                        raise ExperienceError(f"{shard}/{loc}.properties: '{k}' empty or exceeds {MAX_TEXT_LEN} chars")
        if not en_keys:
            structured_only_shards.append(shard)
        for k in en_keys:
            if k in key_owners:
                raise ExperienceError(f"Localized key '{k}' defined in both '{key_owners[k]}' and '{shard}'")
            key_owners[k] = shard

        used_keys: set[str] = set()
        prof_path = exp_dir / f"{shard}.tsv"
        if prof_path.is_file():
            header = first_line_header(prof_path)
            schema = EDITORIAL_PROFILE_HEADER if header == EDITORIAL_PROFILE_HEADER else LABELED_PROFILE_HEADER if header == LABELED_PROFILE_HEADER else EXTENDED_PROFILE_HEADER if header == EXTENDED_PROFILE_HEADER else PROFILE_HEADER
            for idx, row in enumerate(read_tsv(prof_path, schema), start=2):
                where = f"experience/{shard}.tsv:{idx}"
                pk, best, avoid, tod, dur, rel, det, sig, tip, view, src, ver = row[:12]
                variant_id, kind = row[12:14] if len(row) >= 14 else ("", "")
                label = row[14] if len(row) >= 15 else ""
                editorial_duration = row[15] if len(row) == 16 else ""
                if label and (not variant_id or label not in VARIANT_LABELS):
                    raise ExperienceError(f"{where}: invalid variant label")
                if bool(variant_id) != bool(kind) or (kind and kind not in VARIANT_KINDS) or (variant_id and not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", variant_id)):
                    raise ExperienceError(f"{where}: invalid variant id or kind")
                storage_key = f"{pk}#{variant_id}" if variant_id else pk
                if variant_id:
                    variant_profiles.add(storage_key)
                if pk not in bindings:
                    raise ExperienceError(f"{where}: unbound place_key '{pk}'")
                if storage_key in seen_profiles:
                    raise ExperienceError(f"{where}: duplicate profile '{storage_key}'")
                seen_profiles.add(storage_key)
                place_shards.setdefault(pk, set()).add(shard)
                best_m = month_mask(best, where)
                avoid_m = month_mask(avoid, where)
                if best_m & avoid_m:
                    raise ExperienceError(f"{where}: best_months and avoid_months overlap for '{pk}'")
                if tod and tod not in TIMES_OF_DAY:
                    raise ExperienceError(f"{where}: unknown best_time_of_day '{tod}'")
                if dur:
                    dm = DURATION_RE.match(dur)
                    if not dm or not (1 <= int(dm.group(1)) <= int(dm.group(2)) <= 20160):
                        raise ExperienceError(f"{where}: invalid duration '{dur}'")
                if editorial_duration:
                    hint = DURATION_RE.fullmatch(editorial_duration)
                    if not src or not ver or variant_id or not dur or editorial_duration == dur or not hint or not (1 <= int(hint.group(1)) <= int(hint.group(2)) <= 20160):
                        raise ExperienceError(f"{where}: invalid or unscoped editorial duration")
                if rel and rel not in RELIABILITIES:
                    raise ExperienceError(f"{where}: unknown reliability '{rel}'")
                if det and det not in DETOUR_LEVELS:
                    raise ExperienceError(f"{where}: unknown detour_worthiness '{det}'")
                for col, val in (("signature_experience", sig), ("pro_tip", tip), ("best_viewpoint", view)):
                    if val:
                        if val not in en_keys:
                            raise ExperienceError(f"{where}: missing {col} key '{val}'")
                        used_keys.add(val)
                        local_copy_places.add(pk)
                if not any((best, avoid, tod, dur, rel, det, sig, tip, view, label)):
                    raise ExperienceError(f"{where}: empty profile row '{pk}'")
                if not src:
                    if ver or variant_id or sig or tip or view:
                        raise ExperienceError(f"{where}: an editorial estimate cannot claim verification, variant or sourced prose")
                    continue  # Estimates never inflate verified coverage or expiry metrics.
                check_sources(src, where)
                verified = check_date(ver, today, where)
                expiring.append({"key": storage_key, "factor": "PROFILE", "expires": add_months(verified, 12).isoformat()})
                if verified >= subtract_months(today, 12):
                    fresh_profiles += 1
                    fresh_places.add(pk)
                    for field, raw in zip(PROFILE_HEADER[1:10], row[1:10]):
                        if raw:
                            fresh_by_field.setdefault(field, set()).add(pk)

        fac_path = fac_dir / f"{shard}.tsv"
        if fac_path.is_file():
            header = first_line_header(fac_path)
            schema = VARIANT_FACTOR_HEADER if header == VARIANT_FACTOR_HEADER else EXTENDED_FACTOR_HEADER if header == EXTENDED_FACTOR_HEADER else FACTOR_HEADER
            for idx, row in enumerate(read_tsv(fac_path, schema), start=2):
                where = f"experience-factors/{shard}.tsv:{idx}"
                pk, code, pol, sev, detail, src, ver = row[:7]
                state, measurement = row[7:9] if len(row) >= 9 else ("", "")
                variant_id = row[9] if len(row) == 10 else ""
                if variant_id and not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)*", variant_id):
                    raise ExperienceError(f"{where}: invalid variant id")
                storage_key = f"{pk}#{variant_id}" if variant_id else pk
                if variant_id:
                    variant_factors.add(storage_key)
                if state not in {"", "PRESENT", "ABSENT", "NOT_APPLICABLE"}:
                    raise ExperienceError(f"{where}: unknown fact state")
                if measurement:
                    if state in {"ABSENT", "NOT_APPLICABLE"}:
                        raise ExperienceError(f"{where}: absent or inapplicable factor cannot carry a measurement")
                    validate_measurement(measurement, where)
                    unit = measurement.split(':', 1)[0]
                    if code not in MEASURABLE_FACTORS_BY_UNIT.get(unit, set()):
                        raise ExperienceError(f"{where}: measurement unit {unit} is not valid for factor {code}")
                    if code == "ADMISSION_PRICE" and unit == "CURRENCY_MINOR" and measurement.split(":")[3] != "USD":
                        raise ExperienceError(f"{where}: ADMISSION_PRICE must use USD")
                if pk not in bindings:
                    raise ExperienceError(f"{where}: unbound place_key '{pk}'")
                if code not in FACTOR_FRESHNESS:
                    raise ExperienceError(f"{where}: unknown factor '{code}'")
                if pol not in POLARITIES:
                    raise ExperienceError(f"{where}: unknown polarity '{pol}'")
                if sev not in SEVERITIES:
                    raise ExperienceError(f"{where}: unknown severity '{sev}'")
                if detail:
                    if detail not in en_keys:
                        raise ExperienceError(f"{where}: missing detail_key '{detail}'")
                    used_keys.add(detail)
                    local_copy_places.add(pk)
                if (storage_key, code) in seen_factors:
                    raise ExperienceError(f"{where}: duplicate factor ({pk}, {code})")
                seen_factors.add((storage_key, code))
                place_shards.setdefault(pk, set()).add(shard)
                if not src:
                    if ver or variant_id or detail or state or measurement:
                        raise ExperienceError(f"{where}: editorial factor cannot claim verification, variant, sourced prose or measured facts")
                    continue  # Editorial conditions never count as verified coverage.
                check_sources(src, where)
                verified = check_date(ver, today, where)
                total_factors += 1
                factor_counts[code] = factor_counts.get(code, 0) + 1
                expiring.append({"key": storage_key, "factor": code, "expires": add_months(verified, FACTOR_FRESHNESS[code]).isoformat()})
                if verified >= subtract_months(today, FACTOR_FRESHNESS[code]):
                    fresh_factors += 1
                    fresh_places.add(pk)
                    fresh_by_factor.setdefault(code, set()).add(pk)

        alt_path = alt_dir / f"{shard}.tsv"
        if alt_path.is_file():
            for idx, row in enumerate(read_tsv(alt_path, ALTERNATIVE_HEADER), start=2):
                where = f"experience-alternatives/{shard}.tsv:{idx}"
                pk, target, reason, note, src, ver = row
                if pk not in bindings or target not in bindings:
                    raise ExperienceError(f"{where}: unbound place_key '{pk if pk not in bindings else target}'")
                if pk == target:
                    raise ExperienceError(f"{where}: alternative cannot link to itself")
                if reason not in ALTERNATIVE_REASONS:
                    raise ExperienceError(f"{where}: unknown alternative reason '{reason}'")
                if not note or note not in en_keys:
                    raise ExperienceError(f"{where}: missing note_key '{note}'")
                pair = (pk, target)
                if pair in seen_alternatives:
                    raise ExperienceError(f"{where}: duplicate alternative ({pk}, {target})")
                seen_alternatives.add(pair)
                used_keys.add(note)
                check_sources(src, where)
                verified = check_date(ver, today, where)
                total_alternatives += 1
                expiring.append({
                    "key": f"{pk} -> {target}",
                    "factor": "ALTERNATIVE",
                    "expires": add_months(verified, ALTERNATIVE_FRESHNESS_MONTHS).isoformat(),
                })

        orphans = sorted(en_keys - used_keys)
        if orphans:
            raise ExperienceError(f"{shard}: orphan locale keys: {', '.join(orphans)}")

    if variant_factors - variant_profiles:
        raise ExperienceError("Variant factor without matching variant profile")
    recorded = {key.split('#')[0] for key in seen_profiles | {pk for pk, _ in seen_factors}}
    referenced = {key for pair in seen_alternatives for key in pair}
    missing = sorted(set(bindings) - recorded - referenced)
    if missing:
        raise ExperienceError(f"Unreferenced bindings in experience-identities.tsv: {', '.join(missing)}")

    population, continents_by_code = load_catalogue_population(catalogue_root)
    place_categories = {key: place.category for key, place in population.items()}
    by_continent: dict[str, int] = {}
    by_category: dict[str, int] = {}
    for pk in sorted(recorded):
        countries = population[pk].countries if pk in population else ()
        continents = {continents_by_code[cc] for cc in countries if cc in continents_by_code} or {"UNKNOWN"}
        for cont in sorted(continents):
            by_continent[cont] = by_continent.get(cont, 0) + 1
        cat = place_categories.get(pk, "UNKNOWN")
        by_category[cat] = by_category.get(cat, 0) + 1

    coverage_by_continent: dict[str, dict[str, int]] = {}
    coverage_by_category: dict[str, dict[str, int]] = {}
    top1000_total = 0
    top1000_fresh = 0
    for key, place in population.items():
        fresh = key in fresh_places
        continents = {
            continents_by_code[country] for country in place.countries if country in continents_by_code
        } or {"UNKNOWN"}
        for continent in continents:
            coverage_by_continent.setdefault(continent, {"total": 0, "fresh": 0})
            coverage_by_continent[continent]["total"] += 1
            if fresh:
                coverage_by_continent[continent]["fresh"] += 1
        coverage_by_category.setdefault(place.category, {"total": 0, "fresh": 0})
        coverage_by_category[place.category]["total"] += 1
        if fresh:
            coverage_by_category[place.category]["fresh"] += 1
        if place.top1000:
            top1000_total += 1
            if fresh:
                top1000_fresh += 1

    unmatched_catalogue_keys = sorted(set(bindings) - set(population))
    missing_research_assignments = sorted(set(population) - set(place_shards))
    duplicate_shard_assignments = sorted(
        key for key, shards in place_shards.items() if len(shards) > 1
    )
    research_plan = build_research_plan(population, fresh_places)

    return {
        "shards": shard_names,
        "structured_only_shards": structured_only_shards,
        "structured_only_shard_count": len(structured_only_shards),
        "structured_only_place_ratio": len(recorded - local_copy_places) / len(recorded) if recorded else 0.0,
        "places_without_local_copy": len(recorded - local_copy_places),
        "places_with_local_copy": len(local_copy_places),
        "places_with_exceptional_localized_copy": len(local_copy_places),
        "factor_taxonomy_size": len(FACTOR_FRESHNESS),
        "attractions_total": len(recorded),
        "attractions_fresh": len(fresh_places),
        "known_catalogue_key_count": len(population),
        "fresh_known_catalogue_keys": len(population.keys() & fresh_places),
        "unmatched_catalogue_keys": unmatched_catalogue_keys,
        "missing_research_assignments": missing_research_assignments,
        "duplicate_shard_assignments": duplicate_shard_assignments,
        "coverage_by_continent": coverage_by_continent,
        "coverage_by_category": coverage_by_category,
        "top1000": {"total": top1000_total, "fresh": top1000_fresh},
        "research_plan": research_plan,
        "profiles_total": len(seen_profiles),
        "variant_profiles": len(variant_profiles),
        "profiles_fresh": fresh_profiles,
        "factors_total": total_factors,
        "alternatives_total": total_alternatives,
        "alternative_targets_without_guides": len({target for _, target in seen_alternatives} - recorded),
        "factors_fresh": fresh_factors,
        "by_continent": by_continent,
        "by_category": by_category,
        "factor_counts": factor_counts,
        "fresh_by_factor": {k: len(v) for k, v in fresh_by_factor.items()},
        "fresh_by_field": {k: len(v) for k, v in fresh_by_field.items()},
        "expiry": sorted(expiring, key=lambda x: (x["expires"], x["key"], x["factor"])),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--catalogue-root", type=Path, default=CAT)
    parser.add_argument("--summary", action="store_true")
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--today", type=datetime.date.fromisoformat)
    parser.add_argument("--coverage-target", action="store_true")
    parser.add_argument("--structured-only-shard", action="append", default=[], help="Require a named research shard to contain no localized copy")
    parser.add_argument("--expiring-within-days", type=int)
    args = parser.parse_args(argv)
    try:
        report = validate(args.catalogue_root, args.today)
    except ExperienceError as exc:
        print(f"experience-intelligence: FAILED: {exc}", file=sys.stderr)
        return 1
    for shard in args.structured_only_shard:
        if shard not in report['structured_only_shards']:
            print(f"experience-intelligence: FAILED: {shard} is missing or contains local copy", file=sys.stderr)
            return 1
    if args.expiring_within_days is not None:
        if args.expiring_within_days < 0:
            parser.error("--expiring-within-days must be nonnegative")
        cutoff = (args.today or datetime.date.today()) + datetime.timedelta(days=args.expiring_within_days)
        for item in report['expiry']:
            if item['expires'] <= cutoff.isoformat():
                print(f"{item['expires']}\t{item['key']}\t{item['factor']}")
    if args.coverage_target:
        total = report['known_catalogue_key_count']
        covered = report['fresh_known_catalogue_keys']
        if total:
            print(f"Fresh coverage of eligible canonical catalogue places: {covered}/{total} ({covered / total:.1%}); target=95.0%")
        else:
            print("Coverage denominator unavailable")
        if report['unmatched_catalogue_keys']:
            print("  unmatched IDs: " + ", ".join(report['unmatched_catalogue_keys']))
    if args.json:
        print(json.dumps(report, indent=2, sort_keys=True))
    elif args.summary:
        print(
            f"experience-intelligence: OK | shards={len(report['shards'])} "
            f"attractions={report['attractions_total']} "
            f"profiles={report['profiles_fresh']}/{report['profiles_total']} fresh "
            f"factors={report['factors_fresh']}/{report['factors_total']} fresh"
        )
        print(f"  taxonomy: {report['factor_taxonomy_size']} reusable codes; places without local copy: {report['places_without_local_copy']}/{report['attractions_total']}")
        print(
            f"  structured-only shards: {report['structured_only_shard_count']}; "
            f"exceptional localized copy: {report['places_with_exceptional_localized_copy']}"
        )
        print(f"  structured-only place ratio: {report['structured_only_place_ratio']:.1%}")
        print(
            f"  fresh canonical coverage: {report['fresh_known_catalogue_keys']}/{report['known_catalogue_key_count']}; "
            f"research batches: {len(report['research_plan']['batches'])}"
        )
        print("  categories:", ", ".join(f"{k}={v}" for k, v in sorted(report["by_category"].items())))
        print("  continents:", ", ".join(f"{k}={v}" for k, v in sorted(report["by_continent"].items())))
    else:
        print(
            f"experience-intelligence: OK ({report['attractions_total']} attractions, "
            f"{report['factors_total']} factors across {len(report['shards'])} shard(s))"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

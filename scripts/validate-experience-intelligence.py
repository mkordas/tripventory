#!/usr/bin/env python3
"""Validate Place Experience Intelligence shards and report global coverage metrics.

Read-only: never edits catalogue files, ratings, or databases.
"""
import argparse
import csv
import datetime
import json
import re
import sys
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
FACTOR_HEADER = ["place_key", "factor", "polarity", "severity", "detail_key", "source", "verified_on"]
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
    "VALUE_FOR_MONEY": 24, "RESERVATION_DEMAND": 24, "AVAILABILITY_CAP": 24,
    "CROWD_PRESSURE": 24, "GUIDE_POLICY": 24, "TIME_LIMIT_INSIDE": 24,
    "PHOTO_DRONE_POLICY": 24, "INTERPRETATION_QUALITY": 36,
    "WEATHER_VISIBILITY": 36, "SEASONAL_VARIABILITY": 36,
    "LIGHT_TIMING_SENSITIVITY": 36, "WILDLIFE_PROBABILITY": 36,
    "PHYSICAL_DEMAND": 36, "WHEELCHAIR_MOBILITY": 36,
    "ALTITUDE_EXPOSURE": 60, "TRANSPORT_REACHABILITY": 36,
    "COMMERCIALIZATION_TOUTS": 24, "CLEANLINESS_AND_NOISE": 24,
    "AUTHENTICITY_INTEGRITY": 36, "RENOVATION_CLOSURE": 12,
    "SAFETY_LOGISTICS": 24, "SUITABILITY_PACE": 36,
}


class ExperienceError(ValueError):
    pass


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


def load_continent_index(catalogue_root: Path) -> tuple[dict[str, set[str]], dict[str, str]]:
    """Map place_key -> continents and category using curated sets and UNESCO metadata."""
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
    place_continents: dict[str, set[str]] = {}
    place_categories: dict[str, str] = {}
    sets_dir = catalogue_root / "sets"
    if sets_dir.is_dir():
        for tsv in sorted(sets_dir.glob("*.tsv")):
            if tsv.name.startswith("unesco-") or tsv.name in {"top-cities.tsv", "world-capitals.tsv"}:
                continue
            lines = [ln for ln in tsv.read_text(encoding="utf-8-sig").splitlines() if ln and not ln.startswith("#")]
            if not lines:
                continue
            reader = csv.DictReader(lines, delimiter="\t")
            if not reader.fieldnames or "slug" not in reader.fieldnames or "countries" not in reader.fieldnames:
                continue
            for row in reader:
                key = f"curated:{row['slug']}"
                if row.get("category"):
                    place_categories[key] = row["category"]
                raw_cc = row.get("countries") or ""
                for cc in re.split(r"[|,]", raw_cc):
                    cont = continents_by_code.get(cc.strip().upper())
                    if cont:
                        place_continents.setdefault(key, set()).add(cont)
        unesco_path = sets_dir / "unesco-sites.tsv"
        if unesco_path.is_file():
            lines = [ln for ln in unesco_path.read_text(encoding="utf-8-sig").splitlines() if ln and not ln.startswith("#")]
            if lines:
                reader = csv.DictReader(lines, delimiter="\t")
                for row in reader:
                    ref = row.get("unesco_ref") or row.get("ref") or ""
                    if ref:
                        key = f"unesco:{ref}"
                        place_categories.setdefault(key, "UNESCO")
                        raw_cc = row.get("country_codes") or row.get("countries") or ""
                        for cc in re.split(r"[|,]", raw_cc):
                            cont = continents_by_code.get(cc.strip().upper())
                            if cont:
                                place_continents.setdefault(key, set()).add(cont)
    return place_continents, place_categories


def validate(catalogue_root: Path = CAT, today: datetime.date | None = None) -> dict:
    today = today or datetime.date.today()
    identities_path = catalogue_root / "experience-identities.tsv"
    exp_dir = catalogue_root / "experience"
    fac_dir = catalogue_root / "experience-factors"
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
        bindings[key] = uid
        seen_uuids.add(uid)

    profile_files = sorted(exp_dir.glob("*.tsv")) if exp_dir.is_dir() else []
    factor_files = sorted(fac_dir.glob("*.tsv")) if fac_dir.is_dir() else []
    shard_names = sorted({p.stem for p in profile_files} | {p.stem for p in factor_files})
    if not shard_names:
        raise ExperienceError("No experience shards found")

    key_owners: dict[str, str] = {}
    seen_profiles: set[str] = set()
    seen_factors: set[tuple[str, str]] = set()
    factor_counts: dict[str, int] = {}
    fresh_profiles = 0
    fresh_factors = 0
    total_factors = 0

    for shard in shard_names:
        shard_i18n = i18n_dir / shard
        if not shard_i18n.is_dir():
            raise ExperienceError(f"Missing i18n directory {shard_i18n}")
        en_map = parse_properties(shard_i18n / "en.properties")
        en_keys = set(en_map)
        for loc in LOCALES:
            loc_path = shard_i18n / f"{loc}.properties"
            if not loc_path.is_file():
                raise ExperienceError(f"Missing locale file {loc_path}")
            loc_map = parse_properties(loc_path)
            if set(loc_map) != en_keys:
                raise ExperienceError(f"{shard}/{loc}.properties: keys differ from en.properties")
            for k, v in loc_map.items():
                if not v.strip() or len(v) > MAX_TEXT_LEN:
                    raise ExperienceError(f"{shard}/{loc}.properties: '{k}' empty or exceeds {MAX_TEXT_LEN} chars")
        for k in en_keys:
            if k in key_owners:
                raise ExperienceError(f"Localized key '{k}' defined in both '{key_owners[k]}' and '{shard}'")
            key_owners[k] = shard

        used_keys: set[str] = set()
        prof_path = exp_dir / f"{shard}.tsv"
        if prof_path.is_file():
            for idx, row in enumerate(read_tsv(prof_path, PROFILE_HEADER), start=2):
                where = f"experience/{shard}.tsv:{idx}"
                pk, best, avoid, tod, dur, rel, det, sig, tip, view, src, ver = row
                if pk not in bindings:
                    raise ExperienceError(f"{where}: unbound place_key '{pk}'")
                if pk in seen_profiles:
                    raise ExperienceError(f"{where}: duplicate profile '{pk}'")
                seen_profiles.add(pk)
                best_m = month_mask(best, where)
                avoid_m = month_mask(avoid, where)
                if best_m & avoid_m:
                    raise ExperienceError(f"{where}: best_months and avoid_months overlap for '{pk}'")
                if tod and tod not in TIMES_OF_DAY:
                    raise ExperienceError(f"{where}: unknown best_time_of_day '{tod}'")
                if dur:
                    dm = DURATION_RE.match(dur)
                    if not dm or not (1 <= int(dm.group(1)) <= int(dm.group(2)) <= 1440):
                        raise ExperienceError(f"{where}: invalid duration '{dur}'")
                if rel and rel not in RELIABILITIES:
                    raise ExperienceError(f"{where}: unknown reliability '{rel}'")
                if det and det not in DETOUR_LEVELS:
                    raise ExperienceError(f"{where}: unknown detour_worthiness '{det}'")
                for col, val in (("signature_experience", sig), ("pro_tip", tip), ("best_viewpoint", view)):
                    if val:
                        if val not in en_keys:
                            raise ExperienceError(f"{where}: missing {col} key '{val}'")
                        used_keys.add(val)
                if not any((best, avoid, tod, dur, rel, det, sig, tip, view)):
                    raise ExperienceError(f"{where}: empty profile row '{pk}'")
                check_sources(src, where)
                verified = check_date(ver, today, where)
                if (today - verified).days <= 36 * 31:
                    fresh_profiles += 1

        fac_path = fac_dir / f"{shard}.tsv"
        if fac_path.is_file():
            for idx, row in enumerate(read_tsv(fac_path, FACTOR_HEADER), start=2):
                where = f"experience-factors/{shard}.tsv:{idx}"
                pk, code, pol, sev, detail, src, ver = row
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
                if (pk, code) in seen_factors:
                    raise ExperienceError(f"{where}: duplicate factor ({pk}, {code})")
                seen_factors.add((pk, code))
                check_sources(src, where)
                verified = check_date(ver, today, where)
                total_factors += 1
                factor_counts[code] = factor_counts.get(code, 0) + 1
                if (today - verified).days <= FACTOR_FRESHNESS[code] * 31:
                    fresh_factors += 1

        orphans = sorted(en_keys - used_keys)
        if orphans:
            raise ExperienceError(f"{shard}: orphan locale keys: {', '.join(orphans)}")

    recorded = seen_profiles | {pk for pk, _ in seen_factors}
    if recorded != set(bindings):
        missing = sorted(set(bindings) - recorded)
        raise ExperienceError(f"Unreferenced bindings in experience-identities.tsv: {', '.join(missing)}")

    place_continents, place_categories = load_continent_index(catalogue_root)
    by_continent: dict[str, int] = {}
    by_category: dict[str, int] = {}
    for pk in sorted(recorded):
        for cont in sorted(place_continents.get(pk, {"UNKNOWN"})):
            by_continent[cont] = by_continent.get(cont, 0) + 1
        cat = place_categories.get(pk, "UNKNOWN")
        by_category[cat] = by_category.get(cat, 0) + 1

    return {
        "shards": shard_names,
        "attractions_total": len(recorded),
        "profiles_total": len(seen_profiles),
        "profiles_fresh": fresh_profiles,
        "factors_total": total_factors,
        "factors_fresh": fresh_factors,
        "by_continent": by_continent,
        "by_category": by_category,
        "factor_counts": factor_counts,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--catalogue-root", type=Path, default=CAT)
    parser.add_argument("--summary", action="store_true")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args(argv)
    try:
        report = validate(args.catalogue_root)
    except ExperienceError as exc:
        print(f"experience-intelligence: FAILED: {exc}", file=sys.stderr)
        return 1
    if args.json:
        print(json.dumps(report, indent=2, sort_keys=True))
    elif args.summary:
        print(
            f"experience-intelligence: OK | shards={len(report['shards'])} "
            f"attractions={report['attractions_total']} "
            f"profiles={report['profiles_fresh']}/{report['profiles_total']} fresh "
            f"factors={report['factors_fresh']}/{report['factors_total']} fresh"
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

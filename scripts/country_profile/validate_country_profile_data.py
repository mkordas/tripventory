#!/usr/bin/env python3
"""Schema, size, integrity, and anti-fabrication validator for Country Profile static datasets."""

from __future__ import annotations

import collections
import csv
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "backend" / "src" / "main" / "resources" / "catalogue" / "country-profile"
MAX_FILE_BYTES = 512 * 1024
UNINHABITED = {"ATA", "BVT", "HMD", "ATF", "SGS", "IOT", "UMI"}
CLOSED_RESERVES = {"BVT", "HMD", "IOT", "UMI"}


def main() -> int:
    errors: list[str] = []
    manifest_path = DATA / "manifest.json"
    if not manifest_path.exists():
        print("Missing manifest.json", file=sys.stderr)
        return 1

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    expected_count = manifest.get("canonicalDestinations", 270)
    all_keys: set[str] = set()

    for fname in manifest["files"]:
        p = DATA / fname
        if not p.exists():
            errors.append(f"Missing file: {fname}")
            continue
        size = p.stat().st_size
        if size > MAX_FILE_BYTES:
            errors.append(f"{fname} exceeds 512 KB limit ({size} bytes)")
        raw_lines = p.read_text(encoding="utf-8").splitlines()
        for ln, line in enumerate(raw_lines, start=1):
            if line.endswith("\t") or line.endswith(" "):
                errors.append(f"{fname}:{ln} has trailing whitespace")
                break
        with p.open("r", encoding="utf-8") as f:
            rows = list(csv.DictReader(f, delimiter="\t"))
        if fname in {"essentials-core.tsv", "entry-pl.tsv", "atlas-indicators.tsv", "scores-v1.tsv"}:
            if len(rows) != expected_count:
                errors.append(f"{fname} has {len(rows)} rows, expected {expected_count}")
            keys = [r["map_key"] for r in rows]
            if len(set(keys)) != len(keys):
                errors.append(f"{fname} contains duplicate map_key entries")
            if fname == "essentials-core.tsv":
                all_keys = set(keys)

    from build_country_profile_data import POWER_EVIDENCE, authoritative_entry_row, authoritative_water, authoritative_emergency
    # Verify essentials-core.tsv completeness & anti-fabrication rules
    with (DATA / "essentials-core.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            key = r["map_key"]
            if tuple(r[name] for name in ("tap_water_verdict", "tap_water_scope", "tap_water_source_url", "tap_water_review_due")) != authoritative_water(key):
                errors.append(f"{key} water guidance does not match the reviewed authority registry")
            power = POWER_EVIDENCE.get(key)
            if power:
                types, lo, hi, hz, alt, mixed, source = power
                expected = (types, str(lo), str(hi), str(hz), "" if alt is None else str(alt), str(mixed).lower(), source)
                actual = tuple(r[name] for name in ("socket_types", "voltage_min", "voltage_max", "frequency_hz", "frequency_alt_hz", "mixed_power", "power_source_url"))
                if actual != expected:
                    errors.append(f"{key} power facts do not match reviewed nominal mains authority")
            elif r["power_source_url"] or r["frequency_alt_hz"]:
                errors.append(f"{key} unexpected verified power source or alternate frequency")
            if not r["primary_tz"]:
                errors.append(f"{key} missing primary_tz")
            if not r["currency_code"]:
                errors.append(f"{key} missing currency_code")
            if not r["headline"]:
                errors.append(f"{key} missing headline")
            actual_emergency = tuple(r[name] for name in ("emergency_general", "emergency_police",
                "emergency_ambulance", "emergency_fire", "emergency_source_url", "emergency_reviewed_at", "emergency_review_due", "emergency_state"))
            if actual_emergency != authoritative_emergency(key):
                errors.append(f"{key} emergency numbers do not match reviewed service authority")
            if r["card_cash_band"] != "MEASURED" and r["measured_card_pct"]:
                errors.append(f"{key} has measured_card_pct without MEASURED band")
            if key in UNINHABITED and r["tap_water_verdict"] == "SAFE_TO_DRINK":
                errors.append(f"{key} (uninhabited) must not claim SAFE_TO_DRINK")
            if r["english_band"] and r["english_band"] not in {"1", "2", "3", "4", "5"}:
                errors.append(f"{key} invalid english_band: {r['english_band']}")
            if key not in UNINHABITED and r["english_band"] not in {"1", "2", "3", "4", "5"}:
                errors.append(f"{key} (inhabited) missing english_band")
            if r["card_cash_band"] == "UNKNOWN":
                errors.append(f"{key} card_cash_band is UNKNOWN")
            if r["driving_side"] == "UNKNOWN":
                errors.append(f"{key} driving_side is UNKNOWN")

    # Entry rules are high-stakes: a non-empty legacy estimate or a
    # directory URL is not equivalent to reviewed destination evidence.
    with (DATA / "entry-pl.tsv").open("r", encoding="utf-8") as f:
        rows = list(csv.reader(f, delimiter="\t"))
    for row in rows[1:]:
        expected = ["" if x is None else str(x) for x in authoritative_entry_row(row[0])]
        if row != expected:
            errors.append(f"{row[0]} entry rule does not match the reviewed authority registry")
        entry = dict(zip(rows[0], row))
        if entry["mfa_url"].startswith("https://odyseusz.gov.pl/"):
            # Replayability, not the mere existence of a directory URL, is
            # evidence. Preserve the lead but never publish a green verdict.
            unsupported = [field for field in ("id_accepted", "passport_accepted",
                "temp_passport_accepted", "min_validity_months", "validity_ref_event",
                "blank_pages", "stay_limit_days", "rolling_window_days", "onward_proof",
                "reviewed_at", "stay_limit_months", "id_stay_limit_days", "caveat_key", "review_due")
                if entry[field]]
            if entry["state"] != "UNKNOWN" or entry["outcome"] != "UNKNOWN" or unsupported:
                errors.append(f"{row[0]} Odyseusz-only entry verdict or unsupported claims: {unsupported}")
    by_key = {row[0]: dict(zip(rows[0], row)) for row in rows[1:]}
    # Semantic regressions independent of the generation tuple.
    expected_entry_fields = {
        "QAT": {"stay_limit_days": "90", "rolling_window_days": "180"},
        "MEX": {"stay_limit_days": "180", "min_validity_months": ""},
        "KOR": {"stay_limit_days": "90", "review_due": "2026-12-31"},
        "VNM": {"stay_limit_days": "45", "min_validity_months": "6", "validity_ref_event": "from entry"},
        "RUS": {"outcome": "PASSPORT_E_VISA", "stay_limit_days": "30", "validity_ref_event": "from e-visa application"},
        "TZA": {"outcome": "VISA_ON_ARRIVAL", "stay_limit_days": "", "blank_pages": "1", "onward_proof": "true"},
        "GUY": {"outcome": "UNKNOWN", "state": "UNKNOWN", "reviewed_at": "", "stay_limit_days": ""},
        "THA": {"onward_proof": "true", "stay_limit_days": "30"},
        "PHL": {"onward_proof": "true", "validity_ref_event": "after intended stay"},
        "OMN": {"stay_limit_days": "14", "onward_proof": "true"},
    }
    for key, fields in expected_entry_fields.items():
        for field, value in fields.items():
            if by_key.get(key, {}).get(field) != value:
                errors.append(f"{key} direct entry audit regression: {field}")

    # Verify atlas-indicators.tsv area, memorable facts, and neighbour key validity
    with (DATA / "atlas-indicators.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            key = r["map_key"]
            if not r["area_total_km2"]:
                errors.append(f"{key} missing area_total_km2")
            if not r["memorable_fact"]:
                errors.append(f"{key} missing memorable_fact")
            if not r["fact_source"]:
                errors.append(f"{key} missing fact_source")
            for nb in r["neighbours"].split(","):
                nb = nb.strip()
                if nb and nb not in all_keys:
                    errors.append(f"{key} has invalid neighbour key: {nb}")
                if nb == key:
                    errors.append(f"{key} lists itself as a neighbour")

    # Verify Destination Score formula consistency & zero UNKNOWN
    with (DATA / "scores-v1.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            key = r["map_key"]
            if key in CLOSED_RESERVES:
                if r["state"] != "NOT_APPLICABLE":
                    errors.append(f"{key} (closed reserve) must be NOT_APPLICABLE, got {r['state']}")
                continue
            if r["state"] != "VERIFIED":
                errors.append(f"{key} score state is {r['state']}, expected VERIFIED")
                continue
            if not (1 <= int(r["rec_days_min"]) <= int(r["rec_days_max"]) <= 30):
                errors.append(f"{key} duration outside planner limits")
            s, b, d, v = float(r["signature"]), float(r["best_day"]), float(r["depth"]), float(r["diversity"])
            raw = 0.45 * s + 0.30 * b + 0.15 * d + 0.10 * v
            expected_raw = round(raw, 4)
            if abs(float(r["raw_total"]) - expected_raw) > 0.001:
                errors.append(f"{key} raw_total mismatch: {r['raw_total']} vs {expected_raw}")
            expected_total = max(raw, s - 1.0) if (s >= 9.5 and b >= 9.0) else raw
            if abs(float(r["total"]) - expected_total) > 0.001:
                errors.append(f"{key} total mismatch: {r['total']} vs {expected_total}")

    from build_arrival import BUNDLE, build

    if (BUNDLE / "arrival.tsv").read_text(encoding="utf-8") != build():
        errors.append("Refresh the public offline bundle with scripts/country_profile/build_arrival.py")
    choices = [line.split("\t") for line in (BUNDLE / "choices.tsv").read_text(encoding="utf-8").splitlines()]
    homes = {fields[0]: fields for fields in choices if len(fields) == 15}
    currencies = {fields[0] for fields in choices if len(fields) == 3 and all(fields)}
    if len(homes) != expected_count or len({home[1] for home in homes.values() if home[1]}) != 249:
        errors.append("Incomplete home/citizenship directory")
    with (DATA / "essentials-core.tsv").open(encoding="utf-8") as source:
        for record in csv.DictReader(source, delimiter="\t"):
            key = record["map_key"]
            fields = ["iso2", "currency_code", "primary_tz", "voltage_min", "voltage_max", "socket_types"]
            if key not in homes or homes[key][1:7] != [record[f] for f in fields]:
                errors.append(f"{key} outdated traveller choices")
            if record["currency_code"] not in currencies:
                errors.append(f"{key} missing currency name")
    # Verify seasonality.tsv has 12 valid months for all 270 destinations
    season_months = collections.defaultdict(set)
    with (DATA / "seasonality.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            key = r["map_key"]
            mo = int(r["month"])
            dl = float(r["daylight_h"])
            if not (1 <= mo <= 12):
                errors.append(f"{key} invalid season month {mo}")
            if not (0.0 <= dl <= 24.0):
                errors.append(f"{key} invalid daylight_h {dl}")
            season_months[key].add(mo)
    for key in all_keys:
        if len(season_months[key]) != 12:
            errors.append(f"{key} has {len(season_months[key])} seasonality months, expected 12")

    # Verify phrases.tsv covers all 263 inhabited destinations
    phrase_counts = collections.Counter()
    with (DATA / "phrases.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            phrase_counts[r["map_key"]] += 1
    for key in all_keys:
        if key not in UNINHABITED and phrase_counts[key] < 4:
            errors.append(f"{key} (inhabited) has only {phrase_counts[key]} phrases, expected >= 4")

    # Native font resources are static, licensed subsets. Fail when the
    # published corpus grows without regenerating shaped font coverage.
    from build_native_fonts import corpus, coverage_kotlin, digest, KOTLIN, MANIFEST, OUT
    import unicodedata
    try:
        font_manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
        actual_corpus = corpus()
        fonts = font_manifest["fonts"]
        license_text = (ROOT / "docs/legal/COUNTRY_NATIVE_FONTS_LICENSE.txt").read_text(encoding="utf-8")
        bundled_license = (ROOT / "composeApp/src/commonMain/composeResources/files/legal/country_native_fonts_license.txt").read_text(encoding="utf-8")
        if license_text != bundled_license or "SIL OPEN FONT LICENSE Version 1.1" not in license_text:
            errors.append("Native font OFL is missing or differs from bundled licence")
        if set(fonts) != set(actual_corpus):
            errors.append("Native font script groups differ from the actual corpus")
        coverage = {}
        for group, values in sorted(actual_corpus.items()):
            font = fonts[group]
            if not font["sourceCopyright"] or font["sourceCopyright"] not in license_text:
                errors.append(f"{group} source font copyright notice missing from bundled licence")
            if (len(font["sourceSha256"]) != 64 or any(c not in "0123456789abcdef" for c in font["sourceSha256"])
                    or not font["sourceVersion"]):
                errors.append(f"{group} source font version/hash pin missing")
            points = font["coverageCodepoints"]
            coverage[group] = points
            if len(set(points)) != font["codepoints"] or sorted(set(points)) != points:
                errors.append(f"{group} native font coverage is not a unique sorted set")
            chars = set("".join(values)) | set("".join(unicodedata.normalize("NFD", value) for value in values))
            fallback = set(font["defaultFontPunctuation"])
            if fallback - set("!?·") or {ord(c) for c in chars - fallback} != set(points):
                errors.append(f"{group} static native glyph coverage needs regeneration")
            if font["strings"] != len(values) or font["shapedRuns"] < 1:
                errors.append(f"{group} stale shaped corpus metadata")
            asset = OUT / font["file"]
            if not asset.exists() or asset.stat().st_size != font["bytes"] or digest(asset) != font["sha256"]:
                errors.append(f"{group} native font artifact hash or size mismatch")
        if sum(f["bytes"] for f in fonts.values()) > MAX_FILE_BYTES:
            errors.append("Native font subsets exceed the 512 KiB total budget")
        if KOTLIN.read_text(encoding="utf-8") != coverage_kotlin(coverage):
            errors.append("Native font Kotlin coverage needs regeneration")
    except (OSError, KeyError, ValueError, TypeError) as error:
        errors.append(f"Invalid native font coverage manifest: {error}")

    if errors:
        for e in errors:
            print(f"ERROR: {e}", file=sys.stderr)
        return 1

    print(f"OK: validated {len(manifest['files'])} files, {expected_count} destinations, all under 512 KB, zero trailing tabs, zero anti-fabrication violations.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

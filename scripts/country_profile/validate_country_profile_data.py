#!/usr/bin/env python3
"""Schema, size, integrity, and anti-fabrication validator for Country Profile static datasets."""

from __future__ import annotations

import csv
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
DATA = ROOT / "backend" / "src" / "main" / "resources" / "catalogue" / "country-profile"
MAX_FILE_BYTES = 512 * 1024
UNINHABITED = {"ATA", "BVT", "HMD", "ATF", "SGS", "IOT", "UMI"}


def main() -> int:
    errors: list[str] = []
    manifest_path = DATA / "manifest.json"
    if not manifest_path.exists():
        print("Missing manifest.json", file=sys.stderr)
        return 1

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    expected_count = manifest.get("canonicalDestinations", 270)

    for fname in manifest["files"]:
        p = DATA / fname
        if not p.exists():
            errors.append(f"Missing file: {fname}")
            continue
        size = p.stat().st_size
        if size > MAX_FILE_BYTES:
            errors.append(f"{fname} exceeds 512 KB limit ({size} bytes)")
        with p.open("r", encoding="utf-8") as f:
            rows = list(csv.DictReader(f, delimiter="\t"))
        if fname in {"essentials-core.tsv", "entry-pl.tsv", "atlas-indicators.tsv", "scores-v1.tsv"}:
            if len(rows) != expected_count:
                errors.append(f"{fname} has {len(rows)} rows, expected {expected_count}")
            keys = [r["map_key"] for r in rows]
            if len(set(keys)) != len(keys):
                errors.append(f"{fname} contains duplicate map_key entries")

    from build_country_profile_data import authoritative_water, POWER_EVIDENCE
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
            if r["card_cash_band"] != "MEASURED" and r["measured_card_pct"]:
                errors.append(f"{key} has measured_card_pct without MEASURED band")
            if key in UNINHABITED and r["tap_water_verdict"] == "SAFE_TO_DRINK":
                errors.append(f"{key} (uninhabited) must not claim SAFE_TO_DRINK")
            if r["english_band"] and r["english_band"] not in {"1", "2", "3", "4", "5"}:
                errors.append(f"{key} invalid english_band: {r['english_band']}")

    # Entry rules are high-stakes: a non-empty legacy estimate or a
    # directory URL is not equivalent to reviewed destination evidence.
    from build_country_profile_data import authoritative_entry_row
    with (DATA / "entry-pl.tsv").open("r", encoding="utf-8") as f:
        rows = list(csv.reader(f, delimiter="\t"))
    for row in rows[1:]:
        expected = ["" if x is None else str(x) for x in authoritative_entry_row(row[0])]
        if row != expected:
            errors.append(f"{row[0]} entry rule does not match the reviewed authority registry")

    # Verify atlas-indicators.tsv area coverage
    with (DATA / "atlas-indicators.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            if not r["area_total_km2"]:
                errors.append(f"{r['map_key']} missing area_total_km2")

    # Verify Destination Score formula consistency
    with (DATA / "scores-v1.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            if r["state"] != "VERIFIED":
                continue
            s, b, d, v = float(r["signature"]), float(r["best_day"]), float(r["depth"]), float(r["diversity"])
            raw = 0.45 * s + 0.30 * b + 0.15 * d + 0.10 * v
            expected_raw = round(raw, 4)
            if abs(float(r["raw_total"]) - expected_raw) > 0.001:
                errors.append(f"{r['map_key']} raw_total mismatch: {r['raw_total']} vs {expected_raw}")
            expected_total = max(raw, s - 1.0) if (s >= 9.5 and b >= 9.0) else raw
            if abs(float(r["total"]) - expected_total) > 0.001:
                errors.append(f"{r['map_key']} total mismatch: {r['total']} vs {expected_total}")

    if errors:
        for e in errors:
            print(f"ERROR: {e}", file=sys.stderr)
        return 1

    print(f"OK: validated {len(manifest['files'])} files, {expected_count} destinations, all under 512 KB, zero anti-fabrication violations.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

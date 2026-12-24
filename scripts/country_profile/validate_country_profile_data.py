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

    # Verify no fake measured card percentages
    with (DATA / "essentials-core.tsv").open("r", encoding="utf-8") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            if r["card_cash_band"] != "MEASURED" and r["measured_card_pct"]:
                errors.append(f"{r['map_key']} has measured_card_pct without MEASURED band")

    if errors:
        for e in errors:
            print(f"ERROR: {e}", file=sys.stderr)
        return 1

    print(f"OK: validated {len(manifest['files'])} files, {expected_count} destinations, all under 512 KB.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

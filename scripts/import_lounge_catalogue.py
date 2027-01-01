#!/usr/bin/env python3
"""Legal, provenance-checked lounge catalogue importer for Airport Briefing v1 records.

Refuses unlicensed/closed sources (e.g., automated scrapes of Priority Pass, LoungeKey,
airportloungelist, or openlounge). Supports dry-run diff preview and idempotent merging.
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import sys
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

DENIED_HOSTS = {
    "airportloungelist.com",
    "openlounge.net",
}
ALLOWED_RIGHTS = {
    "OFFICIAL_FACT_EXTRACTION",
    "OWN_VERIFIED_FACT",
    "LICENSED_REDISTRIBUTION",
    "OPEN_LICENSE_COMPATIBLE",
}
ALLOWED_PROGRAMS = {
    "LOUNGE_KEY",
    "PRIORITY_PASS",
    "DRAGON_PASS",
    "REVOLUT_ULTRA",
    "PAY_PER_USE",
    "AIRLINE_STATUS",
    "CABIN_CLASS",
    "OTHER",
}
ALLOWED_ZONES = {"AIRSIDE", "LANDSIDE", "UNKNOWN"}


def validate_entry(row: dict[str, Any], idx: int) -> list[str]:
    errs: list[str] = []
    prefix = f"row[{idx}]"
    for req in ("airportId", "branchId", "terminal", "zone", "program", "evidenceId", "sourceUrl", "verifiedOn", "rightsBasis"):
        if not row.get(req):
            errs.append(f"{prefix}: missing required field {req}")
    if row.get("zone") and row["zone"] not in ALLOWED_ZONES:
        errs.append(f"{prefix}: invalid zone {row['zone']!r}")
    if row.get("program") and row["program"] not in ALLOWED_PROGRAMS:
        errs.append(f"{prefix}: invalid program {row['program']!r}")
    if row.get("rightsBasis") and row["rightsBasis"] not in ALLOWED_RIGHTS:
        errs.append(f"{prefix}: rightsBasis {row['rightsBasis']!r} not permitted for import")
    url = str(row.get("sourceUrl") or "")
    parsed = urlparse(url)
    if parsed.scheme != "https" or not parsed.hostname:
        errs.append(f"{prefix}: sourceUrl must be HTTPS")
    else:
        host = parsed.hostname.lower().removeprefix("www.")
        if host in DENIED_HOSTS:
            errs.append(f"{prefix}: source host {host!r} is disallowed (no commercial redistribution license)")
    if row.get("verifiedOn"):
        try:
            dt.date.fromisoformat(str(row["verifiedOn"]))
        except ValueError:
            errs.append(f"{prefix}: invalid verifiedOn date {row['verifiedOn']!r}")
    if row.get("allowPublish") not in (True, False, "true", "false"):
        errs.append(f"{prefix}: allowPublish must be explicit boolean")
    if row.get("allowOffline") not in (True, False, "true", "false"):
        errs.append(f"{prefix}: allowOffline must be explicit boolean")
    return errs


def _as_bool(v: Any) -> bool:
    return v is True or str(v).lower() == "true"


def load_input(path: Path) -> list[dict[str, Any]]:
    if path.suffix.lower() == ".json":
        data = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(data, list):
            raise ValueError("JSON input must be a list of lounge access objects")
        return data
    if path.suffix.lower() == ".csv":
        with path.open(encoding="utf-8", newline="") as f:
            return list(csv.DictReader(f))
    raise ValueError(f"Unsupported input format: {path.suffix}")


def merge_lounge_profiles(existing: list[dict[str, Any]], incoming: list[dict[str, Any]]) -> tuple[list[dict[str, Any]], dict[str, int]]:
    by_branch: dict[str, dict[str, Any]] = {
        str(item["branchId"]): dict(item) for item in existing if item.get("branchId")
    }
    stats = {"added": 0, "updated": 0, "unchanged": 0, "link_only": 0}
    for row in incoming:
        bid = str(row["branchId"])
        publish_ok = _as_bool(row["allowPublish"])
        offline_ok = _as_bool(row["allowOffline"])
        access_entry = {
            "program": row["program"],
            "variant": row.get("variant") or None,
            "verifiedOn": row["verifiedOn"],
            "validFrom": row.get("validFrom") or None,
            "validTo": row.get("validTo") or None,
            "evidenceId": row["evidenceId"],
            "sourceUrl": row["sourceUrl"],
            "linkOnly": not (publish_ok and offline_ok),
        }
        if access_entry["linkOnly"]:
            stats["link_only"] += 1
        if bid not in by_branch:
            by_branch[bid] = {
                "branchId": bid,
                "airportId": row["airportId"],
                "terminal": row["terminal"],
                "zone": row["zone"],
                "name": row.get("name") or bid,
                "programs": [access_entry],
                "evidenceIds": [row["evidenceId"]],
            }
            stats["added"] += 1
        else:
            prof = by_branch[bid]
            progs = list(prof.get("programs", []))
            key = (access_entry["program"], access_entry.get("variant"), access_entry["evidenceId"])
            matched = False
            changed = False
            for i, p in enumerate(progs):
                if (p.get("program"), p.get("variant"), p.get("evidenceId")) == key:
                    matched = True
                    if p != access_entry:
                        progs[i] = access_entry
                        changed = True
                    break
            if not matched:
                progs.append(access_entry)
                changed = True
            eids = sorted(set(prof.get("evidenceIds", [])) | {row["evidenceId"]})
            if changed or eids != prof.get("evidenceIds", []):
                prof["programs"] = progs
                prof["evidenceIds"] = eids
                stats["updated"] += 1
            else:
                stats["unchanged"] += 1
    return [by_branch[k] for k in sorted(by_branch)], stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, type=Path, help="CSV or JSON file with rights-cleared lounge facts")
    parser.add_argument("--target", required=True, type=Path, help="Target airport briefing JSON file")
    parser.add_argument("--dry-run", action="store_true", help="Print diff summary without writing target")
    args = parser.parse_args(argv)

    rows = load_input(args.input)
    all_errors: list[str] = []
    for i, row in enumerate(rows):
        all_errors.extend(validate_entry(row, i))
    if all_errors:
        for err in all_errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1

    doc = json.loads(args.target.read_text(encoding="utf-8"))
    target_aid = doc.get("airportId")
    wrong_aid = [r["branchId"] for r in rows if r.get("airportId") != target_aid]
    if wrong_aid:
        print(f"ERROR: airportId mismatch for branches {wrong_aid} (expected {target_aid})", file=sys.stderr)
        return 1

    merged, stats = merge_lounge_profiles(doc.get("loungeProfiles") or [], rows)
    print(f"Lounge import summary for {doc.get('iata')}: {json.dumps(stats)}")
    if not args.dry_run:
        doc["loungeProfiles"] = merged
        args.target.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"Updated {args.target}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

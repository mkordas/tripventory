#!/usr/bin/env python3
"""Build ratings/airport-pool.tsv from a saved GET /api/v1/airports/snapshot JSON body (TV-1045)."""
from __future__ import annotations

import argparse
import json
import re
from datetime import date
from pathlib import Path

POOL_TIERS = frozenset({"RARE", "EPIC", "LEGENDARY", "MYTHIC"})
TIER_RANK = {"MYTHIC": 0, "LEGENDARY": 1, "EPIC": 2, "RARE": 3}
HEADER = ["iata", "name", "country", "passengers", "rarity_tier", "aviation_traits", "vaulted"]
HEADER_LINE = "# Airport rating pool from AirportRarity v2 (TV-1045). Snapshot export; not hand-edited.\n"


def _traits(airport: dict) -> list[str]:
    traits = airport.get("aviationTraits") or []
    return sorted(traits) if isinstance(traits, list) else []


def pool_rows(snapshot: dict) -> list[dict[str, str]]:
    rows: list[dict[str, str]] = []
    seen_iata: set[str] = set()
    for airport in snapshot.get("airports") or []:
        tier = airport.get("rarityTier")
        if tier not in POOL_TIERS:
            continue
        if airport.get("isVaulted"):
            continue
        if airport.get("lifecycleStatus") != "ACTIVE":
            continue
        traits = _traits(airport)
        if not traits:
            continue
        iata = airport.get("iataCode")
        if not isinstance(iata, str) or not re.fullmatch(r"[A-Z]{3}", iata):
            raise ValueError(f"expected a canonical three-letter airport IATA code: {iata!r}")
        if iata in seen_iata:
            raise ValueError(f"duplicate eligible airport IATA code: {iata}")
        seen_iata.add(iata)
        pax = airport.get("annualPassengers")
        rows.append({
            "iata": iata,
            "name": airport["name"],
            "country": airport.get("countryName") or "",
            "passengers": "" if pax is None else str(pax),
            "rarity_tier": tier,
            "aviation_traits": ",".join(traits),
            "vaulted": "0",
        })
    rows.sort(key=lambda r: (
        TIER_RANK[r["rarity_tier"]],
        -len(r["aviation_traits"].split(",")) if r["aviation_traits"] else 0,
        r["iata"],
    ))
    return rows


def render_tsv(rows: list[dict[str, str]], *, exported_on: date | None = None) -> str:
    when = exported_on or date.today()
    lines = [
        HEADER_LINE.rstrip(),
        f"# Exported on {when.isoformat()}.",
        "\t".join(HEADER),
    ]
    for row in rows:
        fields = [row[col] for col in HEADER]
        if any(c in value for value in fields for c in "\t\r\n"):
            raise ValueError(f"airport {row['iata']!r} contains a tab or line break")
        lines.append("\t".join(fields))
    return "\n".join(lines) + "\n"


def load_snapshot(path: Path) -> dict:
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict) or not isinstance(data.get("airports"), list):
        raise ValueError("snapshot root must be an object with an airports array")
    if any(not isinstance(airport, dict) for airport in data["airports"]):
        raise ValueError("snapshot airports must be objects")
    return data


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, required=True, help="Path to airports/snapshot JSON")
    parser.add_argument(
        "-o", "--output", type=Path,
        default=Path(__file__).resolve().parent / "ratings" / "airport-pool.tsv",
    )
    parser.add_argument("--date", type=date.fromisoformat, default=None, help="Header date (ISO)")
    args = parser.parse_args()
    text = render_tsv(pool_rows(load_snapshot(args.snapshot)), exported_on=args.date)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
#!/usr/bin/env python3
"""Build airport-pool.tsv from a saved GET /api/v1/airports/snapshot JSON body (TV-1045)."""
from __future__ import annotations

import argparse
import hashlib
import json
import re
from datetime import date
from pathlib import Path
from tempfile import TemporaryDirectory

POOL_TIERS = frozenset({"RARE", "EPIC", "LEGENDARY", "MYTHIC"})
ESTIMATED_REASONS = frozenset({
    "ESTIMATED_PASSENGER_BASE", "ESTIMATED_HUB_CAPPED",
    "ESTIMATED_EXTREMITY_PROMOTED", "ESTIMATED_HUB_CAPPED_EXTREMITY_PROMOTED",
})
TIER_RANK = {"MYTHIC": 0, "LEGENDARY": 1, "EPIC": 2, "RARE": 3}
HEADER = ["iata", "name", "country", "passengers", "rarity_tier", "aviation_traits", "vaulted"]
HEADER_LINE = "# Airport rating pool from AirportRarity v2 (TV-1045). Snapshot export; not hand-edited.\n"
OUTPUT = Path(__file__).resolve().parent / "ratings" / "airport-pool.tsv"


def validate_entry(airport: dict) -> None:
    if not isinstance(airport.get("iataCode"), str) or not airport["iataCode"].strip():
        raise ValueError("expected a three-letter airport IATA code")
    for key in ("name", "lifecycleStatus"):
        if not isinstance(airport.get(key), str) or not airport[key].strip():
            raise ValueError(f"missing or invalid {key}")
    if not isinstance(airport.get("isVaulted"), bool):
        raise ValueError("missing or invalid isVaulted")
    traits = airport.get("aviationTraits")
    if (not isinstance(traits, list)
            or any(not isinstance(t, str) or not re.fullmatch(r"[A-Z_]+", t) for t in traits)
            or len(set(traits)) != len(traits)):
        raise ValueError("missing or invalid aviationTraits")
    # Jackson omits nullable fields, including rarityTier for unrated airports.
    if airport.get("rarityTier") not in (None, "COMMON", "UNCOMMON", *POOL_TIERS):
        raise ValueError("unknown rarityTier")
    reason = airport.get("rarityExplanation")
    if reason is not None and not isinstance(reason, str):
        raise ValueError("invalid rarityExplanation")
    estimated = reason in ESTIMATED_REASONS
    if airport.get("rarityTier") is None and (estimated or reason in {
        "PASSENGER_BASE", "HUB_CAPPED", "EXTREMITY_PROMOTED", "HUB_CAPPED_EXTREMITY_PROMOTED",
    }):
        raise ValueError("missing rarityTier for ranked airport")
    pax = airport.get("annualPassengers")
    if estimated and pax is not None:
        raise ValueError("estimated airport cannot also claim annualPassengers")
    if (airport.get("rarityTier") in POOL_TIERS and airport["lifecycleStatus"] == "ACTIVE"
            and not estimated and not pax):
        raise ValueError("missing annualPassengers for ranked active airport")
    if pax is not None and (type(pax) is not int or pax < 0):
        raise ValueError("invalid annualPassengers")
    if airport.get("countryName") is not None and not isinstance(airport["countryName"], str):
        raise ValueError("invalid countryName")


def pool_rows(snapshot: dict) -> list[dict[str, str]]:
    rows: list[dict[str, str]] = []
    seen_iata: set[str] = set()
    for airport in snapshot["airports"]:
        validate_entry(airport)
        tier = airport.get("rarityTier")
        if tier not in POOL_TIERS:
            continue
        # The pool's passengers column represents an observed total, not a boarding-derived estimate.
        # An estimated tier remains valid in the app, but cannot nominate an airport through this export.
        if airport.get("rarityExplanation") in ESTIMATED_REASONS:
            continue
        if airport.get("isVaulted"):
            continue
        if airport.get("lifecycleStatus") != "ACTIVE":
            continue
        traits = sorted(airport["aviationTraits"])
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


def render_tsv(rows: list[dict[str, str]], *, exported_on: date | None = None, provenance: str = "") -> str:
    when = exported_on or date.today()
    lines = [
        (HEADER_LINE + provenance).rstrip(),
        f"# Exported on {when.isoformat()}.",
        "\t".join(HEADER),
    ]
    for row in rows:
        fields = [row[col] for col in HEADER]
        if any(c in value for value in fields for c in "\t\r\n"):
            raise ValueError(f"airport {row['iata']!r} contains a tab or line break")
        lines.append("\t".join(fields))
    return "\n".join(lines) + "\n"


def parse_snapshot(raw: bytes) -> dict:
    data = json.loads(raw.decode("utf-8"))
    if not isinstance(data, dict) or not isinstance(data.get("airports"), list):
        raise ValueError("snapshot root must be an object with an airports array")
    if any(not isinstance(airport, dict) for airport in data["airports"]):
        raise ValueError("snapshot airports must be objects")
    if not isinstance(data.get("version"), str) or not re.fullmatch(r"[a-zA-Z0-9._-]+", data["version"]):
        raise ValueError("missing or invalid snapshot version")
    return data


def export(snapshot: Path, output: Path, exported_on: date | None = None) -> None:
    if snapshot.resolve() == output.resolve():
        raise ValueError("snapshot and output must be different files")
    raw = snapshot.read_bytes()
    data = parse_snapshot(raw)
    rows = pool_rows(data)
    if not rows:
        raise ValueError("empty airport pool; check the catalogue import and snapshot format")
    provenance = (f"# Snapshot {data['version']} ({len(data['airports'])} airports), "
                  f"SHA-256 {hashlib.sha256(raw).hexdigest()}\n")
    text = render_tsv(rows, exported_on=exported_on, provenance=provenance)
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as temp:
        pending = Path(temp) / output.name
        pending.write_bytes(text.encode("utf-8"))
        pending.replace(output)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, required=True, help="Path to airports/snapshot JSON")
    parser.add_argument(
        "-o", "--output", type=Path,
        default=OUTPUT,
    )
    parser.add_argument("--date", type=date.fromisoformat, default=None, help="Header date (ISO)")
    args = parser.parse_args()
    export(args.snapshot, args.output, args.date)


if __name__ == "__main__":
    main()

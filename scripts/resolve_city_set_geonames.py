#!/usr/bin/env python3
"""Resolve world-set city rows against the pinned GeoNames cities500 snapshot (geonamescache 3.0.2).

Used by TV-1015 and follow-on top-cities shards. Does not contact upstream GeoNames at runtime;
downloads the pinned wheel when generating data (same pin as scripts/lib/geonames-offline.sh).
"""
from __future__ import annotations

import argparse
import csv
import glob
import hashlib
import json
import re
import subprocess
import sys
import tempfile
import unicodedata
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"
CAPITALS = CAT / "sets/world-capitals.tsv"
REVIEW = CAT / "sets/city-identity-review.tsv"

GEONAMESCACHE_VERSION = "3.0.2"
GEONAMESCACHE_SHA256 = "b830e8942f2d58c7e68782dcf4dff2ffe8c4104a35ee881ed1ad4023cefcdba4"
SNAPSHOT_NOTE = "geonamescache cities500.json, snapshot 2020-02-02 (CC BY 4.0 GeoNames)"


def fold(value: str) -> str:
    normalized = unicodedata.normalize("NFKD", value)
    stripped = "".join(ch for ch in normalized if not unicodedata.combining(ch))
    return stripped.casefold()


def norm_capital(value: str) -> str:
    return re.sub(r"\s*,\s*", " ", value.strip())


def load_pinned_cities() -> tuple[dict[str, dict], dict[str, dict]]:
    tmp = tempfile.mkdtemp()
    subprocess.run(
        [sys.executable, "-m", "pip", "download", f"geonamescache=={GEONAMESCACHE_VERSION}", "--no-deps", "-q", "-d", tmp],
        check=True,
    )
    wheel = glob.glob(f"{tmp}/geonamescache-*.whl")[0]
    digest = hashlib.sha256(Path(wheel).read_bytes()).hexdigest()
    if digest != GEONAMESCACHE_SHA256:
        raise SystemExit(f"geonamescache checksum mismatch: {digest}")
    with zipfile.ZipFile(wheel) as archive:
        cities = json.loads(archive.read("geonamescache/data/cities500.json"))
        countries = json.loads(archive.read("geonamescache/data/countries.json"))
    return cities, countries


def candidates_for_capital(country_code: str, capital: str, by_country: dict[str, list[dict]]) -> list[dict]:
    target = fold(norm_capital(capital))
    target_raw = fold(capital)
    matches: list[dict] = []
    for city in by_country.get(country_code, []):
        primary = fold(city["name"])
        alternates = [fold(alt) for alt in city.get("alternatenames") or [] if alt]
        if primary == target or target in alternates or target_raw in alternates:
            matches.append(city)
            continue
        if "washington" in target and primary == "washington":
            if any("d.c" in alt or "district of columbia" in alt for alt in alternates):
                matches.append(city)
    if len(matches) > 1:
        primary_hits = [city for city in matches if fold(city["name"]) == target or fold(city["name"]) == fold(capital.split(",")[0])]
        if primary_hits:
            matches = primary_hits
    return matches


def choose_candidate(matches: list[dict], existing_pin: int | None = None) -> tuple[dict | None, str, list[int]]:
    by_id = {row["geonameid"]: row for row in matches}
    ids = sorted(by_id)
    if existing_pin is not None and existing_pin not in by_id:
        return None, "pin_missing", ids
    if not ids:
        return None, "unmatched", ids
    if len(ids) == 1:
        return by_id[ids[0]], "resolved", ids
    # Population is not a national-capital identity. Preserve only a pinned
    # candidate that still matches the country/name criteria.
    if existing_pin is not None:
        return by_id[existing_pin], "pinned_candidate", ids
    return None, "ambiguous", ids


def read_capital_rows(path: Path) -> list[tuple[str, str, int | None]]:
    rows: list[tuple[str, str, int | None]] = []
    lines = (
        (number, line)
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1)
        if line.strip() and not line.startswith("#")
    )
    _, header = next(lines, (0, ""))
    if header not in {"iso3\tcapital", "iso3\tcapital\tgeoname_id"}:
        raise ValueError(f"{path}: invalid national capitals header")
    width = header.count("\t") + 1
    for number, line in lines:
        parts = line.split("\t")
        if len(parts) != width:
            raise ValueError(f"{path}:{number}: expected {width} columns")
        pin = parts[2].strip() if width == 3 else None
        if pin is not None and not re.fullmatch(r"[1-9][0-9]*", pin):
            raise ValueError(f"{path}:{number}: invalid pinned GeoNames id")
        rows.append((parts[0].strip(), parts[1].strip(), int(pin) if pin is not None else None))
    return rows


def write_capitals(path: Path, resolved: list[tuple[str, str, str]]) -> None:
    header = "# World Capitals set (TV-231, OD-11). One national capital per row: ISO 3166-1 alpha-3 country code, then the English capital name.\n"
    body = "\n".join(f"{iso3}\t{name}\t{gid}" for iso3, name, gid in resolved)
    existing = path.read_text(encoding="utf-8")
    comment_lines = [line for line in existing.splitlines() if line.startswith("#")]
    path.write_text("\n".join(comment_lines) + "\niso3\tcapital\tgeoname_id\n" + body + "\n", encoding="utf-8")


def write_review(path: Path, review_rows: list[dict[str, str]]) -> None:
    fields = ["iso3", "capital", "status", "chosen_geoname_id", "candidate_geoname_ids", "rule", "snapshot"]
    with path.open("w", encoding="utf-8", newline="") as handle:
        handle.write(
            "# Rows that needed disambiguation or manual confirmation (TV-1015). Tab-separated UTF-8.\n"
        )
        writer = csv.DictWriter(handle, fieldnames=fields, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(review_rows)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--capitals-only", action="store_true", default=True)
    args = parser.parse_args()

    cities, countries = load_pinned_cities()
    iso3_to_iso2 = {row["iso3"]: row["iso"] for row in countries.values()}
    by_country: dict[str, list[dict]] = {}
    for city in cities.values():
        by_country.setdefault(city["countrycode"], []).append(city)

    capital_rows = read_capital_rows(CAPITALS)
    resolved: list[tuple[str, str, str]] = []
    review: list[dict[str, str]] = []

    for iso3, capital, existing_pin in capital_rows:
        iso2 = iso3_to_iso2.get(iso3)
        if not iso2:
            review.append(
                {
                    "iso3": iso3,
                    "capital": capital,
                    "status": "unmatched",
                    "chosen_geoname_id": "",
                    "candidate_geoname_ids": "",
                    "rule": "unknown_iso3",
                    "snapshot": SNAPSHOT_NOTE,
                }
            )
            continue
        matches = candidates_for_capital(iso2, capital, by_country)
        chosen, status, candidate_ids = choose_candidate(matches, existing_pin)
        if chosen is None:
            review.append(
                {
                    "iso3": iso3,
                    "capital": capital,
                    "status": status,
                    "chosen_geoname_id": "",
                    "candidate_geoname_ids": "|".join(str(i) for i in candidate_ids),
                    "rule": "no_deterministic_choice",
                    "snapshot": SNAPSHOT_NOTE,
                }
            )
            raise SystemExit(f"Could not resolve {iso3} {capital}: {status} candidates={candidate_ids}")
        resolved.append((iso3, capital, str(chosen["geonameid"])))
        if status != "resolved":
            review.append(
                {
                    "iso3": iso3,
                    "capital": capital,
                    "status": status,
                    "chosen_geoname_id": str(chosen["geonameid"]),
                    "candidate_geoname_ids": "|".join(str(i) for i in candidate_ids),
                    "rule": "committed_pin_present_in_candidate_set",
                    "snapshot": SNAPSHOT_NOTE,
                }
            )

    if len(resolved) != 195:
        raise SystemExit(f"Expected 195 capitals, got {len(resolved)}")
    write_capitals(CAPITALS, resolved)
    write_review(REVIEW, review)
    print(f"Resolved {len(resolved)} capitals; {len(review)} review rows logged at {REVIEW}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

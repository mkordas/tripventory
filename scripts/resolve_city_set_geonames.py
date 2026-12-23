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
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"
CAPITALS = CAT / "sets/world-capitals.tsv"
TOP_CITIES = CAT / "sets/top-cities.tsv"
REVIEW = CAT / "sets/city-identity-review.tsv"

GEONAMESCACHE_VERSION = "3.0.2"
GEONAMESCACHE_SHA256 = "b830e8942f2d58c7e68782dcf4dff2ffe8c4104a35ee881ed1ad4023cefcdba4"
GEONAMESCACHE_PYPI_JSON = f"https://pypi.org/pypi/geonamescache/{GEONAMESCACHE_VERSION}/json"
SNAPSHOT_NOTE = "geonamescache cities500.json, snapshot 2020-02-02 (CC BY 4.0 GeoNames)"


def fold(value: str) -> str:
    normalized = unicodedata.normalize("NFKD", value)
    stripped = "".join(ch for ch in normalized if not unicodedata.combining(ch))
    return stripped.casefold()


def norm_capital(value: str) -> str:
    return re.sub(r"\s*,\s*", " ", value.strip())


def load_pinned_cities() -> tuple[dict[str, dict], dict[str, dict]]:
    with tempfile.TemporaryDirectory() as tmp:
        wheel = glob.glob(f"{tmp}/geonamescache-*.whl")
        if not wheel:
            try:
                subprocess.run(
                    [sys.executable, "-m", "pip", "download", f"geonamescache=={GEONAMESCACHE_VERSION}", "--no-deps", "-q", "-d", tmp],
                    check=True,
                )
            except subprocess.CalledProcessError:
                pass
            wheel = glob.glob(f"{tmp}/geonamescache-*.whl")
        if not wheel:
            metadata = json.loads(urllib.request.urlopen(GEONAMESCACHE_PYPI_JSON).read())
            candidate = next(
                file for file in metadata["urls"]
                if file["filename"].endswith(".whl") and file["digests"]["sha256"] == GEONAMESCACHE_SHA256
            )
            target = Path(tmp) / candidate["filename"]
            urllib.request.urlretrieve(candidate["url"], target)
            wheel = [str(target)]
        digest = hashlib.sha256(Path(wheel[0]).read_bytes()).hexdigest()
        if digest != GEONAMESCACHE_SHA256:
            raise SystemExit(f"geonamescache checksum mismatch: {digest}")
        with zipfile.ZipFile(wheel[0]) as archive:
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


def read_city_rows(path: Path, headers: set[str], label: str, allow_pending: bool = False) -> list[tuple[str, str, int | None]]:
    rows: list[tuple[str, str, int | None]] = []
    lines = (
        (number, line)
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1)
        if line.strip() and not line.startswith("#")
    )
    _, header = next(lines, (0, ""))
    if header not in headers:
        raise ValueError(f"{path}: invalid {label} header")
    width = header.count("\t") + 1
    for number, line in lines:
        parts = line.split("\t")
        if len(parts) != width:
            raise ValueError(f"{path}:{number}: expected {width} columns")
        pin = parts[2].strip() if width == 3 else None
        if pin == "PENDING" and allow_pending:
            pin = ""
        if pin and not re.fullmatch(r"[1-9][0-9]*", pin):
            raise ValueError(f"{path}:{number}: invalid pinned GeoNames id")
        rows.append((parts[0].strip(), parts[1].strip(), int(pin) if pin else None))
    return rows


def read_capital_rows(path: Path) -> list[tuple[str, str, int | None]]:
    return read_city_rows(path, {"iso3\tcapital", "iso3\tcapital\tgeoname_id"}, "national capitals")


def read_top_city_rows(path: Path) -> list[tuple[str, str, int | None]]:
    return read_city_rows(path, {"iso3\tcity", "iso3\tcity\tgeoname_id"}, "top cities", allow_pending=True)


def write_capitals(path: Path, resolved: list[tuple[str, str, str]]) -> None:
    body = "\n".join(f"{iso3}\t{name}\t{gid}" for iso3, name, gid in resolved)
    existing = path.read_text(encoding="utf-8")
    comment_lines = [line for line in existing.splitlines() if line.startswith("#")]
    path.write_text("\n".join(comment_lines) + "\niso3\tcapital\tgeoname_id\n" + body + "\n", encoding="utf-8")


def write_top_cities(path: Path, rows: list[tuple[str, str, str]]) -> None:
    body = "\n".join(f"{iso3}\t{name}\t{gid or 'PENDING'}" for iso3, name, gid in rows)
    existing = path.read_text(encoding="utf-8")
    comment_lines = [line for line in existing.splitlines() if line.startswith("#")]
    path.write_text("\n".join(comment_lines) + "\niso3\tcity\tgeoname_id\n" + body + "\n", encoding="utf-8")


def read_review_rows(path: Path) -> list[dict[str, str]]:
    if not path.exists():
        return []
    with path.open(encoding="utf-8", newline="") as handle:
        lines = [line for line in handle if line and not line.startswith("#")]
        return list(csv.DictReader(lines, delimiter="\t"))


def write_review(path: Path, review_rows: list[dict[str, str]]) -> None:
    fields = ["iso3", "capital", "status", "chosen_geoname_id", "candidate_geoname_ids", "rule", "snapshot"]
    with path.open("w", encoding="utf-8", newline="") as handle:
        handle.write(
            "# Rows that needed disambiguation or manual confirmation (TV-1015+). Tab-separated UTF-8.\n"
        )
        writer = csv.DictWriter(handle, fieldnames=fields, delimiter="\t", lineterminator="\n")
        writer.writeheader()
        writer.writerows(review_rows)


def merge_review(
    existing: list[dict[str, str]], replacement: list[dict[str, str]], identities: set[tuple[str, str]]
) -> list[dict[str, str]]:
    return [row for row in existing if (row["iso3"], row["capital"]) not in identities] + replacement


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--capitals-only", action="store_true", default=True)
    parser.add_argument("--top-cities", nargs=2, type=int, metavar=("START", "END"))
    args = parser.parse_args()
    is_top_cities = args.top_cities is not None
    if is_top_cities and (args.top_cities[0] < 1 or args.top_cities[0] > args.top_cities[1]):
        raise SystemExit("Invalid top-city range")

    cities, countries = load_pinned_cities()
    iso3_to_iso2 = {row["iso3"]: row["iso"] for row in countries.values()}
    by_country: dict[str, list[dict]] = {}
    for city in cities.values():
        by_country.setdefault(city["countrycode"], []).append(city)

    capital_rows = (
        read_top_city_rows(TOP_CITIES)[args.top_cities[0] - 1:args.top_cities[1]]
        if is_top_cities
        else read_capital_rows(CAPITALS)
    )
    capital_pins = {
        (iso3, name): pin
        for iso3, name, pin in read_capital_rows(CAPITALS)
        if pin is not None
    }
    resolved: list[tuple[str, str, str]] = []
    chosen_by_index: dict[int, str] = {}
    review: list[dict[str, str]] = []

    for row_index, (iso3, capital, existing_pin) in enumerate(capital_rows):
        if is_top_cities:
            existing_pin = existing_pin or capital_pins.get((iso3, capital))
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
            chosen_by_index[row_index] = ""
            continue
        matches = candidates_for_capital(iso2, capital, by_country)
        chosen, status, candidate_ids = choose_candidate(matches, existing_pin)
        if chosen is None and is_top_cities:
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
            chosen_by_index[row_index] = ""
            continue
        if chosen is None:
            raise SystemExit(f"Could not resolve {iso3} {capital}: {status} candidates={candidate_ids}")
        chosen_by_index[row_index] = str(chosen["geonameid"])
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

    if is_top_cities:
        if len(capital_rows) != args.top_cities[1] - args.top_cities[0] + 1:
            raise SystemExit(f"Top-city range {args.top_cities[0]}-{args.top_cities[1]} is out of bounds")
        all_top_rows = read_top_city_rows(TOP_CITIES)
        output_rows = all_top_rows.copy()
        for row_index, (iso3, name, _) in enumerate(capital_rows):
            output_offset = row_index + args.top_cities[0] - 1
            output_rows[output_offset] = (iso3, name, chosen_by_index[row_index])
        write_top_cities(TOP_CITIES, output_rows)
    elif len(resolved) != 195:
        raise SystemExit(f"Expected 195 capitals, got {len(resolved)}")
    else:
        write_capitals(CAPITALS, resolved)

    identities = {(iso3, name) for iso3, name, _ in capital_rows}
    write_review(REVIEW, merge_review(read_review_rows(REVIEW), review, identities))
    label = f"top cities {args.top_cities[0]}-{args.top_cities[1]}" if is_top_cities else "capitals"
    print(f"Resolved {len(resolved)} {label}; {len(review)} new review rows logged at {REVIEW}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Generate a read-only Experience Intelligence research candidate worksheet."""

from __future__ import annotations

import argparse
import csv
import json
import math
import os
import tempfile
import re
import sys
from collections import Counter
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit


ROOT = Path(__file__).resolve().parents[1]
CAT = ROOT / "backend/src/main/resources/catalogue"

SIGHT_HEADER = {"slug", "rank", "category", "countries", "latitude", "longitude"}
UNESCO_SITES_HEADER = [
    "unesco_ref", "wikidata_id", "latitude", "longitude", "country_codes", "city_geonames_id", "component_count",
]
UNESCO_KINDS_HEADER = ["unesco_ref", "unesco_kind"]
UNESCO_MAP_HEADER = {"slug", "unesco_ref"}
IDENTITIES_HEADER = ["place_key", "geo_entity_id"]
WORKSHEET_HEADER = [
    "place_key", "source", "unesco_ref", "wikidata_id", "category", "unesco_kind", "continent",
    "country_codes", "latitude", "longitude", "official_website", "primary_source_url",
    "primary_source_missing", "unesco_property_url", "continent_gap", "category_gap", "priority", "rank",
]


class BootstrapError(Exception):
    pass


@dataclass(frozen=True)
class Candidate:
    place_key: str
    source: str
    unesco_ref: str
    wikidata_id: str
    category: str
    unesco_kind: str
    continents: tuple[str, ...]
    countries: tuple[str, ...]
    latitude: str
    longitude: str
    rank: int
    official_website: str = ""
    primary_source_url: str = ""
    primary_source_missing: str = "YES"
    unesco_property_url: str = ""
    continent_gap: Fraction = Fraction(0)
    category_gap: Fraction = Fraction(0)
    priority: Fraction = Fraction(0)

    @property
    def sort_key(self) -> tuple[Fraction, Fraction, int, str]:
        return (-self.priority, self.rank, self.place_key)


def read_tsv(path: Path, expected_header: list[str] | set[str]) -> list[dict[str, str]]:
    lines = [line for line in path.read_text(encoding="utf-8-sig").splitlines() if line and not line.startswith("#")]
    if not lines:
        raise BootstrapError(f"{path.name}: empty TSV")
    reader = csv.DictReader(lines, delimiter="\t", quoting=csv.QUOTE_NONE)
    if not reader.fieldnames or len(set(reader.fieldnames)) != len(reader.fieldnames):
        raise BootstrapError(f"{path.name}: missing header")
    if isinstance(expected_header, set):
        if not expected_header.issubset(reader.fieldnames):
            raise BootstrapError(f"{path.name}: missing expected columns")
    elif reader.fieldnames != expected_header:
        raise BootstrapError(f"{path.name}: header mismatch")
    rows = list(reader)
    width = len(reader.fieldnames)
    for index, row in enumerate(rows, start=2):
        if None in row or len(row) != width or any(value is None for value in row.values()):
            raise BootstrapError(f"{path.name}:{index}: expected {width} columns")
    return rows


def split_countries(raw: str) -> tuple[str, ...]:
    return tuple(code.strip().upper() for code in re.split(r"[|,]", raw) if code.strip())


def load_continents(catalogue_root: Path) -> dict[str, str]:
    iso_path = catalogue_root / "iso-territories.json"
    m49_path = catalogue_root / "continents-m49.json"
    if not iso_path.is_file() or not m49_path.is_file():
        return {}
    try:
        iso_data = json.loads(iso_path.read_text(encoding="utf-8"))
        m49_data = json.loads(m49_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise BootstrapError(f"invalid continent index: {exc}") from exc

    def continent(region: str, subregion: str) -> str | None:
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

    alpha3_to_continent = {
        entry.get("isoAlpha3", "").upper(): continent(entry.get("m49Region", ""), entry.get("m49Subregion", ""))
        for entry in m49_data.get("territories", [])
    }
    result: dict[str, str] = {}
    for entry in iso_data.get("territories", []):
        alpha2 = entry.get("isoAlpha2", "").upper()
        alpha3 = entry.get("isoAlpha3", "").upper()
        mapped = alpha3_to_continent.get(alpha3)
        if alpha2 and mapped:
            result[alpha2] = mapped
        if alpha3 and mapped:
            result[alpha3] = mapped
    return result


def _statement_values(statements: list[dict[str, Any]], property_id: str) -> list[Any]:
    ranked: list[tuple[str, Any]] = []
    for statement in statements:
        if not isinstance(statement, dict) or statement.get("rank") == "deprecated":
            continue
        snak = statement.get("mainsnak", {})
        if snak.get("property") != property_id:
            continue
        value = snak.get("datavalue", {}).get("value")
        if value is not None:
            ranked.append((statement.get("rank", "normal"), value))
    preferred = [value for rank, value in ranked if rank == "preferred"]
    return preferred or [value for _, value in ranked]


def _coordinate_pair(lat: Any, lon: Any) -> tuple[str, str] | None:
    if isinstance(lat, bool) or isinstance(lon, bool):
        return None
    try:
        a, b = float(lat), float(lon)
    except (TypeError, ValueError, OverflowError):
        return None
    if not math.isfinite(a) or not math.isfinite(b) or not -90 <= a <= 90 or not -180 <= b <= 180:
        return None
    return str(lat), str(lon)


def _first_coordinate(values: list[Any]) -> tuple[str, str] | None:
    pairs: set[tuple[float, float]] = set()
    for value in values:
        if not isinstance(value, dict) or value.get("globe") not in (
            "http://www.wikidata.org/entity/Q2", "https://www.wikidata.org/entity/Q2"
        ):
            continue
        pair = _coordinate_pair(value.get("latitude"), value.get("longitude"))
        if pair:
            pairs.add((float(pair[0]), float(pair[1])))
    if len(pairs) != 1:
        return None
    a, b = next(iter(pairs))
    return str(a), str(b)


def _valid_website(value: Any) -> bool:
    if not isinstance(value, str) or any(c.isspace() or ord(c) < 32 or ord(c) == 127 or c in '|"' for c in value):
        return False
    try:
        url = urlsplit(value)
        return url.scheme == "https" and bool(url.hostname) and url.username is None and url.password is None
    except ValueError:
        return False


def load_wikidata(paths: list[Path]) -> dict[str, dict[str, str]]:
    entities: dict[str, dict[str, str]] = {}
    for path in paths:
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise BootstrapError(f"{path.name}: invalid Wikidata JSON: {exc}") from exc
        if isinstance(data, dict):
            raw_entities = data.get("entities", data)
        elif isinstance(data, list):
            raw_entities = data
        else:
            raise BootstrapError(f"{path.name}: expected a JSON object or entity array")
        if not isinstance(raw_entities, (dict, list)):
            raise BootstrapError(f"{path.name}: entities must be an object or array")
        if isinstance(raw_entities, dict):
            iterator: list[tuple[str | None, dict[str, Any]]] = list(raw_entities.items())
        else:
            iterator = [(None, entity) for entity in raw_entities]
        for entity_id, entity in iterator:
            if not isinstance(entity, dict):
                raise BootstrapError(f"{path.name}: non-object Wikidata entity")
            if entity_id and entity.get("id") and entity_id != entity["id"]:
                raise BootstrapError(f"{path.name}: inconsistent Wikidata entity ID")
            qid = entity_id or entity.get("id") or ""
            if not re.fullmatch(r"Q[1-9][0-9]*", qid):
                continue
            claims = entity.get("claims", {})
            if not isinstance(claims, dict):
                continue
            websites = [
                value for value in _statement_values(claims.get("P856", []), "P856")
                if _valid_website(value)
            ]
            coordinate = _first_coordinate(_statement_values(claims.get("P625", []), "P625"))
            candidate = {"official_website": "|".join(sorted(set(websites))), "latitude": "", "longitude": ""}
            if coordinate:
                candidate["latitude"], candidate["longitude"] = coordinate
            if qid in entities and entities[qid] != candidate:
                raise BootstrapError(f"{path.name}: conflicting pinned metadata for {qid}")
            entities[qid] = candidate
    return entities


def _unesco_url(ref: str) -> str:
    return f"https://whc.unesco.org/en/list/{ref}/" if ref else ""


def _format_gap(value: Fraction) -> str:
    return f"{value.numerator / value.denominator:.3f}"


def build_candidates(
    catalogue_root: Path,
    wikidata: dict[str, dict[str, str]],
) -> tuple[list[Candidate], dict[str, Candidate]]:
    sets_root = catalogue_root / "sets"
    if not sets_root.is_dir():
        raise BootstrapError("catalogue root has no sets directory")

    unesco_rows = read_tsv(sets_root / "unesco-sites.tsv", UNESCO_SITES_HEADER)
    unesco_by_ref = {row["unesco_ref"]: row for row in unesco_rows}
    if len(unesco_by_ref) != len(unesco_rows):
        raise BootstrapError("unesco-sites.tsv contains duplicate UNESCO references")

    unesco_kinds = {
        row["unesco_ref"]: row["unesco_kind"]
        for row in read_tsv(sets_root / "unesco-kinds.tsv", UNESCO_KINDS_HEADER)
    }
    mapping_rows = read_tsv(sets_root / "unesco-curated-map.tsv", UNESCO_MAP_HEADER)
    curated_by_ref = {row["unesco_ref"]: row["slug"] for row in mapping_rows}
    if len(curated_by_ref) != len(mapping_rows) or len(set(curated_by_ref.values())) != len(mapping_rows):
        raise BootstrapError("unesco-curated-map.tsv contains duplicate property or curated identities")
    if not set(curated_by_ref) <= set(unesco_by_ref):
        raise BootstrapError("unesco-curated-map.tsv references an unknown property")
    continents_by_country = load_continents(catalogue_root)

    population: dict[str, Candidate] = {}
    sight_files = sorted(path for path in sets_root.glob("*.tsv") if not path.name.startswith("unesco-"))
    sight_files.append(catalogue_root / "standalone-sights.tsv")
    for path in sight_files:
        if not path.is_file():
            continue
        lines = [line for line in path.read_text(encoding="utf-8-sig").splitlines() if line and not line.startswith("#")]
        if not lines:
            continue
        reader = csv.DictReader(lines, delimiter="\t", quoting=csv.QUOTE_NONE)
        if not reader.fieldnames or not SIGHT_HEADER.issubset(reader.fieldnames):
            continue
        for row in reader:
            slug = row.get("slug") or ""
            if not slug:
                continue
            place_key = f"curated:{slug}"
            if place_key in population:
                continue
            rank = int(row["rank"]) if (row.get("rank") or "").isdigit() else 1_000_000
            countries = split_countries(row.get("countries") or "")
            population[place_key] = Candidate(
                place_key=place_key,
                source="CURATED",
                unesco_ref="",
                wikidata_id=row.get("wikidata_id", ""),
                category=row.get("category") or "UNKNOWN",
                unesco_kind="",
                continents=tuple(sorted({continents_by_country[code] for code in countries if code in continents_by_country})),
                countries=countries,
                latitude=row.get("latitude") or "",
                longitude=row.get("longitude") or "",
                rank=rank,
            )

    if any(f"curated:{slug}" not in population for slug in curated_by_ref.values()):
        raise BootstrapError("unesco-curated-map.tsv references an unknown curated attraction")

    for ref, row in unesco_by_ref.items():
        slug = curated_by_ref.get(ref)
        place_key = f"curated:{slug}" if slug else f"unesco:{ref}"
        if place_key in population:
            candidate = population[place_key]
            population[place_key] = Candidate(
                place_key=candidate.place_key,
                source="CURATED_UNESCO",
                unesco_ref=ref,
                wikidata_id=candidate.wikidata_id,  # Property-level QID may describe a wider area.
                category=candidate.category,
                unesco_kind=unesco_kinds.get(ref, ""),
                continents=candidate.continents or tuple(sorted({
                    continents_by_country[code]
                    for code in split_countries(row.get("country_codes") or "")
                    if code in continents_by_country
                })),
                countries=candidate.countries,
                latitude=candidate.latitude,
                longitude=candidate.longitude,
                rank=candidate.rank,
            )
        else:
            countries = split_countries(row.get("country_codes") or "")
            population[place_key] = Candidate(
                place_key=place_key,
                source="UNESCO",
                unesco_ref=ref,
                wikidata_id=row.get("wikidata_id") or "",
                category="LANDMARK",
                unesco_kind=unesco_kinds.get(ref, ""),
                continents=tuple(sorted({continents_by_country[code] for code in countries if code in continents_by_country})),
                countries=countries,
                latitude=row.get("latitude") or "",
                longitude=row.get("longitude") or "",
                rank=1_000_000,
            )

    identities_path = catalogue_root / "experience-identities.tsv"
    seeded_keys = {
        row["place_key"]
        for row in read_tsv(identities_path, IDENTITIES_HEADER)
        if row["place_key"] in population
    }
    continent_totals = Counter(
        continent for candidate in population.values() for continent in candidate.continents or ("UNKNOWN",)
    )
    continent_seeded = Counter(
        continent for key, candidate in population.items() if key in seeded_keys
        for continent in candidate.continents or ("UNKNOWN",)
    )
    category_totals = Counter(candidate.category for candidate in population.values())
    category_seeded = Counter(
        candidate.category for key, candidate in population.items() if key in seeded_keys
    )

    candidates: list[Candidate] = []
    for key, candidate in population.items():
        if key in seeded_keys:
            continue
        entity = wikidata.get(candidate.wikidata_id, {})
        continent_gaps = [
            Fraction(continent_totals[continent] - continent_seeded[continent], continent_totals[continent])
            for continent in candidate.continents or ("UNKNOWN",)
        ]
        category_total = category_totals[candidate.category]
        category_gap = Fraction(
            category_total - category_seeded[candidate.category], category_total,
        ) if category_total else Fraction(0)
        continent_gap = max(continent_gaps, default=Fraction(0))
        priority = (continent_gap + category_gap) / 2
        latitude, longitude = (_coordinate_pair(candidate.latitude, candidate.longitude)
                               or _coordinate_pair(entity.get("latitude"), entity.get("longitude"))
                               or ("", ""))
        candidates.append(Candidate(
            place_key=key,
            source=candidate.source,
            unesco_ref=candidate.unesco_ref,
            wikidata_id=candidate.wikidata_id,
            category=candidate.category,
            unesco_kind=candidate.unesco_kind,
            continents=candidate.continents or ("UNKNOWN",),
            countries=candidate.countries,
            latitude=latitude,
            longitude=longitude,
            rank=candidate.rank,
            official_website=entity.get("official_website", ""),
            primary_source_url=_unesco_url(candidate.unesco_ref) if candidate.source == "UNESCO" else "",
            primary_source_missing="NO" if candidate.source == "UNESCO" else "YES",
            unesco_property_url=_unesco_url(candidate.unesco_ref),
            continent_gap=continent_gap,
            category_gap=category_gap,
            priority=priority,
        ))
    candidates.sort(key=lambda candidate: candidate.sort_key)
    return candidates, population


def write_worksheet(path: Path, candidates: list[Candidate]) -> None:
    rows = []
    for candidate in candidates:
        row = [
            candidate.place_key, candidate.source, candidate.unesco_ref, candidate.wikidata_id,
            candidate.category, candidate.unesco_kind, "|".join(candidate.continents),
            "|".join(candidate.countries), candidate.latitude, candidate.longitude,
            candidate.official_website, candidate.primary_source_url, candidate.primary_source_missing, candidate.unesco_property_url,
            _format_gap(candidate.continent_gap), _format_gap(candidate.category_gap),
            _format_gap(candidate.priority), str(candidate.rank),
        ]
        if any(any(ord(character) < 32 or ord(character) == 127 for character in value)
               or (index not in (8, 9) and value.lstrip().startswith(("=", "+", "-", "@")))
               for index, value in enumerate(row)):
            raise BootstrapError(f"candidate {candidate.place_key} contains an unsafe TSV value")
        rows.append(row)
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.exists() and path.stat().st_nlink > 1:
        raise BootstrapError("output must not overwrite a hard-linked file")
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", newline="", dir=path.parent, delete=False) as handle:
            temporary = Path(handle.name)
            handle.write("\t".join(WORKSHEET_HEADER) + "\n")
            for row in rows:
                handle.write("\t".join(row) + "\n")
        os.replace(temporary, path)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--catalogue-root", type=Path, default=CAT)
    parser.add_argument("--wikidata", action="append", type=Path, default=[], help="Pinned local CC0 Wikidata JSON dump")
    parser.add_argument("--output", required=True, type=Path)
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    catalogue_root = args.catalogue_root.resolve()
    output = args.output.resolve()
    if output.is_relative_to(catalogue_root):
        raise BootstrapError("output must be outside the read-only catalogue root")
    for path in args.wikidata:
        if not path.is_file():
            raise BootstrapError(f"Wikidata input does not exist: {path}")
        if path.resolve() == output or (output.exists() and path.samefile(output)):
            raise BootstrapError("output must not overwrite a pinned Wikidata input")
    candidates, _ = build_candidates(catalogue_root, load_wikidata([path.resolve() for path in args.wikidata]))
    write_worksheet(output, candidates)
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except BootstrapError as exc:
        print(f"bootstrap-experience-candidates: {exc}", file=sys.stderr)
        raise SystemExit(1)

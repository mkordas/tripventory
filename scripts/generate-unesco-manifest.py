#!/usr/bin/env python3
"""Generate the UNESCO World Heritage catalogue from Wikidata (CC0).

Writes:
  backend/src/main/resources/catalogue/sets/unesco-sites.tsv
  backend/src/main/resources/catalogue/sets/unesco-components.tsv
  backend/src/main/resources/catalogue/sets/unesco-i18n/<locale>.properties

Usage: scripts/generate-unesco-manifest.py [--cache-dir DIR]
Output is deterministic for fixed SPARQL responses. See docs/data/UNESCO_SOURCES.md.
"""
import argparse
import csv
import io
import json
import math
import re
import sys
import time
import urllib.parse
import urllib.request
from collections import defaultdict
from pathlib import Path

ENDPOINT = "https://query.wikidata.org/sparql"
UA = "tripventory-catalogue-generator/1.1 (static catalogue build)"
LOCALES = ["en", "pl", "de", "es", "fr", "it", "pt"]
ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "backend/src/main/resources/catalogue/sets"
ISO_TERRITORIES = ROOT / "backend/src/main/resources/catalogue/iso-territories.json"

# Historical ISO-like identifiers can still occur in Wikidata claims.
COUNTRY_CODE_ALIASES = {"DDR": "DEU"}
HISTORICAL_COUNTRY_CODES_WITHOUT_CURRENT_ISO = {"SUN"}

Q_PROPERTIES = """
SELECT ?item ?ref ?coord ?cc WHERE {
  ?item wdt:P757 ?ref . FILTER(REGEX(?ref, "^[0-9]+$"))
  ?item p:P1435 ?st . ?st ps:P1435 wd:Q9259 . FILTER NOT EXISTS { ?st pq:P582 [] }
  OPTIONAL { ?item wdt:P625 ?coord }
  OPTIONAL { ?item wdt:P17 ?c . ?c wdt:P298 ?cc }
}"""

Q_COMPONENTS = """
SELECT ?item ?cref ?coord WHERE {
  ?item wdt:P757 ?cref . FILTER(REGEX(?cref, "^[0-9]+-[0-9]+$"))
  ?item wdt:P625 ?coord .
}"""

Q_COUNTRY_FALLBACK = """
SELECT DISTINCT ?item ?cc WHERE {
  { SELECT ?item WHERE { ?item wdt:P757 ?ref . FILTER(REGEX(?ref, "^[0-9]+$")) } }
  hint:Prior hint:runFirst true .
  { ?item wdt:P131 ?a } UNION { ?item wdt:P131 ?a1 . ?a1 wdt:P131 ?a }
  ?a wdt:P17 ?c . ?c wdt:P298 ?cc .
}"""

Q_CITY = """
SELECT DISTINCT ?item ?city ?gn WHERE {
  ?item wdt:P757 ?ref . FILTER(REGEX(?ref, "^[0-9]+$"))
  ?item wdt:P131 ?city . ?city wdt:P1566 ?gn .
  VALUES ?kind { wd:Q515 wd:Q1549591 wd:Q3957 wd:Q484170 wd:Q747074 wd:Q15284 wd:Q2039348 wd:Q1115575 wd:Q253030 wd:Q262166 }
  ?city wdt:P31 ?kind .
}"""

LABEL_Q = """
SELECT ?item ?lang ?label WHERE {
  ?item wdt:P757 ?ref . FILTER(REGEX(?ref, "^[0-9]+$"))
  ?item rdfs:label ?label . BIND(LANG(?label) AS ?lang)
  FILTER(?lang IN (%s))
}""" % ", ".join('"%s"' % locale for locale in LOCALES)


def sparql(name, query, cache_dir):
    cache = cache_dir / (name + ".tsv") if cache_dir else None
    if cache and cache.exists():
        text = cache.read_text(encoding="utf-8")
    else:
        url = ENDPOINT + "?" + urllib.parse.urlencode({"query": query})
        request = urllib.request.Request(
            url,
            headers={"Accept": "text/tab-separated-values", "User-Agent": UA},
        )
        for attempt in range(4):
            try:
                with urllib.request.urlopen(request, timeout=300) as response:
                    text = response.read().decode("utf-8")
                break
            except Exception as exc:  # noqa: BLE001 - retry transport and endpoint errors
                if attempt == 3:
                    raise
                print(f"{name}: retry after {exc}", file=sys.stderr)
                time.sleep(5 * (attempt + 1))
        if cache:
            cache.parent.mkdir(parents=True, exist_ok=True)
            cache.write_text(text, encoding="utf-8")

    rows = list(csv.reader(io.StringIO(text), delimiter="\t", quoting=csv.QUOTE_NONE))
    if not rows:
        raise ValueError(f"{name}: SPARQL response is empty")
    header = [column.lstrip("?") for column in rows[0]]
    return [
        dict(zip(header, (clean(value) for value in row)))
        for row in rows[1:]
        if row
    ]


def clean(value):
    value = value.strip()
    match = re.match(r'^"(.*)"(@[\w-]+|\^\^<.*>)?$', value, flags=re.DOTALL)
    if match:
        value = match.group(1)
    return value.replace("\\t", " ").replace("\\n", " ").replace('\\"', '"')


def normalized_label(value):
    # Keep every property value on one physical .properties line.
    return " ".join((value or "").split())


def qid(uri):
    return uri.rstrip(">").rsplit("/", 1)[-1]


def load_iso3_codes():
    with ISO_TERRITORIES.open(encoding="utf-8") as source:
        payload = json.load(source)
    codes = {
        str(row.get("isoAlpha3", "")).upper()
        for row in payload.get("territories", [])
        if row.get("isoAlpha3")
    }
    if not codes:
        raise ValueError(f"No ISO alpha-3 codes found in {ISO_TERRITORIES}")
    return codes


def normalize_country_code(raw_code, valid_codes):
    code = (raw_code or "").strip().upper()
    if not code:
        return None
    code = COUNTRY_CODE_ALIASES.get(code, code)
    if code in HISTORICAL_COUNTRY_CODES_WITHOUT_CURRENT_ISO:
        return None
    return code if code in valid_codes else None


def point(wkt):
    match = re.fullmatch(
        r"\s*Point\s*\(\s*([-\d.eE+]+)\s+([-\d.eE+]+)\s*\)\s*",
        wkt or "",
    )
    if not match:
        return None
    longitude, latitude = float(match.group(1)), float(match.group(2))
    if not (math.isfinite(latitude) and math.isfinite(longitude)):
        return None
    if not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
        return None
    return f"{latitude:.5f}", f"{longitude:.5f}"


def deterministic_point(candidates):
    # SPARQL row order is undefined; do not let it pick a different P625 claim.
    return min(candidates, key=lambda value: (float(value[0]), float(value[1])))


def component_sort_key(component_ref):
    return int(component_ref.rsplit("-", 1)[-1]), component_ref


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--cache-dir", type=Path)
    args = parser.parse_args()
    valid_iso3 = load_iso3_codes()

    properties = {}
    direct_countries = defaultdict(set)
    unknown_country_codes = defaultdict(set)
    property_points = defaultdict(set)

    for row in sparql("properties", Q_PROPERTIES, args.cache_dir):
        ref = row["ref"]
        properties.setdefault(ref, {"qid": qid(row["item"]), "point": None})
        if row.get("coord"):
            candidate = point(row["coord"])
            if candidate:
                property_points[ref].add(candidate)
        raw_code = row.get("cc")
        if raw_code:
            normalized = normalize_country_code(raw_code, valid_iso3)
            if normalized:
                direct_countries[ref].add(normalized)
            elif raw_code.upper() not in HISTORICAL_COUNTRY_CODES_WITHOUT_CURRENT_ISO:
                unknown_country_codes[ref].add(raw_code.upper())

    by_qid = {value["qid"]: ref for ref, value in properties.items()}
    for ref, candidates in property_points.items():
        properties[ref]["point"] = deterministic_point(candidates)

    component_point_candidates = defaultdict(lambda: defaultdict(set))
    for row in sparql("components", Q_COMPONENTS, args.cache_dir):
        ref = row["cref"].split("-", 1)[0]
        if ref not in properties:
            continue
        candidate = point(row["coord"])
        if candidate:
            component_point_candidates[ref][row["cref"]].add(candidate)

    components = {
        ref: {
            component_ref: deterministic_point(candidates)
            for component_ref, candidates in component_map.items()
        }
        for ref, component_map in component_point_candidates.items()
    }

    fallback_countries = defaultdict(set)
    for row in sparql("country-fallback", Q_COUNTRY_FALLBACK, args.cache_dir):
        ref = by_qid.get(qid(row["item"]))
        if not ref:
            continue
        raw_code = row.get("cc", "")
        normalized = normalize_country_code(raw_code, valid_iso3)
        if normalized:
            fallback_countries[ref].add(normalized)
        elif raw_code and raw_code.upper() not in HISTORICAL_COUNTRY_CODES_WITHOUT_CURRENT_ISO:
            unknown_country_codes[ref].add(raw_code.upper())

    # Union all fallback rows, but only use fallback when direct P17 yielded
    # no usable current ISO code. This avoids SPARQL-order-dependent omissions.
    countries = {}
    for ref in properties:
        codes = set(direct_countries[ref])
        if not codes:
            codes.update(fallback_countries[ref])
        countries[ref] = codes

    # Use the numerically first serial component, not lexical order (-2 before -10).
    for ref, property_data in properties.items():
        if not property_data["point"] and components.get(ref):
            first_component = min(components[ref], key=component_sort_key)
            property_data["point"] = components[ref][first_component]

    # Only emit a city link when exactly one qualifying P131/GeoNames candidate exists.
    city_candidates = defaultdict(set)
    for row in sparql("cities", Q_CITY, args.cache_dir):
        ref = by_qid.get(qid(row["item"]))
        geonames_id = row.get("gn", "")
        if ref and geonames_id.isdigit():
            city_candidates[ref].add(geonames_id)
    cities = {
        ref: next(iter(candidates))
        for ref, candidates in city_candidates.items()
        if len(candidates) == 1
    }
    ambiguous_city_count = sum(len(candidates) > 1 for candidates in city_candidates.values())

    label_candidates = defaultdict(lambda: defaultdict(set))
    for row in sparql("labels", LABEL_Q, args.cache_dir):
        ref = by_qid.get(qid(row["item"]))
        locale = row.get("lang", "")
        label = normalized_label(row.get("label", ""))
        if ref and locale in LOCALES and label:
            label_candidates[ref][locale].add(label)

    # Resolve duplicate locale labels deterministically.
    names = defaultdict(dict)
    for ref, localized in label_candidates.items():
        for locale, values in localized.items():
            names[ref][locale] = min(values, key=lambda value: (value.casefold(), value))

    refs = sorted(properties, key=int)
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "unesco-i18n").mkdir(exist_ok=True)

    with (OUT / "unesco-sites.tsv").open("w", encoding="utf-8", newline="\n") as output:
        output.write("# UNESCO World Heritage properties generated by scripts/generate-unesco-manifest.py from Wikidata (CC0). Do not hand-edit.\n")
        output.write("# country_codes: current ISO alpha-3, '|' separated. city_geonames_id is emitted only for an unambiguous P131 settlement candidate.\n")
        output.write("unesco_ref\twikidata_id\tlatitude\tlongitude\tcountry_codes\tcity_geonames_id\tcomponent_count\n")
        for ref in refs:
            property_data = properties[ref]
            latitude, longitude = property_data["point"] or ("", "")
            output.write("\t".join([
                ref,
                property_data["qid"],
                latitude,
                longitude,
                "|".join(sorted(countries[ref])),
                cities.get(ref, ""),
                str(len(components.get(ref, {}))),
            ]) + "\n")

    with (OUT / "unesco-components.tsv").open("w", encoding="utf-8", newline="\n") as output:
        output.write("# Serial-property components (COMPONENT_POINT) generated by scripts/generate-unesco-manifest.py from Wikidata (CC0). Do not hand-edit.\n")
        output.write("unesco_ref\tcomponent_ref\tlatitude\tlongitude\n")
        for ref in refs:
            for component_ref in sorted(components.get(ref, {}), key=component_sort_key):
                latitude, longitude = components[ref][component_ref]
                output.write(f"{ref}\t{component_ref}\t{latitude}\t{longitude}\n")

    for locale in LOCALES:
        with (OUT / "unesco-i18n" / f"{locale}.properties").open(
            "w", encoding="utf-8", newline="\n"
        ) as output:
            for ref in refs:
                # The manifest must not lose keys when a label is absent in Wikidata.
                english_fallback = names[ref].get("en") or f"UNESCO World Heritage Site (ID {ref})"
                label = names[ref].get(locale) or english_fallback
                output.write(f"unesco.{ref}.name={label.replace(chr(92), chr(92) * 2)}\n")

    missing_points = sum(value["point"] is None for value in properties.values())
    missing_countries = sum(not countries[ref] for ref in refs)
    transboundary = sum(len(countries[ref]) > 1 for ref in refs)
    print(
        f"properties={len(refs)} components={sum(map(len, components.values()))} "
        f"transboundary={transboundary} city_links={len(cities)} "
        f"ambiguous_city_links={ambiguous_city_count} "
        f"no_coordinates={missing_points} no_country={missing_countries}"
    )
    if unknown_country_codes:
        examples = ", ".join(
            f"{ref}:{'|'.join(sorted(codes))}"
            for ref, codes in sorted(unknown_country_codes.items(), key=lambda item: int(item[0]))
        )
        print(f"unrecognized_country_codes={examples}", file=sys.stderr)


if __name__ == "__main__":
    main()

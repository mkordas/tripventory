#!/usr/bin/env python3
"""Generate the UNESCO World Heritage catalogue from Wikidata (CC0).

Writes, under backend/src/main/resources/catalogue/sets/:
  unesco-sites.tsv        one row per inscribed property (ref, point, countries, city link)
  unesco-components.tsv   one row per serial component point (COMPONENT_POINT)
  unesco-i18n/<loc>.properties   localized names, en,pl,de,es,fr,it,pt

Usage:
  scripts/generate-unesco-manifest.py [--cache-dir DIR]   # re-uses cached SPARQL results in DIR
Stdlib only. Output is deterministic (sorted by ref), so re-runs produce a clean diff.
See docs/data/UNESCO_SOURCES.md.
"""
import argparse
import csv
import io
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from collections import defaultdict
from datetime import date
from pathlib import Path

ENDPOINT = "https://query.wikidata.org/sparql"
UA = "tripventory-catalogue-generator/1.0 (static catalogue build)"
LOCALES = ["en", "pl", "de", "es", "fr", "it", "pt"]
ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "backend/src/main/resources/catalogue/sets"

# Properties inscribed on the list (P1435 = world heritage site) with their UNESCO id (P757, digits only).
Q_PROPERTIES = """
SELECT ?item ?ref ?coord ?cc ?inDanger WHERE {
  ?item wdt:P757 ?ref . FILTER(REGEX(?ref, "^[0-9]+$"))
  ?item p:P1435 ?st . ?st ps:P1435 wd:Q9259 . FILTER NOT EXISTS { ?st pq:P582 [] }
  OPTIONAL { ?item wdt:P625 ?coord }
  OPTIONAL { ?item wdt:P17 ?c . ?c wdt:P298 ?cc }
  BIND(EXISTS { ?item p:P1435 ?d . ?d ps:P1435 wd:Q1190554 } AS ?inDanger)
}"""

# Serial components: UNESCO ids shaped "<ref>-<nnn>" carried by their own Wikidata items.
Q_COMPONENTS = """
SELECT ?item ?cref ?coord WHERE {
  ?item wdt:P757 ?cref . FILTER(REGEX(?cref, "^[0-9]+-[0-9]+$"))
  ?item wdt:P625 ?coord .
}"""

# Country fallback for properties without a direct P17: walk the administrative chain.
Q_COUNTRY_FALLBACK = """
SELECT DISTINCT ?item ?cc WHERE {
  { SELECT ?item WHERE { ?item wdt:P757 ?ref . FILTER(REGEX(?ref, "^[0-9]+$")) } }
  hint:Prior hint:runFirst true .
  { ?item wdt:P131 ?a } UNION { ?item wdt:P131 ?a1 . ?a1 wdt:P131 ?a }
  ?a wdt:P17 ?c . ?c wdt:P298 ?cc .
}"""

# P131 target that is a city/town/municipality-class item with a GeoNames id (municipal boundary candidate).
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
}""" % ", ".join('"%s"' % l for l in LOCALES)


def sparql(name, query, cache_dir):
    cache = cache_dir / (name + ".tsv") if cache_dir else None
    if cache and cache.exists():
        text = cache.read_text(encoding="utf-8")
    else:
        url = ENDPOINT + "?" + urllib.parse.urlencode({"query": query})
        req = urllib.request.Request(url, headers={"Accept": "text/tab-separated-values", "User-Agent": UA})
        for attempt in range(4):
            try:
                text = urllib.request.urlopen(req, timeout=300).read().decode("utf-8")
                break
            except Exception as exc:  # noqa: BLE001 - retry any transport error
                if attempt == 3:
                    raise
                print(f"{name}: retry after {exc}", file=sys.stderr)
                time.sleep(5 * (attempt + 1))
        if cache:
            cache.parent.mkdir(parents=True, exist_ok=True)
            cache.write_text(text, encoding="utf-8")
    rows = list(csv.reader(io.StringIO(text), delimiter="\t", quoting=csv.QUOTE_NONE))
    header = [h.lstrip("?") for h in rows[0]]
    return [dict(zip(header, (clean(v) for v in r))) for r in rows[1:] if r]


def clean(v):
    v = v.strip()
    m = re.match(r'^"(.*)"(@[\w-]+|\^\^<.*>)?$', v)
    if m:
        v = m.group(1)
    return v.replace("\\t", " ").replace("\\n", " ").replace('\\"', '"')


def qid(uri):
    return uri.rsplit("/", 1)[-1]


def point(wkt):
    m = re.match(r"Point\(([-\d.eE+]+) ([-\d.eE+]+)\)", wkt or "")
    if not m:
        return None
    lon, lat = float(m.group(1)), float(m.group(2))
    if not (-90 <= lat <= 90 and -180 <= lon <= 180):
        return None
    return f"{lat:.5f}", f"{lon:.5f}"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache-dir", type=Path)
    args = ap.parse_args()

    props = {}
    countries = defaultdict(set)
    for r in sparql("properties", Q_PROPERTIES, args.cache_dir):
        ref = r["ref"]
        p = props.setdefault(ref, {"qid": qid(r["item"]), "pt": None, "danger": False})
        if r.get("coord") and not p["pt"]:
            p["pt"] = point(r["coord"])
        if r.get("cc"):
            countries[ref].add(r["cc"])
        if r.get("inDanger") == "true":
            p["danger"] = True
    by_qid = {p["qid"]: ref for ref, p in props.items()}

    comps = defaultdict(dict)
    for r in sparql("components", Q_COMPONENTS, args.cache_dir):
        pt = point(r["coord"])
        ref = r["cref"].split("-")[0]
        if pt and ref in props:
            comps[ref][r["cref"]] = pt

    for r in sparql("country-fallback", Q_COUNTRY_FALLBACK, args.cache_dir):
        ref = by_qid.get(qid(r["item"]))
        if ref and not countries[ref]:
            countries[ref].add(r["cc"])
    for ref, p in props.items():  # serial properties without a main point: first component, deterministic
        if not p["pt"] and comps.get(ref):
            p["pt"] = comps[ref][sorted(comps[ref])[0]]

    cities = {}
    for r in sparql("cities", Q_CITY, args.cache_dir):
        ref = by_qid.get(qid(r["item"]))
        if ref and r["gn"].isdigit():
            # Several P131 settlements are possible; keep the lowest GeoNames id for determinism.
            cities[ref] = min(cities.get(ref, r["gn"]), r["gn"], key=int)

    names = defaultdict(dict)
    for r in sparql("labels", LABEL_Q, args.cache_dir):
        ref = by_qid.get(qid(r["item"]))
        if ref and r["lang"] in LOCALES:
            names[ref].setdefault(r["lang"], r["label"])

    refs = sorted(props, key=int)
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "unesco-i18n").mkdir(exist_ok=True)

    with open(OUT / "unesco-sites.tsv", "w", encoding="utf-8", newline="\n") as f:
        f.write(f"# UNESCO World Heritage properties generated by scripts/generate-unesco-manifest.py on {date.today()} from Wikidata (CC0). Do not hand-edit.\n")
        f.write("# country_codes: ISO alpha-3, '|' separated (transboundary = several). city_geonames_id: Wikidata P131 settlement with a GeoNames id -> WITHIN_CITY_BOUNDARY candidate (blank = none).\n")
        f.write("unesco_ref\twikidata_id\tlatitude\tlongitude\tcountry_codes\tcity_geonames_id\tcomponent_count\tin_danger\n")
        for ref in refs:
            p = props[ref]
            lat, lon = p["pt"] or ("", "")
            f.write("\t".join([ref, p["qid"], lat, lon, "|".join(sorted(countries[ref])), cities.get(ref, ""),
                               str(len(comps.get(ref, {}))), "true" if p["danger"] else "false"]) + "\n")

    with open(OUT / "unesco-components.tsv", "w", encoding="utf-8", newline="\n") as f:
        f.write("# Serial-property components (COMPONENT_POINT) generated by scripts/generate-unesco-manifest.py from Wikidata (CC0). Do not hand-edit.\n")
        f.write("unesco_ref\tcomponent_ref\tlatitude\tlongitude\n")
        for ref in refs:
            for cref in sorted(comps.get(ref, {})):
                lat, lon = comps[ref][cref]
                f.write(f"{ref}\t{cref}\t{lat}\t{lon}\n")

    for loc in LOCALES:
        with open(OUT / "unesco-i18n" / f"{loc}.properties", "w", encoding="utf-8", newline="\n") as f:
            for ref in refs:
                label = names[ref].get(loc) or names[ref].get("en")
                if label:
                    f.write(f"unesco.{ref}.name={label.replace(chr(92), chr(92) * 2)}\n")

    missing_pt = sum(1 for p in props.values() if not p["pt"])
    print(f"properties={len(refs)} components={sum(len(c) for c in comps.values())} "
          f"transboundary={sum(1 for r in refs if len(countries[r]) > 1)} city_links={len(cities)} "
          f"no_coordinates={missing_pt} no_country={sum(1 for r in refs if not countries[r])}")


if __name__ == "__main__":
    main()

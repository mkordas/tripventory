#!/usr/bin/env python3
"""Refresh catalogue/travel-advisory.tsv from the UK FCDO travel advice (GOV.UK content API, OGL v3).

Country advice is mechanical. `travel-advisory-overrides.tsv` holds the reviewed sites inside an advised
region; re-read it against the regional advice whenever this runs.
"""
import concurrent.futures
import datetime
import importlib.util
import json
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
API = "https://www.gov.uk/api/content/foreign-travel-advice"
PAGE = "https://www.gov.uk/foreign-travel-advice"
RANK = ["NO_WARNING", "PARTS_OF_COUNTRY", "ESSENTIAL_ONLY", "DO_NOT_TRAVEL"]
# FCDO reports these as partial, but the listed parts add up to the whole country.
COUNTRY_FLOOR = {"VE": "ESSENTIAL_ONLY", "CF": "ESSENTIAL_ONLY", "ER": "ESSENTIAL_ONLY", "TD": "ESSENTIAL_ONLY",
                 "IQ": "ESSENTIAL_ONLY", "LY": "DO_NOT_TRAVEL", "SD": "DO_NOT_TRAVEL", "UA": "ESSENTIAL_ONLY",
                 "SO": "DO_NOT_TRAVEL"}
# FCDO slugs whose country name differs from the ISO territory list.
SLUGS = {
    "bolivia": "BO", "brunei": "BN", "cape-verde": "CV", "congo": "CG", "cote-d-ivoire": "CI", "czechia": "CZ",
    "democratic-republic-of-the-congo": "CD", "eswatini": "SZ", "iran": "IR", "laos": "LA", "moldova": "MD",
    "micronesia": "FM", "north-korea": "KP", "south-korea": "KR", "russia": "RU", "syria": "SY", "tanzania": "TZ",
    "venezuela": "VE", "vietnam": "VN", "turkey": "TR", "usa": "US", "the-occupied-palestinian-territories": "PS",
    "palestine": "PS", "st-lucia": "LC", "st-kitts-and-nevis": "KN", "st-vincent-and-the-grenadines": "VC",
    "sao-tome-and-principe": "ST", "gambia": "GM", "the-gambia": "GM", "bahamas": "BS", "myanmar": "MM",
    "north-macedonia": "MK", "timor-leste": "TL", "western-sahara": "EH", "french-polynesia": "PF",
    "new-caledonia": "NC", "reunion": "RE", "martinique": "MQ", "french-guiana": "GF", "bermuda": "BM",
    "antigua-and-barbuda": "AG", "bosnia-and-herzegovina": "BA", "federated-states-of-micronesia": "FM",
    "the-bahamas": "BS", "gibraltar": "GI", "pitcairn-island": "PN", "curacao": "CW", "macao": "MO", "hong-kong": "HK",
}


def fetch(url):
    with urllib.request.urlopen(url, timeout=60) as response:
        return json.load(response)


def level(alerts):
    if "avoid_all_travel_to_whole_country" in alerts:
        return "DO_NOT_TRAVEL"
    if "avoid_all_but_essential_travel_to_whole_country" in alerts:
        return "ESSENTIAL_ONLY"
    return "PARTS_OF_COUNTRY" if alerts else "NO_WARNING"


def main():
    spec = importlib.util.spec_from_file_location("experience", ROOT / "scripts/validate-experience-intelligence.py")
    experience = importlib.util.module_from_spec(spec)
    sys.modules["experience"] = experience
    spec.loader.exec_module(experience)
    places, _ = experience.load_catalogue_population(experience.CAT)
    territories = json.loads((experience.CAT / "iso-territories.json").read_text(encoding="utf-8"))["territories"]
    alpha3 = {t["isoAlpha2"]: t["isoAlpha3"] for t in territories}
    names = (experience.CAT / "territories-i18n/en.properties").read_text(encoding="utf-8").splitlines()
    by_name = {value.casefold(): key for key, value in
               (line.split("=", 1) for line in names if "=" in line and not line.startswith("#"))}

    slugs = [child["base_path"].rsplit("/", 1)[1] for child in fetch(API)["links"]["children"]]
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        pages = dict(zip(slugs, pool.map(lambda slug: fetch(f"{API}/{slug}"), slugs)))
    countries = {}
    unmatched = []
    for slug, page in pages.items():
        code = alpha3.get(SLUGS.get(slug)) or by_name.get(page["details"]["country"]["name"].casefold())
        if code is None:
            unmatched.append(slug)
            continue
        short = next((a2 for a2, a3 in alpha3.items() if a3 == code), "")
        found = level(page["details"].get("alert_status") or [])
        countries[code] = (max(found, COUNTRY_FLOOR.get(short, found), key=RANK.index), f"{PAGE}/{slug}")
    print("unmatched FCDO pages:", sorted(unmatched))

    overrides = {}
    for line in (experience.CAT / "travel-advisory-overrides.tsv").read_text(encoding="utf-8").splitlines():
        if line and not line.startswith(("#", "place_key")):
            key, value, _ = line.split("\t")
            overrides[key] = value

    today = datetime.date.today().isoformat()
    rows, uncovered = [], set()
    for key, place in sorted(places.items()):
        known = [countries[c] for c in place.countries if c in countries]
        uncovered.update(c for c in place.countries if c not in countries)
        if not known:
            continue  # FCDO publishes no advice (for example for the United Kingdom itself).
        worst = max(known, key=lambda item: RANK.index(item[0]))
        found, url = worst
        if len({item[0] for item in known}) > 1 and found != "NO_WARNING":
            found = "PARTS_OF_COUNTRY"  # A transboundary site is not wholly inside the warned country.
        if key in overrides:
            found = overrides[key]
        rows.append("\t".join((key, found, url, today)))
    (experience.CAT / "travel-advisory.tsv").write_text(
        "place_key\tlevel\tsource\tchecked_on\n" + "\n".join(rows) + "\n", encoding="utf-8")
    print(f"{len(rows)} places; no advice for countries: {sorted(uncovered)}")
    for value in RANK:
        print(value, sum(row.split("\t")[1] == value for row in rows))


if __name__ == "__main__":
    main()

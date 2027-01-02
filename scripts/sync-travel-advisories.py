#!/usr/bin/env python3
"""Refresh catalogue/travel-advisory.tsv from the UK FCDO travel advice (GOV.UK content API, OGL v3).

Country advice is mechanical. `travel-advisory-overrides.tsv` holds the reviewed sites inside an advised
region; re-read it against the regional advice whenever this runs.
"""
import concurrent.futures
import datetime
import html
import importlib.util
import json
import re
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
API = "https://www.gov.uk/api/content/foreign-travel-advice"
PAGE = "https://www.gov.uk/foreign-travel-advice"
RANK = ["NO_WARNING", "PARTS_OF_COUNTRY", "ESSENTIAL_ONLY", "DO_NOT_TRAVEL"]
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


QUALIFIED_HEADER = "# strict-alert-status-v2"
KNOWN_ALERTS = {
    "avoid_all_travel_to_whole_country": "DO_NOT_TRAVEL",
    "avoid_all_but_essential_travel_to_whole_country": "ESSENTIAL_ONLY",
    "avoid_all_travel_to_parts": "PARTS_OF_COUNTRY",
    "avoid_all_but_essential_travel_to_parts": "PARTS_OF_COUNTRY",
}


# FCDO reports these countries as "partial", yet the listed areas add up to the whole country.
# Each floor applies only while the page still contains the sentence that proves it.
COUNTRY_FLOORS = {
    "central-african-republic": ("ESSENTIAL_ONLY", "to the whole of the Central African Republic"),
    "chad": ("ESSENTIAL_ONLY", "all but essential travel to the rest of Chad"),
    "eritrea": ("ESSENTIAL_ONLY", "all but essential travel to the rest of Eritrea"),
    "iraq": ("ESSENTIAL_ONLY", "all but essential travel to the Kurdistan Region of Iraq"),
    "libya": ("ESSENTIAL_ONLY", "against all travel to Libya except for the cities"),
    "somalia": ("ESSENTIAL_ONLY", "all but essential travel to the Awdal, Maroodijeh, and Sahil"),
    "sudan": ("DO_NOT_TRAVEL", "against all travel to Sudan because of"),
    "ukraine": ("ESSENTIAL_ONLY", "all travel to all other regions of Ukraine"),
    "venezuela": ("ESSENTIAL_ONLY", "all but essential travel to the remaining areas of Venezuela"),
}


def warning_text(page):
    body = next((part.get("body", "") for part in page["details"].get("parts", [])
                 if part.get("slug") == "warnings-and-insurance"), "")
    return " ".join(html.unescape(re.sub(r"<[^>]+>", " ", body)).split())


def floored(slug, found, text):
    floor = COUNTRY_FLOORS.get(slug)
    if floor is None or found is None or floor[1] not in text:
        return found
    return max(found, floor[0], key=RANK.index)


def level(alerts):
    # Missing, null, malformed or new status is unknown, never an empty warning list.
    if not isinstance(alerts, list) or any(not isinstance(a, str) or a not in KNOWN_ALERTS for a in alerts):
        return None
    return max((KNOWN_ALERTS[a] for a in alerts), key=RANK.index, default="NO_WARNING")


def place_advice(country_codes, countries):
    known = [countries[c] for c in country_codes if c in countries]
    if not known:
        return None
    worst = max(known, key=lambda item: RANK.index(item[0]))
    # A missing country cannot establish absence of warnings. A known warning must
    # not be weakened just because another country is clear or not covered.
    if worst[0] == "NO_WARNING" and len(known) != len(country_codes):
        return None
    return worst


def record_country_advice(countries, code, found, url):
    """Aliases must not replace a stronger official warning with a weaker one.

    Keep the level and its own source together. Equal levels have a stable
    source tie-break so API ordering never changes the recorded provenance.
    """
    candidate = (found, url)
    prior = countries.get(code)
    if prior is None or RANK.index(found) > RANK.index(prior[0]) or (
            found == prior[0] and url < prior[1]):
        countries[code] = candidate


def reviewed_date(header, today):
    prefix = "# Sites judged to lie inside an area FCDO advises against, read from the regional advice on "
    if not header.startswith(prefix) or not header.endswith("."):
        raise ValueError("Missing regional advice review date")
    raw = header[len(prefix):-1]
    date = datetime.date.fromisoformat(raw)
    if date.isoformat() != raw or date > datetime.date.fromisoformat(today):
        raise ValueError("Invalid or future regional advice review date")
    return raw


def qualified_override(found, country_codes, regional, today, reviewed_on):
    """Only reviewed single-country regional advice can refine an official warning.

    Cross-border and no-warning country advice cannot establish that an editorial
    regional claim is attributable to the selected official source.
    """
    if (len(country_codes) != 1 or found == "NO_WARNING" or regional is None
            or RANK.index(regional) <= RANK.index(found)):
        return found, today
    # Reject impossible provenance even if this helper is called independently.
    date = datetime.date.fromisoformat(reviewed_on)
    if date.isoformat() != reviewed_on or date > datetime.date.fromisoformat(today):
        raise ValueError("Invalid or future regional advice review date")
    return regional, reviewed_on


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
        found = level(page["details"].get("alert_status"))
        if found is None:
            unmatched.append(slug)
            continue
        text = warning_text(page)
        if slug in COUNTRY_FLOORS and COUNTRY_FLOORS[slug][1] not in text:
            print(f"floor no longer proven by the page, review: {slug}")
        found = floored(slug, found, text)
        record_country_advice(countries, code, found, f"{PAGE}/{slug}")
    print("unmatched FCDO pages:", sorted(unmatched))

    overrides = {}
    override_lines = (experience.CAT / "travel-advisory-overrides.tsv").read_text(encoding="utf-8").splitlines()
    # This is the independently recorded regional review date, not today's API fetch.
    today = datetime.date.today().isoformat()
    override_checked = reviewed_date(override_lines[0], today)
    for line in override_lines:
        if line and not line.startswith(("#", "place_key")):
            # A fourth column names the country whose regional advice covers a transboundary site.
            key, value, _, *named = line.split("\t")
            overrides[key] = (value, named[0] if named else None)

    rows, uncovered = [], set()
    for key, place in sorted(places.items()):
        uncovered.update(c for c in place.countries if c not in countries)
        advice = place_advice(place.countries, countries)
        if advice is None:
            continue
        found, url = advice
        regional, named = overrides.get(key, (None, None))
        scope = place.countries
        if named in place.countries and named in countries and RANK.index(countries[named][0]) >= RANK.index(found):
            (found, url), scope = countries[named], (named,)
        found, checked = qualified_override(found, scope, regional, today, override_checked)
        rows.append("\t".join((key, found, url, checked)))
    (experience.CAT / "travel-advisory.tsv").write_text(
        QUALIFIED_HEADER + "\nplace_key\tlevel\tsource\tchecked_on\n" + "\n".join(rows) + "\n", encoding="utf-8")
    print(f"{len(rows)} places; no advice for countries: {sorted(uncovered)}")
    for value in RANK:
        print(value, sum(row.split("\t")[1] == value for row in rows))


if __name__ == "__main__":
    main()

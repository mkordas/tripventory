"""Offline TV-605 proposal fixtures. No production eligibility, persistence or award code."""

import csv
import json
import unittest
from pathlib import Path
from xml.etree import ElementTree

HERE = Path(__file__).resolve().parent
PRODUCT = HERE.parent / "product"
CATALOGUE = HERE.parents[1] / "backend/src/main/resources/catalogue"
SETS = CATALOGUE / "sets"
CLASSIFIED = {"range", "period", "style", "civilization"}
BONUSES = dict(COMMON=25, UNCOMMON=50, RARE=125, EPIC=300, LEGENDARY=750, MYTHIC=2000)


def rows(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader((line for line in stream if not line.startswith("#")), delimiter="\t"))


def by_key(path):
    data = rows(HERE / path)
    result = {row["key"]: row for row in data}
    if len(result) != len(data):
        raise ValueError(f"Duplicate key in {path}")
    return result


EDITIONS = by_key("editions.tsv")
ROSTERS = by_key("roster.tsv")
SIDES = rows(HERE / "divided-isles.tsv")


def required_sides(group):
    return {(r["anchor"], r["scope"] + "/" + r["side"]) for r in SIDES if r["group"] == group}


def members(key):
    tokens = ROSTERS[key]["members"].split()
    if tokens == ["?"]:
        return {}
    mapping = {token.partition("=")[0]: token.partition("=")[2] for token in tokens}
    if len(mapping) != len(tokens):
        raise ValueError(f"Duplicate subject in {key}")
    return mapping


def units(key, witnesses):
    """Count hypothetical exact witnesses after footprint and precision review.

    Each pair is (subject, scope). Negative fixtures retain a rejected scope so
    a bare subject match or a route on the same property cannot satisfy them.
    """
    edition = EDITIONS[key]
    if edition["total"] == "?":
        return None
    rule = edition["rule"]
    found = set()
    for ref, qualifier in members(key).items():
        if rule == "sides":
            group = ref.removeprefix("d:")
            required = required_sides(group)
            if required and required <= set(witnesses):
                found.add(group)
        elif rule == "island-city":
            if (ref, rule + "/" + qualifier) in witnesses:
                found.add(ref)
        elif rule == "rail":
            if (ref, "ride/" + qualifier) in witnesses:
                found.add(ref)
        elif (ref, rule) in witnesses:
            found.add(qualifier if rule in CLASSIFIED else ref)
    return found


class EditionReview(unittest.TestCase):
    def test_art_awards_labels_and_live_keys(self):
        def keys(path, field):
            data = json.loads(path.read_text(encoding="utf-8"))
            return {item["id"].lower() for item in data[field]}

        reserved = keys(CATALOGUE / "achievements.json", "families")
        reserved |= keys(PRODUCT / "country-seals-proposal.json", "groups")
        reserved |= keys(PRODUCT / "curiosities.json", "curiosities")
        self.assertFalse(reserved.intersection(EDITIONS))
        art = ElementTree.parse(PRODUCT / "achievement-art/travel_patterns.svg")
        ids = [node.get("id") for node in art.iter()]
        patterns = set()
        for line in (PRODUCT / "TRAVEL_PATTERN_TROPHIES.md").read_text(encoding="utf-8").splitlines():
            if line.startswith("| `") and "TV-605 → TV-608" in line:
                patterns.add(line.split("`")[1])
        self.assertEqual(len(patterns), 9)
        self.assertEqual(set(EDITIONS) & set(ids), patterns)
        self.assertEqual(len(set(EDITIONS) - patterns), 13)
        for key in patterns:
            self.assertEqual(ids.count(key), 1)
        for locale in "en pl de es fr it pt".split():
            labels = {row[locale].strip() for row in EDITIONS.values()}
            self.assertNotIn("", labels)
            self.assertEqual(len(labels), len(EDITIONS))
        for row in EDITIONS.values():
            self.assertEqual(int(row["bonus"]), BONUSES[row["tier"]])

    def test_existing_references_and_sources(self):
        properties = {row["unesco_ref"] for row in rows(SETS / "unesco-sites.tsv")}
        links = {row["slug"]: row["unesco_ref"] for row in rows(SETS / "unesco-curated-map.tsv")}
        sights = {}
        for file in ("world-icons-250.tsv", "islands.tsv", "peaks-volcanoes.tsv"):
            for row in rows(SETS / file):
                codes = set(row["countries"].split("|"))
                self.assertEqual(sights.setdefault(row["slug"], codes), codes)
        capitals = (SETS / "world-capitals.tsv").read_text(encoding="utf-8").splitlines()
        cities = {line.split("\t")[2] for line in capitals if line and not line.startswith("#")}
        evidence = rows(HERE / "evidence.tsv")
        for row in evidence:
            self.assertEqual(row["checked"], "2026-12-26")
            self.assertTrue(row["url"].startswith("https://") and row["fact"].strip())
        references = {ref for key in EDITIONS if key != "divided_isles" for ref in members(key)}
        references.update(row["anchor"] for row in SIDES)
        reviewed = {ref for row in evidence for ref in row["refs"].split()}
        self.assertEqual(reviewed - references, {
            "hold:1263", "hold:1510", "hold:biome", "hold:climate", "hold:west-timor",
            "hold:MAF", "hold:SXM", "hold:1298",
        })
        self.assertEqual(references - reviewed, set())
        for ref in references:
            kind, identifier = ref.split(":")
            self.assertIn(identifier, {"u": properties, "s": sights, "g": cities}[kind], ref)
            if kind == "u":
                urls = {row["url"] for row in evidence if ref in row["refs"].split()}
                self.assertIn(f"https://whc.unesco.org/en/list/{identifier}/", urls)
        for key in EDITIONS:
            roster = members(key)
            for ref in roster:
                if ref.startswith("s:") and ref[2:] in links:
                    self.assertNotIn("u:" + links[ref[2:]], roster)
        for group, slug in [("borneo", "borneo"), ("tierra_del_fuego", "tierra-del-fuego")]:
            self.assertEqual({r["side"] for r in SIDES if r["group"] == group}, sights[slug])

    def test_island_identities_and_jurisdictions(self):
        # A WHC property classified as GBR needs independent evidence for the
        # Northern Ireland side. No general GBR or ISO country fallback.
        rules = json.loads((CATALOGUE / "special-territory-rules.json").read_text())["rules"]
        self.assertTrue(any(r["territoryKey"] == "NORTHERN_IRELAND" and r["countryAlpha2"] == "GB"
                            for r in rules))
        iso = json.loads((CATALOGUE / "iso-territories.json").read_text())["territories"]
        countries = {row["isoAlpha3"] for row in iso}
        self.assertTrue({"MAF", "SXM", "TLS", "IDN"} <= countries)
        property_countries = {r["unesco_ref"]: r["country_codes"] for r in rows(SETS / "unesco-sites.tsv")}
        capitals = (SETS / "world-capitals.tsv").read_text(encoding="utf-8").splitlines()
        city_countries = {line.split("\t")[2]: line.split("\t")[0] for line in capitals
                          if line and not line.startswith("#")}
        for r in SIDES:
            kind, identifier = r["anchor"].split(":")
            if kind == "u":
                country = "GBR" if r["side"] == "NORTHERN_IRELAND" else r["side"]
                self.assertEqual(property_countries[identifier], country)
            elif kind == "g":
                self.assertEqual(city_countries[identifier], r["side"])
        self.assertEqual(set(members("divided_isles")), {"d:" + row["group"] for row in SIDES})
        self.assertEqual(len(SIDES), 11)
        self.assertEqual(len({(r["group"], r["side"]) for r in SIDES}), 11)
        self.assertEqual(len({(r["anchor"], r["side"]) for r in SIDES}), 11)
        for ref, side in members("island_capitals").items():
            self.assertEqual(city_countries[ref[2:]], side)

    def test_withheld_candidates_do_not_supply_missing_members(self):
        preview = {r["id"]: r for r in rows(CATALOGUE / "candidate-preview.tsv")}
        for key in ("orient-bay", "maho-beach", "casa-batllo", "casa-mila"):
            self.assertFalse(preview[key]["canonical_identity"])
        self.assertEqual(members("architectural_dna").get("u:1005"), "art-nouveau")
        self.assertNotIn("u:1298", members("architectural_dna"))
        self.assertEqual(set(members("masterworks_trail")), {"s:park-guell", "s:sagrada-familia"})

    def test_denominators_and_distinct_predicates(self):
        self.assertEqual(EDITIONS.keys(), ROSTERS.keys())
        signatures = set()
        for key, row in EDITIONS.items():
            roster = members(key)
            signature = (row["rule"], row["target"], frozenset(roster.items()))
            self.assertNotIn(signature, signatures)
            signatures.add(signature)
            if key in {"planet_of_ecosystems", "climate_mosaic", "masterworks_trail"}:
                self.assertIsNone(units(key, []))
                self.assertLess(len(roster), int(row["target"]))
                continue
            total = len(set(roster.values())) if row["rule"] in CLASSIFIED else len(roster)
            self.assertEqual(total, int(row["total"]), key)
            if row["rule"] in CLASSIFIED | {"river", "rail"}:
                self.assertTrue(all(roster.values()))
            if row["rule"] == "river":
                self.assertEqual(set(roster.values()), {"danube"})
            self.assertEqual(int(row["target"]), 3 if row["rule"] in CLASSIFIED | {"river", "rail"} else total)

    def test_complete_rosters_and_missing_scope(self):
        for key, row in EDITIONS.items():
            rule = row["rule"]
            if row["total"] == "?" or rule in {"sides", "rail"}:
                continue
            roster = members(key)
            self.assertFalse(units(key, [(ref, "ambiguous") for ref in roster]), key)
            witnesses = [(ref, rule + "/" + qualifier if rule == "island-city" else rule)
                         for ref, qualifier in roster.items()]
            self.assertEqual(len(units(key, witnesses)), int(row["total"]), key)
            if row["target"] == row["total"]:
                self.assertEqual(len(units(key, witnesses[:-1])), int(row["total"]) - 1, key)

    def test_five_islands_require_all_eleven_sides(self):
        key = "divided_isles"
        expected = {
            "borneo": [("s:borneo", "main-island/" + side) for side in ("BRN", "IDN", "MYS")],
            "tierra_del_fuego": [("s:tierra-del-fuego", "isla-grande/" + side) for side in ("ARG", "CHL")],
            "ireland_island": [("g:2964574", "island-city/IRL"), ("u:369", "island-land/NORTHERN_IRELAND")],
            "hispaniola": [("g:3718426", "island-city/HTI"), ("u:526", "island-land/DOM")],
            "new_guinea": [("u:955", "island-land/IDN"), ("u:887", "island-land/PNG")],
        }
        history = [pair for group in expected.values() for pair in group]
        self.assertEqual(units(key, history), set(expected))
        self.assertEqual(int(EDITIONS[key]["target"]), len(expected))
        for group, witnesses in expected.items():
            self.assertEqual(units(key, witnesses * 2), {group})
            for witness in witnesses:
                corrected = [other for other in history if other != witness]
                self.assertEqual(units(key, corrected + corrected), set(expected) - {group})
                self.assertEqual(units(key, corrected + [witness]), set(expected))

    def test_no_country_airport_or_nearby_substitution(self):
        cases = {
            "ireland_island": [("u:369", "island-land/GBR"), ("LHR", "airport"), ("GBR", "country")],
            "hispaniola": [("g:3492908", "island-city/DOM"), ("u:526", "buffer/DOM")],
            "new_guinea": [("s:bali", "island-land/IDN"), ("g:1642911", "island-city/IDN"),
                           ("u:955", "marine/IDN"), ("s:borneo", "main-island/IDN")],
            "tierra_del_fuego": [("s:tierra-del-fuego", "other-island/CHL")],
            "borneo": [("s:borneo", "place"), ("s:borneo", "airport/BRN")],
        }
        missing = {"ireland_island": "NORTHERN_IRELAND", "hispaniola": "DOM", "new_guinea": "IDN",
                   "tierra_del_fuego": "CHL", "borneo": "BRN"}
        for group, invalid in cases.items():
            remaining = {pair for pair in required_sides(group) if pair[1].split("/")[1] != missing[group]}
            self.assertEqual(len(remaining), len(required_sides(group)) - 1)
            for substitute in invalid:
                self.assertFalse(units("divided_isles", [*remaining, substitute]), (group, substitute))
        blocked = [("g:1645457", "island-city/TLS"), ("Kupang", "island-city/IDN"),
                   ("orient-bay", "island-land/MAF"), ("maho-beach", "island-land/SXM"), ("SXM", "transit")]
        self.assertFalse(units("divided_isles", blocked))

    def test_island_capitals_overlap_without_substitution(self):
        capitals = [("g:2964574", "island-city/IRL"), ("g:3718426", "island-city/HTI"),
                    ("g:3492908", "island-city/DOM"), ("g:1645457", "island-city/TLS"),
                    ("g:1820906", "island-city/BRN")]
        self.assertEqual(len(units("island_capitals", capitals)), 5)
        self.assertFalse(units("divided_isles", capitals))
        self.assertEqual(units("divided_isles", capitals + [("u:526", "island-land/DOM")]), {"hispaniola"})
        self.assertFalse(units("island_capitals", [("g:1645457", "offshore/TLS")]))

    def test_scope_and_overlap(self):
        self.assertFalse(units("enclave_capitals", [(code, "country") for code in ("LSO", "SMR", "VAT")]))
        self.assertFalse(units("enclave_capitals", [("g:6691831", "airport"), ("Rome", "city")]))
        land = [("u:908", "land")] * 2 + [("u:1", "waters"), ("u:1510", "land")]
        self.assertEqual(units("archipelagos", land), {"u:908"})
        self.assertFalse(units("volcanic_atlas", land))
        self.assertFalse(units("lake_landscapes", [("u:754", "place")]))
        self.assertFalse(units("ocean_shores", [("u:1369", "boat")]))
        rail = [("u:1276", "ride/bernina"), ("u:785", "station"), ("u:944", "place")]
        self.assertFalse(units("rails_of_wonder", rail))
        rail += [("u:1276", "ride/albula"), ("u:785", "ride/semmering"), ("u:944", "ride/darjeeling")]
        self.assertEqual(len(units("rails_of_wonder", rail)), 3)

    def test_classification_and_same_river(self):
        alpine = [("u:1037", "range"), ("u:1237", "range"), ("s:everest", "range")]
        self.assertEqual(units("beyond_the_ridgeline", alpine), {"alps"})
        maya = [("u:129", "civilization"), ("u:411", "civilization")]
        self.assertEqual(units("age_of_civilizations", maya), {"maya"})
        self.assertFalse(units("earth_through_time", [("u:1090", "unknown")]))
        self.assertFalse(units("architectural_dna", [("u:1298", "style"), ("u:1005", "disputed")]))
        danube = [("g:2761369", "river")] * 2 + [("g:3054643", "river"), ("g:2988507", "river")]
        self.assertEqual(len(units("river_chronicles", danube)), 2)
        self.assertEqual(len(units("river_chronicles", danube + [("g:792680", "river")])), 3)

    def test_correction_last_witness_and_quiet_restore(self):
        key = "enclave_capitals"
        row = EDITIONS[key]
        first = [("g:932505", "city"), ("g:3168070", "city")]
        last = ("g:6691831", "city")
        revealed = False
        snapshots = []
        for facts in [first, first + [last, last], first + [last], first, first + [last], first + [last]]:
            complete = len(units(key, facts)) >= int(row["target"])
            snapshots.append((int(row["bonus"]) if complete else 0, complete and not revealed))
            revealed |= complete
        self.assertEqual(snapshots, [(0, False), (125, True), (125, False),
                                     (0, False), (125, False), (125, False)])


if __name__ == "__main__":
    unittest.main()

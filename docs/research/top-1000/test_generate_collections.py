"""Deterministic collection generation on synthetic data."""
import json
from decimal import Decimal
import unittest
from pathlib import Path

from generate_collections import build, matches, validate_definitions
from validate import build_tag_ancestors


def row(key, tags, score="8", category="LANDMARK", country="USA", source=None):
    score = f"{Decimal(score):.2f}" if score else ""
    return [key, key, country, category, source or "https://example.org/" + key,
            "", *([score] * 5), tags]


def definition(limit=2, **filters):
    return {"id": "test-top", "name": "Top test", "limit": limit, "filter": filters}


class CollectionsTest(unittest.TestCase):
    def test_repository_definitions(self):
        definitions = json.loads(Path(__file__).with_name("collection-definitions.json").read_text())
        validate_definitions(definitions)

    def test_rank_and_tie_break(self):
        rows = [row("z", "skyscraper", "9"), row("a", "skyscraper", "9"),
                row("b", "skyscraper", "8"), row("c", "observation-tower", "10")]
        d = definition(tags_any=["skyscraper"])
        result = build(rows, [d], "edition-1")
        self.assertEqual(result, build(reversed(rows), [d], "edition-1"))
        self.assertEqual(["a", "z"], [x["id"] for x in result["collections"][0]["members"]])
        self.assertEqual("ready", result["collections"][0]["status"])

    def test_hundredth_precision_preserves_distinct_weighted_totals(self):
        a, b = row("a", "bridge", "8.00"), row("b", "bridge", "8.00")
        a[10] = "8.01"  # iconic, 10% -> +0.0010
        b[9] = "8.01"   # appeal, 15% -> +0.0015
        result = build([a, b], [definition()], "edition-1")
        self.assertEqual([{"id": "b", "score": "8.0015"},
                          {"id": "a", "score": "8.0010"}],
                         result["collections"][0]["members"])
        self.assertEqual(result, build([b, a], [definition()], "edition-1"))

    def test_generator_rejects_invalid_precision(self):
        a = row("a", "bridge")
        for value in ("8.001", "10.01", "8,01", ""):
            with self.subTest(value=value), self.assertRaises(ValueError):
                a[6] = value
                build([a], [definition(1)])

    def test_preview_and_release_gate(self):
        rows = [row("a", "bridge", ""), row("b", "", "8")]
        result = build(rows, [definition(tags_any=["bridge"])])
        self.assertTrue(result["preview"])
        self.assertEqual(1, result["unclassified"])
        self.assertEqual(1, result["unscored"])
        self.assertEqual("incomplete", result["collections"][0]["status"])
        with self.assertRaises(ValueError):
            build(rows, [definition()], "edition-1")

    def test_insufficient_members(self):
        result = build([row("a", "bridge")], [definition(tags_any=["bridge"])], "edition-1")
        self.assertEqual([], result["collections"][0]["members"])
        self.assertEqual("incomplete", result["collections"][0]["status"])

    def test_no_tags_and_multiple_memberships(self):
        rows = [row("a", "bridge|engineering"), row("b", "-")]
        a = definition(1, tags_any=["bridge"])
        b = {**definition(1, tags_any=["engineering"]), "id": "second-top"}
        result = build(rows, [a, b], "edition-1")
        self.assertEqual([["a"], ["a"]], [[x["id"] for x in c["members"]] for c in result["collections"]])

    def test_geography_and_or_filter(self):
        f = {"categories": ["DESERT"], "tags_any": ["geology"], "match": "any", "countries": ["USA"]}
        self.assertTrue(matches(row("a", "geology", country="CAN|USA"), f))
        self.assertTrue(matches(row("b", "-", category="DESERT"), f))
        self.assertFalse(matches(row("c", "geology", country="CAN"), f))

    def test_invalid_definition(self):
        for d in (definition(0), definition(tags_any=["made-up"]), definition(categories=["MOUNTAIN"])):
            with self.assertRaises(ValueError):
                validate_definitions([d])

    def test_provisional_same_experience_blocks_edition(self):
        rows = [row("a", "bridge"), row("b", "bridge")]
        aliases = {"a": "a", "b": "a"}
        preview = build(rows, [definition()], aliases=aliases)
        self.assertEqual(["a"], preview["same_experience_collisions"])
        self.assertEqual("incomplete", preview["collections"][0]["status"])
        with self.assertRaisesRegex(ValueError, "same-experience"):
            build(rows, [definition()], "edition-1", aliases)

    def test_editorial_source_gate(self):
        with self.assertRaises(ValueError):
            build([row("a", "bridge", source="nomination:editorial")], [definition(1)], "edition-1")


    def test_transitive_inheritance_and_no_reverse_inference(self):
        synagogue = row("s", "synagogue")
        self.assertTrue(matches(synagogue, {"tags_all": ["synagogue", "temple", "sacred-architecture"]}))
        self.assertFalse(matches(synagogue, {"tags_any": ["church", "mosque"]}))
        self.assertTrue(matches(row("c", "cathedral"), {"tags_all": ["church", "temple"]}))
        self.assertFalse(matches(row("t", "temple"), {"tags_any": ["synagogue"]}))
        self.assertFalse(matches(row("m", "mausoleum"), {"tags_any": ["temple"]}))
        self.assertFalse(matches(row("a", "monastery"), {"tags_any": ["temple"]}))

    def test_multiple_parents_and_single_membership(self):
        ancient = row("a", "ancient-temple")
        self.assertTrue(matches(ancient, {"tags_all": ["archaeology", "temple", "sacred-architecture"]}))
        d = definition(1, tags_any=["temple", "sacred-architecture"])
        result = build([ancient], [d], "edition-1")
        self.assertEqual(["a"], [x["id"] for x in result["collections"][0]["members"]])
        self.assertEqual(1, result["collections"][0]["eligible"])

    def test_hierarchy_validation(self):
        definitions = {"a": "", "b": "", "c": ""}
        self.assertEqual(frozenset({"a", "b", "c"}),
                         build_tag_ancestors(definitions, {"a": ["b", "c"]})["a"])
        for invalid in ({"a": ["missing"]}, {"missing": ["a"]},
                        {"a": ["a"]}, {"a": ["b"], "b": ["a"]},
                        {"a": ["b", "b"]}, {"a": "b"}, {"a": []}):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                build_tag_ancestors(definitions, invalid)



    def test_cross_domain_hierarchy(self):
        self.assertTrue(matches(row("d", "dam"), {"tags_all": ["water-infrastructure", "infrastructure"]}))
        self.assertFalse(matches(row("b", "bridge"), {"tags_any": ["engineering"]}))
        self.assertTrue(matches(row("c", "cathedral"), {"tags_all": ["architecture", "cultural-site"]}))
        self.assertTrue(matches(row("f", "fjord"), {"tags_all": ["water-feature", "geology", "natural-wonder"]}))
        self.assertFalse(matches(row("d", "dune"), {"tags_any": ["desert-formation"]}))
        self.assertFalse(matches(row("a", "natural-arch"), {"tags_any": ["bridge"]}))
        self.assertTrue(matches(row("m", "art-museum"), {"tags_all": ["museum", "cultural-site"]}))


    def test_urban_cultural_hierarchy(self):
        self.assertTrue(matches(row("g", "botanical-garden"), {"tags_all": ["garden", "designed-landscape", "cultural-site"]}))
        self.assertTrue(matches(row("o", "opera-house"), {"tags_all": ["performing-arts-venue", "cultural-site"]}))
        self.assertTrue(matches(row("q", "historic-quarter"), {"tags_all": ["urban-site", "cultural-site"]}))
        self.assertTrue(matches(row("s", "city-square"), {"tags_all": ["public-space", "urban-site"]}))
        self.assertTrue(matches(row("m", "natural-history-museum"), {"tags_all": ["science-museum", "museum"]}))
        self.assertTrue(matches(row("a", "ancient-theatre"), {"tags_any": ["archaeology"]}))
        self.assertFalse(matches(row("a", "ancient-theatre"), {"tags_any": ["opera-house", "performing-arts-venue"]}))
        self.assertFalse(matches(row("o", "observatory"), {"tags_any": ["observation-tower"]}))


    def test_wildlife_experience_hierarchy(self):
        self.assertTrue(matches(row("w", "whale-shark-watching"), {"tags_all": ["shark-watching", "marine-wildlife", "wildlife-site"]}))
        self.assertFalse(matches(row("w", "whale-shark-watching"), {"tags_any": ["whale-watching", "cetacean-watching", "dive-site"]}))
        self.assertTrue(matches(row("p", "penguin-colony"), {"tags_all": ["birdwatching", "seabird-colony", "wildlife-site"]}))
        self.assertTrue(matches(row("g", "gorilla-watching"), {"tags_all": ["primate-watching", "wildlife-site"]}))
        self.assertFalse(matches(row("g", "gorilla-watching"), {"tags_any": ["wildlife-conservation-centre", "safari-site"]}))
        self.assertTrue(matches(row("d", "wreck-dive"), {"tags_all": ["dive-site", "underwater-site"]}))
        self.assertFalse(matches(row("r", "coral-reef"), {"tags_any": ["dive-site"]}))
        self.assertTrue(matches(row("i", "ice-phenomenon"), {"tags_all": ["natural-phenomenon", "ice-feature", "natural-wonder"]}))


    def test_archaeology_civilization_hierarchy(self):
        self.assertTrue(matches(row("g", "pyramid|ancient-egypt"), {"tags_all": ["pyramid", "ancient-egypt", "ancient-civilization-site", "archaeology"]}))
        self.assertFalse(matches(row("p", "pyramid"), {"tags_any": ["ancient-egypt", "ancient-rome", "archaeological-tomb"]}))
        self.assertTrue(matches(row("d", "dolmen"), {"tags_all": ["megalithic-site", "archaeological-tomb", "archaeology"]}))
        self.assertTrue(matches(row("r", "petroglyph-site"), {"tags_all": ["rock-art", "archaeology"]}))
        self.assertFalse(matches(row("f", "fossil-site"), {"tags_any": ["archaeology", "prehistoric-site"]}))
        self.assertFalse(matches(row("r", "archaeological-replica"), {"tags_any": ["archaeology", "cave-art"]}))


    def test_landscape_hierarchy_and_primary_category_union(self):
        self.assertTrue(matches(row("c", "coastal-cliff"), {"tags_all": ["cliff", "shore-feature", "natural-wonder"]}))
        self.assertTrue(matches(row("c", "sea-cave"), {"tags_all": ["cave", "shore-feature"]}))
        self.assertTrue(matches(row("i", "ice-cave"), {"tags_all": ["cave", "ice-feature", "geology"]}))
        self.assertTrue(matches(row("v", "volcanic-crater"), {"tags_all": ["crater", "volcanic-landform"]}))
        self.assertFalse(matches(row("i", "impact-crater"), {"tags_any": ["volcanic-landform"]}))
        self.assertFalse(matches(row("p", "mountain-pass"), {"tags_any": ["mountain-peak"]}))
        self.assertFalse(matches(row("v", "viewpoint"), {"tags_any": ["natural-viewpoint"]}))
        d = definition(2, categories=["WATERFALL"], tags_any=["waterfall"], match="any")
        result = build([row("a", "-", category="WATERFALL"), row("b", "waterfall"), row("c", "bridge")], [d], "edition-1")
        self.assertEqual(["a", "b"], [x["id"] for x in result["collections"][0]["members"]])


    def test_transport_industry_and_modern_icons(self):
        self.assertTrue(matches(row("r", "mountain-railway"), {"tags_all": ["rail-infrastructure", "transport-infrastructure"]}))
        self.assertFalse(matches(row("r", "mountain-railway"), {"tags_any": ["scenic-railway", "engineering"]}))
        self.assertFalse(matches(row("c", "aerial-cableway"), {"tags_any": ["funicular", "rail-infrastructure"]}))
        self.assertTrue(matches(row("s", "space-museum"), {"tags_all": ["space-heritage", "science-museum", "museum"]}))
        self.assertFalse(matches(row("s", "space-museum"), {"tags_any": ["spaceport"]}))
        self.assertTrue(matches(row("m", "salt-mine"), {"tags_all": ["mine", "industrial-heritage"]}))
        self.assertFalse(matches(row("s", "saltworks"), {"tags_any": ["salt-mine"]}))
        self.assertFalse(matches(row("w", "land-wreck"), {"tags_any": ["wreck-dive"]}))
        self.assertFalse(matches(row("t", "historic-tower"), {"tags_any": ["observation-tower"]}))


    def test_ecosystem_and_designation_independence(self):
        self.assertTrue(matches(row("p", "national-park"), {"tags_any": ["protected-area"]}))
        self.assertFalse(matches(row("p", "national-park"), {"tags_any": ["natural-wonder", "wildlife-site", "forest"]}))
        self.assertTrue(matches(row("m", "marine-protected-area"), {"tags_any": ["protected-area"]}))
        self.assertFalse(matches(row("m", "marine-protected-area"), {"tags_any": ["dive-site", "national-park", "coral-reef"]}))
        self.assertTrue(matches(row("f", "forest"), {"tags_any": ["natural-wonder"]}))
        self.assertFalse(matches(row("f", "forest"), {"tags_any": ["protected-area"]}))
        self.assertTrue(matches(row("b", "coastal-blowhole"), {"tags_all": ["geology", "shore-feature"]}))
        self.assertFalse(matches(row("b", "coastal-blowhole"), {"tags_any": ["sea-cave"]}))
        self.assertFalse(matches(row("a", "atoll"), {"tags_any": ["dive-site", "island-landscape"]}))
        self.assertFalse(matches(row("d", "desert-landscape"), {"tags_any": ["dune"]}))

if __name__ == "__main__":
    unittest.main()

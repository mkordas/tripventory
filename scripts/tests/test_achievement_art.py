"""Verify the bundled achievement illustrations against the canonical catalogues."""
import hashlib
import json
from pathlib import Path
import re
import unittest
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
CAT = ROOT / "backend/src/main/resources/catalogue"
COMMON = ROOT / "composeApp/src/commonMain"
PRODUCT = ROOT / "docs/product"


def data_lines(path):
    return [line for line in path.read_text(encoding="utf-8").splitlines()
            if line and not line.startswith("#")]


def canonical_id(parent, links):
    # Mirrors CuratedSightCatalogLoader and UnescoCatalogLoader, including curated owners.
    if parent.startswith("unesco-"):
        ref = parent.removeprefix("unesco-")
        if ref not in links:
            digest = hashlib.md5(f"UNESCO_WHC:SITE:{ref}".encode(), usedforsecurity=False)
            return uuid.UUID(bytes=digest.digest(), version=3)
        parent = links[ref]
    digest = hashlib.md5(f"TRIPVENTORY_SIGHT:{parent}".encode(), usedforsecurity=False)
    return uuid.UUID(bytes=digest.digest())


class AchievementArtTest(unittest.TestCase):
    def test_exact_milestone_keys(self):
        links = {}
        for line in data_lines(CAT / "sets/unesco-curated-map.tsv")[1:]:
            slug, ref, *_ = line.split("\t")
            links[ref] = slug
        expected = {}
        for line in data_lines(CAT / "attraction-achievements.tsv")[1:]:
            parent, slug, *_ = line.split("\t")
            expected[f"{canonical_id(parent, links)}/{slug}"] = parent
        actual = {}
        drawings = set()
        for file in (COMMON / "composeResources/files/milestones").glob("*.tsv"):
            for line in data_lines(file):
                key, parent, layers = line.split("\t")
                self.assertEqual(file.stem, key[0])
                self.assertNotIn(key, actual)
                self.assertNotIn(layers, drawings)
                for layer in layers.split("|"):
                    self.assertRegex(layer, r"^[A-F0-9]{6}:M[0-9 .a-zA-Z,-]+$")
                actual[key] = parent
                drawings.add(layers)
        self.assertEqual(expected, actual)

    def test_family_art(self):
        families = json.loads((CAT / "achievements.json").read_text())["families"]
        mapping = (COMMON / "kotlin/io/tripventory/compose/achievements/TrophyIllustration.kt").read_text()
        # All platforms render the same authored, fill-only 80 × 64 paths.
        android = "{http://schemas.android.com/apk/res/android}"
        drawings = set()
        for family in families:
            key = family["id"]
            self.assertIn(f'"{key}" -> Res.drawable.trophy_{key}', mapping)
            root = ET.parse(COMMON / f"composeResources/drawable/trophy_{key}.xml").getroot()
            self.assertEqual(root.tag, "vector", key)
            self.assertEqual(
                tuple(root.get(android + attr) for attr in ("width", "height", "viewportWidth", "viewportHeight")),
                ("80dp", "64dp", "80", "64"),
                key,
            )
            layers = []
            for layer in root:
                self.assertEqual(layer.tag, "path", key)
                self.assertEqual(set(layer.attrib), {android + "fillColor", android + "pathData"}, key)
                color = layer.get(android + "fillColor")
                path = layer.get(android + "pathData")
                self.assertRegex(color, r"^#[A-Fa-f0-9]{6}$")
                self.assertRegex(path, r"^M[0-9 .a-zA-Z,-]+$")
                layers.append((color, path))
            self.assertTrue(layers, key)
            self.assertNotIn(tuple(layers), drawings, f"Duplicate family illustration: {key}")
            drawings.add(tuple(layers))

    def test_travel_pattern_preview_matches_live_paths_and_has_all_staged_ids(self):
        svg = "{http://www.w3.org/2000/svg}"
        android = "{http://schemas.android.com/apk/res/android}"
        root = ET.parse(PRODUCT / "achievement-art/travel_patterns.svg").getroot()
        groups = {g.attrib["id"]: g for g in root.findall(svg + "g")}
        families = {f["id"] for f in json.loads((CAT / "achievements.json").read_text())["families"]}
        live = set(groups) & families
        self.assertEqual(9, len(live))
        self.assertEqual(24, len(groups))
        staged = set(re.findall(r"^\| `([a-z_]+)` /", (PRODUCT / "TRAVEL_PATTERN_TROPHIES.md").read_text(), re.MULTILINE))
        self.assertEqual(set(groups) - live, staged)
        for name in live:
            preview = [(p.get("fill"), p.get("d")) for p in groups[name].findall(".//" + svg + "path")]
            vector = ET.parse(COMMON / f"composeResources/drawable/trophy_{name}.xml").getroot()
            self.assertEqual(preview, [(p.get(android + "fillColor"), p.get(android + "pathData")) for p in vector], name)

    def test_journey_preview_matches_live_paths(self):
        svg = "{http://www.w3.org/2000/svg}"
        android = "{http://schemas.android.com/apk/res/android}"
        root = ET.parse(PRODUCT / "achievement-art/journey_collectors.svg").getroot()
        groups = {g.attrib["id"]: g for g in root.findall(svg + "g")}
        expected = {"many_doors", "islands_by_sea", "sky_secrets", "waymarked_world",
                    "roads_with_a_name", "gateway_constellation",
                    *{f"cabin_under_{n}" for n in (100, 50, 25, 15, 5)}}
        self.assertEqual(expected, set(groups))
        for name, group in groups.items():
            preview = [(p.get("fill"), p.get("d")) for p in group.findall(".//" + svg + "path")]
            vector = ET.parse(COMMON / f"composeResources/drawable/trophy_{name}.xml").getroot()
            self.assertEqual(preview, [(p.get(android + "fillColor"), p.get(android + "pathData")) for p in vector], name)

    def test_future_collections(self):
        atlas = (PRODUCT / "NEXT_HORIZON_ATLAS_EXPANSION.md").read_text()
        for name, catalog, group in [
            ("country_seals", "country-seals-proposal", "groups"),
            ("curiosities", "curiosities", "curiosities"),
        ]:
            entries = json.loads((PRODUCT / f"{catalog}.json").read_text())[group]
            self.assertEqual({row["id"] for row in entries}, self.art_ids(name))
        for name, section in [("candidate_seals", "B"), ("divided_isles", "C"), ("atlas_series", "D")]:
            block = atlas.split(f"## {section}.")[1].split("## ")[0]
            ids = set(re.findall(r"^\| [^|]+ / ([a-z_]+) \|", block, re.MULTILINE))
            ids -= {"alias", "candidate", "slug"}
            if name == "atlas_series":
                ids.add("divided_isles")
            self.assertEqual(ids, self.art_ids(name))
        self.assertEqual({"catalan_quartet"}, self.art_ids("regional_voices"))

    def test_country_seals_bundle_matches_svg_and_catalogue(self):
        svg = "{http://www.w3.org/2000/svg}"
        doc = ET.parse(PRODUCT / "achievement-art/country_seals.svg").getroot()
        groups = {g.attrib["id"]: g for g in doc.findall(svg + "g")}
        catalogue = json.loads((CAT / "sets/country-seals.json").read_text(encoding="utf-8"))
        expected = {row["slug"]: (row["region"], row["scope"]) for row in catalogue["groups"]}
        tsv = COMMON / "composeResources/files/seals/country-seals.tsv"
        actual = {}
        drawings = set()
        for line in data_lines(tsv):
            slug, region, scope, layers = line.split("\t")
            self.assertNotIn(slug, actual)
            self.assertNotIn(layers, drawings)
            actual[slug] = (region, scope)
            drawings.add(layers)
            svg_layers = [
                f"{p.attrib['fill'].lstrip('#').upper()}:{p.attrib['d'].strip()}"
                for p in groups[slug].findall(".//" + svg + "path")
            ]
            self.assertEqual("|".join(svg_layers), layers, slug)
        self.assertEqual(expected, actual)

    def art_ids(self, name):
        doc = ET.parse(PRODUCT / f"achievement-art/{name}.svg")
        groups = doc.findall("{http://www.w3.org/2000/svg}g")
        ids = {group.attrib["id"] for group in groups}
        self.assertEqual(len(ids), len(groups))
        return ids

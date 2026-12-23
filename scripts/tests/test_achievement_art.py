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
        for family in families:
            key = family["id"]
            self.assertIn(f'"{key}" -> Res.drawable.trophy_{key}', mapping)
            ET.parse(COMMON / f"composeResources/drawable/trophy_{key}.xml")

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

    def art_ids(self, name):
        doc = ET.parse(PRODUCT / f"achievement-art/{name}.svg")
        groups = doc.findall("{http://www.w3.org/2000/svg}g")
        ids = {group.attrib["id"] for group in groups}
        self.assertEqual(len(ids), len(groups))
        return ids

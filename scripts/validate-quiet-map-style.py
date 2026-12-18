#!/usr/bin/env python3
"""Offline regression checks for the quiet dark map style."""
import json
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
STYLE = ROOT / "composeApp/src/commonMain/composeResources/files/map/tripventory-quiet-dark.style.json"

class QuietMapStyleTest(unittest.TestCase):
    def setUp(self):
        self.style = json.loads(STYLE.read_text(encoding="utf-8"))
        self.layers = {layer["id"]: layer for layer in self.style["layers"]}

    def test_structure(self):
        self.assertEqual(self.style["version"], 8)
        self.assertEqual(len(self.layers), len(self.style["layers"]))
        self.assertLess(STYLE.stat().st_size, 512 * 1024)
        for layer in self.layers.values():
            if layer["type"] != "background":
                self.assertIn(layer["source"], self.style["sources"])
                self.assertTrue(layer["source-layer"])
        self.assertIn("OpenStreetMap", self.style["sources"]["openmaptiles"]["attribution"])

    def test_road_hierarchy(self):
        classes = set()
        for name in ("road-minor", "road-secondary", "road-major"):
            classes.update(self.layers[name]["filter"][2][1])
        self.assertTrue({"motorway", "trunk", "primary", "secondary", "tertiary", "minor", "path"} <= classes)

    def test_language_contract(self):
        groups = self.style["metadata"]["tripventory:language-layers"]
        self.assertEqual(set(groups), {"en", "pl", "de", "es", "fr", "it", "pt"})
        for language, ids in groups.items():
            self.assertEqual(len(ids), 3)
            for layer_id in ids:
                layer = self.layers[layer_id]
                expected = [["get", "name:" + language]]
                if language != "en":
                    expected.append(["get", "name:en"])
                expected.append(["get", "name"])
                self.assertEqual(layer["layout"]["text-field"], ["coalesce", *expected])
                self.assertEqual(layer["layout"].get("visibility", "visible"), "visible" if language == "en" else "none")
                if "town" in layer_id:
                    self.assertGreaterEqual(layer["minzoom"], 9)
        self.assertEqual({i for ids in groups.values() for i in ids}, {i for i, layer in self.layers.items() if layer["type"] == "symbol"})

if __name__ == "__main__":
    unittest.main()

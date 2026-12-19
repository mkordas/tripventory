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

    def test_text_only_layers_do_not_request_sprites(self):
        self.assertNotIn("sprite", self.style)
        for layer in self.layers.values():
            self.assertNotIn("icon-image", layer.get("layout", {}))
            self.assertFalse(any(key.endswith("-pattern") for key in layer.get("paint", {})))

    def test_road_hierarchy(self):
        classes = set()
        for name in ("road-minor", "road-secondary", "road-major"):
            classes.update(self.layers[name]["filter"][2][1])
        self.assertTrue({"motorway", "trunk", "primary", "secondary", "tertiary", "minor", "path"} <= classes)

    def test_empty_cluster_contrast(self):
        palette = ROOT / "composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/map/MapNodeLayer.kt"
        import re
        source = palette.read_text(encoding="utf-8")
        def color(name):
            return "#" + re.search(r"\b" + name + r" = Color\(0xFF([0-9A-Fa-f]{6})\)", source).group(1)
        def luminance(value):
            rgb = [int(value[i:i+2], 16) / 255 for i in (1, 3, 5)]
            linear = [v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4 for v in rgb]
            return sum(v * w for v, w in zip(linear, (0.2126, 0.7152, 0.0722)))
        ring = luminance(color("clusterTrack"))
        backgrounds = [color("clusterFill")]
        for name in ("background", "water", "landcover-forest", "urban"):
            paint = self.layers[name]["paint"]
            backgrounds.append(paint.get("fill-color", paint.get("background-color")))
        for background in backgrounds:
            low, high = sorted((ring, luminance(background)))
            self.assertGreaterEqual((high + 0.05) / (low + 0.05), 3.5, background)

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

import importlib.util
import pathlib
import re
import unittest
import xml.etree.ElementTree as ElementTree

ROOT = pathlib.Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("map_tiles_render", ROOT / "scripts/map-tiles/render.py")
render = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(render)


class MapTilesTest(unittest.TestCase):
    def test_app_asks_for_exactly_the_area_that_is_drawn(self):
        source = (ROOT / "composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/map/OfflineRegionSource.kt").read_text()
        box = re.search(r"GeoBounds\(south = ([\d.]+), west = ([\d.]+), north = ([\d.]+), east = ([\d.]+)\), setOf\(\"POL\"\)", source)
        south, west, north, east = map(float, box.groups())
        self.assertEqual((west, south, east, north), render.REGIONS["poland"])
        self.assertIn("maxZoom = 13,", source)

    def test_blocks_cover_every_tile_once(self):
        box = render.REGIONS["poland"]
        for z in (3, 9, 13):
            x0, x1, y0, y1 = render.tile_range(box, z)
            tiles = [(x, y) for _, bx, by, _ in render.blocks(box, z, z)
                     for x in range(max(bx, x0), min(bx + render.META, x1 + 1))
                     for y in range(max(by, y0), min(by + render.META, y1 + 1))]
            self.assertEqual(len(tiles), len(set(tiles)))
            self.assertEqual(len(tiles), (x1 - x0 + 1) * (y1 - y0 + 1))

    def test_style_is_valid_and_uses_only_openstreetmap_layers(self):
        for z in range(3, 15):
            root = ElementTree.fromstring(render.style_xml("poland.pmtiles", z))
            layers = {p.text for p in root.iter("Parameter") if p.get("name") == "layer"}
            self.assertNotIn("landcover", layers)
            self.assertIn("places", layers)


if __name__ == "__main__":
    unittest.main()

import json
import pathlib
import re
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ElementTree

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/map-tiles"))
import pack  # noqa: E402
import render  # noqa: E402

APP = ROOT / "composeApp/src/commonMain/kotlin/io/tripventory/compose"


class MapTilesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rings = pack.outlines()

    def test_limits_and_countries_match_the_app(self):
        limit = re.search(r"MAX_OFFLINE_REGION_TILES: Int = ([\d_]+)", (APP / "explore/map/OfflineRegionStore.kt").read_text())
        self.assertLessEqual(pack.MAX_TILES, int(limit.group(1).replace("_", "")))
        source = (APP / "map/WorldMapData.kt").read_text()
        for key in pack.SUBUNITS:
            self.assertIn(f'"{key}"', source)
            self.assertIn(key, self.rings)
        self.assertEqual([], [key for key in set(self.rings) - pack.SUBUNITS if not re.fullmatch(r"[A-Z]{3}|[A-Z_]+", key)])

    def test_small_countries_get_more_detail_than_large_ones(self):
        depth = {key: max(pack.base_plan(self.rings[key])) for key in ("VAT", "POL", "USA", "FJI")}
        self.assertEqual(depth["VAT"], pack.MAX_ZOOM)
        self.assertGreater(depth["POL"], depth["USA"])
        self.assertGreaterEqual(depth["USA"], 6)
        # Fiji lies on both sides of the date line; the ocean between must not be counted as land.
        self.assertGreater(depth["FJI"], 9)

    def test_plan_covers_the_country_without_gaps(self):
        plan = pack.base_plan(self.rings["POL"])
        for lon, lat in ((21.01, 52.23), (19.94, 50.06), (14.55, 53.43), (22.57, 51.25)):
            for z, tiles in plan.items():
                x, y = pack.project(lon, lat, z)
                self.assertIn((int(x), int(y)), tiles)

    def test_cities_stay_within_the_limit(self):
        plan = pack.base_plan(self.rings["POL"])
        base = max(plan)
        names = pack.city_plan(plan, [(f"City {i}", 400_000, 15 + i / 5, 51.5) for i in range(40)])
        self.assertTrue(0 < len(names) < 40)
        self.assertLessEqual(sum(map(len, plan.values())), pack.MAX_TILES)
        self.assertEqual(set(range(3, 14)), set(plan))
        self.assertGreater(pack.MAX_ZOOM, base)

    def test_runs_keep_the_order_the_app_expects(self):
        # The app's own test reads the same example: OfflineRegionPlanTest.headerSaysWhereEachTileStarts.
        self.assertEqual([[3, 2, 4, 5], [4, 5, 9, 9]], pack.runs_of({4: {(9, 5)}, 3: {(5, 2), (4, 2)}}))

    def test_index_is_what_the_app_bundles(self):
        with tempfile.TemporaryDirectory() as folder:
            entry = {"head": 99, "levels": [[3, 1, 9]], "base": 3, "cities": [], "cityCount": 0}
            pathlib.Path(folder, "MCO.json").write_text(json.dumps(entry))
            made = json.loads(pack.index(pathlib.Path(folder), "https://maps.example/20261231"))
        bundled = json.loads((ROOT / "composeApp/src/commonMain/composeResources/files/map/offline_countries.json").read_text())
        self.assertEqual({"MCO": entry}, made["countries"])
        self.assertEqual(set(made), set(bundled))

    def test_style_is_valid_and_uses_only_openstreetmap_layers(self):
        for z in range(3, 15):
            root = ElementTree.fromstring(render.style_xml("world.pmtiles", z))
            layers = {p.text for p in root.iter("Parameter") if p.get("name") == "layer"}
            self.assertNotIn("landcover", layers)
            self.assertIn("places", layers)


if __name__ == "__main__":
    unittest.main()

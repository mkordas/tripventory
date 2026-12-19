import copy
import importlib.util
import json
import shutil
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("gps_visit_profiles", REPO_ROOT / "scripts/generate-gps-visit-profiles.py")
GEN = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(GEN)

CATALOGUE = REPO_ROOT / "backend/src/main/resources/catalogue"
LANDMARK = "a0000000-0000-4000-8000-000000000001"
NESTED = "a0000000-0000-4000-8000-000000000002"
SQUARE = [[[2.29, 48.857], [2.30, 48.857], [2.30, 48.861], [2.29, 48.861], [2.29, 48.857]]]


def profile(pid=LANDMARK, **overrides):
    base = {
        "geoEntityId": pid,
        "version": 1,
        "mode": "AUTO",
        "pointRole": "VISIT_ZONE",
        "visitZones": [{"id": "grounds", "rings": copy.deepcopy(SQUARE)}],
        "exclusions": [{"id": "road", "kind": "ROAD", "circle": {"lat": 48.857, "lon": 2.295, "radiusM": 20}}],
        "exclusionsReviewed": True,
        "sources": [{"url": "https://example.org/plan", "licence": "CC BY 4.0", "attribution": "Synthetic fixture"}],
        "reviewedOn": "2026-12-01",
        "reviewer": "fixture-reviewer",
    }
    base.update(overrides)
    return base


class GpsVisitProfilesTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.catalogue = Path(self.temp.name)
        (self.catalogue / GEN.PROFILES).mkdir()
        shutil.copy2(CATALOGUE / GEN.CLASSES, self.catalogue / GEN.CLASSES)
        self.categories = GEN.category_codes()

    def tearDown(self):
        self.temp.cleanup()

    def write_shard(self, shard, profiles):
        body = {"schemaVersion": 1, "shard": shard, "profiles": profiles}
        (self.catalogue / GEN.PROFILES / f"{shard}.json").write_text(json.dumps(body), encoding="utf-8")

    def run_gen(self, write):
        return GEN.run(self.catalogue, write, self.categories)

    def test_committed_catalogue_is_valid_and_indexed(self):
        self.assertEqual(0, GEN.main(["--check"]))

    def test_write_indexes_and_check_detects_stale_index(self):
        self.write_shard("a", [profile(NESTED, compatibleWith=[LANDMARK]), profile(compatibleWith=[NESTED])])
        self.assertEqual(1, self.run_gen(False))
        self.assertEqual(0, self.run_gen(True))
        self.assertEqual(0, self.run_gen(False))
        index = json.loads((self.catalogue / GEN.PROFILES / "index.json").read_text())
        self.assertEqual(["a"], index["shards"])
        self.assertEqual({LANDMARK, NESTED}, set(index["profiles"]))
        shard = json.loads((self.catalogue / GEN.PROFILES / "a.json").read_text())
        self.assertEqual([LANDMARK, NESTED], [p["geoEntityId"] for p in shard["profiles"]])

    def test_changed_profile_requires_version_bump(self):
        self.write_shard("a", [profile()])
        self.run_gen(True)
        self.write_shard("a", [profile(dwellSeconds=600)])
        with self.assertRaisesRegex(GEN.ProfileError, "bump version"):
            self.run_gen(True)
        self.write_shard("a", [profile(dwellSeconds=600, version=2)])
        self.assertEqual(0, self.run_gen(True))

    def test_profile_outside_its_shard_and_asymmetric_compatibility_are_rejected(self):
        self.write_shard("b", [profile()])
        with self.assertRaisesRegex(GEN.ProfileError, "outside shard"):
            self.run_gen(True)
        (self.catalogue / GEN.PROFILES / "b.json").unlink()
        self.write_shard("a", [profile(compatibleWith=[NESTED]), profile(NESTED)])
        with self.assertRaisesRegex(GEN.ProfileError, "both profiles"):
            self.run_gen(True)

    def test_auto_needs_individual_review_and_zone(self):
        self.assertIn("AUTO requires a reviewed visit zone", GEN.profile_problems(profile(visitZones=[])))
        self.assertIn("reviewer is required", GEN.profile_problems(profile(reviewer=" ")))
        self.assertIn("at least one rights-checked source is required", GEN.profile_problems(profile(sources=[])))
        self.assertIn("reviewedOn must be an ISO date", GEN.profile_problems(profile(reviewedOn="soon")))
        self.assertEqual([], GEN.profile_problems(profile()))

    def test_off_profiles_carry_reason_and_no_zones(self):
        off = {"geoEntityId": LANDMARK, "version": 1, "mode": "OFF", "pointRole": "VISIT_ZONE", "offReason": "UNSAFE"}
        self.assertEqual([], GEN.profile_problems(off))
        self.assertIn("OFF profile must not carry zones", GEN.profile_problems(dict(off, visitZones=[{"id": "z", "rings": SQUARE}])))

    def test_circle_zone_needs_justification(self):
        circle = {"id": "c", "circle": {"lat": 48.858, "lon": 2.294, "radiusM": 60}}
        self.assertIn("zone c: circle needs justification", GEN.profile_problems(profile(visitZones=[circle])))

    def test_geometry_rules(self):
        bowtie = [[[0, 0], [2, 1], [2, 0], [0, 2], [0, 0]]]
        self.assertEqual("ring self-intersects", GEN.geometry_problem({"rings": bowtie}))
        self.assertEqual("ring must be closed", GEN.geometry_problem({"rings": [[[0, 0], [1, 0], [1, 1], [0, 1]]]}))
        jump = [[[179.9, 0], [-179.9, 0], [-179.9, 0.1], [179.9, 0.1], [179.9, 0]]]
        self.assertEqual("ring longitudes must be continuous", GEN.geometry_problem({"rings": jump}))
        across = [[[179.99, -16.8], [180.01, -16.8], [180.01, -16.79], [179.99, -16.79], [179.99, -16.8]]]
        self.assertIsNone(GEN.geometry_problem({"id": "fiji", "rings": across}))
        hole_out = SQUARE + [[[3, 48], [3.1, 48], [3.1, 48.1], [3, 48.1], [3, 48]]]
        self.assertEqual("hole outside outer ring", GEN.geometry_problem({"rings": hole_out}))
        self.assertEqual("exactly one of circle or rings is required", GEN.geometry_problem({"id": "x"}))

    def test_polygon_holes_cannot_cross_touch_overlap_or_nest(self):
        outer = [[0, 0], [6, 0], [6, 6], [4, 6], [4, 2], [2, 2], [2, 6], [0, 6], [0, 0]]
        crossing = [[1, 5], [5, 5], [3, 1], [1, 5]]
        self.assertEqual("hole outside outer ring", GEN.geometry_problem({"rings": [outer, crossing]}))

        def box(w, s, e, n):
            return [[w, s], [e, s], [e, n], [w, n], [w, s]]

        outer, first = box(0, 0, 10, 10), box(2, 2, 5, 5)
        for hole in (box(4, 4, 6, 6), box(3, 3, 4, 4), box(5, 3, 6, 4)):
            with self.subTest(hole=hole):
                self.assertEqual("holes overlap or touch", GEN.geometry_problem({"rings": [outer, first, hole]}))
        self.assertIsNone(GEN.geometry_problem({"rings": [outer, first, box(6, 6, 8, 8)]}))

    def test_class_table_matches_categories_and_keeps_contract_caps(self):
        text = (CATALOGUE / GEN.CLASSES).read_text()
        classes = GEN.parse_classes(text, self.categories)
        self.assertEqual("SUGGEST", classes["PEAK"]["mode"])
        self.assertEqual("SUGGEST", classes["CAVE"]["mode"])
        with self.assertRaisesRegex(GEN.ProfileError, "suggestion-only"):
            GEN.parse_classes(text.replace("PEAK\tSUGGEST", "PEAK\tAUTO"), self.categories)
        with self.assertRaisesRegex(GEN.ProfileError, "classes must be exactly"):
            GEN.parse_classes(text, self.categories | {"NEW_CATEGORY"})


if __name__ == "__main__":
    unittest.main()

"""Synthetic tests for identity resolution and spatial review."""
import math
import random
import tempfile
import unittest
from pathlib import Path

from audit_coordinates import (EARTH_RADIUS_M, audit, distance, load_catalogue, point,
                               proximity_pairs, read_approvals, require_ready, resolve, xyz)


def row(key, country="USA", source="https://whc.unesco.org/en/list/1/"):
    return [key, key, country, "LANDMARK", source, "", "", "", "", "", "", "-"]


def p(lat, lon, identity="curated:x", countries="USA"):
    return point(lat, lon, countries, identity, identity)


class CoordinatesTest(unittest.TestCase):
    def test_exact_identity_and_no_source_url_inference(self):
        catalogue = {"curated:a": p(1, 2), "unesco:1": p(3, 4, "unesco:1")}
        pool = {key: row(key) for key in ("a", "unesco-1", "component-of-1")}
        result = resolve(pool, catalogue, {}, {})
        self.assertEqual({"a", "unesco-1"}, set(result))
        self.assertIs(result["a"], catalogue["curated:a"])

    def test_explicit_mapping_and_sparse_new_points(self):
        pool = {key: row(key) for key in ("a", "b")}
        target = p(1, 2, "unesco:1")
        mappings = {"a": {"target": "unesco:1", "source": "https://example.org/a", "reason": "same site"}}
        additions = {"b": {"latitude": "2", "longitude": "3", "source": "https://example.org/b"}}
        result = resolve(pool, {"unesco:1": target}, mappings, additions)
        self.assertEqual(target.identity, result["a"].identity)
        self.assertEqual("research:a", result["a"].entity_identity)
        self.assertEqual((target.latitude, target.longitude), (result["a"].latitude, result["a"].longitude))
        self.assertEqual(2, result["b"].latitude)
        with self.assertRaises(ValueError):
            resolve(pool, {"unesco:1": target}, mappings, {"a": additions["b"]})
        with self.assertRaises(ValueError):
            resolve(pool, {"curated:b": target}, {}, additions)
        with self.assertRaises(ValueError):
            resolve(pool, {}, mappings, {})
        with self.assertRaises(ValueError):
            resolve(pool, {"curated:a": p(1, 2, countries="CAN")}, {}, {})

    def test_explicit_semantic_identity_is_not_inferred_from_anchor(self):
        target = p(1, 2, "unesco:1")
        catalogue = {"unesco:1": target}
        pool = {"a": row("a")}
        mappings = {"a": {"target": "unesco:1", "source": "https://example.org/a", "reason": "Reviewed source"}}
        self.assertEqual("research:a", resolve(pool, catalogue, mappings, {})["a"].entity_identity)
        self.assertEqual("unesco:1", resolve(pool, catalogue, mappings, {}, {"a": "unesco:1"})["a"].entity_identity)
        with self.assertRaisesRegex(ValueError, "differs from anchor"):
            resolve(pool, catalogue, mappings, {}, {"a": "unesco:2"})

    def test_reviewed_achievement_territory_narrowing(self):
        target = p(45, 6, "achievement:mountain/view", countries="FRA|ITA")
        catalogue = {"achievement:mountain/view": target}
        mapping = {"target": "achievement:mountain/view", "source": "https://example.org/view",
                   "reason": "Reviewed achievement territory: French summit"}
        resolved = resolve({"a": row("a", "FRA")}, catalogue, {"a": mapping}, {})["a"]
        self.assertEqual(target.identity, resolved.identity)
        self.assertEqual("research:a", resolved.entity_identity)
        with self.assertRaises(ValueError):
            resolve({"a": row("a", "CHE")}, catalogue, {"a": mapping}, {})
        with self.assertRaises(ValueError):
            resolve({"a": row("a", "FRA")}, catalogue, {"a": {**mapping, "reason": "name match"}}, {})

    def test_invalid_coordinates(self):
        for lat, lon in (("NaN", 1), (91, 0), (0, 181), (0, "inf")):
            with self.subTest(lat=lat, lon=lon), self.assertRaises(ValueError):
                p(lat, lon)

    def test_spatial_hash_matches_brute_force_at_poles_dateline_and_random_clusters(self):
        rng = random.Random(12)
        points = {"east": p(0, 179.99), "west": p(0, -179.99),
                  "north1": p(89.99, 0), "north2": p(89.99, 180)}
        for cluster in range(10):
            lat, lon = rng.uniform(-85, 85), rng.uniform(-175, 175)
            for i in range(20):
                points[f"{cluster}-{i}"] = p(lat + rng.uniform(-.06, .06), lon + rng.uniform(-.06, .06))
        expected = {(a, b) for a in points for b in points if a < b
                    and distance(xyz(points[a]), xyz(points[b])) <= 5000}
        actual = {(a, b) for a, b, _ in proximity_pairs(points)}
        self.assertEqual(expected, actual)

    def test_thresholds_approvals_and_publication_gate(self):
        pool = {k: row(k) for k in ("a", "b", "c", "d", "e")}
        def lon(m):
            return math.degrees(m / EARTH_RADIUS_M)
        points = {k: p(0, lon(m), "curated:" + k)
                  for k, m in (("a", 0), ("b", 50), ("c", 750), ("d", 3500), ("e", 9000))}
        report = audit(pool, pool, points, {})
        self.assertEqual({"CRITICAL", "REVIEW", "CONTEXT"},
                         set(r["severity"] for r in report["review_pairs"]))
        with self.assertRaises(ValueError):
            require_ready(report)
        approvals = {(a, b): "distinct" for a, b, _ in proximity_pairs(points)}
        require_ready(audit(pool, pool, points, approvals))
        with self.assertRaises(ValueError):
            require_ready(audit(pool, pool, points, {**approvals, ("a", "e"): "stale"}))
        with self.assertRaises(ValueError):
            require_ready(audit(pool, pool, {k: v for k, v in points.items() if k != "e"}, {}))

    def test_identity_conflicts_cannot_be_approved(self):
        pool = {k: row(k) for k in ("a", "b")}
        points = {k: p(0, 0, "unesco:1") for k in pool}
        report = audit(pool, pool, points, {})
        self.assertEqual([["a", "b"]], report["selected_identity_conflicts"])
        with self.assertRaises(ValueError):
            audit(pool, pool, points, {("a", "b"): "distinct"})
        far_points = {**points, "b": p(30, 30, "unesco:1")}
        self.assertEqual([["a", "b"]], audit(pool, pool, far_points, {})["selected_identity_conflicts"])
        with self.assertRaises(ValueError):
            audit(pool, pool, far_points, {("a", "b"): "distinct"})

    def test_reserve_pairs_do_not_block_selected_publication(self):
        pool = {k: row(k) for k in ("a", "b", "c")}
        points = {"a": p(0, 0, "curated:a"), "b": p(0, .001, "curated:b"),
                  "c": p(0, .002, "curated:c")}
        report = audit(pool, {"a": pool["a"]}, points, {})
        self.assertEqual(2, len(report["review_pairs"]))
        require_ready(report)

    def test_approval_pair_is_ordered_and_unique(self):
        pool = {k: row(k) for k in ("a", "b")}
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "approvals.tsv"
            header = "left_id\tright_id\tdecision\treason\n"
            valid = "a\tb\tAPPROVED_DISTINCT\tseparate monuments\n"
            path.write_text(header + valid)
            self.assertEqual({("a", "b"): "separate monuments"}, read_approvals(path, pool))
            for bad in (valid + valid, "b\ta\tAPPROVED_DISTINCT\treason\n",
                        "a\tb\tDUPLICATE\treason\n", "a\tb\tAPPROVED_DISTINCT\t\n"):
                path.write_text(header + bad)
                with self.assertRaises(ValueError):
                    read_approvals(path, pool)

    def test_real_catalogue_loads(self):
        from audit_coordinates import CATALOGUE
        catalogue = load_catalogue(CATALOGUE)
        self.assertIn("curated:matterhorn", catalogue)
        self.assertEqual(catalogue["curated:machu-picchu"].identity, catalogue["unesco:274"].identity)
        self.assertEqual("catalogue:machu-picchu", catalogue["curated:machu-picchu"].source)
        self.assertEqual("unesco:274", catalogue["unesco:274"].source)
        self.assertNotEqual(catalogue["curated:everest"].countries, catalogue["unesco:120"].countries)
        # Everest and Sagarmatha are distinct; UNESCO 120 belongs to the national park.
        self.assertNotEqual(catalogue["curated:everest"].entity_identity, catalogue["unesco:120"].entity_identity)
        self.assertEqual(catalogue["curated:sagarmatha"].entity_identity, catalogue["unesco:120"].entity_identity)
        self.assertEqual("catalogue:everest", catalogue["curated:everest"].source)
        self.assertEqual("unesco:120", catalogue["unesco:120"].source)

    def test_promoted_standalone_keeps_exact_historical_source_point(self):
        catalogue = {"curated:a": point(1, 2, "USA", "curated:a", "standalone:a")}
        additions = {"a": {"latitude": "1", "longitude": "2", "source": "https://example.org/a"}}
        result = resolve({"a": row("a")}, catalogue, {}, additions)["a"]
        self.assertEqual("curated:a", result.identity)
        self.assertEqual("https://example.org/a", result.source)
        with self.assertRaises(ValueError):
            resolve({"a": row("a")}, catalogue, {}, {"a": {**additions["a"], "latitude": "3"}})


if __name__ == "__main__":
    unittest.main()

import unittest
from audit_coordinates import point, proximity_pairs
from audit_duplicates import audit, entity_source


def row(key, name, country="USA", source="nomination:editorial"):
    return (key, name, country, "LANDMARK", source, "", "", "", "", "", "", "-")


class DuplicateAuditTest(unittest.TestCase):
    def test_radius_and_distinct_decision(self):
        pool = {k: row(k, k) for k in ("a", "b", "c")}
        resolved = {k: point(0, lon, "USA", k, "") for k, lon in (("a", 0), ("b", .08), ("c", .16))}
        report = audit(pool, pool, resolved, {}, {}, {}, {("a", "b"): ("DISTINCT", "Different places")})
        self.assertEqual({"total": 2, "pending": 1, "reviewed": 1}, report["shortlist_radius_counts"]["10"])
        self.assertEqual(3, report["shortlist_radius_counts"]["20"]["total"])
        self.assertEqual([], list(proximity_pairs(resolved, 5000)))

    def test_exact_name_without_coordinates(self):
        pool = {"a": row("a", "Barú"), "b": row("b", "Baru")}
        report = audit(pool, {"a": pool["a"]}, {}, {}, {}, {}, {})
        self.assertIn("exact_name", report["pairs"][0]["signals"])
        self.assertEqual("shortlist_pool", report["pairs"][0]["scope"])

    def test_reviewed_child_cannot_be_selected_twice(self):
        pool = {"a": row("a", "Park"), "b": row("b", "Cave")}
        with self.assertRaisesRegex(ValueError, "two shortlist slots"):
            audit(pool, pool, {}, {}, {}, {("a", "b"): "Named component"}, {})

    def test_dateline(self):
        resolved = {"a": point(0, 179.95, "USA", "a", ""), "b": point(0, -179.95, "USA", "b", "")}
        self.assertEqual(1, len(list(proximity_pairs(resolved, 20000))))

    def test_specific_source_not_generic_list(self):
        self.assertEqual("wikidata:Q123", entity_source("https://www.wikidata.org/wiki/Q123"))
        self.assertEqual("unesco-property:123", entity_source("https://whc.unesco.org/en/list/123/"))
        self.assertIsNone(entity_source("https://volcano.si.edu/volcanolist_holocene.cfm"))

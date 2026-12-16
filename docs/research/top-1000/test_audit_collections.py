"""Coverage is independent of scores and must not invent tags for the nomination pool."""
import unittest

from audit_collections import audit
from test_generate_collections import definition, row


class CoverageAuditTest(unittest.TestCase):
    def test_known_pool_matches_do_not_change_shortlist(self):
        a = row("a", "cathedral")
        b = row("b", "church")
        c = row("c", "")
        result = audit({"a": a}, {"a": a, "b": b, "c": c},
                       [definition(2, tags_any=["temple"])])
        self.assertEqual(1, result["collections"][0]["shortlist_matches"])
        self.assertEqual(1, result["collections"][0]["outside_known_matches"])
        self.assertEqual(0, result["collections"][0]["gap_after_known_pool_matches"])
        self.assertEqual(1, result["unclassified_outside_shortlist"])
        self.assertEqual(1, result["gaps_covered_by_known_outside_matches"])

    def test_capacity_is_not_a_thematic_shortage(self):
        a = row("a", "")
        d = {**definition(5000), "id": "world-top-5000"}
        result = audit({"a": a}, {"a": a}, [d])
        self.assertEqual(0, result["underfilled_excluding_capacity"])
        self.assertTrue(result["collections"][0]["capacity_only"])
        self.assertEqual(["a"], result["unclassified_shortlist_ids"])

    def test_reports_redundant_ancestors_and_rejects_mismatched_pool(self):
        a = row("a", "cathedral|church")
        result = audit({"a": a}, {"a": a}, [definition(1)])
        self.assertEqual(["a"], result["redundant_direct_tag_rows"])
        with self.assertRaises(ValueError):
            audit({"a": a}, {"a": row("a", "church")}, [definition(1)])


if __name__ == "__main__":
    unittest.main()

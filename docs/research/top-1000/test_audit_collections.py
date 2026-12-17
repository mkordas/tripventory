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

    def test_review_queue_flags_duplicates_and_prioritizes_source_references(self):
        a = row("a", "cathedral")
        b = row("b", "church", "", source="nomination:editorial")
        c = row("c", "church")
        d = row("d", "church", country="POL")
        b[1] = a[1]
        d[1] = a[1]
        pool = {"a": a, "b": b, "c": c, "d": d}
        result = audit({"a": a}, pool, [definition(4, tags_any=["church"])], True)
        self.assertEqual(4, result["classified_pool_size"])
        self.assertEqual([["a", "b"]], result["possible_duplicate_name_pairs"])
        queue = result["review_queue"][0]
        self.assertEqual(["c", "d", "b"], [item["id"] for item in queue["known_matches"]])
        self.assertEqual(["a"], queue["known_matches"][-1]["possible_same_name_ids"])
        self.assertNotIn("review_queue", audit({"a": a}, pool, [definition()]))

    def test_provisional_aliases_do_not_fill_distinct_collection_slots(self):
        a = row("a", "cathedral")
        b = row("b", "church", "", source="nomination:editorial")
        c = row("c", "church", "", source="nomination:editorial")
        pool = {"a": a, "b": b, "c": c}
        group = {"canonical_id": "a", "alternate_ids": ["b"],
                 "status": "provisional-same-experience-review"}
        result = audit({"a": a}, pool, [definition(3, tags_any=["church"])], True, [group])
        collection = result["collections"][0]
        self.assertEqual(0, collection["gap_after_known_pool_matches"])
        self.assertEqual(2, collection["distinct_pool_matches"])
        self.assertEqual(1, collection["distinct_outside_matches_not_selected"])
        self.assertEqual(1, collection["distinct_gap_after_pool_matches"])
        self.assertEqual(2, collection["distinct_gap_after_referenced_matches"])
        self.assertEqual(2, collection["distinct_gap_after_https_matches"])
        self.assertEqual(1, result["thematic_distinct_pool_gaps"])
        matches = result["review_queue"][0]["known_matches"]
        self.assertTrue(matches[0]["already_selected_experience"])
        self.assertFalse(matches[1]["already_selected_experience"])
        self.assertEqual(["a"], audit({"a": a, "b": b}, pool, [definition(3)],
                                      groups=[group])["shortlist_provisional_experience_collisions"])
        self.assertEqual(3, len(pool))

    def test_selected_alias_with_different_tags_is_not_a_new_experience(self):
        a = row("a", "bridge")
        b = row("b", "church")
        pool = {"a": a, "b": b}
        group = {"canonical_id": "a", "alternate_ids": ["b"],
                 "status": "provisional-same-experience-review"}
        result = audit({"a": a}, pool, [definition(2, tags_any=["church"])], True, [group])
        collection = result["collections"][0]
        self.assertEqual(0, collection["distinct_shortlist_matches"])
        self.assertEqual(1, collection["distinct_pool_matches"])
        self.assertEqual(0, collection["distinct_outside_matches_not_selected"])
        self.assertTrue(result["review_queue"][0]["known_matches"][0]["already_selected_experience"])

    def test_rejects_invalid_experience_review_groups(self):
        a, b = row("a", "bridge"), row("b", "bridge")
        pool = {"a": a, "b": b}
        group = {"canonical_id": "a", "alternate_ids": ["b"],
                 "status": "provisional-same-experience-review"}
        for groups in ([group, group], [{**group, "alternate_ids": ["missing"]}],
                       [{**group, "alternate_ids": ["a"]}], [{**group, "status": "invalid"}]):
            with self.subTest(groups=groups), self.assertRaises(ValueError):
                audit({"a": a}, pool, [definition(2)], groups=groups)

    def test_catalogue_reference_is_not_a_direct_https_reference(self):
        a = row("a", "bridge", source="catalogue:a")
        result = audit({"a": a}, {"a": a}, [definition(1)])
        collection = result["collections"][0]
        self.assertEqual(1, collection["distinct_pool_matches_with_reference"])
        self.assertEqual(0, collection["distinct_pool_matches_with_https"])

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

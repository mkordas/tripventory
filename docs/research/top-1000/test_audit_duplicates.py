import tempfile
import unittest
from pathlib import Path
from audit_coordinates import point, proximity_pairs, audit as coordinate_audit, load_decisions
from audit_duplicates import audit, entity_source, require_no_high_priority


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

    def test_expanded_decisions_are_visible_to_coordinate_gate(self):
        pool = {k: row(k, k) for k in ("a", "b", "c")}
        resolved = {k: point(0, lon, "USA", k, "") for k, lon in (("a", 0), ("b", .01), ("c", .1))}
        report = coordinate_audit(pool, pool, resolved, {}, {("a", "b"), ("a", "c")})
        self.assertEqual(0, report["pending_selected_pairs"])
        self.assertEqual(1, report["approved_pairs"])
        self.assertEqual([], report["stale_approvals"])

    def test_conflicting_decision_rejected(self):
        pool = {"a": row("a", "Temple"), "b": row("b", "Temple")}
        with self.assertRaisesRegex(ValueError, "Contradictory"):
            audit(pool, pool, {}, {}, {"a": "a", "b": "a"}, {},
                  {("a", "b"): ("DISTINCT", "Conflict")})

    def test_high_priority_pending_blocks_publication(self):
        pool = {"a": row("a", "Temple"), "b": row("b", "Temple")}
        with self.assertRaisesRegex(ValueError, "high-priority"):
            require_no_high_priority(audit(pool, pool, {}, {}, {}, {}, {}))

    def test_scope_overlap_reserves_one_slot_without_asserting_physical_identity(self):
        pool = {"a": row("a", "Park"), "b": row("b", "Mountain")}
        pts = {"a": point(0, 0, "USA", "unesco:1", ""),
               "b": point(0, 1, "USA", "unesco:1", "")}
        decisions = {("a", "b"): ("SCOPE_OVERLAP", "Flagship versus wider property")}
        report = audit(pool, {"a": pool["a"]}, pts, {}, {}, {}, decisions)
        self.assertEqual(1, report["reviewed_scope_overlaps"])
        pair = report["pairs"][0]
        self.assertEqual("SCOPE_OVERLAP", pair["decision"])
        self.assertIsNone(pair["distance_m"])
        with self.assertRaisesRegex(ValueError, "two shortlist slots"):
            audit(pool, pool, pts, {}, {}, {}, decisions)
        with self.assertRaisesRegex(ValueError, "Contradictory"):
            audit(pool, {"a": pool["a"]}, pts, {}, {}, {},
                  {("a", "b"): ("DISTINCT", "Invalid shared identity")})

    def test_existing_runtime_parent_is_review_signal_outside_radius(self):
        pool = {"park": row("park", "Forest"), "hike": row("hike", "Peak")}
        pts = {"park": point(0, 0, "USA", "curated:park", ""),
               "hike": point(0, 1, "USA", "achievement:park/peak", "")}
        pair = audit(pool, pool, pts, {}, {}, {}, {})["pairs"][0]
        self.assertEqual("MEDIUM", pair["priority"])
        self.assertEqual("PENDING", pair["decision"])
        self.assertIn("runtime_parent_candidate", pair["signals"])
        self.assertIsNone(pair["distance_m"])

    def test_serial_component_is_review_signal_outside_radius(self):
        pool = {"unesco-123": row("unesco-123", "Heritage"), "fort": row("fort", "Castle")}
        pts = {"unesco-123": point(0, 0, "USA", "unesco:123", ""),
               "fort": point(0, 2, "USA", "component:123-001", "")}
        pair = audit(pool, pool, pts, {}, {}, {}, {})["pairs"][0]
        self.assertEqual("MEDIUM", pair["priority"])
        self.assertIn("property_component", pair["signals"])

    def test_legacy_geographic_approval_does_not_override_child_relation(self):
        pool = {"a": row("a", "Park"), "b": row("b", "Cave")}
        pair = audit(pool, {"a": pool["a"]}, {}, {("a", "b"): "Separate footprints"},
                     {}, {("a", "b"): "Published subattraction"}, {})["pairs"][0]
        self.assertEqual("SUBATTRACTION", pair["decision"])

    def test_scope_decision_ledger_is_strict(self):
        pool = {"a": row("a", "Park"), "b": row("b", "Cave")}
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "decisions.tsv"
            header = "left_id\tright_id\tdecision\treason\n"
            path.write_text(header + "a\tb\tSCOPE_OVERLAP\tShared scope\n", encoding="utf-8")
            self.assertEqual({("a", "b"): ("SCOPE_OVERLAP", "Shared scope")}, load_decisions(path, pool))
            path.write_text(header + "a\tb\tUNKNOWN\tNot a decision\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                load_decisions(path, pool)

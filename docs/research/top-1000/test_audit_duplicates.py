import tempfile
import unittest
from pathlib import Path
from audit_coordinates import point, proximity_pairs, audit as coordinate_audit, load_decisions, resolve
from audit_duplicates import audit, entity_source, require_no_high_priority, record_fingerprints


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

    def test_runtime_only_duplicates_and_research_mirrors(self):
        a, b = "runtime:achievement:jamaica/peak", "runtime:achievement:unesco-1356/peak"
        pool = {"nomination": row("nomination", "Blue Mountain Peak", "JAM")}
        runtime = {a: row(a, "Blue Mountain Peak", "JAM"), b: row(b, "Blue Mountain Peak", "JAM")}
        points = {a: point(18.0467, -76.5792, "JAM", "achievement:jamaica/peak", ""),
                  b: point(18.04652, -76.57883, "JAM", "achievement:unesco-1356/peak", "")}
        result = audit(pool, pool, {"nomination": points[b]}, {}, {}, {}, {}, (runtime, points))
        pairs = {(r["left_id"], r["right_id"]): r for r in result["pairs"]}
        pair = pairs[a, b]
        self.assertEqual("runtime", pair["scope"])
        self.assertEqual("HIGH", pair["priority"])
        self.assertIn("within_100m", pair["signals"])
        self.assertNotIn(("nomination", b), pairs)
        self.assertEqual("runtime_research", pairs["nomination", a]["scope"])
        self.assertEqual(1, result["pool_size"])
        self.assertEqual(2, result["runtime_size"])
        self.assertEqual(1, result["runtime_radius_counts"]["runtime"]["5"]["total"])

    def test_reused_anchor_does_not_hide_identity_conflict(self):
        a = "runtime:curated:park"
        target = point(0, 0, "USA", "curated:park", "")
        pool = {"child": row("child", "Park")}
        resolved = resolve(pool, {"curated:park": target},
                           {"child": {"target": "curated:park", "source": "https://example.org/a",
                                      "reason": "Representative anchor only"}}, {})
        report = audit(pool, pool, resolved, {}, {}, {}, {}, ({a: row(a, "Park")}, {a: target}))
        pair = report["pairs"][0]
        self.assertEqual("PENDING", pair["decision"])
        self.assertIn("shared_coordinate_anchor", pair["signals"])
        self.assertNotIn("same_catalogue_identity", pair["signals"])
        self.assertEqual("HIGH", pair["priority"])

    def test_production_scope_decision_blocks_two_mirrored_ranked_rows(self):
        a, b = "runtime:curated:a", "runtime:curated:b"
        pool = {"a": row("a", "Park"), "b": row("b", "Mountain")}
        pts = {a: point(0, 0, "USA", "curated:a", ""),
               b: point(0, 1, "USA", "curated:b", "")}
        resolved = {"a": pts[a], "b": pts[b]}
        runtime = {a: row(a, "Park"), b: row(b, "Mountain")}
        decision = {(a, b): ("SCOPE_OVERLAP", "Reviewed shared visit scope")}
        with self.assertRaisesRegex(ValueError, "two shortlist slots"):
            audit(pool, pool, resolved, {}, {}, {}, decision, (runtime, pts))
        report = audit(pool, {"a": pool["a"]}, resolved, {}, {}, {}, decision, (runtime, pts))
        self.assertEqual("SCOPE_OVERLAP", next(r for r in report["pairs"] if r["left_id"] == "a" and r["right_id"] == "b")["decision"])

    def test_reviewed_research_representation_does_not_clear_runtime_duplicate(self):
        a, b = "runtime:curated:park", "runtime:unesco:1"
        pool = {"nomination": row("nomination", "Park")}
        runtime = {a: row(a, "Park"), b: row(b, "Park")}
        pts = {a: point(0, 0, "USA", "curated:park", ""),
               b: point(0, .1, "USA", "unesco:1", "")}
        research = {"nomination": point(0, 0, "USA", "research:nomination", "")}
        decisions = {("nomination", a): ("SCOPE_OVERLAP", "Reviewed named representation"),
                     ("nomination", b): ("SCOPE_OVERLAP", "Reviewed named representation")}
        reviewed = audit(pool, pool, research, {}, {}, {}, decisions, (runtime, pts))
        with self.assertRaisesRegex(ValueError, "high-priority publication"):
            require_no_high_priority(reviewed)
        decisions[a, b] = ("DUPLICATE", "Actual canonical duplicate")
        reviewed = audit(pool, pool, research, {}, {}, {}, decisions, (runtime, pts))
        pairs = {(r["left_id"], r["right_id"]): r for r in reviewed["pairs"]}
        self.assertEqual("SCOPE_OVERLAP", pairs["nomination", a]["decision"])
        self.assertEqual("DUPLICATE", pairs[a, b]["decision"])
        with self.assertRaisesRegex(ValueError, "high-priority publication"):
            require_no_high_priority(reviewed)

    def test_explicit_alias_inherits_production_scope(self):
        a, b = "runtime:unesco:1", "runtime:curated:b"
        pool = {"different-slug": row("different-slug", "Park"), "b": row("b", "Mountain")}
        pts = {a: point(0, 0, "USA", "unesco:1", ""),
               b: point(0, 1, "USA", "curated:b", "")}
        resolved = {"different-slug": pts[a], "b": pts[b]}
        runtime = {a: row(a, "Park"), b: row(b, "Mountain")}
        decision = {tuple(sorted((a, b))): ("SCOPE_OVERLAP", "Reviewed shared visit scope")}
        with self.assertRaisesRegex(ValueError, "two shortlist slots"):
            audit(pool, pool, resolved, {}, {}, {}, decision, (runtime, pts),
                  reviewed_identities={"different-slug": "unesco:1"})

    def test_runtime_unpinned_names_are_reviewed(self):
        a, b = "runtime:achievement:a/spot", "runtime:achievement:b/spot"
        rows = {a: row(a, "Hidden Temple"), b: row(b, "Hidden Temple")}
        report = audit({}, {}, {}, {}, {}, {}, {}, (rows, {}))
        self.assertEqual("runtime", report["pairs"][0]["scope"])
        self.assertEqual("HIGH", report["pairs"][0]["priority"])
        self.assertIsNone(report["pairs"][0]["distance_m"])

    def test_explicit_runtime_relation_is_not_an_identity_merge(self):
        a, b = "runtime:curated:feature", "runtime:unesco:1"
        runtime = {a: row(a, "Feature"), b: row(b, "Feature")}
        pts = {a: point(0, 0, "USA", "curated:feature", ""),
               b: point(0, .001, "USA", "unesco:1", "")}
        relations = {("curated:feature", "unesco:1"): "Reviewed non-identity heritage association"}
        report = audit({}, {}, {}, {}, {}, {}, {}, (runtime, pts), relations)
        self.assertEqual("RELATED", report["pairs"][0]["decision"])
        self.assertNotEqual(pts[a].identity, pts[b].identity)
        require_no_high_priority(report)

    def test_runtime_high_priority_and_selected_runtime_research_block_publication(self):
        a, b = "runtime:achievement:a/spot", "runtime:achievement:b/spot"
        runtime = {a: row(a, "Hidden Temple"), b: row(b, "Hidden Temple")}
        report = audit({}, {}, {}, {}, {}, {}, {}, (runtime, {}))
        with self.assertRaisesRegex(ValueError, "high-priority publication"):
            require_no_high_priority(report)
        pool = {"a": row("a", "Hidden Temple")}
        report = audit(pool, pool, {}, {}, {}, {}, {}, ({a: runtime[a]}, {}))
        with self.assertRaisesRegex(ValueError, "high-priority publication"):
            require_no_high_priority(report)
        require_no_high_priority(audit(pool, {}, {}, {}, {}, {}, {}, ({a: runtime[a]}, {})))

    def test_runtime_decisions_require_current_fingerprints(self):
        a, b = "runtime:achievement:a/spot", "runtime:achievement:b/spot"
        rows = {a: row(a, "Hidden Temple"), b: row(b, "Hidden Temple")}
        points = {a: point(0, 0, "USA", "achievement:a/spot", ""),
                  b: point(1, 0, "USA", "achievement:b/spot", "")}
        pinned = record_fingerprints(rows, points)
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "decisions.tsv"
            header = "left_id\tright_id\tdecision\treason\tleft_fingerprint\tright_fingerprint\n"
            path.write_text(header + f"{a}\t{b}\tDISTINCT\tSeparate sites\t{pinned[a]}\t{pinned[b]}\n",
                            encoding="utf-8")
            decisions = load_decisions(path, {}, rows, pinned)
            require_no_high_priority(audit({}, {}, {}, {}, {}, {}, decisions, (rows, points)))
            changed = dict(points, **{b: point(2, 0, "USA", "achievement:b/spot", "")})
            with self.assertRaisesRegex(ValueError, "Stale"):
                load_decisions(path, {}, rows, record_fingerprints(rows, changed))
            with self.assertRaisesRegex(ValueError, "Invalid"):
                load_decisions(path, {}, {a}, pinned)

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

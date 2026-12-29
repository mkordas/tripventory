"""Regression tests for the publication evidence gate."""
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from publication_review import (review, complete_review, pending_migrations, verify_canonical_migrations,
                                require_publication_ready as require_complete_review)
from test_generate_collections import row


def verified(r):
    return dict(status="VERIFIED_IDENTITY", name=r[1], countries=r[2],
                category=r[3], source=r[4], reason="Individually reviewed identity")


def completed(report, **overrides):
    coordinates = dict(shortlist_resolved=report["shortlist_size"], pending_selected_pairs=0,
                       approved_pairs=0, missing_shortlist=[], selected_identity_conflicts=[],
                       stale_approvals=[])
    coordinates.update(overrides.pop("coordinates", {}))
    return complete_review(report, coordinates, overrides.pop("duplicates", {"pairs": []}),
                           overrides.pop("children", []), overrides.pop("migrations", []))


def require_publication_ready(report):
    require_complete_review(completed(report))


class PublicationReviewTest(unittest.TestCase):
    def test_partial_review_is_not_a_publication_gate(self):
        a = row("a", "bridge")
        with self.assertRaisesRegex(ValueError, "Complete publication review"):
            require_complete_review(review({"a": a}, {"a": a}, {}, {}, {}, []))

    def test_all_blockers_are_reported_together(self):
        a = row("a", "", "", source="nomination:editorial")
        report = review({"a": a}, {"a": a}, {}, {}, {}, [])
        conflict = dict(left_id="runtime:curated:a", right_id="runtime:unesco:1",
                        decision="DUPLICATE", scope="runtime", priority="LOW")
        complete = completed(report, coordinates=dict(missing_shortlist=["a"],
                            selected_identity_conflicts=["a"], pending_selected_pairs=1,
                            stale_approvals=[("a", "b")]), duplicates={"pairs": [conflict]},
                            children=["child"], migrations=["a"])
        self.assertEqual({
            "unclassified": 1, "unscored": 1, "editorial_only": 1,
            "missing_shortlist_coordinates": 1, "selected_identity_conflicts": 1,
            "pending_selected_pairs": 1, "stale_coordinate_approvals": 1,
            "duplicate_publication_conflicts": 1, "pending_subattractions": 1,
            "pending_canonical_migrations": 1,
        }, complete["publication_blockers"])
        with self.assertRaisesRegex(ValueError, "pending_canonical_migrations"):
            require_complete_review(complete)

    def test_applied_migration_roster_matches_the_live_catalogue(self):
        from audit_coordinates import point
        from pathlib import Path
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            header = "curated_slug\tunesco_ref\trelation\treason\n"
            (root / "pending-canonical-migrations.tsv").write_text(header, encoding="utf-8")
            (root / "canonical-migrations.tsv").write_text(
                header + "park\t120\tSAME_ENTITY\tReviewed\n"
                + "mountain\t120\tRELATED_ONLY\tReviewed\n", encoding="utf-8")
            (root / "unesco-curated-related.tsv").write_text(
                "slug\tunesco_ref\tsource\nmountain\t120\thttps://whc.unesco.org/en/list/120/\n", encoding="utf-8")
            prop = point(1, 2, "NPL", "unesco:120", "unesco:120")
            catalogue = {"curated:park": prop, "unesco:120": prop,
                         "curated:mountain": point(1, 3, "NPL", "curated:mountain", "catalogue:mountain")}
            self.assertEqual(["mountain", "park"], verify_canonical_migrations(root, catalogue, root))
            catalogue["curated:park"] = point(1, 2, "NPL", "curated:park", "catalogue:park")
            with self.assertRaisesRegex(ValueError, "identity not active"):
                verify_canonical_migrations(root, catalogue, root)

    def test_unesco_survivor_needs_one_place_one_key_and_one_achievement_parent(self):
        from audit_coordinates import point
        fields = "id\tname\tcountries\tcategory\tsource\taliases\twow\tunique\tsignificance\tappeal\ticonic\ttags\n"
        def nomination(key):
            return "\t".join([key, "Peak", "MUS", "NATURAL_SITE", "https://whc.unesco.org/en/list/7/"] + [""] * 6) + "\tpeak\n"
        prop = point(1, 2, "MUS", "unesco:7", "unesco:7")
        other = point(1, 2, "MUS", "curated:peak", "catalogue:peak")
        valid = {"unesco:7": prop}
        def achievements(*parents):
            # No map points: the gate must not depend on them.
            return "parent_slug\tachievement_slug\tlatitude\tlongitude\n" + "".join(
                f"{parent}\tpeak\t\t\n" for parent in parents)
        with TemporaryDirectory() as directory:
            root = Path(directory) / "sets"
            root.mkdir()
            roster = Path(directory) / "attraction-achievements.tsv"
            roster.write_text(achievements("unesco-7"), encoding="utf-8")
            header = "curated_slug\tunesco_ref\trelation\treason\n"
            (root / "pending-canonical-migrations.tsv").write_text(header, encoding="utf-8")
            (root / "canonical-migrations.tsv").write_text(
                header + "peak\t7\tUNESCO_CANONICAL\tReviewed\n", encoding="utf-8")
            (root / "unesco-curated-related.tsv").write_text("slug\tunesco_ref\tsource\n", encoding="utf-8")
            (root / "reserve.tsv").write_text(fields, encoding="utf-8")
            (root / "candidates.tsv").write_text(fields + nomination("unesco-7"), encoding="utf-8")
            self.assertEqual(["peak"], verify_canonical_migrations(root, valid, root))
            for extra in ({"curated:peak": other}, {"curated:other": prop}):
                with self.subTest(extra=extra), self.assertRaisesRegex(ValueError, "curated twin"):
                    verify_canonical_migrations(root, valid | extra, root)
            for parents in ((), ("island",), ("unesco-7", "island")):
                roster.write_text(achievements(*parents), encoding="utf-8")
                with self.subTest(parents=parents), self.assertRaisesRegex(ValueError, "must belong only"):
                    verify_canonical_migrations(root, valid, root)
            roster.write_text(achievements("unesco-7"), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "Unknown applied"):
                verify_canonical_migrations(root, {}, root)
            for keys in (["peak"], ["peak", "unesco-7"], []):
                (root / "candidates.tsv").write_text(fields + "".join(map(nomination, keys)), encoding="utf-8")
                with self.subTest(keys=keys), self.assertRaisesRegex(ValueError, "Research key"):
                    verify_canonical_migrations(root, valid, root)

    def test_pending_migration_ledger_is_validated(self):
        header = "curated_slug\tunesco_ref\trelation\treason\n"
        with TemporaryDirectory() as directory:
            root = Path(directory)
            path = root / "pending-canonical-migrations.tsv"
            catalogue = {"curated:a": None, "unesco:1": None}
            path.write_text(header + "a\t1\tRELATED_ONLY\tReviewed hold\n", encoding="utf-8")
            self.assertEqual(["a"], pending_migrations(root, catalogue, {"pairs": []}))
            path.write_text(header + "a\t2\tSAME_ENTITY\tUnknown property\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "Invalid pending canonical migration"):
                pending_migrations(root, catalogue, {"pairs": []})

    def test_migration_and_duplicate_ledgers_cannot_disagree(self):
        header = "curated_slug\tunesco_ref\trelation\treason\n"
        with TemporaryDirectory() as directory:
            root = Path(directory)
            path = root / "pending-canonical-migrations.tsv"
            catalogue = {"curated:a": None, "unesco:1": None}
            path.write_text(header + "a\t1\tSAME_ENTITY\tReviewed hold\n", encoding="utf-8")
            pair = dict(left_id="runtime:curated:a", right_id="runtime:unesco:1",
                        decision="SCOPE_OVERLAP")
            for pairs in ([], [pair]):
                with self.assertRaisesRegex(ValueError, "lacks matching DUPLICATE"):
                    pending_migrations(root, catalogue, {"pairs": pairs})
            pair["decision"] = "DUPLICATE"
            self.assertEqual(["a"], pending_migrations(root, catalogue, {"pairs": [pair]}))
            path.write_text(header + "a\t1\tRELATED_ONLY\tReviewed hold\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "contradicts DUPLICATE"):
                pending_migrations(root, catalogue, {"pairs": [pair]})

    def test_url_alone_is_not_verified(self):
        a = row("a", "bridge")
        report = review({"a": a}, {"a": a}, {}, {}, {}, [])
        self.assertEqual(["a"], report["missing_source_reviews"])
        require_publication_ready(report)
        require_publication_ready(review({"a": a}, {"a": a}, {}, {"a": verified(a)}, {}, []))

    def test_changed_source_invalidates_review(self):
        a = row("a", "bridge")
        proof = verified(a)
        a[4] = "https://example.org/changed"
        report = review({"a": a}, {"a": a}, {}, {"a": proof}, {}, [])
        self.assertEqual(["a"], report["stale_source_reviews"])
        require_publication_ready(report)

    def test_catalogue_reference_must_exist(self):
        a = row("a", "bridge", source="catalogue:a")
        with self.assertRaisesRegex(ValueError, "Unknown catalogue source"):
            review({"a": a}, {"a": a}, {}, {}, {}, [])
        require_publication_ready(review({"a": a}, {"a": a}, {"curated:a": None},
                                         {"a": verified(a)}, {}, []))

    def test_territory_hold_blocks_even_verified_source(self):
        a = row("a", "bridge")
        holds = {"a": dict(status="PENDING", countries="USA", reason="Boundary review",
                           source="https://example.org/a")}
        report = review({"a": a}, {"a": a}, {}, {"a": verified(a)}, holds, [])
        self.assertEqual(["a"], report["pending_territory_reviews"])
        with self.assertRaises(ValueError):
            require_publication_ready(report)

    def test_duplicate_group_blocks_even_verified_sources(self):
        a, b = row("a", "bridge"), row("b", "bridge")
        pool = {"a": a, "b": b}
        groups = [dict(canonical_id="a", alternate_ids=["b"],
                       status="provisional-same-experience-review")]
        report = review(pool, pool, {}, {k: verified(r) for k, r in pool.items()}, {}, groups)
        self.assertEqual(["a"], report["same_experience_collisions"])
        with self.assertRaises(ValueError):
            require_publication_ready(report)

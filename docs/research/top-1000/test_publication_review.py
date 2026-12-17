"""Regression tests for the publication evidence gate."""
import unittest

from publication_review import review, require_publication_ready
from test_generate_collections import row


def verified(r):
    return dict(status="VERIFIED_IDENTITY", name=r[1], countries=r[2],
                category=r[3], source=r[4], reason="Individually reviewed identity")


class PublicationReviewTest(unittest.TestCase):
    def test_url_alone_is_not_verified(self):
        a = row("a", "bridge")
        report = review({"a": a}, {"a": a}, {}, {}, {}, [])
        self.assertEqual(["a"], report["missing_source_reviews"])
        with self.assertRaises(ValueError):
            require_publication_ready(report)
        require_publication_ready(review({"a": a}, {"a": a}, {}, {"a": verified(a)}, {}, []))

    def test_changed_source_invalidates_review(self):
        a = row("a", "bridge")
        proof = verified(a)
        a[4] = "https://example.org/changed"
        report = review({"a": a}, {"a": a}, {}, {"a": proof}, {}, [])
        self.assertEqual(["a"], report["stale_source_reviews"])
        with self.assertRaises(ValueError):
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

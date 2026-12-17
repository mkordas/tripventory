"""Regression coverage for exact and display-score collisions."""
from decimal import Decimal
import unittest

from audit_scores import score_report, shortlist_scores
from test_generate_collections import row


class ScoreAuditTest(unittest.TestCase):
    def test_exact_ties_distinct_totals_and_display_collision(self):
        scores = [("z", Decimal("9.0015")), ("a", Decimal("9.0010")),
                  ("b", Decimal("9.0010")), ("c", Decimal("8.5"))]
        report = score_report(scores, cutoffs=(1, 2, 3))
        self.assertEqual(4, report["scored"])
        self.assertEqual(3, report["unique_exact_totals"])
        self.assertEqual([{"score": "9.0010", "ids": ["a", "b"]}],
                         report["exact_tie_groups"])
        self.assertEqual(1, report["display_collision_groups"])
        self.assertEqual([1, 2], [r["cutoff"] for r in report["cutoff_review"]])
        self.assertFalse(report["cutoff_review"][0]["exact_tie"])
        self.assertTrue(report["cutoff_review"][1]["exact_tie"])
        self.assertEqual(report, score_report(reversed(scores), cutoffs=(1, 2, 3)))

    def test_near_threshold_and_empty_input(self):
        self.assertEqual([], score_report([])["adjacent_near_pairs"])
        scores = [("a", Decimal("9.0000")), ("b", Decimal("8.9900")),
                  ("c", Decimal("8.9795"))]
        self.assertEqual(1, len(score_report(scores)["adjacent_near_pairs"]))
        self.assertEqual(0, len(score_report(scores, near=Decimal("0"))["adjacent_near_pairs"]))

    def test_invalid_inputs(self):
        for near in (Decimal("-1"), Decimal("NaN"), Decimal("Infinity"), Decimal("11")):
            with self.subTest(near=near), self.assertRaises(ValueError):
                score_report([], near=near)
        with self.assertRaises(ValueError):
            score_report([("a", Decimal("1")), ("a", Decimal("2"))])

    def test_invalid_totals_checked_before_sorting(self):
        for value in (Decimal("NaN"), Decimal("sNaN"), Decimal("Infinity"),
                      Decimal("-0.0005"), Decimal("10.0005")):
            with self.subTest(value=value), self.assertRaises(ValueError):
                score_report([("a", Decimal("9.00")), ("b", value)])

    def test_zero_is_scored_and_blank_is_not(self):
        self.assertEqual([("a", Decimal("0.00"))],
                         shortlist_scores([row("a", "-", "0.00"), row("b", "-", "")]))

    def test_partial_or_unsourced_scores_rejected(self):
        a = row("a", "-")
        a[6] = ""
        with self.assertRaises(ValueError):
            shortlist_scores([a])
        with self.assertRaises(ValueError):
            shortlist_scores([row("a", "-", source="nomination:editorial")])


if __name__ == "__main__":
    unittest.main()

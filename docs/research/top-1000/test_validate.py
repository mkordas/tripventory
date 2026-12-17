"""Regression tests for the staging shortlist contract (synthetic data only)."""
import tempfile
import unittest
from pathlib import Path

from decimal import Decimal

from validate import FIELDS, MAX_SHORTLIST_SIZE, inspect_shortlist, total


class ShortlistTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.rows = [[f"site-{i:04d}", f"Site {i}", "USA", "LANDMARK",
                      f"https://example.org/{i}", "", *[""] * 6]
                     for i in range(3000)]

    def write(self, candidates=None, reserve=None, shortlist=None):
        for name, rows in (("candidates", self.rows if candidates is None else candidates),
                           ("reserve", [] if reserve is None else reserve),
                           ("shortlist", self.rows if shortlist is None else shortlist)):
            (self.root / (name + ".tsv")).write_text(
                "\t".join(FIELDS) + "\n" + "".join("\t".join(row) + "\n" for row in rows),
                encoding="utf-8")

    def test_valid_snapshot(self):
        self.write(candidates=self.rows[:1500], reserve=self.rows[1500:])
        errors, warnings, _, count, _ = inspect_shortlist(self.root, True)
        self.assertEqual([], errors)
        self.assertEqual([], warnings)
        self.assertEqual(3000, count)

    def test_smaller_snapshot(self):
        for count in (1, 2999):
            with self.subTest(count=count):
                self.write(shortlist=self.rows[:count])
                errors, _, _, actual, _ = inspect_shortlist(self.root)
                self.assertEqual([], errors)
                self.assertEqual(count, actual)

    def test_growth_and_capacity(self):
        rows = [[f"site-{i:04d}", f"Site {i}", "USA", "LANDMARK",
                 f"https://example.org/{i}", "", *[""] * 6]
                for i in range(MAX_SHORTLIST_SIZE + 1)]
        for count in (3001, MAX_SHORTLIST_SIZE):
            with self.subTest(count=count):
                self.write(candidates=rows, shortlist=rows[:count])
                errors, _, _, actual, _ = inspect_shortlist(self.root)
                self.assertEqual([], errors)
                self.assertEqual(count, actual)
        self.write(candidates=rows, shortlist=rows)
        self.assertTrue(any("1..5000 unique rows" in e for e in inspect_shortlist(self.root)[0]))

    def test_empty_shortlist(self):
        self.write(shortlist=[])
        self.assertTrue(any("1..5000 unique rows" in e for e in inspect_shortlist(self.root)[0]))

    def test_duplicate_shortlist_id(self):
        self.write(shortlist=[self.rows[0], self.rows[0]])
        self.assertTrue(any("duplicate ID" in e for e in inspect_shortlist(self.root)[0]))

    def test_missing_nomination(self):
        self.write(candidates=self.rows[:-1])
        self.assertTrue(any("missing or differs" in e for e in inspect_shortlist(self.root)[0]))

    def test_row_drift(self):
        changed = self.rows[0].copy()
        changed[1] = "Changed title"
        self.write(shortlist=[changed, *self.rows[1:]])
        self.assertTrue(any("missing or differs" in e for e in inspect_shortlist(self.root)[0]))

    def test_cross_pool_id(self):
        self.write(reserve=self.rows[:1])
        self.assertTrue(any("pools share ID" in e for e in inspect_shortlist(self.root)[0]))

    def test_duplicate_shortlist_label(self):
        self.rows[1][5] = "Síte 0"
        self.write()
        self.assertTrue(any("shortlist.tsv: possible duplicate" in e for e in inspect_shortlist(self.root)[0]))

    def test_reserve_collision_is_advisory(self):
        alternative = ["site-3000", "Site 0", "USA", "LANDMARK", "https://example.org/3000", "", *[""] * 6]
        self.write(candidates=[*self.rows, alternative])
        errors, warnings, *_ = inspect_shortlist(self.root)
        self.assertEqual([], errors)
        self.assertTrue(any("candidates.tsv: possible duplicate" in w for w in warnings))

    def test_unknown_category_is_rejected(self):
        self.rows[0][3] = "WATERFAL"
        self.write()
        self.assertTrue(any("invalid category" in e for e in inspect_shortlist(self.root)[0]))

    def test_tag_contract(self):
        for tags in ("unknown", "bridge|bridge", "skyscraper|bridge", "bridge|"):
            with self.subTest(tags=tags):
                self.rows[0][-1] = tags
                self.write()
                self.assertTrue(any("unknown, duplicate or unsorted tags" in e for e in inspect_shortlist(self.root)[0]))
        for tags in ("", "-", "bridge|engineering"):
            with self.subTest(tags=tags):
                self.rows[0][-1] = tags
                self.write()
                self.assertEqual([], inspect_shortlist(self.root)[0])

    def test_tag_drift(self):
        changed = self.rows[0].copy()
        changed[-1] = "bridge"
        self.write(shortlist=[changed, *self.rows[1:]])
        self.assertTrue(any("missing or differs" in e for e in inspect_shortlist(self.root)[0]))

    def test_hundredth_scores_and_exact_totals(self):
        for scores, expected in (
                (["0.00"] * 5, Decimal("0.0000")),
                (["10.00"] * 5, Decimal("10.0000")),
                (["9.99", "9.98", "9.97", "9.96", "9.95"], Decimal("9.9750")),
                (["0.00", "0.00", "0.00", "0.01", "0.00"], Decimal("0.0015"))):
            with self.subTest(scores=scores):
                self.rows[0][6:11] = scores
                self.write(candidates=self.rows[:1], shortlist=self.rows[:1])
                errors, _, ranked, _, _ = inspect_shortlist(self.root)
                self.assertEqual([], errors)
                self.assertEqual(expected, ranked[0][0])
                self.assertEqual(expected, total([Decimal(s) for s in scores]))

    def test_rejects_noncanonical_or_out_of_range_scores(self):
        for score in ("10.01", "-0.01", "9.999", "9.9", "9", "9,99",
                      "09.99", "NaN", "Infinity", "1e0", "", "+9.99", "９.９９"):
            with self.subTest(score=score):
                self.rows[0][6:11] = ["8.00", "8.00", "8.00", "8.00", score]
                self.write(candidates=self.rows[:1], shortlist=self.rows[:1])
                self.assertTrue(any("hundredths" in e for e in inspect_shortlist(self.root)[0]))

    def test_editorial_source_gate(self):
        self.rows[0][4] = "nomination:editorial"
        self.write()
        errors, warnings, *_ = inspect_shortlist(self.root)
        self.assertEqual([], errors)
        self.assertTrue(any("1 shortlist rows lack source" in w for w in warnings))
        self.assertTrue(any("1 shortlist rows lack source" in e for e in inspect_shortlist(self.root, True)[0]))


if __name__ == "__main__":
    unittest.main()

"""Detect broad retired keys reintroduced as rated, without inventing aliases."""
import pathlib
import runpy
import tempfile
import unittest

METHODS = runpy.run_path(str(pathlib.Path(__file__).with_name("validate_ratings.py")))
audit = METHODS["rated_retired_scopes"]
HEADER = "previous_research_id\tsubject_id\tprevious_binding\n"


class RatingsScopeAuditTest(unittest.TestCase):
    def test_only_exact_rated_previous_keys_are_reported(self):
        rows = [
            {"place_key": "candidate:old-town", "status": "RATED"},
            {"place_key": "candidate:other-area", "status": "UNKNOWN"},
            {"place_key": "seed:sight:small-tower", "status": "RATED"},
        ]
        with tempfile.TemporaryDirectory() as work:
            path = pathlib.Path(work) / "scope.tsv"
            path.write_text(HEADER + "old-town\tsight:small-tower\t\nother-area\tsight:door\t\n", encoding="utf-8")
            self.assertEqual(audit(rows, path), [("candidate:old-town", "sight:small-tower")])

    def test_duplicate_source_audit_rows_are_rejected(self):
        with tempfile.TemporaryDirectory() as work:
            path = pathlib.Path(work) / "scope.tsv"
            path.write_text(HEADER + "old-town\tsight:first\t\nold-town\tsight:second\t\n", encoding="utf-8")
            with self.assertRaisesRegex(METHODS["RatingError"], "duplicate previous research key"):
                audit([], path)


if __name__ == "__main__":
    unittest.main()

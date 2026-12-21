"""Detect broad retired keys reintroduced as rated, without inventing aliases."""
import contextlib
import io
import pathlib
import runpy
import tempfile
import unittest
from unittest.mock import patch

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

    def test_failed_scope_audit_emits_no_partial_tsv(self):
        main = METHODS["main"]
        with tempfile.TemporaryDirectory() as work:
            path = pathlib.Path(work) / "scope.tsv"
            path.write_text(HEADER + "old-town\tsight:first\t\nold-town\tsight:second\t\n", encoding="utf-8")
            output, error = io.StringIO(), io.StringIO()
            with (patch.dict(main.__globals__, validate=lambda: ({}, [])),
                  contextlib.redirect_stdout(output), contextlib.redirect_stderr(error)):
                self.assertEqual(main(["--scope-audit", str(path)]), 1)
            self.assertEqual(output.getvalue(), "")
            self.assertIn("duplicate previous research key", error.getvalue())


if __name__ == "__main__":
    unittest.main()

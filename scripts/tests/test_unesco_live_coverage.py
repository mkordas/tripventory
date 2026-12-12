import importlib.util
import pathlib
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "sync-unesco-from-whc.py"
SPEC = importlib.util.spec_from_file_location("unesco_sync", SCRIPT)
sync = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(sync)


class UnescoLiveCoverageTest(unittest.TestCase):
    def test_exact_identity_coverage(self):
        self.assertEqual(2, sync.verify_official_coverage(
            [{"id": "1"}, {"id": "2"}], 2,
            [{"unesco_ref": "2"}, {"unesco_ref": "1"}],
        ))

    def test_equal_counts_cannot_hide_missing_or_extra_ids(self):
        with self.assertRaisesRegex(ValueError, "missing=.*2.*extra=.*3"):
            sync.verify_official_coverage(
                [{"id": "1"}, {"id": "2"}], 2,
                [{"unesco_ref": "1"}, {"unesco_ref": "3"}],
            )

    def test_reject_duplicate_shipped_ids(self):
        with self.assertRaisesRegex(ValueError, "duplicate"):
            sync.verify_official_coverage(
                [{"id": "1"}, {"id": "2"}], 2,
                [{"unesco_ref": "1"}, {"unesco_ref": "1"}],
            )

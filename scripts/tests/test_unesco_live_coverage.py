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

    def test_western_front_keeps_reviewed_points_when_datahub_omits_components(self):
        catalogue = SCRIPT.parents[1] / "backend/src/main/resources/catalogue/sets/unesco-components.tsv"
        old = [r for r in sync.read_tsv(catalogue) if r["unesco_ref"] == "1567"]
        self.assertEqual(139, len(old))
        points = sync.component_points({}, "1567", old)
        self.assertEqual(
            [("1567", r["component_ref"], r["latitude"], r["longitude"]) for r in old],
            points,
        )

    def test_western_front_rejects_missing_or_partial_component_inventory(self):
        with self.assertRaisesRegex(ValueError, "incomplete official component inventory"):
            sync.component_points({}, "1567", [])
        record = {"components_list": [
            {"ref": "1567rev-001", "latitude": 50.67472, "longitude": 5.49194},
        ]}
        with self.assertRaisesRegex(ValueError, "incomplete official component inventory"):
            sync.component_points(record, "1567", [])

    def test_western_front_rejects_changed_upstream_component_identity(self):
        record = {"components_list": [
            {"ref": f"unexpected-{index:03d}", "latitude": 50, "longitude": 5}
            for index in range(1, 140)
        ]}
        with self.assertRaisesRegex(ValueError, "changed upstream component identifiers"):
            sync.component_points(record, "1567", [])

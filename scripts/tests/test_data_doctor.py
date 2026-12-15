import datetime
import importlib.util
import pathlib
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "data-doctor.py"
SPEC = importlib.util.spec_from_file_location("data_doctor", SCRIPT)
doctor = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(doctor)


class DataDoctorTest(unittest.TestCase):
    def test_strict_properties_and_tsv(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = pathlib.Path(tmp) / "data"
            p.write_text("# comment\nname=Żółć\nname=duplicate\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "duplicate key"):
                doctor.properties(p)
            p.write_text("a\tb\n1\n", encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "column count"):
                doctor.tsv(p)

    def test_points_reject_nonfinite_and_out_of_range(self):
        self.assertTrue(doctor.point_ok({"latitude": "90", "longitude": "-180"}))
        for value in ("nan", "inf", "91", ""):
            self.assertFalse(doctor.point_ok({"latitude": value, "longitude": "0"}))

    def test_country_metric_evidence_matches_value_and_period(self):
        row = dict(metric="POPULATION", key="PL", value="100", period="2025-12-31",
                   status="OFFICIAL_ROUNDED", scope="Year-end population", source="https://example.org/stats",
                   reviewed_on="2026-01-01")
        figures = {"POPULATION": {"PL": "100"}}
        self.assertEqual([], doctor.country_metric_evidence_errors([row], figures))
        for bad in (dict(row, value="101"), dict(row, key="XX"), dict(row, period="2027"),
                    dict(row, period="undated"), dict(row, source="not-a-url"), dict(row, source="https://example.org/a b"),
                    dict(row, source="https://example.org/a\tb"),
                    dict(row, status="NO_PERMANENT_RESIDENTS")):
            self.assertTrue(doctor.country_metric_evidence_errors([bad], figures))
        self.assertTrue(doctor.country_metric_evidence_errors([row, row], figures))

    def test_quality_floors_detect_lost_source_coverage(self):
        floor = {"minimum_counts": {"airport_passenger_direct_source_rows": 100}}
        self.assertEqual([], doctor.quality_floor_errors({"airport_passenger_direct_source_rows": 101}, floor))
        self.assertEqual([], doctor.quality_floor_errors({"airport_passenger_direct_source_rows": 100}, floor))
        self.assertEqual(1, len(doctor.quality_floor_errors({"airport_passenger_direct_source_rows": 99}, floor)))
        self.assertEqual(1, len(doctor.quality_floor_errors({}, floor)))
        with self.assertRaises(ValueError):
            doctor.quality_floor_errors({}, {"minimum_counts": {"x": True}})

    def test_shipped_catalogue_has_no_integrity_errors(self):
        report = doctor.audit(doctor.ROOT, datetime.date(2026, 12, 12))
        errors = [f for f in report["findings"] if f["severity"] == "ERROR"]
        self.assertEqual([], errors)
        self.assertGreater(report["metrics"]["unesco_sites"], 0)
        self.assertEqual(report["metrics"]["world_icons_target"], 250)

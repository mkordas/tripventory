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

    def test_photo_metadata_is_found_before_the_image_data(self):
        plain = b"\xff\xd8\xff\xdb\x00\x04ab\xff\xda"
        self.assertFalse(doctor.carries_metadata(plain + b"\xff\xe1\x00\x04gp"))
        self.assertTrue(doctor.carries_metadata(b"\xff\xd8\xff\xe0\x00\x04ab\xff\xe1\x00\x04gp\xff\xda"))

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

    def test_coordinate_evidence_detects_stale_sidecar_and_displaced_source(self):
        facts = {"peak": ("PEAK", "USA", "10.0000", "20.0000", "100")}
        def evidence():
            return {"peak": {"coordinates": {"latitude": "10", "longitude": "20"},
                             "elevationMeters": "100", "elevationSemantics": "FEATURE_MAXIMUM",
                             "verification": {"status": "SOURCE_MATCHED", "source": {
                                 "system": "TEST", "featureId": "123", "url": "https://example.org/point",
                                 "crs": "EPSG:4326", "coordinates": {"latitude": "10.00001", "longitude": "20"},
                                 "matchToleranceMeters": 10}},
                             "elevationSource": {"status": "SOURCE_MATCHED", "valueMeters": 100,
                                 "url": "https://example.org/elevation", "semantics": "FEATURE_MAXIMUM"}}}
        self.assertEqual([], doctor.coordinate_evidence_errors(facts, evidence()))
        bad = evidence()
        bad["peak"]["coordinates"]["longitude"] = "21"
        self.assertTrue(doctor.coordinate_evidence_errors(facts, bad))
        bad = evidence()
        bad["peak"]["verification"]["source"]["coordinates"]["latitude"] = "11"
        self.assertTrue(doctor.coordinate_evidence_errors(facts, bad))
        bad = evidence()
        bad["peak"]["elevationSource"]["valueMeters"] = 101
        self.assertTrue(doctor.coordinate_evidence_errors(facts, bad))
        bad = evidence()
        bad["peak"]["verification"]["source"]["url"] = ""
        self.assertTrue(doctor.coordinate_evidence_errors(facts, bad))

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

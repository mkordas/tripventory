import copy
import hashlib
import importlib.util
import io
import unittest
from pathlib import Path

PATH = Path(__file__).resolve().parents[1] / "import-gnis-coordinates.py"
SPEC = importlib.util.spec_from_file_location("gnis", PATH)
IMPORTER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(IMPORTER)


class GnisCoordinateTest(unittest.TestCase):
    def setUp(self):
        self.crosswalk = {"example": {"id": "123", "name": "Example Peak", "class": "Summit", "state": "06"}}
        self.entry = {"coordinates": {"latitude": "40.0", "longitude": "-100.0"},
                      "pointDecision": {"role": "SUMMIT"}, "verification": {"status": "UNVERIFIED"}}
        self.ledger = {"schemaVersion": 1, "targetCrs": "EPSG:4326", "records": {"example": self.entry}}
        self.row = dict.fromkeys(IMPORTER.HEADER, "")
        self.row.update(feature_id="123", feature_name="Example Peak", feature_class="Summit",
                        state_numeric="06", prim_lat_dec="40.00001", prim_long_dec="-100.0",
                        source_lat_dec="40.9", source_long_dec="-100.9")

    def snapshot(self, rows, header=None):
        return ("|".join(header or IMPORTER.HEADER) + "\r\n" +
                "".join("|".join(row[key] for key in IMPORTER.HEADER) + "\r\n" for row in rows)).encode()

    def stage(self, rows=None, header=None, crosswalk=None):
        data = self.snapshot([self.row] if rows is None else rows, header)
        return IMPORTER.stage(io.BytesIO(data), self.ledger, "2026-12-16",
                              self.crosswalk if crosswalk is None else crosswalk)

    def test_primary_point_and_immutable_deterministic_report(self):
        before = copy.deepcopy(self.ledger)
        report = self.stage()
        self.assertEqual(report, self.stage())
        self.assertEqual(self.ledger, before)
        self.assertEqual(report["snapshotSha256"], hashlib.sha256(self.snapshot([self.row])).hexdigest())
        self.assertTrue(report["reviewOnly"])
        self.assertEqual(report["records"]["example"]["candidate"]["coordinates"],
                         {"latitude": "40.00001", "longitude": "-100.0"})
        self.assertEqual(report["records"]["example"]["candidate"]["candidateStatus"], "SEMANTIC_REVIEW_REQUIRED")

    def test_replays_prior_evidence_without_promoting(self):
        self.entry["verification"] = {"status": "SOURCE_MATCHED", "source": {
            "system": "USGS_GNIS", "featureId": "123",
            "coordinates": {"latitude": "40.00001", "longitude": "-100.0"}}}
        record = self.stage()["records"]["example"]
        self.assertTrue(record["sameExistingSource"])
        self.assertEqual(record["distanceFromPreviousSourceMeters"], 0)
        self.assertEqual(record["existingVerification"], "SOURCE_MATCHED")

    def test_rejects_missing_duplicate_wrong_name_class_state(self):
        for rows in ([], [self.row, self.row],
                     [dict(self.row, feature_name="Wrong")],
                     [dict(self.row, feature_class="Cave")],
                     [dict(self.row, state_numeric="53")]):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                self.stage(rows)

    def test_rejects_unknown_invalid_and_stale_role(self):
        for row in (dict(self.row, prim_lat_dec="0", prim_long_dec="0"),
                    dict(self.row, prim_lat_dec="nan"),
                    dict(self.row, prim_lat_dms="Unknown")):
            with self.subTest(row=row), self.assertRaises(ValueError):
                self.stage([row])
        self.entry["pointDecision"]["role"] = "REPRESENTATIVE_POINT"
        with self.assertRaises(ValueError):
            self.stage()

    def test_outside_tolerance_is_candidate_only(self):
        self.row["prim_lat_dec"] = "40.1"
        candidate = self.stage()["records"]["example"]["candidate"]
        self.assertEqual(candidate["candidateStatus"], "OUTSIDE_TOLERANCE")
        self.assertEqual(self.entry["verification"]["status"], "UNVERIFIED")

    def test_schema_and_crosswalk_guards(self):
        with self.assertRaises(ValueError):
            self.stage(header=IMPORTER.HEADER[::-1])
        with self.assertRaises(ValueError):
            self.stage(crosswalk={"example": self.crosswalk["example"], "other": self.crosswalk["example"]})
        with self.assertRaises(ValueError):
            self.stage(crosswalk={"example": {"id": "123", "name": "Example Peak"}})


if __name__ == "__main__":
    unittest.main()

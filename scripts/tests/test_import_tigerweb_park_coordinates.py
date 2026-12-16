import copy
import importlib.util
import unittest
from pathlib import Path

PATH = Path(__file__).resolve().parents[1] / "import-tigerweb-park-coordinates.py"
SPEC = importlib.util.spec_from_file_location("tigerweb", PATH)
IMPORTER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(IMPORTER)


def snapshot(rows, header=None, vintage=None):
    def tr(cells):
        return "<tr>" + "".join("<td>" + str(x) + "</td>" for x in cells) + "</tr>"
    return ("<html><h1>" + (vintage or IMPORTER.VINTAGE) + "</h1><table>"
            + tr(header or IMPORTER.HEADER) + "".join(tr(r) for r in rows) + "</table></html>").encode()


class TigerwebParkCoordinateTest(unittest.TestCase):
    def setUp(self):
        self.row = ["K2181", "123", "", "Example", "Example Natl Pk", "", "", "1000", "0",
                    "40.0", "-100.0", "+40.1", "-100.2"]
        self.crosswalk = {"example": ("123", "Example Natl Pk")}
        self.ledger = {"schemaVersion": 1, "targetCrs": "EPSG:4326", "records": {
            "example": {"coordinates": {"latitude": "40.0", "longitude": "-100.0"},
                        "verification": {"status": "UNVERIFIED"},
                        "pointDecision": {"role": "REPRESENTATIVE_POINT"}}
        }}

    def run_stage(self, data):
        return IMPORTER.stage(data, self.ledger, "2026-12-16", self.crosswalk)

    def test_internal_point_not_centroid_and_no_mutation(self):
        before = copy.deepcopy(self.ledger)
        data = snapshot([self.row])
        result = self.run_stage(data)
        candidate = result["records"]["example"]["candidate"]
        self.assertEqual(candidate["coordinates"], {"latitude": "40.1", "longitude": "-100.2"})
        self.assertGreater(candidate["distanceMetersFromCatalogue"], 10000)
        self.assertEqual(candidate["candidateStatus"], "SEMANTIC_REVIEW_REQUIRED")
        self.assertEqual(candidate["crs"], "UNSPECIFIED")
        self.assertTrue(result["reviewOnly"])
        self.assertEqual(len(result["snapshotSha256"]), 64)
        self.assertEqual(self.ledger, before)
        self.assertEqual(result, self.run_stage(data))

    def test_missing_duplicate_and_wrong_identity(self):
        wrong = self.row.copy()
        wrong[4] = "Other Natl Pk"
        for rows in ([], [self.row, self.row], [wrong]):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                self.run_stage(snapshot(rows))

    def test_schema_vintage_and_coordinate_drift(self):
        bad = self.row.copy()
        bad[-2] = "nan"
        for data in (snapshot([bad]), snapshot([self.row], header=IMPORTER.HEADER[::-1]),
                     snapshot([self.row], vintage="Old vintage"), snapshot([self.row[:-1]])):
            with self.subTest(data=data), self.assertRaises(ValueError):
                self.run_stage(data)

    def test_refuses_verified_or_wrong_role(self):
        entry = self.ledger["records"]["example"]
        entry["verification"]["status"] = "SOURCE_MATCHED"
        with self.assertRaises(ValueError):
            self.run_stage(snapshot([self.row]))
        entry["verification"]["status"] = "UNVERIFIED"
        entry["pointDecision"]["role"] = "SUMMIT"
        with self.assertRaises(ValueError):
            self.run_stage(snapshot([self.row]))

    def test_duplicate_crosswalk_and_invalid_date(self):
        with self.assertRaises(ValueError):
            IMPORTER.stage(snapshot([self.row]), self.ledger, "2026-12-16",
                           {"one": ("123", "Example"), "two": ("123", "Example")})
        with self.assertRaises(ValueError):
            IMPORTER.stage(snapshot([self.row]), self.ledger, "bad", self.crosswalk)


if __name__ == "__main__":
    unittest.main()

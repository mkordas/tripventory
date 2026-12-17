import copy
import importlib.util
import json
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

    def test_published_bas27_rows_replay_existing_candidates(self):
        # Numeric rows transcribed from the official table, not a byte-for-byte HTML download.
        # Source: https://tigerweb.geo.census.gov/tigerwebmain/Files/bas27/tigerweb_bas27_nat_parks_us.html
        rows = [
            ["K2181","110481139348","","Arches","Arches Natl Pk","","","309631763","0","+38.7224087","-109.5863196","+38.7224087","-109.5863196"],
            ["K2181","1103617746547","","Denali National Park and","Denali National Park and Preserve","","","24344417466","45141729","+63.2843174","-151.0692735","+63.3672723","-151.0895429"],
            ["K2181","1104762276822","","Everglades","Everglades Natl Pk","","","3827809174","2434399433","+25.3693453","-80.8822791","+25.3786404","-80.9382727"],
            ["K2181","1103682459996","","Glacier","Glacier Natl Pk","","","3969235836","117046514","+48.6825092","-113.7983737","+48.6880426","-113.7688039"],
            ["K2181","1101845963264","","Grand Canyon","Grand Canyon Natl Pk","","","4869604660","25279058","+36.1774614","-112.6714520","+36.3258489","-112.8539933"],
            ["K2181","1102215199136","","Yellowstone","Yellowstone Natl Pk","","","8477512757","419386260","+44.5955433","-110.5475407","+44.6284133","-110.5243918"],
            ["K2181","1103689899165","","Yosemite","Yosemite Natl Pk","","","2978745994","39016383","+37.8486328","-119.5570024","+37.8527123","-119.5312997"],
            ["K2181","1101521244623","","Zion","Zion Natl Pk","","","601692727","0","+37.2982684","-113.0264046","+37.2982684","-113.0264046"],
        ]
        ledger = json.loads((PATH.parents[1] / "scripts/data/coordinate-provenance.json").read_text(encoding="utf-8"))
        result = IMPORTER.stage(snapshot(rows), ledger, "2026-12-16")
        self.assertEqual(result["sourceRowCount"], 8)
        self.assertEqual(set(result["records"]), set(IMPORTER.CROSSWALK))
        for slug, record in result["records"].items():
            with self.subTest(slug=slug):
                candidate = record["candidate"]
                prior, = [c for c in ledger["records"][slug]["candidateSources"]
                          if c["system"] == "US_CENSUS_TIGERWEB" and c["featureId"] == candidate["featureId"]]
                self.assertEqual(candidate["coordinates"], prior["coordinates"])
                self.assertAlmostEqual(candidate["distanceMetersFromCatalogue"], prior["distanceMetersFromCatalogue"], delta=0.1)
                self.assertEqual(candidate["candidateStatus"], "SEMANTIC_REVIEW_REQUIRED")


if __name__ == "__main__":
    unittest.main()

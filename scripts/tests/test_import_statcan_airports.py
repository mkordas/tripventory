import importlib.util
import pathlib
import unittest

SPEC = importlib.util.spec_from_file_location("statcan", pathlib.Path(__file__).resolve().parents[1] / "import-statcan-airports.py")
mod = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(mod)

HEADER = "REF_DATE,GEO,Air passenger traffic,UOM,SCALAR_FACTOR,VALUE,STATUS,VECTOR,COORDINATE\n"
MAP = "geography\tiata\ticao\nTest Airport\tAAA\tCAAA\n"
AIRPORTS = "ident,gps_code,iata_code,iso_country,type\nCAAA,CAAA,AAA,CA,medium_airport\n"
CAT = "iata\tpassengers\tyear\tsource\nAAA\t9\t2022\twikidata-p3872-2026-12-07\n"
HISTORY = "iata\tident\n"


def row(name="Test Airport", value="100", status="", unit="Number", scale="units", metric=mod.METRIC):
    return f'2025,{name},"{metric}",{unit},{scale},{value},{status},v123,1.1\n'


class StatcanTest(unittest.TestCase):
    def plan(self, text, mapping=MAP, airports=AIRPORTS, catalogue=CAT, history=HISTORY):
        return mod.plan(HEADER + text, 2025, mapping, airports, catalogue, history)

    def test_wds_link_is_product_specific(self):
        for url in mod.ALLOWED_DOWNLOADS:
            self.assertEqual(url, mod.resolve_download({"status": "SUCCESS", "object": url}))
        for result in ({"status": "FAILED"}, {"status": "SUCCESS", "object": "https://example.org/23100253-eng.zip"},
                       {"status": "SUCCESS", "object": "https://www150.statcan.gc.ca/n1/tbl/csv/00000000-eng.zip"},
                       {"status": "SUCCESS", "object": []}):
            with self.subTest(result=result), self.assertRaises(ValueError):
                mod.resolve_download(result)

    def test_only_exact_total_and_identity(self):
        candidates, review = self.plan(row() + row(metric="Domestic sector") + row(name="Canada", value="1000"))
        self.assertEqual(["AAA"], [x["iata"] for x in candidates])
        self.assertEqual(100, candidates[0]["passengers"])
        self.assertEqual("v123", candidates[0]["vector"])
        self.assertEqual("unmapped_geography", review[0]["reason"])
        self.assertIn("AAA\t100\t2025\t" + mod.SOURCE, mod.proposed_catalogue(CAT, candidates))

    def test_no_inferred_values(self):
        for text in (row(value="", status="x"), row(value="0"), row(value="1.5"), row(status="p"), row(unit="Percent"), row(scale="thousands")):
            with self.subTest(text=text):
                self.assertFalse(self.plan(text)[0])

    def test_duplicate_identity_and_totals(self):
        with self.assertRaises(ValueError):
            self.plan(row() + row())
        with self.assertRaises(ValueError):
            self.plan(row(), mapping=MAP + "Other\tAAA\tCABB\n")
        self.assertFalse(self.plan(row(), airports=AIRPORTS + "CABB,CABB,AAA,CA,small_airport\n")[0])

    def test_preserve_existing_and_history(self):
        for catalogue in (CAT.replace("2022", "2026"), CAT.replace("wikidata-p3872-2026-12-07", "https://example.org")):
            self.assertFalse(self.plan(row(), catalogue=catalogue)[0])
        self.assertFalse(self.plan(row(), history=HISTORY + "AAA\tCAAA\n")[0])
        self.assertFalse(self.plan(row(), airports=AIRPORTS.replace(",CA,", ",US,"))[0])


if __name__ == "__main__":
    unittest.main()

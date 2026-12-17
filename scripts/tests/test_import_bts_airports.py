import importlib.util
import io
import pathlib
import unittest

SPEC = importlib.util.spec_from_file_location("bts", pathlib.Path(__file__).resolve().parents[1] / "import-bts-airports.py")
mod = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(mod)

HEADER = "YEAR,MONTH,PASSENGERS,CLASS,DATA_SOURCE,ORIGIN_AIRPORT_ID,ORIGIN,DEST_AIRPORT_ID,DEST,ORIGIN_COUNTRY,DEST_COUNTRY,UNIQUE_CARRIER,AIRLINE_ID,UNIQ_CARRIER_ENTITY,DISTANCE_GROUP\n"
AIRPORTS = "ident,gps_code,iata_code,iso_country,type\nKAAA,KAAA,AAA,US,medium_airport\nKBBB,KBBB,BBB,US,medium_airport\n"
CROSSWALK = "dot_airport_id\tiata\ticao\tidentity_source\n10001\tAAA\tKAAA\thttps://example.org/identity\n"
CAT = "iata\tpassengers\tyear\tsource\nAAA\t9\t2022\twikidata-p3872-2026-12-07\nBBB\t7\t2022\twikidata-p3872-2026-12-07\n"
HISTORY = "iata\tident\n"


def row(month, origin="AAA", aid="10001", dest="BBB", did="10002", oc="US", dc="US", source="D", pax="10", service="F"):
    return f"2025,{month},{pax},{service},{source},{aid},{origin},{did},{dest},{oc},{dc},XX,123,1,1\n"


def full():
    return "".join(row(m) + row(m, origin="BBB", aid="10002", dest="AAA", did="10001") +
                   row(m, dest="CCC", did="10003", dc="CA", source="I") for m in range(1, 13))


class BtsTest(unittest.TestCase):
    def plan(self, text=None, crosswalk=CROSSWALK, airports=AIRPORTS, catalogue=CAT, history=HISTORY):
        return mod.plan(io.StringIO(HEADER + (full() if text is None else text)), 2025, crosswalk, airports, catalogue, history)

    def test_exact_market_endpoints_and_reviewed_identity(self):
        candidates, review = self.plan()
        self.assertEqual(["AAA"], [r["iata"] for r in candidates])
        self.assertEqual(360, candidates[0]["passengers"])
        self.assertEqual("unreviewed_dot_identity", review[0]["reason"])

    def test_missing_month_or_international_export_fails(self):
        for text in (row(1), "".join(row(m) for m in range(1, 13))):
            with self.assertRaises(ValueError):
                self.plan(text)

    def test_duplicates_invalid_counts_and_wrong_table(self):
        for extra in (row(1), row(1, dest="DDD", did="10004", pax="1.5")):
            with self.assertRaises(ValueError):
                self.plan(full() + extra)
        with self.assertRaises(ValueError):
            mod.observations(io.StringIO(HEADER.strip() + ",SEATS\n"), 2025)

    def test_code_reuse_blocks_even_nonpassenger_observation(self):
        candidates, review = self.plan(full() + row(1, aid="10004", service="G", pax="0"))
        self.assertFalse(candidates)
        self.assertTrue(any(r["reason"] == "ambiguous_identity" for r in review))

    def test_preserves_existing_sources_and_historical_codes(self):
        self.assertFalse(self.plan(catalogue=CAT.replace("wikidata-p3872-2026-12-07", "https://example.org"))[0])
        self.assertFalse(self.plan(history=HISTORY + "AAA\tKAAA\n")[0])


if __name__ == "__main__":
    unittest.main()

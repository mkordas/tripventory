import csv
import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
META = ROOT / "catalogue-art/airlines"
CAT = ROOT / "composeApp/src/commonMain/composeResources/files/catalogue"


def read(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream, delimiter="\t"))

def runtime_market():
    identities = read(CAT / "airline-reference.tsv")
    market = [{"iata": r["iata"], "icao": r["icao"], "name": r["name"], "from": r["founded"], "target": ""}
              for r in identities if r["market_member"] == "1"]
    market += [{"iata": r["code"], "icao": r["icao"], "name": r["name"], "from": r["from"], "target": r["through_or_target"]}
               for r in read(CAT / "airline-name-exceptions.tsv") if r["kind"] == "M"]
    return market


class PolandMarketTest(unittest.TestCase):
    def test_market_registry_and_runtime_match(self):
        rows = read(META / "polish-market.tsv")
        codes = [r["icao"] for r in rows if r["icao"]]
        self.assertEqual(len(codes), len(set(codes)))
        projection = {r["icao"]: r for r in runtime_market()}
        self.assertEqual(set(codes), set(projection).intersection(codes))
        for row in rows:
            if row["icao"]:
                self.assertEqual({"iata": row["iata"], "icao": row["icao"], "name": row["name"],
                                  "from": row["active_from"], "target": row["shared_target"]}, projection[row["icao"]])
        self.assertTrue({"SQP", "SEU", "SEH", "MGH", "EAF", "UTN", "TVP", "SRN", "IGA", "AMQ", "JDI", "WCG"} <= set(codes))
        for row in rows:
            self.assertTrue(row["market_evidence"].startswith("https://"))
            self.assertTrue(row["code_evidence"].startswith("https://"))

    def test_active_aoc_registry(self):
        rows = read(META / "polish-aoc-2026-12-08.tsv")
        self.assertEqual(35, len(rows))
        self.assertEqual(35, len({r["aoc"] for r in rows}))
        base_codes = {r["icao"] for r in read(META / "airline-brand-identities.tsv")}
        extra_codes = {r["icao"] for r in read(META / "airline-brand-extra-identities.tsv")}
        market_codes = {r["icao"] for r in runtime_market()}
        for row in rows:
            if row["icao"]:
                self.assertIn(row["icao"], base_codes | extra_codes | market_codes)

    def test_no_claim_of_artwork_without_approved_bytes(self):
        marks = {r["icao"] for r in read(META / "airline-extra-approvals.tsv")}
        pending = read(META / "coverage-follow-up.tsv")
        for r in pending:
            if r["status"] == "IMPORTED":
                self.assertIn(r["icao"], marks)


if __name__ == "__main__":
    unittest.main()

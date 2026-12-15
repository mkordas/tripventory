import csv
import pathlib
import unittest
from test_polish_market import runtime_market

ROOT = pathlib.Path(__file__).resolve().parents[2]
META = ROOT / "catalogue-art/airlines"
CAT = ROOT / "composeApp/src/commonMain/composeResources/files/catalogue"


def read(path):
    with path.open(encoding="utf-8", newline="") as stream:
        rows = list(csv.DictReader(stream, delimiter="\t"))
    if any(None in row or None in row.values() for row in rows):
        raise ValueError(f"Malformed TSV: {path}")
    return rows


class RemoteMarketTest(unittest.TestCase):
    def test_exact_runtime_projection_and_unique_remote_codes(self):
        rows = read(META / "remote-island-carriers.tsv")
        projection = [{"iata": r["iata"], "icao": r["icao"], "name": r["name"],
                       "from": r["active_from"], "target": r["shared_target"]} for r in rows]
        actual = {r["icao"]: r for r in runtime_market()}
        self.assertEqual(projection, [actual[r["icao"]] for r in projection])
        self.assertTrue({"DVR", "EZR", "LNK", "VTA", "RAR", "RON", "AKL", "CWM", "SBU", "MNT", "IWY"} <= {r["icao"] for r in rows})
        for column in ("iata", "icao"):
            codes = [r[column] for r in rows if r[column]]
            self.assertEqual(len(codes), len(set(codes)))
            original = {r[column] for r in read(CAT / "airline-reference.tsv") if r[column] and not r["slug"].startswith("extra-")}
            original |= {r[column] for r in read(META / "polish-market.tsv") if r[column]}
            self.assertFalse(original.intersection(codes))
        for row in rows:
            self.assertEqual("REMOTE_PASSENGER", row["scope"])
            self.assertTrue(row["market_evidence"].startswith("https://"))
            self.assertTrue(row["code_evidence"].startswith("https://"))

    def test_excluded_assets_not_shipped_unless_shared(self):
        excluded = set((META / "airline-non-passenger-slugs.txt").read_text().splitlines())
        identities = read(CAT / "airline-reference.tsv")
        self.assertEqual(excluded, {r["slug"] for r in identities if not r["valid_from"]})
        passenger = {r["mark_sha"] for r in identities if r["valid_from"]}
        cargo = {r["mark_sha"] for r in identities if not r["valid_from"]} - passenger
        self.assertTrue(cargo)
        for folder in ("airline-marks", "airline-vectors", "airline-hd"):
            self.assertFalse(cargo.intersection(p.stem for p in (CAT / folder).glob("*")))
        self.assertLessEqual(sum(p.stat().st_size for folder in ("airline-marks", "airline-vectors", "airline-hd")
                                 for p in (CAT / folder).glob("*")), 3 * 1024 * 1024)

"""Offline checks for published artifacts. No holidays installation or network needed."""
from datetime import date
import hashlib
import json
from pathlib import Path
import unittest

root = Path(__file__).resolve().parent
target = root.parents[2] / "composeApp/src/commonMain/composeResources/files/workdays"
manifest = json.loads((root / "coverage.json").read_text())


def series(key, year=2027):
    file = target / (key.split("/")[0] + ".tsv")
    return {d[:4]: d[4] for line in file.read_text().splitlines()
            for k, y, kind, days in [line.split("\t")] if k == key and int(y) == year
            for d in days.split(",")}


class ProjectionTest(unittest.TestCase):
    def test_artifacts(self):
        for file, digest in manifest["sha256"].items():
            self.assertEqual(hashlib.sha256((target / file).read_bytes()).hexdigest(), digest)
        self.assertEqual((root / "official.tsv").read_bytes(), (target / "official.tsv").read_bytes())
        count = 0
        for key, summary in manifest["coverage"].items():
            for i, (year, expected) in enumerate(zip(manifest["years"], summary["counts"])):
                values = series(key, year)
                self.assertEqual(len(values), expected)
                if i in range(1,11):
                    count += len(values)
                for day, kind in values.items():
                    date.fromisoformat(str(year)+day)
                    self.assertIn(kind, "nomp")
        self.assertEqual(count, manifest["rows"])

    def test_selectable_markets(self):
        actual = (target / "markets.tsv").read_text().splitlines()
        official = {row.split("\t")[0] for row in (target / "official.tsv").read_text().splitlines()}
        self.assertEqual(actual, sorted(set(manifest["coverage"]) | official))
        self.assertFalse(set(manifest["omitted"]) & set(actual))

    def test_markets(self):
        if 2027 not in manifest["years"]:
            self.skipTest("2027 outside rolling horizon")
        self.assertTrue({"0527","1224","0501"} <= series("PL").keys())
        self.assertFalse({"0430","0504"} & series("PL").keys())
        self.assertIn("0308",series("DE/BE"))
        self.assertNotIn("0308",series("DE/BY"))
        self.assertNotIn("0815",series("DE/BY"))
        self.assertNotIn("0808",series("DE/BY"))
        self.assertEqual(series("US")["1224"],"o")
        self.assertEqual(series("US")["1231"],"o")
        self.assertIn("0610",series("PT"))
        values = {k: days.split(",") for row in (target/"official.tsv").read_text().splitlines()
                  for k, year, mode, days, src in [row.split("\t")] if year=="2027"}
        self.assertTrue({"1227","1228"} <= set(values["GB/ENG"]))
        self.assertNotIn("1225",values["GB/ENG"])
        self.assertNotEqual(values["GB/NIR"],values["GB/SCT"])
        self.assertEqual(len([k for k in values if k.startswith("ES/CN/")]),8)
        self.assertEqual(values["ES/CN/Tenerife"],["0202"])
        self.assertEqual(values["ES/CN/Gran_Canaria"],["0908"])


if __name__ == "__main__":
    unittest.main()

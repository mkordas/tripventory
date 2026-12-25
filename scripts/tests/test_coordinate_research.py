"""Offline regression: inventory/compare are preparation, never provenance approval."""
import csv
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("coordinate_research", SCRIPTS / "coordinate-research.py")
RESEARCH = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(RESEARCH)


class ResearchTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.records = {
            "park-example": self.record("UNVERIFIED", "0", "0"),
            "z-example": self.record("SOURCE_MATCHED", "1", "1"),
            "alpha-example": self.record("VERIFIED", "2", "2"),
        }
        self.write("scripts/data/coordinate-provenance.json",
                   json.dumps({"schemaVersion": 1, "targetCrs": "EPSG:4326", "records": self.records}))
        self.cat = RESEARCH.CAT
        self.write(self.cat / "sets-i18n/en.properties",
                   "park-example.name=Example Park\nz-example.name=Example Z\nalpha-example.name=Example A\n")
        self.write(self.cat / "sets/manifest.json",
                   json.dumps({"sets": [{"file": "sets/a.tsv"}, {"file": "sets/b.tsv"}]}))
        header = "slug\tcategory\tcountries\tlatitude\tlongitude\televation_m\n"
        self.write(self.cat / "sets/a.tsv", header + "park-example\tPARK\tAAA|BBB\t0\t0\t\n"
                   "z-example\tPARK\tAAA\t1\t1\t\nalpha-example\tPEAK\tAAA\t2\t2\t\n")
        self.write(self.cat / "sets/b.tsv", header + "park-example\tLANDMARK\tAAA\t0\t0\t\n")

    @staticmethod
    def record(state, lat, lon):
        return {"verification": {"status": state}, "coordinates": {"latitude": lat, "longitude": lon},
                "pointDecision": {"role": "REPRESENTATIVE_POINT"}, "elevationMeters": None,
                "candidateSources": [{"sourceId": "Q1"}]}

    def write(self, path, text):
        path = self.root / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def test_inventory_deduplicates_and_preserves_existing_matches(self):
        before = (self.root / "scripts/data/coordinate-provenance.json").read_bytes()
        counts, rows = RESEARCH.inventory(self.root, "p-z")
        self.assertEqual({"UNVERIFIED": 1, "SOURCE_MATCHED": 1}, counts)
        self.assertEqual([("park-example", "Example Park", "LANDMARK|PARK", "AAA|BBB",
                           "0", "0", "REPRESENTATIVE_POINT", None, 1)], rows)
        self.assertEqual(before, (self.root / "scripts/data/coordinate-provenance.json").read_bytes())
        self.assertEqual(({"VERIFIED": 1}, []), RESEARCH.inventory(self.root, "a-f"))

    def test_inventory_rejects_stale_coordinates(self):
        path = self.root / self.cat / "sets/b.tsv"
        path.write_text(path.read_text().replace("\t0\t0\t", "\t0\t1\t"))
        with self.assertRaisesRegex(ValueError, "stale coordinate"):
            RESEARCH.inventory(self.root, "p-z")

    def test_comparison_is_explicit_and_threshold_not_rounded(self):
        points = [{"slug": "park-example", "sourceId": "Q1", "latitude": 0, "longitude": lon}
                  for lon in (0, 0.017986, 0.017987, 1)]
        rows = list(RESEARCH.compare(self.records, points))
        self.assertEqual([False, False, True, True], [entry["outsideTolerance"] for entry in rows])
        self.assertEqual(0, rows[0]["distanceMeters"])
        self.assertNotIn("verification", rows[0])
        for bad in ({"slug": "missing"}, {"latitude": float("nan")}, {"longitude": 181},
                    {"latitude": True}, {"sourceId": "bad\nsource"}):
            with self.subTest(bad=bad), self.assertRaises((ValueError, KeyError)):
                list(RESEARCH.compare(self.records, [{**points[0], **bad}]))

    def test_cached_wikidata_keeps_distinct_claims_and_gaps(self):
        def claim(lat, rank="normal", globe="http://www.wikidata.org/entity/Q2", refs=()):
            return {"rank": rank, "mainsnak": {"datavalue": {"value":
                    {"latitude": lat, "longitude": 1, "globe": globe}}}, "references": list(refs)}
        response = {"entities": {
            "Q10": {"claims": {"P625": [
                claim(1, refs=[{}]), claim(2, rank="preferred"), claim(3, rank="deprecated"),
                claim(4, globe="http://www.wikidata.org/entity/Q111"), claim(91), claim(True)]}},
            "Q20": {"missing": ""}, "Q30": {"claims": {"P625": [claim(7)]}},
        }}
        rows = list(RESEARCH.wikidata_candidates({"park-example": "Q10", "z-example": "Q20"}, response))
        self.assertEqual([1, 2], [r["latitude"] for r in rows[:2]])
        self.assertEqual([1, 0], [r["referenceCount"] for r in rows[:2]])
        self.assertEqual([0, 1], [r["statementIndex"] for r in rows[:2]])
        self.assertEqual("NO_USABLE_EARTH_P625", rows[2]["gap"])
        self.assertEqual(3, len(rows))
        with self.assertRaises(ValueError):
            list(RESEARCH.wikidata_candidates({"park-example": "search text"}, response))

    def test_cli_writes_private_inventory_once_and_never_dumps_rows(self):
        # Exercise main against fixture root in a fresh process, without live data or network.
        code = ("import runpy,sys; from pathlib import Path; "
                "h=runpy.run_path(sys.argv[1]); f=h['main']; "
                "f.__globals__['ROOT']=Path(sys.argv[2]); sys.argv=sys.argv[1:2]+sys.argv[3:]; "
                "sys.exit(f())")
        output = self.root / "inventory.tsv"
        cmd = [sys.executable, "-B", "-c", code, str(SCRIPTS / "coordinate-research.py"),
               str(self.root), "inventory", "p-z", "--output", str(output)]
        first = subprocess.run(cmd, capture_output=True, text=True, check=True)
        self.assertIn("UNVERIFIED=1", first.stdout)
        self.assertNotIn("park-example", first.stdout)
        with output.open() as stream:
            self.assertEqual(["park-example"], [row["slug"] for row in csv.DictReader(stream, delimiter="\t")])
        self.assertEqual(0o600, os.stat(output).st_mode & 0o777)
        before = output.read_bytes()
        repeated = subprocess.run(cmd, capture_output=True, text=True)
        self.assertEqual(2, repeated.returncode)
        self.assertEqual(before, output.read_bytes())


if __name__ == "__main__":
    unittest.main()

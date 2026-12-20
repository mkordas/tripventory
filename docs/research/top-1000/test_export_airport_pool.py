"""TV-1045: airport pool export filters and sort order."""
import json
import tempfile
import unittest
from datetime import date
from pathlib import Path

import export_airport_pool as pool

FIXTURE = Path(__file__).parent / "fixtures" / "airport-pool-snapshot.json"


class ExportAirportPoolTest(unittest.TestCase):
    def test_fixture_exclusions_and_sort(self):
        snapshot = json.loads(FIXTURE.read_text(encoding="utf-8"))
        rows = pool.pool_rows(snapshot)
        iatas = [r["iata"] for r in rows]
        self.assertEqual(["MYT", "MUL", "LEG", "RAR"], iatas)
        self.assertEqual("MYTHIC", rows[0]["rarity_tier"])
        self.assertEqual("HIGH_ELEVATION,SHORT_RUNWAY", rows[0]["aviation_traits"])
        excluded = {a["iataCode"] for a in snapshot["airports"]} - set(iatas)
        self.assertEqual({"COM", "VLT", "CLS", "NOT", "NON"}, excluded)

    def test_duplicate_eligible_codes_cannot_add_two_rows_for_one_airport(self):
        snapshot = json.loads(FIXTURE.read_text(encoding="utf-8"))
        eligible = next(a for a in snapshot["airports"] if a["iataCode"] == "MYT")
        snapshot["airports"].append({**eligible, "name": "Duplicate airport entry"})
        with self.assertRaisesRegex(ValueError, "duplicate eligible airport IATA code: MYT"):
            pool.pool_rows(snapshot)

    def test_noncanonical_eligible_iata_is_rejected(self):
        snapshot = json.loads(FIXTURE.read_text(encoding="utf-8"))
        eligible = next(a for a in snapshot["airports"] if a["iataCode"] == "MYT")
        for value in (None, "myt", "MY12"):
            with self.subTest(value=value), self.assertRaisesRegex(ValueError, "three-letter airport IATA"):
                pool.pool_rows({"airports": [{**eligible, "iataCode": value}]})

    def test_render_header_contains_date(self):
        text = pool.render_tsv([{
            "iata": "AAA", "name": "A", "country": "X", "passengers": "1",
            "rarity_tier": "RARE", "aviation_traits": "SHORT_RUNWAY", "vaulted": "0",
        }], exported_on=date(2026, 12, 20))
        self.assertIn("2026-12-20", text)
        self.assertTrue(text.endswith("\n"))


    def test_bad_snapshot_cannot_be_read_as_an_empty_pool(self):
        for snapshot in ({"airports": None}, {"airports": {}}, {"airports": [42]}):
            with self.subTest(snapshot=snapshot), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "snapshot.json"
                path.write_text(json.dumps(snapshot), encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "airports"):
                    pool.load_snapshot(path)

    def test_tsv_rejects_fields_that_break_row_boundaries(self):
        row = pool.pool_rows(json.loads(FIXTURE.read_text(encoding="utf-8")))[0]
        for name in ("Runway\tTwo", "Runway\nTwo", "Runway\rTwo"):
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "tab or line break"):
                pool.render_tsv([{**row, "name": name}])


if __name__ == "__main__":
    unittest.main()
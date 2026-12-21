"""TV-1045: airport pool export filters and sort order."""
import hashlib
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

    def test_estimated_tier_does_not_replace_verified_passengers_in_pool(self):
        data = pool.parse_snapshot(FIXTURE.read_bytes())
        valid = data["airports"][-1]
        estimate = dict(valid, iataCode="EST", annualPassengers=None)
        for reason in ("ESTIMATED_PASSENGER_BASE", "ESTIMATED_HUB_CAPPED",
                       "ESTIMATED_EXTREMITY_PROMOTED", "ESTIMATED_HUB_CAPPED_EXTREMITY_PROMOTED"):
            airport = dict(estimate, rarityExplanation=reason)
            with self.subTest(reason=reason):
                rows = pool.pool_rows({"airports": [airport, valid]})
                self.assertEqual([valid["iataCode"]], [row["iata"] for row in rows])
                with self.assertRaisesRegex(ValueError, "estimated airport cannot also claim annualPassengers"):
                    pool.pool_rows({"airports": [dict(airport, annualPassengers=200)]})
        with self.assertRaisesRegex(ValueError, "missing annualPassengers"):
            pool.pool_rows({"airports": [dict(estimate, rarityExplanation="PASSENGER_BASE")]})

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
            with self.subTest(snapshot=snapshot), self.assertRaisesRegex(ValueError, "airports"):
                pool.parse_snapshot(json.dumps(snapshot).encode())

    def test_tsv_rejects_fields_that_break_row_boundaries(self):
        row = pool.pool_rows(json.loads(FIXTURE.read_text(encoding="utf-8")))[0]
        for name in ("Runway\tTwo", "Runway\nTwo", "Runway\rTwo"):
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "tab or line break"):
                pool.render_tsv([{**row, "name": name}])

    def test_equal_tier_and_trait_count_sort_by_iata(self):
        item = pool.parse_snapshot(FIXTURE.read_bytes())["airports"][-1]
        rows = pool.pool_rows({"airports": [dict(item, iataCode=i) for i in ("ZZZ", "AAA")]})
        self.assertEqual(["AAA", "ZZZ"], [row["iata"] for row in rows])

    def test_invalid_export_preserves_existing_file(self):
        data = pool.parse_snapshot(FIXTURE.read_bytes())
        valid = data["airports"][-1]
        invalid = [[], [{}], [data["airports"][0]],
                   [valid, dict(valid, rarityTier=None, rarityExplanation="PASSENGER_BASE")]]
        for key in ("annualPassengers", "name", "isVaulted", "aviationTraits", "lifecycleStatus", "iataCode"):
            invalid.append([valid, {k: v for k, v in valid.items() if k != key}])
        for key, value in (("aviationTraits", "SHORT_RUNWAY"), ("isVaulted", 0),
                           ("annualPassengers", True), ("rarityTier", "TYPO"), ("rarityExplanation", []), ("name", "x\ny")):
            invalid.append([dict(valid, **{key: value})])
        with tempfile.TemporaryDirectory() as directory:
            src, dst = (Path(directory) / n for n in ("in.json", "out.tsv"))
            dst.write_bytes(b"previous")
            for entries in invalid:
                src.write_text(json.dumps(dict(data, airports=entries)), encoding="utf-8")
                with self.subTest(entries=entries), self.assertRaises(ValueError):
                    pool.export(src, dst)
                self.assertEqual(b"previous", dst.read_bytes())

    def test_snapshot_identity_and_nullable_fields(self):
        data = pool.parse_snapshot(FIXTURE.read_bytes())
        del data["airports"][4]["rarityTier"]
        raw = json.dumps(data).encode()
        with tempfile.TemporaryDirectory() as directory:
            src, dst = (Path(directory) / n for n in ("in.json", "out.tsv"))
            src.write_bytes(raw)
            pool.export(src, dst, date(2026, 12, 21))
            text = dst.read_text(encoding="utf-8")
            self.assertIn(f"# Snapshot fixture (9 airports), SHA-256 {hashlib.sha256(raw).hexdigest()}", text)
            self.assertEqual(4, len(text.splitlines()[4:]))

    def test_committed_pool_structure_and_order(self):
        contents = pool.OUTPUT.read_text(encoding="utf-8").splitlines()
        self.assertEqual(pool.HEADER_LINE.rstrip(), contents[0])
        self.assertRegex(contents[1], r"^# Snapshot [a-f0-9]{16} \([1-9][0-9]* airports\), SHA-256 [a-f0-9]{64}$")
        date.fromisoformat(contents[2].removeprefix("# Exported on ").removesuffix("."))
        lines = contents[3:]
        self.assertEqual(pool.HEADER, lines[0].split("\t"))
        rows = [line.split("\t") for line in lines[1:]]
        self.assertTrue(rows)
        self.assertEqual(len(rows), len({r[0] for r in rows}))
        for code, name, country, pax, tier, traits, vaulted in rows:
            self.assertRegex(code, r"^[A-Z]{3}$")
            self.assertTrue(name and traits)
            self.assertIn(tier, pool.POOL_TIERS)
            self.assertEqual("0", vaulted)
            self.assertEqual(sorted(set(traits.split(","))), traits.split(","))
        self.assertEqual(rows, sorted(rows, key=lambda r: (pool.TIER_RANK[r[4]], -r[5].count(","), r[0])))


if __name__ == "__main__":
    unittest.main()

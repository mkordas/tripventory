"""Integrity checks for the accepted representative-anchor review ledgers."""
import json
import re
import unittest
from collections import Counter

from audit_coordinates import ROOT, https, point, unique_rows
from validate import read_rows


class RepresentativeAnchorsTest(unittest.TestCase):
    def test_decisions_preserve_sourced_nomination_anchors_once(self):
        pool = read_rows(ROOT / "candidates.tsv") | read_rows(ROOT / "reserve.tsv")
        additions = unique_rows(ROOT / "new-coordinates.tsv", "id")
        mappings = unique_rows(ROOT / "coordinate-mappings.tsv", "id")
        seen = set()
        for path in sorted((ROOT / "coordinate-batches").glob("representative-anchor-*.json")):
            with self.subTest(path=path.name):
                batch = json.loads(path.read_text(encoding="utf-8"))
                self.assertEqual(1, batch["schema_version"])
                self.assertEqual("representative-anchor", batch["phase"])
                self.assertEqual(f'representative-anchor-{batch["batch_id"]}.json', path.name)
                self.assertRegex(batch["baseline_commit"], r"^[0-9a-f]{40}$")
                keys = set(batch["nomination_ids"])
                self.assertEqual(len(keys), len(batch["nomination_ids"]))
                self.assertGreaterEqual(len(keys), 1)
                self.assertLessEqual(len(keys), batch["cohort_size"])
                self.assertLessEqual(batch["cohort_size"], 150)
                self.assertFalse(seen & keys)
                seen.update(keys)
                self.assertLessEqual(keys, pool.keys())
                self.assertEqual(keys, batch["decisions"].keys())
                self.assertEqual(batch["decision_counts"], Counter(
                    row["anchor_type"] for row in batch["decisions"].values()))
                for key, row in batch["decisions"].items():
                    self.assertTrue(row["reason"].strip(), key)
                    self.assertTrue(https(row["source"]), key)
                    self.assertIsNotNone(re.fullmatch(r"[a-z]+(?:-[a-z]+)*", row["anchor_type"]), key)
                    if row["status"] == "SOURCE_POINT":
                        self.assertIn(key, additions)
                        point(row["latitude"], row["longitude"], pool[key][2], key, row["source"])
                        actual = additions[key]
                        self.assertEqual(point(row["latitude"], row["longitude"], pool[key][2], key, row["source"]),
                                         point(actual["latitude"], actual["longitude"], pool[key][2], key, actual["source"]), key)
                    else:
                        self.assertEqual("CATALOGUE_REUSE", row["status"], key)
                        self.assertIn(key, mappings)
                        self.assertRegex(row["target"], r"^(achievement|component|curated|unesco):\S+$")
                        self.assertEqual(row["target"], mappings[key]["target"], key)
                        self.assertEqual(row["source"], mappings[key]["source"], key)

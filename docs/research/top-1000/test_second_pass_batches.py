"""Integrity checks for the manually reviewed second-pass research ledger."""

from collections import Counter
import json
import unittest

from audit_coordinates import ROOT, https, point
from validate import read_rows


class SecondPassBatchesTest(unittest.TestCase):
    def test_second_pass_manifests_are_disjoint_and_have_a_verdict_for_every_id(self):
        directory = ROOT / "coordinate-batches"
        original_ids = {
            key
            for path in directory.glob("batch-*.json")
            for key in json.loads(path.read_text(encoding="utf-8"))["nomination_ids"]
        }
        seen = set()
        pool = read_rows(ROOT / "candidates.tsv") | read_rows(ROOT / "reserve.tsv")
        reviews = set(directory.glob("review-second-pass-*.json"))
        for path in sorted(directory.glob("second-pass-*.json")):
            with self.subTest(path=path.name):
                manifest = json.loads(path.read_text(encoding="utf-8"))
                self.assertEqual(1, manifest["schema_version"])
                batch_id = manifest["batch_id"]
                self.assertEqual(path.name, f"second-pass-{batch_id}.json")
                self.assertRegex(batch_id, r"^[0-9]{3}$")
                self.assertEqual("second-pass", manifest["phase"])
                self.assertRegex(manifest["baseline_commit"], r"^[0-9a-f]{40}$")
                ids = manifest["nomination_ids"]
                self.assertTrue(1 <= len(ids) <= 150)
                keys = set(ids)
                self.assertEqual(len(keys), len(ids))
                self.assertLessEqual(keys, original_ids & pool.keys())
                self.assertFalse(seen & keys)
                seen.update(keys)

                review_path = directory / f"review-{path.name}"
                reviews.remove(review_path)
                review = json.loads(review_path.read_text(encoding="utf-8"))
                self.assertEqual(batch_id, review["batch_id"])
                self.assertEqual("second-pass", review["phase"])
                decisions = review["decisions"]
                self.assertEqual(keys, set(decisions))
                by_status = Counter()
                for key, verdict in decisions.items():
                    status = verdict["status"]
                    by_status[status] += 1
                    self.assertTrue(verdict["reason"].strip(), key)
                    if status == "SOURCE_POINT":
                        self.assertTrue(https(verdict["source"]), key)
                        point(verdict["latitude"], verdict["longitude"],
                              pool[key][2], key, verdict["source"])
                    elif status == "CATALOGUE_REUSE":
                        self.assertTrue(https(verdict["source"]), key)
                        self.assertRegex(verdict["target"],
                                         r"^(achievement|component|curated|unesco):\S+$")
                    else:
                        self.assertEqual("HELD", status, key)
                if "decision_counts" in review:
                    self.assertEqual(by_status, Counter(review["decision_counts"]))
        self.assertFalse(reviews, "Reviews without matching second-pass manifests")

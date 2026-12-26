"""Coverage diagnostics do not relax structural validation or force partial rankings."""
import tempfile
import unittest
from pathlib import Path

import rating_coverage as coverage
import validate_ratings as ratings


def row(key, decision="RATED", note=""):
    return dict(place_key=key, status=decision, note=note, **dict.fromkeys(ratings.DIMENSIONS, "700"))


class CoverageTest(unittest.TestCase):
    def setUp(self):
        self.seed = "seed:sight:arch"
        self.owner = {self.seed: "reseed-01", "candidate:arch": "attractions-01",
                      "candidate:missing": "attractions-01", "candidate:delta": "delta-01"}
        self.rows = [row(self.seed), row("candidate:arch", "SEEDED", self.seed)]

    def report(self):
        return coverage.project(self.owner, self.rows, ["arch", "missing", "new"],
                                {"arch": {"canonical_identity": ""}}, {"arch"}, {},
                                {"sight:arch": row(self.seed)}, {"candidate:arch": "sight:other"}, {})

    def test_denominators_missing_row_batch_and_new_selection(self):
        result = self.report()
        shortlist = result["summary"]["shortlist"]
        self.assertEqual((3, 2, 1, 1), tuple(shortlist[k] for k in ("population", "assigned", "rows", "numeric")))
        self.assertIsNone(result["records"]["candidate:new"]["batch"])
        self.assertEqual(["delta-01"], result["missing_batches"])
        self.assertEqual(["candidate:delta"], result["outside_shortlist"])
        self.assertEqual(1, result["summary"]["delta"]["population"])
        self.assertEqual(4, result["summary"]["manifest"]["population"])
        self.assertEqual({"sight": 1}, result["unique_score_targets_by_namespace"])
        self.assertEqual(1, shortlist["publication"]["published"])

    def test_explicit_alias_binding_survives_blank_preview(self):
        target = "seed:unesco:1052"
        rows = [row(target), row("candidate:villa", "SEEDED", target)]
        result = coverage.project({target: "reseed-01", "candidate:villa": "attractions-01"},
                                  rows, ["villa"], {"villa": {"canonical_identity": ""}},
                                  {"villa"}, {}, {}, {}, {})
        villa = result["records"]["candidate:villa"]
        self.assertEqual("unesco:1052", villa["canonical"])
        self.assertNotIn("awaiting_identity", villa["issues"])

    def test_settled_alias_does_not_imply_a_score(self):
        self.rows[0] = row(self.seed, "UNKNOWN")
        summary = self.report()["summary"]["shortlist"]
        self.assertEqual((1, 0), (summary["settled"], summary["numeric"]))
        self.assertEqual(1, summary["decisions"]["SEEDED_UNKNOWN"])
        self.rows.pop(0)
        self.assertEqual(0, self.report()["summary"]["shortlist"]["settled"])

    def test_duplicate_subject_retired_scope_and_unlocated_delta(self):
        self.rows[1] = row("candidate:arch")
        self.rows.append(row("candidate:delta"))
        result = self.report()
        self.assertEqual(["candidate:arch", self.seed], result["duplicate_targets"]["sight:arch"])
        self.assertIn("retired_scope", result["records"]["candidate:arch"]["issues"])
        delta = result["records"]["candidate:delta"]
        self.assertEqual("blocked", delta["publication"])
        self.assertIn("missing_coordinates", delta["issues"])
        self.assertIn("missing_preview", delta["issues"])

    def test_invalid_alias_and_duplicate_keys_still_fail(self):
        with tempfile.TemporaryDirectory() as work:
            folder = Path(work) / "ratings"
            folder.mkdir()
            line = "attractions-01\tcandidate:x\n"
            manifest = folder / "manifest.tsv"
            manifest.write_text("batch\tplace_key\n" + line * 2)
            cells = ["candidate:x", "attraction", "v0.4", "SEEDED", *([""] * 8), "seed:sight:unknown"]
            (folder / "attractions-01.tsv").write_text("\t".join(ratings.HEADER) + "\n" + ("\t".join(cells) + "\n") * 2)
            issues = coverage.diagnostics(Path(work))
            self.assertIn("candidate:x", issues["duplicate_rows"])
            self.assertIn("candidate:x", issues["duplicate_manifest"])
            self.assertIn("candidate:x", issues["invalid_targets"])
            with self.assertRaises(ratings.RatingError):
                ratings.load_manifest(manifest)
            with self.assertRaisesRegex(ratings.RatingError, "manifest reseed"):
                ratings.check_row("attractions-01", dict(zip(ratings.HEADER, cells)),
                                  {"candidate:x": "attractions-01"}, {}, {})

    def test_repository_projection_accounts_for_every_manifest_key(self):
        owner, rows = ratings.validate()
        report = coverage.report(ratings.ROOT, owner, rows)
        self.assertEqual(len(owner), report["summary"]["manifest"]["population"])
        self.assertEqual(len(rows), report["summary"]["manifest"]["rows"])
        self.assertEqual(len(report["shortlist"]), report["summary"]["shortlist"]["population"])

import csv
import shutil
import tempfile
import unittest
from pathlib import Path

import publish_ratings
import validate_ratings as ratings

ROOT = Path(__file__).parent
SEED_HEADER = "\t".join(publish_ratings.SEED_HEADER)


def rating_row(key, status="RATED", rubric="v0.4", values=None):
    values = values or ("900", "800", "700", "600", "500")
    if status == "UNKNOWN":
        values = ("",) * 5
        total = ""
        note = "No routine public visit is established."
    else:
        total = ratings.display_total(values)
        note = ("v0.3 800/700/600/500/400. Public copy remains. "
                "Exclude the neighbouring reserve. Scale: acropolis 950/970/995/820/720.")
    return "\t".join([
        key, "attraction", rubric, status, *values, total, "acropolis",
        "https://example.org/first|https://example.org/second", note,
    ])


def seed_row(key, override="", decision="original decision"):
    return "\t".join([
        key, override, decision, "800", "700", "600", "500", "400",
        "https://example.org/old", "Old public rationale.",
    ])


class PublishRatingsTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        shutil.copy(ROOT / "rating-anchors-v04.tsv", self.root)
        ratings_dir = self.root / "ratings"
        ratings_dir.mkdir()
        self.seed_path = self.root / "approved-sight-score-seeds.tsv"
        manifest = [
            "reseed-01\tseed:candidate:rated",
            "reseed-02\tseed:candidate:unknown",
            "reseed-03\tseed:unesco:404",
        ]
        (ratings_dir / "manifest.tsv").write_text(
            "batch\tplace_key\n" + "\n".join(manifest) + "\n", encoding="utf-8")
        self.seed_path.write_text(
            SEED_HEADER + "\n" + "\n".join([
                seed_row("candidate:rated", "rated-preview", "keep rated decision"),
                seed_row("candidate:unknown", "unknown-preview", "keep unknown decision"),
                seed_row("unesco:404", "", "keep anchor decision"),
            ]) + "\n", encoding="utf-8")
        self.copy_path = ratings_dir / "judgements-en.tsv"
        self.copy_path.write_text(
            "place_key\tjudgement\nseed:candidate:rated\tA public description.\n"
            "seed:unesco:404\tA hilltop temple.\n", encoding="utf-8")
        self.write_batches()

    def write_batches(self, anchor_rubric="v0.4"):
        header = "\t".join(ratings.HEADER)
        self.write_batch("reseed-01", header, rating_row("seed:candidate:rated"))
        self.write_batch("reseed-02", header, rating_row("seed:candidate:unknown", status="UNKNOWN"))
        self.write_batch(
            "reseed-03", header,
            rating_row("seed:unesco:404", rubric=anchor_rubric, values=("950", "970", "995", "820", "720")))

    def write_batch(self, name, header, row):
        (self.root / "ratings" / f"{name}.tsv").write_text(header + "\n" + row + "\n", encoding="utf-8")

    def test_seed_generator_rewrites_rated_rows_and_removes_unknown_rows(self):
        published, removed = publish_ratings.publish_seed(self.seed_path, self.root)

        self.assertEqual(["seed:candidate:unknown"], removed)
        with self.seed_path.open(encoding="utf-8", newline="") as file:
            rows = list(csv.DictReader(file, delimiter="\t"))
        self.assertEqual(["candidate:rated", "unesco:404"], [row["place_key"] for row in rows])
        self.assertEqual(2, len(published))
        self.assertEqual(("900", "800", "700", "600", "500"), tuple(
            rows[0][dimension] for dimension in ratings.DIMENSIONS))
        self.assertEqual("https://example.org/first", rows[0]["source"])
        self.assertEqual("A public description.", rows[0]["rationale"])
        self.assertEqual("keep rated decision", rows[0]["decision"])
        self.assertEqual("rated-preview", rows[0]["preview_id_override"])

        seed_contents = self.seed_path.read_text(encoding="utf-8")
        published_again, removed_again = publish_ratings.publish_seed(self.seed_path, self.root)
        self.assertEqual(seed_contents, self.seed_path.read_text(encoding="utf-8"))
        self.assertEqual(2, len(published_again))
        self.assertEqual(["seed:candidate:unknown"], removed_again)

    def test_research_notes_never_substitute_for_public_copy(self):
        before = self.seed_path.read_bytes()
        self.copy_path.unlink()
        with self.assertRaisesRegex(publish_ratings.PublishError, "missing public English judgement"):
            publish_ratings.publish_seed(self.seed_path, self.root)
        self.assertEqual(before, self.seed_path.read_bytes())

    def test_internal_calibration_copy_is_rejected_before_publication(self):
        before = self.seed_path.read_bytes()
        for note in ("Fixed anchor: test", "Intrinsic unchanged.", "Scale: test", "Vibe 700, Visit 640"):
            with self.subTest(note=note):
                self.copy_path.write_text(f"place_key\tjudgement\nseed:candidate:rated\t{note}\n", encoding="utf-8")
                with self.assertRaisesRegex(publish_ratings.PublishError, "calibration"):
                    publish_ratings.publish_seed(self.seed_path, self.root)
                self.assertEqual(before, self.seed_path.read_bytes())

    def test_public_copy_must_fit_the_backend_seed(self):
        self.copy_path.write_text("place_key\tjudgement\nseed:candidate:rated\t" + "a" * 801 + "\n", encoding="utf-8")
        with self.assertRaisesRegex(publish_ratings.PublishError, "800-unit"):
            publish_ratings.publish_seed(self.seed_path, self.root)

    def test_seed_generator_refuses_a_mixed_rubric(self):
        self.write_batches(anchor_rubric="v0.3")
        with self.assertRaisesRegex(publish_ratings.PublishError, "mixed rubric versions"):
            publish_ratings.publish_seed(self.seed_path, self.root)
        with self.seed_path.open(encoding="utf-8", newline="") as file:
            self.assertEqual(3, len(list(csv.DictReader(file, delimiter="\t"))))


if __name__ == "__main__":
    unittest.main()

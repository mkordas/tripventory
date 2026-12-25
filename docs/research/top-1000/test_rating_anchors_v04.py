"""Pin the editorial anchor table to exact weighted arithmetic and its guide."""
import csv
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent
DIMENSIONS = ("wow", "uniqueness", "significance", "atmosphere", "experience")
WEIGHTS = (30, 25, 20, 15, 10)
GUIDE_NAMES = {
    "acropolis": "Acropolis", "changi": "Singapore Changi", "matterhorn": "Matterhorn",
    "sagrada-familia": "Sagrada Família", "trevi-fountain": "Trevi Fountain",
    "dholavira": "Dholavira", "four-corners": "Four Corners Monument",
    "skocjan-caves": "Škocjan Caves", "upper-antelope-canyon": "Upper Antelope Canyon",
    "victoria-falls": "Victoria Falls", "jungfraujoch": "Jungfraujoch",
    "lukla": "Lukla (Tenzing-Hillary)",
}


def display_total(values):
    score = sum(int(value) * weight for value, weight in zip(values, WEIGHTS, strict=True))
    hundredths = (score + 50) // 100
    return f"{hundredths // 100}.{hundredths % 100:02d}"


class RatingAnchorsV04Test(unittest.TestCase):
    def setUp(self):
        with (ROOT / "rating-anchors-v04.tsv").open(encoding="utf-8") as file:
            self.anchors = list(csv.DictReader((line for line in file if not line.startswith("#")), delimiter="\t"))
        self.guide = (ROOT / "RATING_GUIDE.md").read_text(encoding="utf-8")

    def test_exact_weighted_totals_and_exact_basilica_identity(self):
        self.assertEqual(len(GUIDE_NAMES), len(self.anchors))
        self.assertEqual(set(GUIDE_NAMES), {row["anchor"] for row in self.anchors})
        self.assertEqual(len(self.anchors), len({row["place_key"] for row in self.anchors}))
        for row in self.anchors:
            with self.subTest(anchor=row["anchor"]):
                self.assertEqual(display_total([row[d] for d in DIMENSIONS]), row["total"])
        basilica = next(row for row in self.anchors if row["anchor"] == "sagrada-familia")
        self.assertEqual("candidate:sagrada-familia", basilica["place_key"])

    def test_guide_repeats_current_and_legacy_totals(self):
        for row in self.anchors:
            with self.subTest(anchor=row["anchor"]):
                legacy = display_total(row["v03_scores"].split("/")) if row["v03_scores"] else "—"
                cells = (GUIDE_NAMES[row["anchor"]], row["kind"].lower(), row["total"], legacy)
                self.assertRegex(self.guide, r"(?m)^" + re.escape("| " + " | ".join(cells) + " |"))

    def test_airport_dimensions_match_passenger_rubric_and_published_changi(self):
        expected = {
            "airport:SIN": ("930", "920", "1000", "940", "950"),
            "airport:LUA": ("990", "990", "920", "960", "500"),
        }
        airport_rows = {r["place_key"]: r for r in self.anchors if r["kind"] == "AIRPORT"}
        self.assertEqual(expected.keys(), airport_rows.keys())
        for key, values in expected.items():
            self.assertEqual(values, tuple(airport_rows[key][d] for d in DIMENSIONS))
        catalogue = ROOT.parents[2] / "backend/src/main/resources/catalogue"
        with (catalogue / "approved-airport-score-seeds.tsv").open(encoding="utf-8") as file:
            published = {row["place_key"]: row for row in csv.DictReader(file, delimiter="\t")}
        self.assertEqual(expected["airport:SIN"], tuple(published["airport:SIN"][d] for d in DIMENSIONS))

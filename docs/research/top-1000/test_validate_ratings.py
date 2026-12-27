"""Rating batches: exact totals, anchor parity, one rubric, frozen ownership and no partial ranking."""
import csv
import shutil
import tempfile
import unittest
from pathlib import Path

import generate_rating_manifest as manifest
import validate_ratings as ratings

ROOT = Path(__file__).parent
HEADER = "\t".join(ratings.HEADER)


def row(key, status="RATED", values=("800", "700", "600", "500", "400"), total=None, subject=None,
        rubric="v0.4", compared=None, source="https://example.org/place", note="Reason."):
    if status == "RATED":
        total = ratings.display_total(values) if total is None else total
    else:
        values, total = ("",) * 5, ""
    subject = subject or ("airport" if key.startswith("airport:") else "attraction")
    compared = compared if compared is not None else ("changi" if subject == "airport" else "acropolis")
    return "\t".join([key, subject, rubric, status, *values, total, compared, source, note])


class RatingBatchTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        shutil.copy(ROOT / "rating-anchors-v04.tsv", self.root)
        (self.root / "ratings").mkdir()
        self.write("manifest", "batch\tplace_key\n" + "\n".join([
            "attractions-01\tcandidate:alpha", "attractions-01\tcandidate:beta",
            "attractions-02\tcandidate:trevi-fountain", "airports-01\tairport:SIN",
            "reseed-01\tseed:candidate:sagrada-familia",
        ]))

    def write(self, name, text):
        (self.root / "ratings" / f"{name}.tsv").write_text(text + "\n", encoding="utf-8")

    def batch(self, name, *rows):
        self.write(name, "\n".join([HEADER, *rows]))

    def check(self):
        return ratings.validate(self.root)

    def fails(self, message):
        with self.assertRaisesRegex(ratings.RatingError, message):
            self.check()

    def test_airport_nominations_require_complete_pool_and_manifest(self):
        directory = self.root / "ratings"
        pool_header = "\t".join(ratings.AIRPORT_POOL_HEADER)
        nomination_header = "\t".join(ratings.NOMINATIONS_HEADER)
        owner = {"airport:ABC": "airports-02"}
        def check():
            return ratings.load_airport_nominations(directory, owner)
        with self.assertRaisesRegex(ratings.RatingError, "missing nominations"):
            check()
        self.write("airport-nominations", nomination_header + "\nABC\tSETTING\tA setting.\thttps://example.org")
        with self.assertRaisesRegex(ratings.RatingError, "missing airport-pool"):
            check()
        self.write("airport-pool", pool_header)
        with self.assertRaisesRegex(ratings.RatingError, "empty airport pool"):
            check()
        self.write("airport-pool", pool_header + "\nABC\tAirport\tCountry\t1\tRARE\tSHORT_RUNWAY\t0")
        self.assertEqual(1, len(check()))
        owner["airport:XYZ"] = "airports-02"
        with self.assertRaisesRegex(ratings.RatingError, "exactly cover"):
            check()
        del owner["airport:XYZ"]
        for url in ("https://", "https://user:pass@example.org", "https://example.org/bad path"):
            self.write("airport-nominations", nomination_header + f"\nABC\tSETTING\tA setting.\t{url}")
            with self.assertRaisesRegex(ratings.RatingError, "valid https"):
                check()
        self.write("airport-nominations", nomination_header + "\nXYZ\tSETTING\tA setting.\thttps://example.org")
        with self.assertRaisesRegex(ratings.RatingError, "not in airport-pool"):
            check()
        for bad_iata in ("abc", "ABCD", " ABC", "ABC "):
            self.write("airport-nominations", nomination_header + f"\n{bad_iata}\tSETTING\tA setting.\thttps://example.org")
            with self.assertRaisesRegex(ratings.RatingError, "invalid iata"):
                check()
        self.write("airport-nominations", nomination_header +
                   "\nABC\tSETTING\tA setting.\thttps://example.org"
                   "\nABC\tHISTORY\tAnother.\thttps://example.org")
        with self.assertRaisesRegex(ratings.RatingError, "duplicate iata"):
            check()
        self.write("airport-nominations", nomination_header + "\nABC\tSCENERY\tA setting.\thttps://example.org")
        with self.assertRaisesRegex(ratings.RatingError, "invalid reason_kind"):
            check()
        self.write("airport-nominations", nomination_header + "\nABC\tSETTING\t   \thttps://example.org")
        with self.assertRaisesRegex(ratings.RatingError, "empty reason"):
            check()
        self.write("airport-nominations", nomination_header + "\nABC\tSETTING\tA setting.\thttps://example.org")
        with self.assertRaisesRegex(ratings.RatingError, "must be assigned to airports-02"):
            ratings.load_airport_nominations(directory, {"airport:ABC": "airports-01"})
        with self.assertRaisesRegex(ratings.RatingError, "must be assigned to airports-02"):
            ratings.load_airport_nominations(directory, {})
        self.write("airport-pool", pool_header +
                   "\nABC\tAirport\tCountry\t1\tRARE\tSHORT_RUNWAY\t0"
                   "\nABC\tAirport\tCountry\t1\tRARE\tSHORT_RUNWAY\t0")
        with self.assertRaisesRegex(ratings.RatingError, "invalid or duplicate IATA"):
            check()
        self.write("airport-pool", pool_header + "\nABC1\tAirport\tCountry\t1\tRARE\tSHORT_RUNWAY\t0")
        with self.assertRaisesRegex(ratings.RatingError, "invalid or duplicate IATA"):
            check()
        codes = [f"A{i // 26:01d}{chr(65 + i % 26)}" for i in range(ratings.BATCH_LIMIT + 1)]
        self.write("airport-pool", "\n".join(
            [pool_header] + [f"{code}\tAirport\tCountry\t1\tRARE\tSHORT_RUNWAY\t0" for code in codes]
        ))
        self.write("airport-nominations", "\n".join(
            [nomination_header] + [f"{code}\tSETTING\tA setting.\thttps://example.org" for code in codes]
        ))
        over_owner = {f"airport:{code}": "airports-02" for code in codes}
        with self.assertRaisesRegex(ratings.RatingError, f"exceeds {ratings.BATCH_LIMIT}"):
            ratings.load_airport_nominations(directory, over_owner)

    def test_valid_rows_and_half_up_total(self):
        self.batch("attractions-01", row("candidate:alpha", values=("795", "700", "600", "500", "400")),
                   row("candidate:beta", status="UNKNOWN", note="No source describes a typical visit."))
        _, rows = self.check()
        self.assertEqual("6.49", rows[0]["total"])  # 64850 -> 648.5 hundredths: half-up 6.49, never half-even 6.48
        self.assertEqual("9.22", ratings.display_total(("950", "970", "995", "820", "720")))
        self.assertEqual("0.01", ratings.display_total(("0", "0", "0", "0", "5")))

    def test_zero_and_pinnacle_are_not_missing_evidence(self):
        self.batch("attractions-01",
                   row("candidate:alpha", values=("0", "1000", "400", "500", "600")),
                   row("candidate:beta", status="UNKNOWN", note="No feasible named visitor evidence."))
        owner, rows = self.check()
        rated, unknown = rows
        self.assertEqual(("0", "1000", "4.65"), (rated["wow"], rated["uniqueness"], rated["total"]))
        self.assertEqual(("", ""), (unknown["wow"], unknown["total"]))
        self.assertEqual(["candidate:alpha"], [key for _, key, _ in ratings.ranking(
            rows, {key: owner[key] for key in ("candidate:alpha", "candidate:beta")}, "attraction")])
        invalid = row("candidate:alpha", status="UNKNOWN").split("\t")
        invalid[4] = "0"
        self.batch("attractions-01", "\t".join(invalid))
        self.fails("UNKNOWN rows leave scores and total empty")

    def test_wrong_total_out_of_range_and_bad_source(self):
        self.batch("attractions-01", row("candidate:alpha", total="6.60"))
        self.fails("total 6.60 should be")
        self.batch("attractions-01", row("candidate:alpha", values=("1001", "1", "1", "1", "1")))
        self.fails("integers 0-1000")
        self.batch("attractions-01", row("candidate:alpha", source="http://example.org"))
        self.fails("https URLs")

    def test_anchor_parity_by_anchor_id_and_place_key(self):
        self.batch("attractions-02", row("candidate:trevi-fountain", values=("820", "700", "760", "600", "560")))
        self.fails("anchor keeps its anchor values 820/700/760/560/560")
        self.batch("airports-01", row("airport:SIN", values=("920", "920", "860", "940", "910")))
        self.fails("anchor keeps its anchor values 930/920/1000/940/950")
        self.batch("reseed-01", row("seed:candidate:sagrada-familia", values=("980", "960", "930", "950", "920")))
        self.fails("anchor keeps")

    def test_compared_with_must_name_anchors(self):
        self.batch("attractions-01", row("candidate:alpha", compared="eiffel-tower"))
        self.fails("compared_with")

    def test_comparators_cannot_mix_airports_and_attractions(self):
        self.batch("attractions-01", row("candidate:alpha", compared="lukla"))
        self.fails("attraction anchors only")
        self.batch("attractions-01", row("candidate:alpha", compared="acropolis|changi"))
        self.fails("attraction anchors only")
        self.batch("attractions-01", row("candidate:alpha", compared="acropolis|sagrada-familia"))
        self.batch("airports-01", row("airport:SIN", values=("930", "920", "1000", "940", "950"),
                                       compared="acropolis"))
        self.fails("airport anchors only")
        self.batch("airports-01", row("airport:SIN", values=("930", "920", "1000", "940", "950"),
                                       compared="changi|lukla"))
        self.check()

    def test_comparators_reject_empty_and_duplicate_entries(self):
        for compared in ("acropolis|", "|acropolis", "acropolis||sagrada-familia"):
            self.batch("attractions-01", row("candidate:alpha", compared=compared))
            self.fails("compared_with")
        self.batch("attractions-01", row("candidate:alpha", compared="acropolis|acropolis"))
        self.fails("must not repeat anchors")

    def test_intrinsic_and_visit_tradeoff_uses_canonical_weights(self):
        # Identical intrinsic appeal: a better typical visit cannot lower the total.
        strong = ("980", "960", "930", "880", "800")
        restricted = (*strong[:3], "880", "500")
        self.assertEqual("9.32", ratings.display_total(strong))
        self.assertEqual("9.02", ratings.display_total(restricted))
        # A crowding change of 100 points in Vibe has exactly a 0.15 total effect.
        self.assertEqual("9.17", ratings.display_total((*strong[:3], "780", "800")))

    def test_one_rubric_and_frozen_ownership(self):
        self.batch("attractions-01", row("candidate:alpha"))
        self.batch("airports-01", row("airport:SIN", rubric="v0.3", values=("930", "920", "1000", "940", "950")))
        self.fails("mixed rubric versions")
        self.batch("airports-01", row("candidate:beta"))
        self.fails("assigns it to attractions-01")
        self.batch("airports-01")
        self.batch("attractions-01", row("candidate:alpha"), row("candidate:alpha"))
        self.fails("already in attractions-01")
        self.batch("attractions-01")
        self.batch("attractions-09", row("candidate:alpha"))
        self.fails("no manifest batch")

    def test_seeded_rows_point_at_their_re_score_and_stay_empty(self):
        self.batch("attractions-01", row("candidate:alpha", status="SEEDED", note="Seeded as sight:alpha."))
        self.fails("seed:<seed key>")
        self.batch("attractions-01", row("candidate:alpha", status="SEEDED", note="Re-scored as seed:candidate:sagrada-familia."))
        self.check()

    def test_exact_reviewed_seed_aliases_cannot_be_rated_or_marked_unknown(self):
        self.write("manifest", "batch\tplace_key\n" + "\n".join([
            "attractions-01\tcandidate:alpha", "attractions-01\tcandidate:unesco-123",
            "attractions-01\tcandidate:beta", "attractions-01\tcandidate:gamma",
            "reseed-01\tseed:unesco:123", "reseed-01\tseed:curated:beta",
        ]))
        seeds = self.root / "approved.tsv"
        seeds.write_text("place_key\tpreview_id_override\nunesco:123\talpha\ncurated:beta\t\n")
        for key in ("candidate:alpha", "candidate:unesco-123", "candidate:beta"):
            for status in ("RATED", "UNKNOWN"):
                self.batch("attractions-01", row(key, status=status))
                with self.assertRaisesRegex(ratings.RatingError, "exact reviewed identity must be SEEDED"):
                    ratings.validate(self.root, seed_catalogue=seeds)
        self.batch("attractions-01", row("candidate:alpha", status="SEEDED", note="See seed:curated:beta."))
        with self.assertRaisesRegex(ratings.RatingError, "exact reviewed identity must be SEEDED"):
            ratings.validate(self.root, seed_catalogue=seeds)
        self.batch("attractions-01", row("candidate:alpha", status="SEEDED", note="See seed:unesco:123."),
                   row("candidate:unesco-123", status="SEEDED", note="See seed:unesco:123."),
                   row("candidate:beta", status="SEEDED", note="See seed:curated:beta."),
                   row("candidate:gamma"))
        ratings.validate(self.root, seed_catalogue=seeds)

    def test_rank_refuses_partial_coverage_then_ranks_with_ties(self):
        self.batch("attractions-01", row("candidate:alpha"),
                   row("candidate:beta", status="SEEDED", note="Re-scored as seed:candidate:sagrada-familia."))
        owner, rows = self.check()
        with self.assertRaisesRegex(ratings.RatingError, "coverage incomplete: 2 without a row, 1 seeds"):
            ratings.ranking(rows, owner, "attraction")
        self.batch("attractions-02", row("candidate:trevi-fountain", values=("820", "700", "760", "560", "560")))
        self.batch("reseed-01", row("seed:candidate:sagrada-familia", values=("980", "960", "930", "880", "800")))
        owner, rows = self.check()
        ranked = ratings.ranking(rows, owner, "attraction")
        self.assertEqual(["seed:candidate:sagrada-familia", "candidate:trevi-fountain", "candidate:alpha"],
                         [key for _, key, _ in ranked])
        self.assertNotIn("candidate:beta", [key for _, key, _ in ranked])
        with self.assertRaisesRegex(ratings.RatingError, "airport coverage incomplete"):
            ratings.ranking(rows, owner, "airport")

    def seed_alias_fixture(self, seed_row=None, alias_target="seed:sight:old-bridge"):
        """Two shortlist places, one of them an alias of a seed that only the reseed batch rates."""
        self.write("manifest", "batch\tplace_key\n" + "\n".join([
            "attractions-01\tcandidate:alpha", "attractions-01\tcandidate:beta",
            "reseed-01\tseed:sight:old-bridge"]))
        self.batch("attractions-01", row("candidate:alpha"),
                   row("candidate:beta", status="SEEDED", note=f"Re-scored as {alias_target}."))
        if seed_row is not None:
            self.batch("reseed-01", seed_row)
        return self.check()

    def test_alias_of_an_unknown_seed_settles_coverage_and_neither_is_ranked(self):
        owner, rows = self.seed_alias_fixture(row("seed:sight:old-bridge", status="UNKNOWN",
                                                  note="No source describes a visit since the 2026 closure."))
        ranked = [key for _, key, _ in ratings.ranking(rows, owner, "attraction")]
        self.assertEqual(["candidate:alpha"], ranked)

    def test_alias_of_a_rated_seed_ranks_the_seed_once(self):
        owner, rows = self.seed_alias_fixture(row("seed:sight:old-bridge", values=("900", "800", "700", "600", "500")))
        ranked = [key for _, key, _ in ratings.ranking(rows, owner, "attraction")]
        self.assertEqual(["seed:sight:old-bridge", "candidate:alpha"], ranked)

    def test_alias_still_blocks_until_its_seed_has_a_row(self):
        owner, rows = self.seed_alias_fixture()
        with self.assertRaisesRegex(ratings.RatingError, "1 without a row, 1 seeds without a re-score"):
            ratings.ranking(rows, owner, "attraction")

    def test_alias_of_a_seed_outside_the_manifest_never_settles(self):
        with self.assertRaisesRegex(ratings.RatingError, "manifest reseed key"):
            self.seed_alias_fixture(row("seed:sight:old-bridge", status="UNKNOWN", note="No source."),
                                    alias_target="seed:sight:not-in-manifest")

    def test_an_anchor_is_never_unknown(self):
        self.batch("attractions-02", row("candidate:trevi-fountain", status="UNKNOWN", note="No source."))
        self.fails("an anchor is always RATED")

    def test_seed_alias_rejects_multiple_targets_and_seed_chaining(self):
        self.batch("attractions-01", row("candidate:alpha", status="SEEDED",
                   note="See seed:candidate:sagrada-familia and seed:sight:other."))
        self.fails("exactly one re-score key")
        self.batch("attractions-01")
        self.batch("reseed-01", row("seed:candidate:sagrada-familia", status="SEEDED",
                   note="See seed:candidate:sagrada-familia."))
        self.fails("manifest reseed key")

    def test_anchor_cannot_hide_behind_unrelated_seed(self):
        self.batch("attractions-02", row("candidate:trevi-fountain", status="SEEDED",
                   note="See seed:candidate:sagrada-familia."))
        self.fails("exact anchor re-score")

    def test_batch_coverage_is_explicit_and_does_not_require_other_batches(self):
        self.batch("attractions-01", row("candidate:alpha"))
        owner, rows = self.check()
        with self.assertRaisesRegex(ratings.RatingError, "1 missing manifest rows"):
            ratings.check_batch_coverage(owner, rows, "attractions-01")
        self.batch("attractions-01", row("candidate:alpha"), row("candidate:beta", status="UNKNOWN"))
        owner, rows = self.check()
        ratings.check_batch_coverage(owner, rows, "attractions-01")
        with self.assertRaisesRegex(ratings.RatingError, "no manifest batch"):
            ratings.check_batch_coverage(owner, rows, "unknown")

    def test_exact_candidate_seed_identity_cannot_rank_twice(self):
        self.write("manifest", "batch\tplace_key\nattractions-01\tcandidate:alpha\nreseed-01\tseed:candidate:alpha")
        seeds = self.root / "approved.tsv"
        seeds.write_text("place_key\tpreview_id_override\ncandidate:alpha\t\n")
        self.batch("attractions-01", row("candidate:alpha"))
        with self.assertRaisesRegex(ratings.RatingError, "exact reviewed identity must be SEEDED"):
            ratings.validate(self.root, seed_catalogue=seeds)

    def test_exact_ties_share_a_rank(self):
        rows = [dict(zip(ratings.HEADER, line.split("\t"))) for line in (
            row("candidate:alpha"), row("candidate:beta"))]
        owner = {"candidate:alpha": "attractions-01", "candidate:beta": "attractions-01"}
        self.assertEqual([1, 1], [rank for rank, _, _ in ratings.ranking(rows, owner, "attraction")])


class ManifestTest(unittest.TestCase):
    def test_chunks_are_near_equal_and_bounded(self):
        self.assertEqual([100, 100], [len(c) for c in manifest.chunks(list(range(200)))])
        self.assertEqual([67, 67, 67], [len(c) for c in manifest.chunks(list(range(201)))])
        self.assertEqual([], manifest.chunks([]))

    def test_committed_manifest_and_batches_validate(self):
        owner, rows = ratings.validate(ROOT)
        # Every delivered batch is complete; absent future files are allowed until ranking.
        for path in ratings.batch_files(ROOT / "ratings"):
            ratings.check_batch_coverage(owner, rows, path.stem)
        batches = {}
        for key, batch in owner.items():
            batches.setdefault(batch, []).append(key)
        attractions = [b for b in batches if b.startswith("attractions-")]
        self.assertEqual(34, len(attractions))
        self.assertTrue(all(len(batches[b]) <= 100 for b in attractions))
        self.assertEqual(100, len(batches["airports-01"]))
        self.assertEqual([107, 107, 107], [len(batches[f"reseed-0{i}"]) for i in (1, 2, 3)])
        self.assertTrue(all(key.startswith("seed:") for i in (1, 2, 3) for key in batches[f"reseed-0{i}"]))
        self.assertIn("airport:SIN", batches["airports-01"])
        self.assertLess((ROOT / "ratings" / "manifest.tsv").stat().st_size, 512 * 1024)

    def test_guide_weights_and_anchor_totals_match_rating_inputs(self):
        guide = (ROOT / "RATING_GUIDE.md").read_text(encoding="utf-8")

        def table(header):
            section = next(t for t in guide.split("\n\n") if t.startswith(header))
            for line in section.splitlines()[2:]:
                yield [cell.strip() for cell in line.strip("|").split("|")]

        weights = [(row[0].split("`")[1], row[1].replace(" ", "")) for row in table("| Key (display) |")]
        self.assertEqual(list(zip(ratings.DIMENSIONS, [f"{w}%" for w in ratings.WEIGHTS], strict=True)), weights)

        expected = {}
        with (ROOT / "rating-anchors-v04.tsv").open(encoding="utf-8") as file:
            for row in csv.DictReader((line for line in file if not line.startswith("#")), delimiter="\t"):
                anchor = row["anchor"]
                self.assertNotIn(anchor, expected)
                total = ratings.display_total([row[d] for d in ratings.DIMENSIONS])
                self.assertEqual(total, row["total"], anchor)
                legacy = ratings.display_total(row["v03_scores"].split("/")) if row["v03_scores"] else "—"
                expected[anchor] = (row["kind"].lower(), total, legacy)
        actual = {}
        for _, kind, current, legacy, identifier, _ in table("| Anchor | Kind |"):
            anchor = identifier.strip("`")
            self.assertNotIn(anchor, actual)
            actual[anchor] = (kind, current, legacy)
        self.assertEqual(expected, actual)

    def test_guide_names_the_current_rubric_and_validator(self):
        guide = (ROOT / "RATING_GUIDE.md").read_text(encoding="utf-8")
        self.assertIn(f"`rubric` is `{ratings.CURRENT_RUBRIC}`", guide)
        self.assertIn("\t".join(ratings.HEADER), guide)


class JudgementCompanionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "ratings").mkdir()
        (self.root / "rating-anchors-v04.tsv").write_text(
            (ROOT / "rating-anchors-v04.tsv").read_text(encoding="utf-8"), encoding="utf-8"
        )
        (self.root / "ratings" / "manifest.tsv").write_text(
            "batch\tplace_key\nattractions-01\tcandidate:alpha\nairports-01\tairport:SIN\n", encoding="utf-8"
        )

    def write(self, name, rows):
        lines = ["place_key\tjudgement", *(f"{k}\t{v}" for k, v in rows)]
        (self.root / "ratings" / name).write_text("\n".join(lines) + "\n", encoding="utf-8")

    def test_optional_files_may_be_absent(self):
        owner, rows = ratings.validate(self.root, seed_catalogue=None)
        self.assertEqual(2, len(owner))
        self.assertEqual([], rows)

    def test_valid_en_and_pl_subset(self):
        self.write("judgements-en.tsv", [("candidate:alpha", "Striking canyon walk."), ("airport:SIN", "Benchmark hub.")])
        self.write("judgements-pl.tsv", [("airport:SIN", "Wzorcowe lotnisko przesiadkowe.")])
        ratings.validate(self.root, seed_catalogue=None)

    def test_rejects_raw_score_vector_but_accepts_visit_details(self):
        for text in ("975/860/830/900/825", "Research marks: 9.75 / 8.6 / 8.3 / 9 / 8.25.",
                     "9,75/8,6/8,3/9/8,25", "975/860/830/900/825/880."):
            with self.subTest(text=text):
                self.write("judgements-en.tsv", [("candidate:alpha", text)])
                with self.assertRaisesRegex(ratings.RatingError, "raw score vector"):
                    ratings.validate(self.root, seed_catalogue=None)
        self.write("judgements-en.tsv", [("candidate:alpha", "Visit on 12/06/2026; spend 30–45 minutes.")])
        ratings.validate(self.root, seed_catalogue=None)

    def test_rejects_bad_keys_duplicates_empty_length_and_leakage(self):
        cases = [
            ("unknown manifest key", [("candidate:missing", "Nice view.")], None, "not in manifest.tsv"),
            ("duplicate key", [("candidate:alpha", "One."), ("candidate:alpha", "Two.")], None, "duplicate place_key"),
            ("empty judgement", [("candidate:alpha", "   ")], None, "empty judgement"),
            ("too long", [("candidate:alpha", "x" * (ratings.JUDGEMENT_MAX_CHARS + 1))], None, "exceeds 1200"),
            ("raw URL", [("candidate:alpha", "See https://example.org for details.")], None, "URLs or calibration deltas"),
            ("calibration delta", [("candidate:alpha", "Updated from v0.3 seed.")], None, "URLs or calibration deltas"),
            ("recalibration note", [("candidate:alpha", "Recalibrated from older score.")], None, "URLs or calibration deltas"),
            ("PL missing from EN", [("airport:SIN", "Hub.")], [("candidate:alpha", "Opis.")], "missing from judgements-en.tsv"),
        ]
        for label, en_rows, pl_rows, expected in cases:
            with self.subTest(label):
                for name in ratings.JUDGEMENT_FILES.values():
                    p = self.root / "ratings" / name
                    if p.exists():
                        p.unlink()
                self.write("judgements-en.tsv", en_rows)
                if pl_rows is not None:
                    self.write("judgements-pl.tsv", pl_rows)
                with self.assertRaisesRegex(ratings.RatingError, expected):
                    ratings.validate(self.root, seed_catalogue=None)



class CrownJewelsEditionTest(unittest.TestCase):
    POOL_HEADER = "\t".join(ratings.AIRPORT_POOL_HEADER)
    EDITION_HEADER = "\t".join(ratings.CROWN_JEWELS_HEADER)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "ratings").mkdir()
        self.write_pool(
            "LUA\tTenzing-Hillary Airport\tNepal\t1\tEPIC\tSHORT_RUNWAY\t0",
            "KCG\tKake Airport\tUnited States\t1\tMYTHIC\tSHORT_RUNWAY\t0",
            "SIN\tSingapore Changi Airport\tSingapore\t1\tCOMMON\t\t0",
        )
        self.rows = [
            self.rating("LUA", "990", "9.23"),
            self.rating("KCG", "710", "6.02"),
            self.rating("SIN", "930", "9.45"),
        ]
        self.write_edition(
            "LUA\tEPIC\t990\t9.23\tAPPROACH\tA 527 m mountain runway at Lukla.\thttps://example.org/lukla",
        )

    def write_pool(self, *rows):
        text = "\n".join(["# pool", self.POOL_HEADER, *rows]) + "\n"
        (self.root / "ratings" / "airport-pool.tsv").write_text(text, encoding="utf-8")

    def write_edition(self, *rows):
        text = "\n".join([self.EDITION_HEADER, *rows]) + "\n"
        (self.root / "ratings" / ratings.CROWN_JEWELS_FILE).write_text(text, encoding="utf-8")

    def rating(self, iata, wow, total):
        return {
            "place_key": f"airport:{iata}",
            "subject": "airport",
            "status": "RATED",
            "wow": wow,
            "total": total,
        }

    def members(self):
        return ratings.load_crown_jewels(self.root, self.rows)

    def fails(self, message):
        with self.assertRaisesRegex(ratings.RatingError, message):
            self.members()

    def test_lukla_is_included_when_both_gates_pass(self):
        members = self.members()
        self.assertEqual(["LUA"], [row["iata"] for row in members])

    def test_rare_but_bland_airport_is_excluded(self):
        self.write_edition(
            "LUA\tEPIC\t990\t9.23\tAPPROACH\tA 527 m mountain runway at Lukla.\thttps://example.org/lukla",
            "KCG\tMYTHIC\t710\t6.02\tSETTING\tA remote strip with little to see.\thttps://example.org/kcg",
        )
        self.fails("KCG wow 710 is below 800")

    def test_common_but_superb_changi_is_excluded(self):
        self.write_edition(
            "LUA\tEPIC\t990\t9.23\tAPPROACH\tA 527 m mountain runway at Lukla.\thttps://example.org/lukla",
            "SIN\tCOMMON\t930\t9.45\tARCHITECTURE\tJewel and indoor gardens.\thttps://example.org/sin",
        )
        self.fails("SIN rarity COMMON is below RARE")

    def test_edition_id_stays_immutable(self):
        (self.root / "ratings" / "crown-jewels-edition-2.tsv").write_text("iata\n", encoding="utf-8")
        self.fails("edition ID is immutable")

    def test_committed_edition_keeps_lukla_and_drops_changi_and_bland_rares(self):
        _, rows = ratings.validate(ROOT, seed_catalogue=None)
        members = ratings.load_crown_jewels(ROOT, rows)
        iatas = {row["iata"] for row in members}
        self.assertIn("LUA", iatas)
        self.assertNotIn("SIN", iatas)
        self.assertNotIn("KCG", iatas)
        self.assertLessEqual(len(members), ratings.CROWN_JEWELS_MAX)
        self.assertTrue(all(row["reason"] and row["source"].startswith("https://") for row in members))


if __name__ == "__main__":
    unittest.main()

"""Unit tests for scripts/validate-experience-intelligence.py."""
import datetime
import importlib.util
import contextlib
import io
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/validate-experience-intelligence.py"
spec = importlib.util.spec_from_file_location("validate_experience_intelligence", SCRIPT)
mod = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = mod
spec.loader.exec_module(mod)


class ExperienceValidatorTest(unittest.TestCase):
    def _make_fixture(self) -> Path:
        root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, root)
        (root / "experience").mkdir()
        (root / "experience-factors").mkdir()
        (root / "experience-i18n/sample").mkdir(parents=True)
        (root / "experience-identities.tsv").write_text(
            "place_key\tgeo_entity_id\n"
            "curated:alpha\tfbe5a584-a7a9-588d-a1c2-5680fb690f2f\n",
            encoding="utf-8",
        )
        (root / "experience/sample.tsv").write_text(
            "\t".join(mod.PROFILE_HEADER) + "\n"
            "curated:alpha\t4-5,9-10\t7-8\tOPENING\t60-90\tCONSISTENT\tWORLD_JOURNEY\tsig.a\t\t\thttps://example.org/a\t2026-12-01\n",
            encoding="utf-8",
        )
        (root / "experience-factors/sample.tsv").write_text(
            "\t".join(mod.FACTOR_HEADER) + "\n"
            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttps://example.org/a\t2026-12-01\n",
            encoding="utf-8",
        )
        for loc in mod.LOCALES:
            (root / f"experience-i18n/sample/{loc}.properties").write_text(
                f"sig.a=Signature {loc}\nfac.a=Crowded {loc}\n",
                encoding="utf-8",
            )
        return root

    def test_tsv_preserves_optional_tail_columns_and_rejects_stripped_or_padded_rows(self):
        root = self._make_fixture()
        path = root / "example.tsv"
        header = ["name", "optional", "variant"]
        path.write_text("name\toptional\tvariant\nalpha\t\t\n", encoding="utf-8")
        self.assertEqual([["alpha", "", ""]], mod.read_tsv(path, header))
        for row in ("alpha\t", "alpha \t\t", "alpha\t\t ", "alpha\t\t\t"):
            with self.subTest(row=row):
                path.write_text("name\toptional\tvariant\n" + row + "\n", encoding="utf-8")
                with self.assertRaises(mod.ExperienceError):
                    mod.read_tsv(path, header)

    def test_shipped_catalogue_validates_with_coverage_report(self):
        report = mod.validate(mod.CAT, today=datetime.datetime.now(datetime.timezone.utc).date())
        self.assertGreaterEqual(report["attractions_total"], 12)
        self.assertGreaterEqual(report["profiles_total"], 14)
        self.assertGreaterEqual(report["variant_profiles"], 4)
        self.assertGreaterEqual(report["factors_total"], 45)

    def test_editorial_factor_does_not_count_as_verified_and_rejects_dated_or_variant_estimate(self):
        root = self._make_fixture()
        factor = root / "experience-factors/sample.tsv"
        original = factor.read_text(encoding="utf-8")
        before = mod.validate(root, today=datetime.date(2026, 12, 21))
        editorial = "curated:alpha\tGUIDE_REQUIRED\tCONDITION\tHIGH\t\t\t"
        factor.write_text(original + editorial + "\n", encoding="utf-8")
        report = mod.validate(root, today=datetime.date(2026, 12, 21))
        self.assertEqual(before["factors_total"], report["factors_total"])
        factor.write_text(original + editorial + "2026-12-01\n", encoding="utf-8")
        with self.assertRaises(mod.ExperienceError):
            mod.validate(root, today=datetime.date(2026, 12, 21))
        factor.write_text("\t".join(mod.VARIANT_FACTOR_HEADER) + "\n" +
                          editorial + "\t\t\tstandard\n", encoding="utf-8")
        with self.assertRaises(mod.ExperienceError):
            mod.validate(root, today=datetime.date(2026, 12, 21))

    def test_expiry_cli_prints_only_requested_window(self):
        root = self._make_fixture()
        (root / "experience-factors/sample.tsv").write_text(
            (root / "experience-factors/sample.tsv").read_text(encoding="utf-8")
            + "curated:alpha\tGUIDE_POLICY\tCONDITION\tMODERATE\t\thttps://example.org/a\t2027-01-01\n",
            encoding="utf-8",
        )
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            status = mod.main([
                "--catalogue-root", str(root), "--today", "2027-12-01", "--expiring-within-days", "0",
            ])
        self.assertEqual(status, 0)
        lines = output.getvalue().splitlines()
        expiry_lines = [line for line in lines if line.startswith("2027-12-01\t")]
        self.assertEqual(2, len(expiry_lines))
        self.assertTrue(any(line.endswith("curated:alpha\tPROFILE") for line in expiry_lines))
        self.assertFalse(any(line.endswith("curated:alpha\tGUIDE_POLICY") for line in expiry_lines))

    def test_coverage_cli_is_reporting_mode_with_explicit_unmatched_keys(self):
        root = self._make_fixture()
        (root / "sets").mkdir()
        (root / "sets/top-sights.tsv").write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "alpha\t1\tLANDMARK\tPOL\t1\t2\t\t\n",
            encoding="utf-8",
        )
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            status = mod.main(["--catalogue-root", str(root), "--today", "2026-12-21", "--coverage-target"])
        self.assertEqual(status, 0)
        self.assertIn("Fresh coverage of eligible canonical catalogue places: 1/1 (100.0%); target=95.0%", output.getvalue())
        self.assertNotIn("unmatched IDs", output.getvalue())

    def test_coverage_cli_below_target_exits_zero_and_lists_unmatched_ids(self):
        root = self._make_fixture()
        (root / "sets").mkdir()
        (root / "sets/top-sights.tsv").write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "beta\t1\tLANDMARK\tPOL\t1\t2\t\t\n"
            "gamma\t2\tLANDMARK\tPOL\t1\t2\t\t\n",
            encoding="utf-8",
        )
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            status = mod.main(["--catalogue-root", str(root), "--today", "2026-12-21", "--coverage-target"])
        self.assertEqual(status, 0)
        text = output.getvalue()
        self.assertIn("Fresh coverage of eligible canonical catalogue places: 0/2 (0.0%); target=95.0%", text)
        self.assertIn("unmatched IDs: curated:alpha", text)

    def test_structured_only_shard_cli_validation(self):
        root = self._make_fixture()
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            status = mod.main([
                "--catalogue-root", str(root), "--today", "2026-12-21", "--structured-only-shard", "sample",
            ])
        self.assertEqual(status, 1)
        self.assertIn("sample is missing or contains local copy", stderr.getvalue())

        stderr_missing = io.StringIO()
        with contextlib.redirect_stderr(stderr_missing):
            status_missing = mod.main([
                "--catalogue-root", str(root), "--today", "2026-12-21", "--structured-only-shard", "missing",
            ])
        self.assertEqual(status_missing, 1)
        self.assertIn("missing is missing or contains local copy", stderr_missing.getvalue())

        shutil.rmtree(root / "experience-i18n/sample")
        profile = root / "experience/sample.tsv"
        profile.write_text(profile.read_text(encoding="utf-8").replace("sig.a", ""), encoding="utf-8")
        factor = root / "experience-factors/sample.tsv"
        factor.write_text(
            "\t".join(mod.EXTENDED_FACTOR_HEADER) + "\n"
            "curated:alpha\tGUIDE_REQUIRED\tCONDITION\tHIGH\t\thttps://example.org/a\t2026-12-01\tPRESENT\t\n",
            encoding="utf-8",
        )
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            status_ok = mod.main([
                "--catalogue-root", str(root), "--today", "2026-12-21", "--structured-only-shard", "sample",
            ])
        self.assertEqual(status_ok, 0)

    def test_main_exits_one_on_schema_parity_and_future_date_errors(self):
        root_schema = self._make_fixture()
        (root_schema / "experience/sample.tsv").write_text("bad\theader\n", encoding="utf-8")
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(mod.main(["--catalogue-root", str(root_schema), "--today", "2026-12-21"]), 1)

        root_parity = self._make_fixture()
        (root_parity / "experience-i18n/sample/pl.properties").write_text("sig.a=Tylko podpis\n", encoding="utf-8")
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(mod.main(["--catalogue-root", str(root_parity), "--today", "2026-12-21"]), 1)

        root_future = self._make_fixture()
        (root_future / "experience-factors/sample.tsv").write_text(
            "\t".join(mod.FACTOR_HEADER) + "\n"
            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttps://example.org/a\t2027-01-01\n",
            encoding="utf-8",
        )
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(mod.main(["--catalogue-root", str(root_future), "--today", "2026-12-21"]), 1)

    def test_top1000_uses_reviewed_score_not_file_order_or_unrated_fill(self):
        root = self._make_fixture()
        (root / "sets").mkdir()
        (root / "sets/top-sights.tsv").write_text(
            "slug\trank\tcategory\tcountries\n" +
            "".join(f"place-{i}\t{i + 1}\tLANDMARK\tPOL\n" for i in range(1003)),
            encoding="utf-8",
        )
        header = "place_key\twow\tuniqueness\tsignificance\tatmosphere\texperience\n"
        seed = root / "approved-sight-score-seeds.tsv"
        seed.write_text(header + "curated:place-0\t100\t100\t100\t100\t100\n", encoding="utf-8")
        population, _ = mod.load_catalogue_population(root)
        self.assertEqual(["curated:place-0"], [key for key, place in population.items() if place.top1000])
        (root / "sight-score-seeds").mkdir()
        (root / "sight-score-seeds/extra.tsv").write_text(
            header + "".join(f"curated:place-{i}\t900\t900\t900\t900\t900\n" for i in range(1, 1002)),
            encoding="utf-8",
        )
        population, _ = mod.load_catalogue_population(root)
        self.assertEqual(1000, sum(place.top1000 for place in population.values()))
        self.assertFalse(population["curated:place-0"].top1000)
        self.assertFalse(population["curated:place-1002"].top1000)

    def test_research_plan_batches_are_deterministic_and_disjoint(self):
        population = {
            f"curated:place-{index:02d}": mod.CataloguePlace(
                f"curated:place-{index:02d}", index + 1, "LANDMARK", ("POL",), index < 5,
            )
            for index in range(32)
        }
        plan = mod.build_research_plan(population, set())
        batches = plan["batches"]
        self.assertEqual(31, plan["target_place_count"])
        self.assertEqual([16, 15], [len(batch["place_keys"]) for batch in batches])
        keys = [key for batch in batches for key in batch["place_keys"]]
        self.assertEqual(31, len(keys))
        self.assertEqual(31, len(set(keys)))
        self.assertEqual(
            [f"curated:place-{index:02d}" for index in range(5)],
            keys[:5],
        )

    def test_research_plan_never_exceeds_twenty_five_places(self):
        for count, expected_sizes in [(26, [25]), (30, [25]), (31, [15, 15]), (32, [16, 15])]:
            with self.subTest(count=count):
                population = {
                    f"curated:place-{index:02d}": mod.CataloguePlace(
                        f"curated:place-{index:02d}", index + 1, "LANDMARK", ("POL",), False,
                    )
                    for index in range(count)
                }
                plan = mod.build_research_plan(population, set())
                sizes = [len(batch["place_keys"]) for batch in plan["batches"]]
                self.assertEqual(expected_sizes, sizes)
                self.assertTrue(all(15 <= size <= 25 for size in sizes))

    def test_research_assignment_gaps_and_duplicates_are_reported(self):
        root = self._make_fixture()
        (root / "experience-factors/beta.tsv").write_text(
            "\t".join(mod.FACTOR_HEADER) + "\n"
            "curated:alpha\tGUIDE_POLICY\tCONDITION\tMODERATE\t\thttps://example.org/a\t2026-12-01\n",
            encoding="utf-8",
        )
        (root / "sets").mkdir()
        (root / "sets/top-sights.tsv").write_text(
            "slug\trank\tcategory\tcountries\tlatitude\tlongitude\televation_m\tillustration_key\n"
            "beta\t1\tLANDMARK\tPOL\t1\t2\t\t\n",
            encoding="utf-8",
        )
        report = mod.validate(root, today=datetime.date(2026, 12, 21))
        self.assertEqual(["curated:alpha"], report["duplicate_shard_assignments"])
        self.assertEqual(["curated:beta"], report["missing_research_assignments"])
        self.assertEqual(["curated:alpha"], report["unmatched_catalogue_keys"])

    def test_reusable_variant_label_schema(self):
        root = self._make_fixture()
        path = root / "experience/sample.tsv"
        _, row = path.read_text().splitlines()
        original = row + "\t\t\t"
        variant = "\t".join(["curated:alpha", *[""] * 9, "https://example.org/a", "2026-12-01", "arena", "SPECIAL_ACCESS", "ARENA_ACCESS"])
        path.write_text("\t".join(mod.LABELED_PROFILE_HEADER) + "\n" + original + "\n" + variant + "\n", encoding="utf-8")
        self.assertEqual(mod.validate(root, today=datetime.date(2026, 12, 22))["variant_profiles"], 1)
        for invalid in (variant.replace("ARENA_ACCESS", "UNKNOWN"), original + "ARENA_ACCESS"):
            path.write_text("\t".join(mod.LABELED_PROFILE_HEADER) + "\n" + invalid + "\n", encoding="utf-8")
            with self.assertRaisesRegex(mod.ExperienceError, "invalid variant label"):
                mod.validate(root, today=datetime.date(2026, 12, 22))

    def test_extended_schema_and_calendar_month_boundary(self):
        root = self._make_fixture()
        path = root / "experience-factors/sample.tsv"
        row = "curated:alpha\tADMISSION_PRICE\tCONDITION\tLOW\tfac.a\thttps://example.org/a\t2026-12-01\tPRESENT\tCURRENCY_MINOR:200:300:USD:2\n"
        path.write_text("\t".join(mod.EXTENDED_FACTOR_HEADER) + "\n" + row, encoding="utf-8")
        self.assertEqual(mod.validate(root, today=datetime.date(2027, 3, 1))["factors_fresh"], 1)
        self.assertEqual(mod.validate(root, today=datetime.date(2027, 3, 2))["factors_fresh"], 0)
        path.write_text("\t".join(mod.EXTENDED_FACTOR_HEADER) + "\n" + row.replace("PRESENT", "ABSENT"), encoding="utf-8")
        with self.assertRaisesRegex(mod.ExperienceError, "cannot carry"):
            mod.validate(root, today=datetime.date(2027, 3, 1))
        path.write_text("\t".join(mod.EXTENDED_FACTOR_HEADER) + "\n" + row.replace(":USD:", ":EUR:"), encoding="utf-8")
        with self.assertRaisesRegex(mod.ExperienceError, "USD"):
            mod.validate(root, today=datetime.date(2027, 3, 1))

    def test_rejects_swapped_section_ids_even_when_both_are_unique(self):
        root = self._make_fixture()
        (root / "experience-identities.tsv").write_text(
            "place_key\tgeo_entity_id\n"
            "curated:upper-antelope-canyon\t27efa3fa-b0fb-229e-efaa-4f854e54770b\n"
            "curated:lower-antelope-canyon\t77331bbe-47d2-a72f-362f-925a2e4af3d1\n",
            encoding="utf-8",
        )
        with self.assertRaisesRegex(mod.ExperienceError, "canonical identity mismatch"):
            mod.validate(root, today=datetime.date(2026, 12, 21))

    def test_valid_fixture_passes(self):
        root = self._make_fixture()
        report = mod.validate(root, today=datetime.date(2026, 12, 21))
        self.assertEqual(report["attractions_total"], 1)
        self.assertEqual(report["factors_fresh"], 1)

    def test_alternative_schema_and_rejections(self):
        root = self._make_fixture()
        (root / "experience-identities.tsv").write_text(
            "place_key\tgeo_entity_id\n"
            "curated:alpha\tfbe5a584-a7a9-588d-a1c2-5680fb690f2f\n"
            "curated:beta\t2961ce22-cab2-cd1a-d086-3ae7d5ad3b60\n",
            encoding="utf-8",
        )
        (root / "experience-alternatives").mkdir()
        path = root / "experience-alternatives/sample.tsv"
        row = "curated:alpha\tcurated:beta\tEASIER_BOOKING\tfac.a\thttps://example.org/alt\t2026-12-01\n"
        path.write_text("\t".join(mod.ALTERNATIVE_HEADER) + "\n" + row, encoding="utf-8")
        report = mod.validate(root, today=datetime.date(2026, 12, 21))
        self.assertEqual(report["alternatives_total"], 1)
        self.assertEqual(report["attractions_total"], 1)
        self.assertEqual(report["alternative_targets_without_guides"], 1)
        for reason in mod.ALTERNATIVE_REASONS:
            with self.subTest(reason=reason):
                path.write_text("\t".join(mod.ALTERNATIVE_HEADER) + "\n" + row.replace("EASIER_BOOKING", reason), encoding="utf-8")
                self.assertEqual(mod.validate(root, today=datetime.date(2026, 12, 21))["alternatives_total"], 1)

        invalid_rows = (
            row.replace("curated:beta", "curated:alpha"),
            row + row,
            row.replace("EASIER_BOOKING", "UNKNOWN_REASON"),
            row.replace("\tfac.a\t", "\t\t"),
            row.replace("https://", "http://"),
        )
        for invalid in invalid_rows:
            with self.subTest(invalid=invalid):
                path.write_text("\t".join(mod.ALTERNATIVE_HEADER) + "\n" + invalid, encoding="utf-8")
                with self.assertRaisesRegex(mod.ExperienceError, "alternative|https source"):
                    mod.validate(root, today=datetime.date(2026, 12, 21))

    def test_structured_only_shard_needs_no_locale_files(self):
        root = self._make_fixture()
        shutil.rmtree(root / "experience-i18n/sample")
        profile = root / "experience/sample.tsv"
        profile.write_text(profile.read_text().replace("sig.a", ""), encoding="utf-8")
        factor = root / "experience-factors/sample.tsv"
        factor.write_text("\t".join(mod.EXTENDED_FACTOR_HEADER) + "\n" +
            "curated:alpha\tGUIDE_REQUIRED\tCONDITION\tHIGH\t\thttps://example.org/a\t2026-12-01\tPRESENT\t\n", encoding="utf-8")
        report = mod.validate(root, today=datetime.date(2026, 12, 21))
        self.assertEqual(report["factors_fresh"], 1)
        profile.write_text(profile.read_text().replace("\t\t\t\thttps", "\tsig.a\t\t\thttps"), encoding="utf-8")
        with self.assertRaises(mod.ExperienceError):
            mod.validate(root, today=datetime.date(2026, 12, 21))

    def test_local_clock_ranges_are_bounded(self):
        mod.validate_measurement("LOCAL_MINUTE_OF_DAY:540:600", "test")
        with self.assertRaises(mod.ExperienceError):
            mod.validate_measurement("LOCAL_MINUTE_OF_DAY:540:1441", "test")

    def test_factor_specific_measurement_units(self):
        root = self._make_fixture()
        path = root / "experience-factors/sample.tsv"
        for code, measure in [
            ("ADMISSION_PRICE", "METRES:10:20"),
            ("PHOTO_PROHIBITED", "CURRENCY_MINOR:100:100:EUR:2"),
            ("QUIET_HOUR_WINDOW", "MINUTES:540:600"),
        ]:
            with self.subTest(code=code, measure=measure):
                row = f"curated:alpha\t{code}\tCONDITION\tLOW\tfac.a\thttps://example.org/a\t2026-12-01\tPRESENT\t{measure}\n"
                path.write_text("\t".join(mod.EXTENDED_FACTOR_HEADER) + "\n" + row, encoding="utf-8")
                with self.assertRaisesRegex(mod.ExperienceError, "measurement unit .* not valid for factor"):
                    mod.validate(root, today=datetime.date(2026, 12, 21))

    def test_partial_locale_pack_is_rejected(self):
        root = self._make_fixture()
        (root / "experience-i18n/sample/pl.properties").unlink()
        with self.assertRaisesRegex(mod.ExperienceError, "partial locale"):
            mod.validate(root, today=datetime.date(2026, 12, 21))

    def test_rejects_overlapping_best_and_avoid_months(self):
        root = self._make_fixture()
        (root / "experience/sample.tsv").write_text(
            "\t".join(mod.PROFILE_HEADER) + "\n"
            "curated:alpha\t4-6\t6-8\tOPENING\t60-90\tCONSISTENT\tWORLD_JOURNEY\tsig.a\t\t\thttps://example.org/a\t2026-12-01\n",
            encoding="utf-8",
        )
        with self.assertRaisesRegex(mod.ExperienceError, "overlap"):
            mod.validate(root, today=datetime.date(2026, 12, 21))

    def test_rejects_missing_locale_key_and_future_date(self):
        root = self._make_fixture()
        (root / "experience-i18n/sample/pl.properties").write_text("sig.a=Tylko podpis\n", encoding="utf-8")
        with self.assertRaisesRegex(mod.ExperienceError, "keys differ"):
            mod.validate(root, today=datetime.date(2026, 12, 21))

        root2 = self._make_fixture()
        (root2 / "experience-factors/sample.tsv").write_text(
            "\t".join(mod.FACTOR_HEADER) + "\n"
            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttps://example.org/a\t2027-01-01\n",
            encoding="utf-8",
        )
        with self.assertRaisesRegex(mod.ExperienceError, "after"):
            mod.validate(root2, today=datetime.date(2026, 12, 21))

    def test_rejects_duplicate_factor_and_bad_source(self):
        root = self._make_fixture()
        (root / "experience-factors/sample.tsv").write_text(
            "\t".join(mod.FACTOR_HEADER) + "\n"
            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttps://example.org/a\t2026-12-01\n"
            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tLOW\tfac.a\thttps://example.org/a\t2026-12-01\n",
            encoding="utf-8",
        )
        with self.assertRaisesRegex(mod.ExperienceError, "duplicate factor"):
            mod.validate(root, today=datetime.date(2026, 12, 21))

        root2 = self._make_fixture()
        (root2 / "experience-factors/sample.tsv").write_text(
            "\t".join(mod.FACTOR_HEADER) + "\n"
            "curated:alpha\tCROWD_PRESSURE\tDIMINISHES\tHIGH\tfac.a\thttp://insecure.example.org\t2026-12-01\n",
            encoding="utf-8",
        )
        with self.assertRaisesRegex(mod.ExperienceError, "invalid https source"):
            mod.validate(root2, today=datetime.date(2026, 12, 21))


if __name__ == "__main__":
    unittest.main()

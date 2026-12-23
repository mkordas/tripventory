"""Unit tests for scripts/validate-experience-intelligence.py."""
import datetime
import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/validate-experience-intelligence.py"
spec = importlib.util.spec_from_file_location("validate_experience_intelligence", SCRIPT)
mod = importlib.util.module_from_spec(spec)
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

    def test_shipped_catalogue_validates_with_coverage_report(self):
        report = mod.validate(mod.CAT, today=datetime.date(2026, 12, 22))
        self.assertGreaterEqual(report["attractions_total"], 12)
        self.assertGreaterEqual(report["profiles_total"], 14)
        self.assertGreaterEqual(report["variant_profiles"], 4)
        self.assertGreaterEqual(report["factors_total"], 45)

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

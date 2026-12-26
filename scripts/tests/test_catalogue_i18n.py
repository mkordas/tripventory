#!/usr/bin/env python3
import csv
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MODULE_PATH = ROOT / "scripts/i18n/catalogue_i18n.py"
sys.path.insert(0, str(ROOT / "scripts/i18n"))
import catalogue_i18n  # noqa: E402


class CatalogueI18nFixtureTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.unit = Path(self.temp.name) / "demo-i18n"
        self.unit.mkdir()
        self.registry = Path(self.temp.name) / "catalogues.tsv"
        self.registry.write_text(f"root\tfield_cap\tlayout\n{self.unit}\t140\tflat\n", encoding="utf-8")
        for name in ("ROOT", "REGISTRY", "GLOSSARY"):
            self.addCleanup(setattr, catalogue_i18n, name, getattr(catalogue_i18n, name))
        self._patch_paths()

    def tearDown(self):
        self.temp.cleanup()

    def _patch_paths(self):
        catalogue_i18n.ROOT = ROOT
        catalogue_i18n.REGISTRY = self.registry
        catalogue_i18n.GLOSSARY = ROOT / "docs/i18n/glossary.tsv"

    def _write_en(self, mapping):
        lines = ["# test fixture"]
        for key, value in mapping.items():
            lines.append(f"{key}={value}")
        (self.unit / "en.properties").write_text("\n".join(lines) + "\n", encoding="utf-8")

    def _write_locale(self, locale, mapping):
        lines = ["# test fixture"]
        for key, value in mapping.items():
            lines.append(f"{key}={value}")
        (self.unit / f"{locale}.properties").write_text("\n".join(lines) + "\n", encoding="utf-8")

    def _write_all_targets(self, mapping):
        for locale in catalogue_i18n.TARGET_LOCALES:
            self._write_locale(locale, mapping)

    def _bootstrap(self):
        catalogue_i18n.bootstrap_unit(self.unit)

    def _agent_state(self, key: str, english: str):
        catalogue_i18n.write_state(
            self.unit,
            [
                {
                    "key": key,
                    "locale": locale,
                    "source_sha256": catalogue_i18n.sha256_text(english),
                    "method": "AGENT",
                    "checked_on": "2026-01-01",
                }
                for locale in catalogue_i18n.TARGET_LOCALES
            ],
        )

    def test_changed_english_plans_only_its_key(self):
        self._write_en({"a.one": "Stable text", "b.two": "First wording"})
        self._write_all_targets({"a.one": "Stabilny tekst", "b.two": "Pierwsze brzmienie"})
        self._bootstrap()
        self._write_en({"a.one": "Stable text", "b.two": "Second wording"})
        rows = catalogue_i18n.plan_unit(self.unit, 140)
        keys = {row["key"] for row in rows}
        self.assertEqual({"b.two"}, keys)
        self.assertEqual(
            {locale for locale in catalogue_i18n.TARGET_LOCALES},
            {row["locale"] for row in rows},
        )

    def test_deleted_key_leaves_every_locale(self):
        self._write_en({"stay": "Remain", "drop.me": "Remove this key now"})
        for locale in catalogue_i18n.TARGET_LOCALES:
            self._write_locale(locale, {"stay": "X", "drop.me": "Y"})
        self._bootstrap()
        self._write_en({"stay": "Remain"})
        empty_tsv = self.unit / "empty.tsv"
        with empty_tsv.open("w", encoding="utf-8", newline="") as stream:
            writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
            writer.writerow(["key", "locale", "value"])
        catalogue_i18n.apply_translations(self.unit, empty_tsv)
        for locale in catalogue_i18n.LOCALES:
            props = catalogue_i18n.read_locale_map(self.unit, locale)
            self.assertNotIn("drop.me", props)

    def _translations(self, *rows):
        path = self.unit.parent / "translations.tsv"
        with path.open("w", encoding="utf-8", newline="") as stream:
            writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
            writer.writerow(["key", "locale", "value", "source_sha256", "method"])
            writer.writerows(rows)
        return path

    def test_apply_rejects_stale_source_without_writing_any_pairs(self):
        self._write_en({"a": "Before", "b": "Stable"})
        self._write_all_targets({"a": "Przed", "b": "Stabilne"})
        self._bootstrap()
        self._write_en({"a": "After", "b": "Stable"})
        before = {p.name: p.read_bytes() for p in self.unit.iterdir()}
        changes = self._translations(
            ("b", "pl", "Nie zmieniaj", catalogue_i18n.sha256_text("Stable"), "AGENT"),
            ("a", "pl", "Stary opis", catalogue_i18n.sha256_text("Before"), "AGENT"),
        )
        with self.assertRaisesRegex(catalogue_i18n.CatalogueI18nError, "source_sha256"):
            catalogue_i18n.apply_translations(self.unit, changes)
        self.assertEqual(before, {p.name: p.read_bytes() for p in self.unit.iterdir()})

    def test_apply_requires_current_hash_and_preserves_untouched_locales(self):
        self._write_en({"a": "Current"})
        self._write_all_targets({"a": "Stary"})
        self._bootstrap()
        sha = catalogue_i18n.sha256_text("Current")
        for value, method in (("", "AGENT"), (sha, "LEGACY")):
            with self.subTest(value=value, method=method):
                changes = self._translations(("a", "pl", "Aktualny", value, method))
                with self.assertRaises(catalogue_i18n.CatalogueI18nError):
                    catalogue_i18n.apply_translations(self.unit, changes)
        changes = self._translations(("a", "pl", "Aktualny", sha, "AGENT"))
        untouched = catalogue_i18n.load_state(self.unit)[("a", "de")]
        catalogue_i18n.apply_translations(self.unit, changes)
        state = catalogue_i18n.load_state(self.unit)
        self.assertEqual("Aktualny", catalogue_i18n.read_locale_map(self.unit, "pl")["a"])
        self.assertEqual((sha, "AGENT"), (state[("a", "pl")]["source_sha256"], state[("a", "pl")]["method"]))
        self.assertEqual(untouched, state[("a", "de")])

    def test_bootstrap_cannot_relabel_stale_or_reviewed_rows_as_legacy(self):
        self._write_en({"a": "Original wording"})
        self._write_all_targets({"a": "Inny tekst"})
        self._agent_state("a", "Original wording")
        self._write_en({"a": "Updated wording"})
        before = (self.unit / catalogue_i18n.STATE_FILE).read_bytes()
        with self.assertRaisesRegex(catalogue_i18n.CatalogueI18nError, "already"):
            self._bootstrap()
        self.assertEqual(before, (self.unit / catalogue_i18n.STATE_FILE).read_bytes())

    def test_placeholder_mismatch_fails(self):
        self._write_en({"msg": "Hello {name}"})
        self._write_all_targets({"msg": "Cześć użytkowniku"})
        self._agent_state("msg", "Hello {name}")
        errors = catalogue_i18n.check_unit(self.unit, 140, {})
        self.assertTrue(any("placeholder mismatch" in err for err in errors))

    def test_length_ratio_fails(self):
        english = "A" * 30
        self._write_en({"long.text": english})
        self._write_all_targets({"long.text": "A" * 63})
        self._agent_state("long.text", english)
        errors = catalogue_i18n.check_unit(self.unit, 140, {})
        self.assertTrue(any("length ratio" in err for err in errors))

    def test_untranslated_four_word_text_fails(self):
        self._write_en({"para": "One two three four"})
        self._write_all_targets({"para": "One two three four"})
        (self.unit / catalogue_i18n.SAME_AS_SOURCE_FILE).write_text(
            "# Keys allowed to match English verbatim in non-English locales.\n",
            encoding="utf-8",
        )
        catalogue_i18n.write_state(
            self.unit,
            [
                {
                    "key": "para",
                    "locale": locale,
                    "source_sha256": catalogue_i18n.sha256_text("One two three four"),
                    "method": "AGENT",
                    "checked_on": "2026-01-01",
                }
                for locale in catalogue_i18n.TARGET_LOCALES
            ],
        )
        errors = catalogue_i18n.check_unit(self.unit, 140, {})
        self.assertTrue(any("untranslated text" in err for err in errors))

    def test_cyrillic_in_polish_fails(self):
        self._write_en({"label": "Short"})
        self._write_all_targets({"label": "Привіт"})
        self._agent_state("label", "Short")
        errors = catalogue_i18n.check_unit(self.unit, 140, {})
        self.assertTrue(any("wrong script" in err for err in errors))

    def test_stale_hash_fails(self):
        self._write_en({"fact": "Original text"})
        self._write_all_targets({"fact": "Tekst oryginalny"})
        self._bootstrap()
        self._write_en({"fact": "Updated text"})
        errors = catalogue_i18n.check_unit(self.unit, 140, {})
        self.assertTrue(any("stale hash" in err for err in errors))


class CatalogueI18nCliTest(unittest.TestCase):
    def test_check_runtime_under_five_seconds(self):
        proc = subprocess.run(
            [sys.executable, str(MODULE_PATH), "--check"],
            cwd=ROOT,
            capture_output=True,
            text=True,
            timeout=10,
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr or proc.stdout)


if __name__ == "__main__":
    unittest.main()

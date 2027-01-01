import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
GENERATOR_PATH = REPO_ROOT / "scripts/generate-curated-nature-sets.py"
SPEC = importlib.util.spec_from_file_location("curated_nature_sets_generator", GENERATOR_PATH)
GENERATOR = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(GENERATOR)

LOCALES = ("en", "pl", "de", "es", "fr", "it", "pt")
SET_FILES = (
    "world-icons-250.tsv",
    "islands.tsv",
    "national-parks.tsv",
    "peaks-volcanoes.tsv",
    "waterfalls.tsv",
    "caves.tsv",
    "deserts.tsv",
    "rivers-longest-100.tsv",
    "rivers-beautiful.tsv",
    "lakes-largest-100.tsv",
    "lakes-beautiful.tsv",
)


class CuratedNatureSetsGeneratorTest(unittest.TestCase):
    def test_generator_reproduces_committed_catalogue_and_locales(self):
        committed_catalogue = REPO_ROOT / "backend/src/main/resources/catalogue"
        original_root = GENERATOR.ROOT
        original_catalogue = GENERATOR.CAT

        with tempfile.TemporaryDirectory() as temporary:
            temporary_root = Path(temporary)
            temporary_catalogue = (
                temporary_root / "backend/src/main/resources/catalogue"
            )
            (temporary_root / "scripts/data").mkdir(parents=True)
            (temporary_catalogue / "sets-i18n").mkdir(parents=True)

            for source in ("curated-nature-sets-i18n.json", "water-sets.json"):
                shutil.copy2(REPO_ROOT / "scripts/data" / source, temporary_root / "scripts/data" / source)
            # The generator owns the TV-233 keys and preserves only these sibling
            # TV-231 keys from the existing locale packs.
            for locale in LOCALES:
                shutil.copy2(
                    committed_catalogue / f"sets-i18n/{locale}.properties",
                    temporary_catalogue / f"sets-i18n/{locale}.properties",
                )

            try:
                GENERATOR.ROOT = temporary_root
                GENERATOR.CAT = temporary_catalogue
                GENERATOR.main()
            finally:
                GENERATOR.ROOT = original_root
                GENERATOR.CAT = original_catalogue

            generated_paths = [
                "sets/manifest.json",
                *(f"sets/{filename}" for filename in SET_FILES),
                *(f"sets-i18n/{locale}.properties" for locale in LOCALES),
            ]
            for relative_path in generated_paths:
                with self.subTest(path=relative_path):
                    expected = committed_catalogue / relative_path
                    actual = temporary_catalogue / relative_path
                    self.assertTrue(actual.is_file(), f"Generator did not create {relative_path}")
                    self.assertEqual(
                        expected.read_bytes(),
                        actual.read_bytes(),
                        f"Generated static data drifted for {relative_path}; rerun the generator and commit its output.",
                    )


if __name__ == "__main__":
    unittest.main()

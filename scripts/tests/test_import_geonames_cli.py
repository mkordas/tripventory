"""Check the full GeoNames import CLI without network, Gradle, or PostGIS."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SOURCE = Path(__file__).resolve().parents[1] / "import-geonames.sh"


class GeoNamesImportCliTest(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name)
        scripts = self.root / "scripts"
        scripts.mkdir()
        self.script = scripts / SOURCE.name
        shutil.copyfile(SOURCE, self.script)
        bin_dir = self.root / "bin"
        bin_dir.mkdir()
        self.data = self.root / "custom cache"
        self.calls = self.root / "calls"
        self.env = {
            **os.environ,
            "PATH": f"{bin_dir}{os.pathsep}{os.environ['PATH']}",
            "GEONAMES_DATA_DIR": str(self.data),
            "CALLS": str(self.calls),
        }
        self.stub(bin_dir / "curl", 'echo curl >> "$CALLS"; exit 99')
        self.stub(
            self.root / "gradlew",
            """printf '%s\n' "$SPRING_PROFILES_ACTIVE" "$TRIPVENTORY_GEONAMES_IMPORT_ENABLED" \
              "$TRIPVENTORY_GEONAMES_ALL_COUNTRIES_PATH" "$TRIPVENTORY_GEONAMES_ALTERNATE_NAMES_PATH" \
              "$TRIPVENTORY_GEONAMES_COUNTRY_INFO_PATH" "$@" >> "$CALLS"
            """,
        )

    @staticmethod
    def stub(path, body):
        path.write_text(f"#!/usr/bin/env bash\n{body}\n", encoding="utf-8")
        path.chmod(0o755)

    def invoke(self, *args):
        return subprocess.run(
            ["bash", self.script, *args], env=self.env, cwd=self.root,
            capture_output=True, text=True, timeout=10,
        )

    def assert_no_effects(self):
        self.assertFalse(self.data.exists())
        self.assertFalse(self.calls.exists())

    def test_both_help_flags_have_no_side_effects(self):
        for flag in ("-h", "--help"):
            with self.subTest(flag=flag):
                result = self.invoke(flag)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("GEONAMES_DATA_DIR", result.stdout)
                self.assert_no_effects()

    def test_typo_or_additional_argument_never_starts_an_import(self):
        for args in (("--dry-run",), ("--help", "extra")):
            with self.subTest(args=args):
                result = self.invoke(*args)
                self.assertEqual(result.returncode, 2, result.stderr)
                self.assertIn("Usage:", result.stderr)
                self.assert_no_effects()

    def test_normal_run_reuses_cache_and_invokes_same_backend(self):
        names = ("allCountries.zip", "alternateNamesV2.zip", "countryInfo.txt")
        self.data.mkdir()
        for name in names:
            (self.data / name).write_text("cached", encoding="utf-8")
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(
            self.calls.read_text(encoding="utf-8").splitlines(),
            ["geonames-import", "true", *(str(self.data / name) for name in names),
             ":backend:bootRun", "--args=--spring.main.web-application-type=none"],
        )


if __name__ == "__main__":
    unittest.main()

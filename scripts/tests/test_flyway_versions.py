"""Exercise the actual digest migration checker with macOS-style checkout paths."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


CHECKER = Path(__file__).resolve().parents[1] / "check-flyway-versions.py"


class FlywayVersionsTest(unittest.TestCase):
    def check(self, *names):
        with tempfile.TemporaryDirectory(prefix="Tripventory CLI worktrees ") as root:
            directory = Path(root) / "Application Support" / "db" / "migration"
            directory.mkdir(parents=True)
            for name in names:
                (directory / name).touch()
            return subprocess.run([sys.executable, str(CHECKER), str(directory)],
                                  capture_output=True, text=True, check=False)

    def test_integer_and_fractional_versions_are_distinct_with_spaces(self):
        result = self.check("V233__retire.sql", "V233_1__add.sql", "V233_2__publish.sql",
                            "V233_3__successors.sql", "V233_4__chains.sql",
                            "R__repeatable.sql")
        self.assertEqual(0, result.returncode, result.stderr)

    def test_nested_ticket_fraction_is_distinct_and_normalized(self):
        result = self.check("V1291__fly_together.sql", "V1291_0_1__flight_deals.sql", "V1291_1__deal_radar.sql")
        self.assertEqual(0, result.returncode, result.stderr)
        duplicate = self.check("V1291_0_1__flight_deals.sql", "V1291.0.1.0__duplicate.sql")
        self.assertEqual(1, duplicate.returncode)
        self.assertIn("duplicate Flyway migration version 1291.0.1:", duplicate.stderr)

    def test_exact_duplicate_reports_filenames(self):
        result = self.check("V233__a.sql", "V233__b.sql")
        self.assertEqual(1, result.returncode)
        self.assertIn("V233__a.sql, V233__b.sql", result.stderr)

    def test_flyway_equivalent_spellings_collide(self):
        result = self.check("V0233_01__a.sql", "V233.1.0__b.sql")
        self.assertEqual(1, result.returncode)
        self.assertIn("version 233.1:", result.stderr)

    def test_reports_all_invalid_names_and_duplicate_versions_in_one_pass(self):
        result = self.check("V1a__invalid.sql", "V2b__also-invalid.sql",
                            "V0233_01__first.sql", "V233.1.0__second.sql")
        self.assertEqual(1, result.returncode)
        self.assertIn("invalid numeric Flyway version: V1a__invalid.sql", result.stderr)
        self.assertIn("invalid numeric Flyway version: V2b__also-invalid.sql", result.stderr)
        self.assertIn("duplicate Flyway migration version 233.1:", result.stderr)

    def test_missing_versioned_migrations_fails(self):
        result = self.check("R__repeatable.sql")
        self.assertEqual(1, result.returncode)
        self.assertIn("no versioned SQL migrations", result.stderr)


if __name__ == "__main__":
    unittest.main()

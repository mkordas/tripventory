import pathlib
import subprocess
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts/check-data-sources.py"


class CheckDataSourcesTest(unittest.TestCase):
    def test_register_passes(self):
        result = subprocess.run(
            ["python3", str(SCRIPT)],
            cwd=ROOT,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(
            0,
            result.returncode,
            msg=result.stderr or result.stdout,
        )
        self.assertIn("OK", result.stdout)


if __name__ == "__main__":
    unittest.main()
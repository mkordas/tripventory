from pathlib import Path
import subprocess
import unittest


class ShellContractTest(unittest.TestCase):
    def test_check_help(self):
        script = Path(__file__).resolve().parents[1] / "test-check-help.sh"
        result = subprocess.run(["bash", str(script)], capture_output=True, text=True, timeout=30)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

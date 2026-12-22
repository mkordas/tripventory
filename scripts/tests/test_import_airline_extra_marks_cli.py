"""CLI-only checks, without Pillow, repository writes, or network access."""
import pathlib
import subprocess
import sys
import tempfile
import unittest


SOURCE = pathlib.Path(__file__).resolve().parents[1] / "import-airline-extra-marks.py"


class SupplementalAirlineMarksCliTest(unittest.TestCase):
    def invoke(self, *args):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            script = root / SOURCE.name
            script.write_bytes(SOURCE.read_bytes())
            pil = root / "PIL"
            pil.mkdir()
            # Stop the real execution path before sibling scripts or external I/O.
            (pil / "__init__.py").write_text(
                'raise RuntimeError("supplemental acquisition initialized")\n', encoding="utf-8"
            )
            return subprocess.run([sys.executable, "-S", str(script), *args], cwd=root,
                                  capture_output=True, text=True, timeout=5)

    def test_help_requires_no_acquisition_dependencies(self):
        for flag in ("-h", "--help"):
            with self.subTest(flag=flag):
                result = self.invoke(flag)
                self.assertEqual(0, result.returncode, result.stderr)
                self.assertIn("supplemental logo acquisition", result.stdout)

    def test_typo_does_not_initialize_acquisition(self):
        for args in (("--hepl",), ("--help", "--hepl"), ("unexpected",)):
            with self.subTest(args=args):
                # argparse normally exits early on --help anywhere. An extra token is
                # only tested on the write path; help still must never initialize it.
                result = self.invoke(*args)
                self.assertNotIn("supplemental acquisition initialized", result.stderr)
                self.assertEqual(0 if "--help" in args else 2, result.returncode, result.stderr)

    def test_no_arguments_still_enters_existing_import_path(self):
        result = self.invoke()
        self.assertIn("supplemental acquisition initialized", result.stderr)


if __name__ == "__main__":
    unittest.main()

import contextlib
import io
import json
import pathlib
import runpy
import subprocess
import tempfile
import unittest
from unittest.mock import patch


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


    def test_explicit_header_mentions_require_the_corresponding_refs(self):
        check = runpy.run_path(str(SCRIPT))["missing_named_header_refs"]
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory)
            (path / "airport-passengers.tsv").write_text("# ACI World final figures\ndata\n", encoding="utf-8")
            (path / "country-classifications.properties").write_text("# Derived from GeoNames\ndata\n", encoding="utf-8")
            mentioned = list(check(path, set()))
            self.assertEqual(len(mentioned), 2)
            self.assertIn("aci_world", mentioned[0])
            self.assertIn("geonames", mentioned[1])
            self.assertEqual(list(check(path, {
                ("aci_world", "airport-passengers.tsv"),
                ("geonames", "country-classifications.properties"),
            })), [])

    def test_incomplete_or_duplicate_input_fails(self):
        main = runpy.run_path(str(SCRIPT))["main"]
        with tempfile.TemporaryDirectory() as directory:
            base = pathlib.Path(directory)
            attribution, markdown, header_refs = (
                base / name for name in ("attributions.json", "sources.md", "refs.tsv")
            )
            (base / "catalogue.tsv").write_text("example\n", encoding="utf-8")
            markdown.write_text("### `example`\n", encoding="utf-8")
            source = {
                "id": "example",
                "name": "Example",
                "license": "Synthetic fixture",
                "sourceUrl": "https://example.invalid",
                "attribution": "Example attribution",
                "shownIn": ["Sources"],
            }
            header = "source_id\tpath\n"
            row = "example\tcatalogue.tsv\n"
            cases = (
                ([source], [row], None),
                ([], [row], "sources must not be empty"),
                ([source, source], [row], "duplicate attributions.json source"),
                ([source], [], "catalogue header map must not be empty"),
                ([source], [row, row], "duplicate catalogue header reference"),
            )
            with patch.dict(main.__globals__, {
                "ATTRIBUTIONS": attribution, "DATA_SOURCES_MD": markdown,
                "HEADER_REFS": header_refs, "CATALOGUE": base,
            }):
                for sources, refs, error in cases:
                    with self.subTest(error=error):
                        attribution.write_text(json.dumps({
                            "sources": sources,
                            "releaseBlockers": [{
                                "dataDoctorCode": "UNESCO_LICENSE_REVIEW",
                                "status": "PENDING_OWNER_DECISION",
                            }],
                        }), encoding="utf-8")
                        header_refs.write_text(header + "".join(refs), encoding="utf-8")
                        stderr = io.StringIO()
                        with contextlib.redirect_stderr(stderr), contextlib.redirect_stdout(io.StringIO()):
                            result = main()
                        self.assertEqual(0 if error is None else 1, result, stderr.getvalue())
                        if error is not None:
                            self.assertIn(error, stderr.getvalue())

if __name__ == "__main__":
    unittest.main()
"""Verify the independent PNG row hashing protocol without third-party modules."""
import hashlib
import os
import pathlib
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest
import zlib

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from fixture_sheet_rows import paeth, row_hashes


def chunk(kind, data):
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))


def fixture_png(width, height):
    stride = width * 4
    previous = bytes(stride)
    expected = []
    raw = bytearray()
    for y in range(height):
        row = bytes((x * 19 + y * 31) % 256 for x in range(stride))
        expected.append(row)
        mode = y % 5
        raw.append(mode)
        for x, val in enumerate(row):
            a = row[x - 4] if x >= 4 else 0
            b = previous[x]
            c = previous[x - 4] if x >= 4 else 0
            predictor = (0, a, b, (a + b) // 2, paeth(a, b, c))[mode]
            raw.append((val - predictor) & 255)
        previous = row
    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))
    return png, expected


class FixtureSheetRowsTest(unittest.TestCase):
    def test_all_filters_and_exact_row_boundaries(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            png, rows = fixture_png(7, 68 + 2 * 148)
            (root / "sheet.png").write_bytes(png)
            (root / "registry.tsv").write_text("art_key\tstatus\nfirst\tREVIEWED\nsecond\tDRAWN\n")
            expected = {
                "first": hashlib.sha256(b"".join(rows[56:196])).hexdigest(),
                "second": hashlib.sha256(b"".join(rows[204:344])).hexdigest(),
            }
            self.assertEqual(expected, row_hashes(root / "sheet.png", root / "registry.tsv"))
            (root / "sheet.png").write_bytes(png[:-1])
            with self.assertRaises(ValueError):
                row_hashes(root / "sheet.png", root / "registry.tsv")

    def test_rejects_wrong_registry_count(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            png, _ = fixture_png(4, 68 + 148)
            (root / "sheet.png").write_bytes(png)
            (root / "registry.tsv").write_text("art_key\nfirst\nsecond\n")
            with self.assertRaises(ValueError):
                row_hashes(root / "sheet.png", root / "registry.tsv")


class FixtureComparisonVerdictTest(unittest.TestCase):
    def run_comparison(self, changed, proof_changed=False, invalid_base=False, portable=False):
        script = pathlib.Path(__file__).resolve().parents[1] / "compare-fixture-art.sh"
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp) / "repo"
            root.mkdir()
            out = pathlib.Path(tmp) / "evidence"

            def git(*args):
                return subprocess.check_output(
                    ["git", "-c", "user.name=Fixture Test", "-c",
                     "user.email=fixture@example.invalid", "-c", "commit.gpgsign=false",
                     *args], cwd=root, text=True, stderr=subprocess.STDOUT
                ).strip()

            git("init", "-q")
            (root / "scripts").mkdir()
            (root / "scripts/place-art.sh").write_text(
                '#!/bin/bash\nset -eu\n'
                'if [[ "$1" == validate ]]; then test ! -f invalid-base; '
                'elif [[ "$1" == sheet ]]; then cp sheet.bin "$5"; else exit 2; fi\n'
            )
            (root / "sheet.bin").write_bytes(b"identical baseline bytes")
            if invalid_base:
                (root / "invalid-base").touch()
            git("add", ".")
            git("commit", "-qm", "base")
            base = git("rev-parse", "HEAD")
            if changed:
                (root / "sheet.bin").write_bytes(b"changed revision bytes")
            git("add", ".")
            git("commit", "--allow-empty", "-qm", "revision")
            revision = git("rev-parse", "HEAD")
            env = {**os.environ, "PROOF_CHANGED": str(proof_changed).lower()}
            if portable:
                tools = pathlib.Path(tmp) / "bin"
                tools.mkdir()
                for name in ("bash", "git", "mkdir", "mktemp", "cp", "rm", "cmp", "cat", "shasum"):
                    source = shutil.which(name)
                    if source is None:
                        self.skipTest(f"portable PATH fixture requires {name}")
                    (tools / name).symlink_to(source)
                env["PATH"] = str(tools)
            result = subprocess.run(
                ["bash", str(script), base, revision, str(out)], cwd=root,
                env=env,
                capture_output=True, text=True
            )
            if portable:
                digests = (out / "sha256.txt").read_text().splitlines()
                self.assertEqual(
                    [f"{hashlib.sha256((out / name).read_bytes()).hexdigest()}  {name}"
                     for name in ("base.png", "revision.png")], digests, result.stderr
                )
            return result.returncode, (out / "report.txt").read_text()

    def test_identical_diagnostic_passes(self):
        code, report = self.run_comparison(changed=False)
        self.assertEqual(0, code)
        self.assertIn("result=IDENTICAL_PNG_BYTES", report)

    def test_changed_diagnostic_fails(self):
        code, report = self.run_comparison(changed=True)
        self.assertNotEqual(0, code)
        self.assertIn("result=DIFFERENT_PNG_BYTES", report)

    def test_stock_macos_hashing_preserves_diagnostics_and_verdicts(self):
        for changed in (False, True):
            with self.subTest(changed=changed):
                code, report = self.run_comparison(changed=changed, portable=True)
                self.assertEqual(1 if changed else 0, code)
                verdict = "DIFFERENT_PNG_BYTES" if changed else "IDENTICAL_PNG_BYTES"
                self.assertIn(f"result={verdict}", report)

    def test_missing_changed_proof_fails_even_for_identical_images(self):
        code, report = self.run_comparison(changed=False, proof_changed=True)
        self.assertNotEqual(0, code)
        self.assertIn("result=MISSING_CHANGED_FIXTURE_PROOF", report)

    def test_invalid_baseline_fails(self):
        code, report = self.run_comparison(changed=False, invalid_base=True)
        self.assertNotEqual(0, code)
        self.assertIn("result=BASE_NOT_VALIDATED", report)


if __name__ == "__main__":
    unittest.main()

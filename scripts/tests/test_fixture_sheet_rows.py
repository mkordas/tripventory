"""Verify the independent PNG row hashing protocol without third-party modules."""
import hashlib
import pathlib
import struct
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


if __name__ == "__main__":
    unittest.main()

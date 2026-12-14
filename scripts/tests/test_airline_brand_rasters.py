"""Offline checks for pinned carrier coverage and fail-closed raster preparation."""
import csv
import importlib.util
import pathlib
import struct
import unittest
import zlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("airline_rasters", ROOT / "scripts/prepare-airline-brand-rasters.py")
PACK = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PACK)
SVG = b'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">'


def chunk(kind, data):
    return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))


def png(alpha):
    header = struct.pack(">IIBBBBB", 160, 1, 8, 6, 0, 0, 0)
    row = b"\x00" + bytes([255, 0, 0, alpha]) * 160
    return PACK.PNG + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(row)) + chunk(b"IEND", b"")


class AirlineBrandRastersTest(unittest.TestCase):
    def test_self_contained_svg_only(self):
        self.assertEqual((24.0, 24.0), PACK.svg_dimensions(SVG + b'<defs><linearGradient id="a"/></defs><path fill="url(#a)"/></svg>'))
        for body in (b'<script/>', b'<image href="https://example.com/a.png"/>',
                     b'<path fill="url(https://example.com/a.svg)"/>', b'<path onclick="x"/>',
                     b'<use href="file:///tmp/x"/>', b'<style>@import "x";</style>'):
            with self.subTest(body=body), self.assertRaises(ValueError):
                PACK.svg_dimensions(SVG + body + b'</svg>')

    def test_png_is_nonempty_and_intact(self):
        self.assertEqual((160, 1), PACK.png_dimensions(png(255)))
        for data in (png(0), png(255)[:-4], png(255)[:42] + b"\x00" + png(255)[43:]):
            with self.assertRaises(ValueError):
                PACK.png_dimensions(data)

    def test_complete_source_and_runtime_identity_projection(self):
        sources = PACK.source_rows()
        self.assertEqual(233, len(sources))
        self.assertEqual(194, len({r["upstream_blob"] for r in sources.values()}))
        path = PACK.RESOURCES / "files/catalogue/airline-brand-identities.tsv"
        with path.open(encoding="utf-8", newline="") as stream:
            actual = list(csv.DictReader(stream, delimiter="\t"))
        expected = [dict(slug=r["slug"], name=r["name"], iata=r["iata"], icao=r["icao"],
                         founded=r["founded"], ceased=r["ceased"], brand_since=r["brand_since"],
                         mark_sha=r["upstream_blob"]) for r in sources.values()]
        self.assertEqual(expected, actual)

    def test_only_approved_assets_are_installed(self):
        PACK.check_installed()


if __name__ == "__main__":
    unittest.main()

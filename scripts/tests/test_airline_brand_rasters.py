"""Offline checks for pinned carrier coverage and fail-closed raster preparation."""
import csv
import importlib.util
import pathlib
import runpy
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

    def test_xml_stylesheets_and_entities_are_rejected(self):
        for prefix in (b'<?xml-stylesheet href="https://example.invalid/x.css"?>',
                       b'<!DOCTYPE svg [<!ENTITY x SYSTEM "file:///etc/passwd">]>'):
            with self.subTest(prefix=prefix), self.assertRaises(ValueError):
                PACK.svg_dimensions(prefix + SVG + b"</svg>")

    def test_png_is_nonempty_and_intact(self):
        self.assertEqual((160, 1), PACK.png_dimensions(png(255)))
        self.assertEqual((160, 1, (0, 0, 160, 1)), PACK.png_info(png(255)))
        for data in (png(0), png(255)[:-4], png(255)[:42] + b"\x00" + png(255)[43:]):
            with self.assertRaises(ValueError):
                PACK.png_dimensions(data)

    def test_contrast_uses_transparent_first_and_preserves_opaque_brand_fields(self):
        # A transparent pixel alongside visible ink exercises the contrast policy.
        def scanline(rgb):
            return bytes((0, *rgb, 255, 0, 0, 0, 0))
        self.assertEqual(("L", "N"), PACK.logo_tone(scanline((0, 0, 0)), 2, 1))
        self.assertEqual(("N", "D"), PACK.logo_tone(scanline((255, 255, 255)), 2, 1))
        self.assertEqual(("N", "N"), PACK.logo_tone(bytes((0, 255, 0, 0, 255)), 1, 1))
        self.assertEqual(("N", "N"), PACK.logo_tone(scanline((255, 0, 0)), 2, 1))

    def test_composited_alpha_and_minority_ink(self):
        # Semi-transparent ink is compared after blending with the actual backdrop.
        self.assertEqual((False, False, False, False), PACK.visible_on_backdrops(255,255,255,0))
        scores = PACK.tone_scores(100, [90,100,100,90], {"primary":90, "secondary":10},
                                  {"primary":[90,90,90,90], "secondary":[0,10,10,0]})
        self.assertEqual(("L", "N"), scores)

    def test_complete_source_and_runtime_identity_projection(self):
        sources = PACK.source_rows()
        self.assertEqual(233, len(sources))
        self.assertEqual(194, len({r["upstream_blob"] for r in sources.values()}))
        path = PACK.META / "airline-brand-identities.tsv"
        with path.open(encoding="utf-8", newline="") as stream:
            actual = list(csv.DictReader(stream, delimiter="\t"))
        expected = [dict(slug=r["slug"], name=r["name"], iata=r["iata"], icao=r["icao"],
                         founded=r["founded"], ceased=r["ceased"], brand_since=r["brand_since"],
                         mark_sha=r["upstream_blob"]) for r in sources.values()]
        self.assertEqual(expected, actual)
        self.assertEqual("2018", sources["lufthansa-cargo"]["brand_since"])
        importer = runpy.run_path(str(ROOT / "scripts/import-airline-brand-icons.py"))
        self.assertEqual(path.read_bytes(), importer["identity_index"](PACK.CATALOGUE.read_bytes()))

    def test_approval_is_source_and_scope_qualified(self):
        sources = PACK.source_rows()
        source = sources["lufthansa-cargo"]
        row = dict(slug="lufthansa-cargo", mark_sha=source["upstream_blob"], valid_from="2018-01-01",
                   valid_through="", png_sha256="a"*64, renderer="Inkscape synthetic fixture",
                   reviewed_on="2020-01-01", reviewer="Synthetic fixture, not an approval",
                   rights_evidence="https://example.invalid/test", scope=PACK.REVIEW_SCOPE)
        self.assertEqual(row, PACK.validate_approval(row, sources))
        for changed in (dict(mark_sha="b"*40), dict(valid_from="2017-12-31"),
                        dict(valid_through="2017-12-31"), dict(rights_evidence=""),
                        dict(scope="EXPORT"), dict(png_sha256=""), dict(reviewer="")):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                PACK.validate_approval({**row, **changed}, sources)

    def test_backend_seed_is_projected_without_collapsing_reused_codes(self):
        ref = runpy.run_path(str(ROOT / "scripts/prepare-airline-reference.py"))
        self.assertEqual(ref["BACKEND_INDEX"].read_bytes(), ref["backend_projection"]())
        rows = list(csv.DictReader((line for line in ref["backend_projection"]().decode().splitlines()
                                    if not line.startswith("#")), delimiter="\t"))
        swiss = {(r["iata"], r["active_from"]) for r in rows if r["icao"] == "SWR"}
        self.assertEqual({("LX", "2002"), ("SR", "1931")}, swiss)
        self.assertTrue(any(r["icao"] == "DVR" and r["active_from"] == "2000" for r in rows))

    def test_only_approved_assets_are_installed(self):
        PACK.check_installed()


if __name__ == "__main__":
    unittest.main()

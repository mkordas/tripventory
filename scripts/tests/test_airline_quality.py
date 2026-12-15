"""Fail-closed vector conversion and density planning tests."""
import pathlib
import runpy
import unittest

Q = runpy.run_path(str(pathlib.Path(__file__).resolve().parents[1] / "prepare-airline-quality.py"))
SVG = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="#123">'
PATH = '<path d="M0 6H24V18H0Z" fill-rule="evenodd"/>'


class AirlineQualityTest(unittest.TestCase):
    def test_runtime_manifest_is_exact_and_passenger_only(self):
        self.assertEqual(Q["RUNTIME_INDEX"].read_bytes(), Q["runtime_projection"]())
        self.assertFalse(any((Q["CAT"] / name).exists() for name in (
            "airline-brand-ink.tsv", "airline-brand-tone.tsv", "airline-brand-quality.tsv",
            "airline-badge-overrides.tsv", "airline-brand-icons.tsv", "airline-brand-identities.tsv",
            "airline-brand-extra-identities.tsv", "airline-brand-rasters.tsv", "airline-brand-epochs.tsv",
            "airline-polish-market.tsv", "airline-remote-market.tsv", "airlines.properties",
            "airline-icao-names.properties", "airline-recent-history.tsv", "airline-non-passenger-slugs.txt")))

    def test_thin_wordmarks_have_more_ink_at_one_x_and_qualified_four_x(self):
        for sha, bounds, geometry, pixels in (
            ("8c9d852737c8b8559cc10e38fa8c88d2b454e742", (0, 0, 160, 30), (128, 40, 5), 472),
            ("61141a19b20bdc8ddde2f30abf14a59e3848a186", (0, 0, 160, 23), (144, 40, 5), 536),
            ("a6360975ede82f8b392a49598059295e68d4e023", (0, 0, 160, 97), (56, 48, 5), 184),
        ):
            with self.subTest(sha=sha):
                self.assertEqual(geometry, Q["badge_geometry"](bounds, False, Q["badge_overrides"]()[sha]))
                self.assertAlmostEqual(pixels, Q["required_pixels"](bounds, sha))

    def test_reviewed_small_wordmarks_get_legible_ink_without_changing_sources(self):
        for sha, bounds, geometry, expected in (
            ("a08a0830b229a90a3bee55977091b0965fce494f", (0,0,160,103), (80,56,4), 288),
            ("8ef48ac9e71b1700ed5edbcab6c19d0ac3cf9c96", (0,0,160,102), (80,56,4), 288),
            ("7a4f2c9e4afd04cc76e120d93c7e5b5b8cc848a8", (0,0,160,29), (128,40,4), 480),
            ("fc0b18583c91fd7783b18176638ee6699c5ca558", (0,0,160,68), (112,56,4), 416),
            ("5d3adb16a29cf9e3d61c880dcd12dc9e84b161c7", (0,12,160,136), (48,48,4), 160),
        ):
            with self.subTest(sha=sha):
                self.assertEqual(geometry, Q["badge_geometry"](bounds, False, Q["badge_overrides"]()[sha]))
                self.assertAlmostEqual(expected, Q["required_pixels"](bounds, sha))

    def test_exact_solid_fill_geometry_and_inherited_color(self):
        raw = (SVG + PATH + '</svg>').encode()
        result = Q["vector_data"](raw, 160, 160, (0, 40, 160, 80)).decode()
        self.assertIn("#112233\tevenodd\tM0 6H24V18H0Z", result)
        self.assertTrue(result.startswith("width\theight\tx\ty\n24\t12.3\t0\t5.85\n"))

    def test_unsupported_effects_fail_closed(self):
        for body in ('<g transform="scale(2)">' + PATH + '</g>',
                     '<path d="M0 0H24V24Z" opacity=".5"/>',
                     '<path d="M0 0H24V24Z" stroke="#fff"/>',
                     '<defs><linearGradient id="a"/></defs><path fill="url(#a)" d="M0 0H24V24Z"/>'):
            with self.subTest(body=body):
                self.assertIsNone(Q["vector_data"]((SVG+body+'</svg>').encode(), 160, 160, (0,0,160,160)))

    def test_wide_wordmark_needs_density_not_upscaled_thumbnail(self):
        self.assertEqual(120, Q["required_pixels"]((0,0,160,160)))
        self.assertEqual(536, Q["required_pixels"]((0,0,160,10)))

    def test_reviewed_raster_display_geometry_keeps_four_x_resolution(self):
        self.assertAlmostEqual(4 * (40 * 160 / 54), Q["required_pixels"]((0,0,160,54),
            "6b8802236273dbc36ab2cf9169137fd8e62043b1"))
        self.assertAlmostEqual(480, Q["required_pixels"]((0,0,160,46), "030f901e671c8e0c35c00a6761e3f8447a02b6a7"))
        self.assertAlmostEqual(4 * (40 * 160 / 62), Q["required_pixels"]((0,0,160,62), "9b2b24bc3ac3423aef889ed68d776b27df0024af"))
        self.assertAlmostEqual(4 * (40 * 160 / 55), Q["required_pixels"]((0,0,160,55), "daa2f4556139f58df7f3baa502bdd8f2776fc66d"))
        for sha, bounds in (("6b8802236273dbc36ab2cf9169137fd8e62043b1", (0,0,160,54)), ("030f901e671c8e0c35c00a6761e3f8447a02b6a7", (0,0,160,46))):
            available = Q["DISPLAY_DENSITY_CAPS"][sha]
            self.assertGreaterEqual(available, Q["required_pixels"](bounds, sha) * 0.75)
            self.assertLess(available, Q["required_pixels"](bounds, sha))
        self.assertAlmostEqual(472, Q["required_pixels"]((0,0,160,35),
            "21ec06a60c9c02e7aa1d987cf5813d067446ee5a"))
        self.assertAlmostEqual(360, Q["required_pixels"]((0,0,160,49),
            "244cfe08f893ab373d623fc1ce1bb96fb0210da5"))


if __name__ == "__main__":
    unittest.main()

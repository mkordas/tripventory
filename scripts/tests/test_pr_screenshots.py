import importlib.util
import pathlib
import tempfile
import unittest

path = pathlib.Path(__file__).resolve().parents[1] / "pr-screenshots.py"
spec = importlib.util.spec_from_file_location("pr_screenshots", path)
screens = importlib.util.module_from_spec(spec)
spec.loader.exec_module(screens)

class ScreenshotSelectionTest(unittest.TestCase):
    def test_auto_only_affected_views(self):
        names, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/io/tripventory/flight/FlightDetailPage.kt", "docs/a.md"])
        self.assertEqual(names, [n for n, _ in screens.VIEWS["flight-detail"]])
        self.assertEqual(unknown, [])
        self.assertEqual(screens.select("auto", ["backend/src/main/Foo.kt"]), ([], []))

    def test_override_deduplicates_and_filters(self):
        names, unknown = screens.select("flights mobile, flight-list-phone, airport-card:desktop", [])
        self.assertEqual(names, ["flight-list-phone", "airport-card-wide"])
        self.assertFalse(unknown)

    def test_invalid_and_oversized_requests(self):
        for spec in ("https://example.com", "flights; echo x", "flights giant", "not-a-view", ",".join(screens.VIEWS)):
            with self.subTest(spec=spec), self.assertRaises(ValueError):
                screens.select(spec, [])

    def test_unknown_ui_is_not_silently_approved(self):
        names, unknown = screens.select("auto", ["composeApp/src/commonMain/kotlin/Foo.kt"])
        self.assertTrue(names)
        self.assertEqual(len(unknown), 1)

    def test_body_override_roundtrip(self):
        body = "## What you can try\nDescription\nScreenshots: overview\n## Tests\n"
        self.assertEqual(screens.field(screens.set_field(body, "flights mobile")), "flights mobile")
        self.assertEqual(screens.field(screens.set_field(body, "auto")), "auto")
        self.assertEqual(screens.field("No override"), "auto")
        with self.assertRaises(ValueError):
            screens.field("Screenshots: auto\nScreenshots: none")

    def test_artifacts_must_be_exact(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            plan = {"views": ["flight-list-phone"]}
            (directory / "plan.json").write_text("{}")
            with self.assertRaises(ValueError):
                screens.validate_files(directory, plan)
            (directory / "flight-list-phone.png").write_bytes(b"\x89PNG\r\n\x1a\n" + bytes(32))
            screens.validate_files(directory, plan)
            (directory / "old-view.png").write_bytes(b"\x89PNG\r\n\x1a\n" + bytes(32))
            with self.assertRaises(ValueError):
                screens.validate_files(directory, plan)

    def test_catalogue_has_unique_checkpoint_names(self):
        ids = [name for views in screens.VIEWS.values() for name, _ in views]
        self.assertEqual(len(ids), len(set(ids)))
        root = path.parents[1] / "e2eTest/src/test/kotlin/io/tripventory/e2e"
        code = "\n".join(f.read_text() for f in root.glob("*.kt"))
        import re
        checkpoints = re.findall(r'captureEvidence\("([a-z0-9-]+)"\)', code)
        for wide, phone in re.findall(r'captureResponsiveEvidence\("([a-z0-9-]+)", "([a-z0-9-]+)"', code):
            checkpoints.extend([wide, phone])
        self.assertEqual(sorted(ids), sorted(checkpoints))

if __name__ == "__main__":
    unittest.main()

import importlib.util
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "select-evidence-views.py"
SPEC = importlib.util.spec_from_file_location("select_evidence_views", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class EvidenceSelectionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        for directory, name in [
            ("a/evidence", "weather-phone"),
            ("b/evidence", "weather-phone"),
            ("b/evidence", "weather-wide"),
            ("b/evidence", "unrelated"),
            ("other", "not-evidence"),
        ]:
            path = self.root / directory / (name + ".png")
            path.parent.mkdir(parents=True, exist_ok=True)
            path.touch()

    def select(self, names):
        return MODULE.select_views(self.root, f"<!-- pr-evidence-views: {names} -->")

    def test_selects_exact_names_in_requested_order_and_deduplicates_artifacts(self):
        paths = self.select("weather-wide, weather-phone")
        self.assertEqual(
            [self.root / "b/evidence/weather-wide.png", self.root / "a/evidence/weather-phone.png"],
            paths,
        )

    def test_conflicting_duplicates_are_rejected_only_for_selected_views(self):
        (self.root / "b/evidence/weather-phone.png").write_bytes(b"different")
        self.assertEqual([self.root / "b/evidence/weather-wide.png"], self.select("weather-wide"))
        with self.assertRaisesRegex(ValueError, "Ambiguous selected evidence"):
            self.select("weather-phone")

    def test_missing_or_empty_marker_selects_nothing(self):
        self.assertEqual([], MODULE.select_views(self.root, "No request"))
        self.assertEqual([], self.select(""))

    def test_missing_requested_view_fails_instead_of_publishing_unrelated_images(self):
        with self.assertRaisesRegex(ValueError, "Missing selected evidence"):
            self.select("weather-phone, not-evidence")

    def test_rejects_duplicate_and_invalid_names(self):
        for names in ["weather-phone, weather-phone", "../weather-phone", "*", "weather-phone,"]:
            with self.subTest(names=names), self.assertRaises(ValueError):
                self.select(names)

    def test_rejects_multiple_markers(self):
        with self.assertRaisesRegex(ValueError, "Expected one"):
            MODULE.select_views(self.root, "<!-- pr-evidence-views: weather-phone -->\n<!-- pr-evidence-views: weather-wide -->")

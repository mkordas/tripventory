import tempfile
import unittest
from pathlib import Path
from audit_coordinates import point
from validate_subattractions import rows, validate_link_points, require_published_children

class SubattractionInputTest(unittest.TestCase):
    def test_commented_catalogue_header(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "catalogue.tsv"
            path.write_text("# provenance\n# generated\nunesco_ref\tcomponent_ref\n1\t1-001\n", encoding="utf-8")
            self.assertEqual([{"unesco_ref": "1", "component_ref": "1-001"}], rows(path))

    def test_exact_runtime_and_research_pins_must_agree(self):
        a = point(1, 2, "USA", "research:a", "")
        b = point(1, 2, "USA", "achievement:p/a", "")
        validate_link_points("a", "p/a", a, b)
        validate_link_points("a", "p/a", None, None)
        for runtime in (None, point(1, 3, "USA", "achievement:p/a", "")):
            with self.assertRaisesRegex(ValueError, "pin mismatch"):
                validate_link_points("a", "p/a", a, runtime)

    def test_edition_gate_rejects_pending_subattractions(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            path = root / "subattraction-links.tsv"
            header = "parent_id\tchild_id\tresolution\texisting_ref\treason\n"
            path.write_text(header + "park\tcave\tPENDING_COMPONENT_REVIEW\t\tMissing parent\n",
                            encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "cave"):
                require_published_children(root)
            path.write_text(header + "park\tcave\tREUSE_ACHIEVEMENT\tpark/cave\tPublished\n",
                            encoding="utf-8")
            require_published_children(root)

if __name__ == "__main__":
    unittest.main()

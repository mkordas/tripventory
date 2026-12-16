import tempfile
import unittest
from pathlib import Path
from validate_subattractions import rows

class SubattractionInputTest(unittest.TestCase):
    def test_commented_catalogue_header(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "catalogue.tsv"
            path.write_text("# provenance\n# generated\nunesco_ref\tcomponent_ref\n1\t1-001\n", encoding="utf-8")
            self.assertEqual([{"unesco_ref": "1", "component_ref": "1-001"}], rows(path))

if __name__ == "__main__":
    unittest.main()

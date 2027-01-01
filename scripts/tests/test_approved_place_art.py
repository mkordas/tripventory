"""Contract checks for the transition from three signature drawings to 24."""

import runpy
import tempfile
import unittest
from pathlib import Path

art = runpy.run_path(str(Path(__file__).resolve().parents[1] / "check-approved-place-art.py"))


class GoldenPackTest(unittest.TestCase):
    def test_pinned_sources_are_distinct_and_exist(self):
        names = art["GOLDEN_ADDITIONS"]
        self.assertEqual(21, len({Path(name).stem for name in names} - art["APPROVED_PACK_KEYS"]))
        self.assertEqual({"places-00.bin", "places-index.bin"}, set(art["GOLDEN_PACK"]))
        for name in names:
            self.assertTrue((art["SOURCE"].parent / name).is_file())

    def test_modified_bytes_and_symlinks_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            path = root / "art.svg"
            path.write_bytes(b"approved")
            blob = art["git"](root, "hash-object", str(path)).decode().strip()
            verify = art["verify_blob"]
            verify(root, blob, path.name)
            path.write_bytes(b"changed")
            with self.assertRaises(ValueError):
                verify(root, blob, path.name)
            link = root / "link.svg"
            link.symlink_to(path)
            with self.assertRaises(ValueError):
                verify(root, blob, link.name)

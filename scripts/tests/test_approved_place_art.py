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


class AtlasPackTest(unittest.TestCase):
    def test_exact_edition_rejects_bad_sources_missing_chunks_and_unlisted_files(self):
        import hashlib
        from unittest.mock import patch

        digest = lambda data: hashlib.sha256(data).hexdigest()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            pack = root / art["PACK"]
            pack.mkdir(parents=True)
            source = root / art["SOURCE"].parent / "shard/view.svg"
            source.parent.mkdir(parents=True)
            source.write_bytes(b"approved")
            edition = root / art["EDITION"]
            edition.parent.mkdir(parents=True)
            edition.write_text(f"shard/view.svg\t{digest(source.read_bytes())}\n")
            chunk = pack / "places-00.bin"
            chunk.write_bytes(b"chunk")
            verify = art["verify_atlas"]
            with patch.dict(verify.__globals__, EDITION_SHA256=digest(edition.read_bytes()),
                            ATLAS_PACK={chunk.name: digest(chunk.read_bytes())}):
                verify(root)
                for file in (source, edition, chunk):
                    original = file.read_bytes()
                    file.write_bytes(b"changed")
                    with self.assertRaises(ValueError):
                        verify(root)
                    file.write_bytes(original)
                extra = pack / "unexpected.bin"
                extra.touch()
                with self.assertRaises(ValueError):
                    verify(root)
                extra.unlink()
                chunk.unlink()
                with self.assertRaises(ValueError):
                    verify(root)

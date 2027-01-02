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
                            ATLAS_PACK={chunk.name: digest(chunk.read_bytes())}, GOLDEN_ADDITIONS=()):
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


    def test_atlas_retains_every_golden_source_from_the_approved_anchor(self):
        import hashlib
        from unittest.mock import patch

        digest = lambda data: hashlib.sha256(data).hexdigest()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp).resolve()
            pack = root / art["PACK"]
            pack.mkdir(parents=True)
            name = "shard/golden.svg"
            source = root / art["SOURCE"].parent / name
            source.parent.mkdir(parents=True)
            original = b"owner approved"
            source.write_bytes(original)
            git = art["git"]
            git(root, "init", "-q")
            git(root, "add", str(source))
            git(root, "-c", "user.name=Golden Fixture", "-c", "user.email=fixture@example.invalid",
                "commit", "-qm", "approved fixture")
            anchor = git(root, "rev-parse", "HEAD").decode().strip()
            edition = root / art["EDITION"]
            edition.parent.mkdir(parents=True)
            chunk = pack / "places-00.bin"
            chunk.write_bytes(b"chunk")
            verify = art["verify_atlas"]
            def verify_with_manifest(manifest):
                edition.write_text(manifest)
                with patch.dict(verify.__globals__, EDITION_SHA256=digest(edition.read_bytes()),
                                ATLAS_PACK={chunk.name: digest(chunk.read_bytes())},
                                GOLDEN_ADDITIONS=(name,), GOLDEN_ANCHOR=anchor):
                    verify(root)
            verify_with_manifest(f"{name}\t{digest(original)}\n")
            with self.assertRaisesRegex(ValueError, "omits approved golden"):
                verify_with_manifest("")
            with self.assertRaisesRegex(ValueError, "Duplicate Living Atlas"):
                verify_with_manifest(f"{name}\t{digest(original)}\n" * 2)
            # Even a consistently altered source and pinned edition hash cannot
            # replace the reviewed original unless owner approval changes.
            source.write_bytes(b"modified")
            with self.assertRaisesRegex(ValueError, "differs from the original owner-approved Git blob"):
                verify_with_manifest(f"{name}\t{digest(source.read_bytes())}\n")

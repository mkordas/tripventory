"""Read-only evidence consumer tests, no network or optional image dependency."""
import hashlib
import importlib.util
import json
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("access", ROOT / "screenshot-access.py")
a = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(a)
HEAD, REV, COMMIT, KEY, SELECTION = "a" * 40, "b" * 40, "c" * 40, "d" * 16, "e" * 64
REPO = "owner/repo"
PNG = b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR" + struct.pack(">II", 390, 844)
VIEW = {"id": "overview-phone", "viewport": "mobile", "sha256": hashlib.sha256(PNG).hexdigest()}


def fixture():
    snapshot = {"state": "open", "head": {"sha": HEAD, "repo": {"full_name": REPO}},
                "base": {"ref": "main"}, "body": "Screenshots: overview mobile"}
    manifest = {"schema": 1, "pr": 42, "head": HEAD, "source": "merge", "revision": REV,
                "commit": COMMIT, "key": KEY, "selection": SELECTION, "spec": "overview mobile",
                "unmapped": 0, "views": [dict(VIEW)]}
    return snapshot, manifest


def comment(m, status="Published", login="github-actions[bot]"):
    return {"user": {"login": login}, "body": "\n".join([
        "<!-- pr-evidence -->", f"### UI evidence · PR #42 · {HEAD}",
        f"<!-- pr-screenshot-selection: {SELECTION} -->", f"<!-- pr-screenshot-target: {KEY} -->",
        f"**Status: {status}**", a.MARKER + json.dumps(m) + " -->"])}


class AccessTest(unittest.TestCase):
    def test_exact_head_selector_and_trusted_comment(self):
        s, m = fixture()
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "ready")
        self.assertEqual(a.evidence(s, [comment(m, login="human")], REPO, 42)["status"], "unavailable")
        s["body"] = "Screenshots: auto"
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "stale")
        s["head"]["sha"] = "f" * 40
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "stale")

    def test_pending_failed_incomplete_none_and_legacy(self):
        s, m = fixture()
        for status in ("Pending", "Failed"):
            self.assertEqual(a.evidence(s, [comment(m, status)], REPO, 42)["status"], status.lower())
        m["unmapped"] = 1
        self.assertEqual(a.evidence(s, [comment(m)], REPO, 42)["status"], "incomplete")
        m.update(views=[], unmapped=0, commit=None)
        self.assertEqual(a.evidence(s, [comment(m, "No screenshots")], REPO, 42)["status"], "none")
        legacy = comment(m)
        legacy["body"] = legacy["body"].split(a.MARKER)[0]
        self.assertEqual(a.evidence(s, [legacy], REPO, 42)["status"], "legacy")

    def test_malformed_and_duplicate_views_rejected(self):
        s, m = fixture()
        m["views"] = [dict(VIEW), dict(VIEW)]
        with self.assertRaises(ValueError):
            a.evidence(s, [comment(m)], REPO, 42)
        m["views"] = [dict(VIEW, id="../escape")]
        with self.assertRaises(ValueError):
            a.evidence(s, [comment(m)], REPO, 42)

    def test_bounded_metadata_calls(self):
        s, m = fixture()
        with patch.object(a, "gh", side_effect=[json.dumps(s), json.dumps([comment(m)])]) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0)["status"], "ready")
            self.assertEqual(gh.call_count, 2)
        with patch.object(a, "gh", side_effect=[json.dumps(s)] + [json.dumps([{}] * 100)] * 3) as gh:
            self.assertEqual(a.lookup(REPO, 42, 0)["status"], "unavailable")
            self.assertEqual(gh.call_count, 4)

    def test_cache_integrity_and_exact_immutable_ref(self):
        _, m = fixture()
        def raw(repo, deadline, endpoint, output, raw):
            self.assertEqual(endpoint, f"contents/PR-42/{HEAD}/{KEY}/overview-phone.png?ref={COMMIT}")
            self.assertTrue(raw)
            output.write(PNG)
        with tempfile.TemporaryDirectory() as temp, patch.object(a, "gh", side_effect=raw) as gh:
            cache = Path(temp)
            path, hit = a.download(REPO, m, VIEW, cache, 0)
            self.assertFalse(hit)
            self.assertTrue(a.download(REPO, m, VIEW, cache, 0)[1])
            self.assertEqual(gh.call_count, 1)
            path.write_bytes(b"corrupt")
            self.assertFalse(a.download(REPO, m, VIEW, cache, 0)[1])
            self.assertEqual(gh.call_count, 2)
            path.unlink()
            gh.side_effect = lambda *args, **kwargs: kwargs["output"].write(b"wrong")
            with self.assertRaises(ValueError):
                a.download(REPO, m, VIEW, cache, 0)
            self.assertFalse(path.exists())
            self.assertEqual(list(path.parent.iterdir()), [])


if __name__ == "__main__":
    unittest.main()

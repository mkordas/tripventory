import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "import-review-packet.py"


class ImportReviewPacketTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.script = self.root / "scripts" / SCRIPT.name
        self.script.parent.mkdir()
        shutil.copyfile(SCRIPT, self.script)
        self.manifest = self.root / "docs/agent/import-review-packets.json"
        self.manifest.parent.mkdir(parents=True)
        self.source = self.root / "fixture.kt"
        self.source.write_text("// private fixture text\n  fun stage() {\n}\n", encoding="utf-8")

    def packet(self, path="fixture.kt", after=20, ticket="TV-701"):
        self.manifest.write_text(json.dumps({"version": 1, "tickets": {"TV-701": {
            "risk": ["Do not change the global lens"],
            "anchors": [{"path": path, "anchor": "fun stage(", "after": after}],
        }}}), encoding="utf-8")
        return subprocess.run([sys.executable, "-B", self.script, ticket], capture_output=True, text=True, timeout=5)

    def test_exact_bounded_range_and_risk_not_source(self):
        result = self.packet()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.splitlines(), [
            "REVIEW_RISK Do not change the global lens",
            "READ_RANGE fixture.kt:2-3",
        ])

    def test_missing_or_duplicate_anchor_fails_without_partial_output(self):
        for source in ["fun renamed() {}", "fun stage() {}\nfun stage() {}"]:
            with self.subTest(source=source):
                self.source.write_text(source, encoding="utf-8")
                result = self.packet()
                self.assertEqual(result.returncode, 2)
                self.assertFalse(result.stdout)
                self.assertIn("expected one anchor", result.stderr)

    def test_unknown_ticket_bad_window_and_out_of_tree_path_fail(self):
        for kwargs in [{"ticket": "TV-1"}, {"after": 99}, {"path": "../fixture.kt"}]:
            with self.subTest(kwargs=kwargs):
                result = self.packet(**kwargs)
                self.assertEqual(result.returncode, 2)
                self.assertFalse(result.stdout)

    def test_multiline_and_visibility_modifier(self):
        self.source.write_text("private fun\n stage (\n) {}\n", encoding="utf-8")
        result = self.packet()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("READ_RANGE fixture.kt:1-3", result.stdout)

    def test_invalid_manifest_types(self):
        for manifest in [None, [], {"version": 1, "tickets": []},
                         {"version": 1, "tickets": {"TV-701": {"risk": [], "anchors": [1]}}}]:
            with self.subTest(manifest=manifest):
                self.manifest.write_text(json.dumps(manifest), encoding="utf-8")
                result = subprocess.run([sys.executable, "-B", self.script, "TV-701"],
                                        capture_output=True, text=True, timeout=5)
                self.assertEqual(result.returncode, 2)
                self.assertFalse(result.stdout)
                self.assertNotIn("Traceback", result.stderr)
        self.assertEqual(self.packet(path=42).returncode, 2)

    def test_symlink_and_oversized_source_fail(self):
        link = self.root / "alias.kt"
        link.symlink_to(self.source)
        self.assertEqual(self.packet(path="alias.kt").returncode, 2)
        self.source.write_bytes(b"x" * (256 * 1024 + 1))
        self.assertIn("file exceeds byte bound", self.packet().stderr)


class RealImportPacketTest(unittest.TestCase):
    def test_repository_packets(self):
        for ticket in ("TV-700", "TV-701"):
            with self.subTest(ticket=ticket):
                result = subprocess.run([sys.executable, "-B", SCRIPT, ticket],
                                        capture_output=True, text=True, timeout=10)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("READ_RANGE ", result.stdout)
                self.assertIn("REVIEW_RISK ", result.stdout)


if __name__ == "__main__":
    unittest.main()

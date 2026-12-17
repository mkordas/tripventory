"""One-ticket renderer: no claim, no full document dump."""
from contextlib import redirect_stdout
import io
import importlib.util
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("packet", SCRIPTS / "next-packet.py")
packet = importlib.util.module_from_spec(spec)
spec.loader.exec_module(packet)


class PacketTest(unittest.TestCase):
    def test_selects_pinned_section_only_and_emits_existing_file_hint(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            doc = root / "docs/architecture/sample.md"
            doc.parent.mkdir(parents=True)
            doc.write_text("# Architecture\n\n## Pinned contract\nKEEP_ME\n\n## Other\nDO_NOT_LOAD\n")
            ticket = ("### TV-42 - Sample\n"
                      "- **Contract:** [norm](../architecture/sample.md#pinned-contract)\n"
                      "- **Touch:** `One`, `Ambiguous`\n- **Accept:** Keep all requirements\n")
            out = io.StringIO()
            with redirect_stdout(out):
                packet.packet(ticket, root, ["backend/src/One.kt", "a/Ambiguous.kt", "b/Ambiguous.kt"])
            text = out.getvalue()
            self.assertIn(ticket.rstrip(), text)
            self.assertIn("CONTRACT docs/architecture/sample.md:3-5", text)
            self.assertIn("OPEN backend/src/One.kt", text)
            self.assertIn("SEARCH_SYMBOL Ambiguous", text)
            self.assertNotIn("DO_NOT_LOAD", text)

    def test_large_section_is_a_range_not_partial_contract(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            doc = root / "docs/architecture/sample.md"
            doc.parent.mkdir(parents=True)
            doc.write_text("# Rules\n" + "large-requirement " * 300 + "\n")
            out = io.StringIO()
            with redirect_stdout(out):
                packet.packet("### TV-42 - Sample\n[rules](../architecture/sample.md#rules)", root)
            self.assertIn("READ_RANGE docs/architecture/sample.md:1-2", out.getvalue())
            self.assertNotIn("large-requirement", out.getvalue())

    def test_actual_cli_returns_one_ticket_even_with_other_backlog_entries(self):
        with tempfile.TemporaryDirectory() as td:
            fixture = Path(td) / "backlog.md"
            fixture.write_text(
                "### TV-98765 - Scope A\n**PLANNED** · Med · S\n- **Accept:** kept\n\n"
                "### TV-98766 - Scope B\n**PLANNED** · Med · S\n"
            )
            run = subprocess.run(["python3", str(SCRIPTS / "next-packet.py"), "--ticket", "TV-98765"],
                                 capture_output=True, text=True, timeout=30, env=dict(
                                     os.environ, SKIP_GH="1", BACKLOG_FILE=str(fixture), STATUS_DIR=td))
        self.assertEqual(0, run.returncode, run.stdout + run.stderr)
        self.assertIn("### TV-98765", run.stdout)
        self.assertIn("- **Accept:** kept", run.stdout)
        self.assertNotIn("### TV-98766", run.stdout)


if __name__ == "__main__":
    unittest.main()

import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
KEYS = [f"test-golden-{i}" for i in range(7)]
GUIDE = "docs/explore-art/GOLDEN_SET_EXECUTION.md"
BACKLOG = "docs/implementation/NEXT_BACKLOG.md"


class GoldenArtPacketTest(unittest.TestCase):
    def write(self, name, content):
        path = self.repo / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.repo, text=True, timeout=30).strip()

    def commit_all(self):
        self.git("add", ".")
        self.git("commit", "-qm", "fixture")
        return self.git("rev-parse", "HEAD")

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.repo = Path(temp.name)
        self.git("init", "-q")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "user.name", "Test")
        self.write("scripts/generate-art-registry.py", f"GOLDEN_ART_KEYS = {KEYS!r}\n"
                   "def shard_filename(shard):\n    return 'a-01.tsv'\n")
        shutil.copy(ROOT / "scripts/golden-art-packet.py", self.repo / "scripts")
        self.write(GUIDE, "merged sketch policy\n")
        self.write(BACKLOG, "### TV-890 - Golden Art\nContract\n### TV-891 - Other\nOther\n")
        self.write("catalogue-art/manifest.json",
                   '{"goldenArtKeys": ' + repr(KEYS).replace("'", '"') + ', "shards": [{"shard": "a/01"}]}')
        self.write("catalogue-art/assignments.tsv", "art_key\tshard\n"
                   + "".join(f"{key}\ta/01\n" for key in KEYS))
        self.write("catalogue-art/briefs/a-01.tsv",
                   "art_key\tbrief_review_status\tsubject\n"
                   + "".join(f"{key}\tDRAFT\tDO NOT DUMP\n" for key in KEYS[:-1]))
        production = f"catalogue-art/places/production/{KEYS[0]}.svg"
        self.write(production, "<svg id='production'/>\n")
        production_sha = self.git("hash-object", production)
        self.write("catalogue-art/places/production/owner-approved.json",
                   '{"artwork": [{"canonicalKey": "%s", "packKey": "%s", "svgGitBlob": "%s"}]}'
                   % (KEYS[0], KEYS[0], production_sha))
        pilot = f"catalogue-art/pilot/concept-3/{KEYS[3]}.svg"
        self.write(pilot, "<svg id='pilot'/>\n")
        pilot_sha = self.git("hash-object", pilot)
        self.write("catalogue-art/pilot/COMPARISON.md",
                   f"## Owner acceptance of pilot designs\n"
                   f"| Approved study | [`{KEYS[3]}`](concept-3/{KEYS[3]}.svg) | `{pilot_sha}` |\n")
        self.base = self.commit_all()

    def invoke(self, *args, base=None):
        return subprocess.run([sys.executable, "scripts/golden-art-packet.py", "--base", base or self.base, *args],
                              cwd=self.repo, env=dict(os.environ, GIT_TERMINAL_PROMPT="0"),
                              capture_output=True, text=True, timeout=8)

    def test_selected_only_and_existing_evidence_is_not_approval(self):
        self.write(f"docs/explore-art/golden-drafts/pilot/golden/{KEYS[1]}.svg", "")
        self.write(f"catalogue-art/reviews/a/01/{KEYS[1]}.json", "{}")
        result = self.invoke(*KEYS[:3])
        self.assertEqual(0, result.returncode, result.stderr + result.stdout)
        for key, state in zip(KEYS, ["REUSE_APPROVED_CONTROL", "EVIDENCE_ONLY", "SKETCH_DRAFT_ONLY"]):
            self.assertIn(f"{key} | {state}", result.stdout)
        self.assertIn("factual=1 artwork=0", result.stdout)
        self.assertNotIn(f"{KEYS[3]} | SKETCH_DRAFT_ONLY", result.stdout)
        self.assertIn(f"concept-3/{KEYS[3]}.svg", result.stdout)
        self.assertNotIn("DO NOT DUMP", result.stdout)
        self.assertLessEqual(len(result.stdout.splitlines()), 12)

    def test_relevant_base_motion_blocks_but_unrelated_motion_does_not(self):
        self.write(BACKLOG, "### TV-890 - Golden Art\nContract\n### TV-891 - Other\nUpdated\n")
        unrelated = self.commit_all()
        self.write(GUIDE, "new policy")
        stale = self.commit_all()
        self.git("checkout", "-q", "--detach", self.base)
        self.assertEqual(0, self.invoke(KEYS[2], base=unrelated).returncode)
        result = self.invoke(KEYS[2], base=stale)
        self.assertEqual(2, result.returncode)
        self.assertIn("policy inputs changed", result.stdout)
        self.assertNotIn("SKETCH_DRAFT_ONLY", result.stdout)
        self.write(BACKLOG, "### TV-890 - Golden Art\nNew contract\n### TV-891 - Other\nOther\n")
        changed_ticket = self.commit_all()
        self.git("checkout", "-q", "--detach", self.base)
        self.assertIn("policy inputs changed", self.invoke(KEYS[2], base=changed_ticket).stdout)

    def test_warns_about_planned_and_untracked_workflow_without_dumping_it(self):
        result = self.invoke(KEYS[2], "--planned-workflow-change")
        self.assertIn("PUBLISH PREREQUISITE", result.stdout)
        self.write(".github/workflows/test.yml", "DO NOT DUMP")
        result = self.invoke(KEYS[2])
        self.assertIn("PUBLISH PREREQUISITE", result.stdout)
        self.assertNotIn("DO NOT DUMP", result.stdout)
        self.commit_all()
        self.assertIn("PUBLISH PREREQUISITE", self.invoke(KEYS[2]).stdout)

    def test_missing_merged_brief_is_not_filled_by_worktree_edits(self):
        brief = self.repo / "catalogue-art/briefs/a-01.tsv"
        brief.write_text(brief.read_text() + f"{KEYS[-1]}\tDRAFT\tworktree only\n")
        result = self.invoke(KEYS[-1])
        self.assertEqual(2, result.returncode)
        self.assertIn("NO_MERGED_BRIEF", result.stdout)

    def test_existing_merged_design_reference_is_not_a_new_sketch_or_promotion(self):
        svg = f"catalogue-art/pilot/concept-3/{KEYS[2]}.svg"
        self.write(GUIDE, f"Owner accepted [reference](../../{svg}) as a design.\n")
        self.write(svg, "<svg/>")
        base = self.commit_all()
        result = self.invoke(KEYS[2], base=base)
        self.assertEqual(0, result.returncode, result.stdout)
        self.assertIn(f"{KEYS[2]} | USE_MERGED_DESIGN_REFERENCE", result.stdout)
        self.assertNotIn(f"{KEYS[2]} | REUSE_ACCEPTED_DESIGN", result.stdout)
        self.assertIn(svg, result.stdout)
        self.assertIn("PROMOTION NOT AUTHORIZED", result.stdout)
        self.assertNotIn("SKETCH_DRAFT_ONLY", result.stdout)

    def test_complete_references_are_compact_by_default_and_svg_is_opt_in(self):
        index = self.invoke("--references-only")
        self.assertEqual(0, index.returncode, index.stdout)
        self.assertIn(f"PRODUCTION | {KEYS[0]}", index.stdout)
        self.assertIn("ACCEPTED PILOT DESIGN | Approved study", index.stdout)
        self.assertNotIn("<svg", index.stdout)
        bundle = self.invoke("--references-only", "--with-reference-svg")
        self.assertEqual(0, bundle.returncode, bundle.stdout)
        self.assertIn("<svg id='production'/>", bundle.stdout)
        self.assertIn("<svg id='pilot'/>", bundle.stdout)

    def test_edited_merged_svg_is_not_presented_as_owner_approved(self):
        self.write(f"catalogue-art/pilot/concept-3/{KEYS[3]}.svg", "<svg id='changed'/>\n")
        base = self.commit_all()
        result = self.invoke("--references-only", "--with-reference-svg", base=base)
        self.assertEqual(2, result.returncode, result.stdout)
        self.assertNotIn("id='changed'", result.stdout)
        self.assertNotIn("ACCEPTED PILOT DESIGN", result.stdout)

    def test_batch_checks_owner_approved_blob_before_emitting_disposition(self):
        svg = f"catalogue-art/pilot/concept-3/{KEYS[3]}.svg"
        self.write(GUIDE, f"Use the exact accepted [reference](../../{svg}).\n")
        base = self.commit_all()
        result = self.invoke(KEYS[3], base=base)
        self.assertEqual(0, result.returncode, result.stdout)
        self.assertIn(f"{KEYS[3]} | REUSE_ACCEPTED_DESIGN", result.stdout)
        self.write(svg, "<svg id='changed'/>\n")
        result = self.invoke(KEYS[3], base=self.commit_all())
        self.assertEqual(2, result.returncode, result.stdout)
        self.assertNotIn(f"{KEYS[3]} | REUSE_ACCEPTED_DESIGN", result.stdout)

    def test_promotion_request_and_oversized_or_invalid_batches_fail_closed(self):
        result = self.invoke(KEYS[1], "--intent", "promote")
        self.assertEqual(2, result.returncode)
        self.assertIn("PROMOTION NOT AUTHORIZED", result.stdout)
        self.assertNotIn("SKETCH_DRAFT_ONLY", result.stdout)
        for keys in (KEYS, [KEYS[0], KEYS[0]], ["not-a-golden-key"]):
            with self.subTest(keys=keys):
                self.assertEqual(2, self.invoke(*keys).returncode)

"""Structural checks for the review policy: one authoritative section, resolvable links, CI wiring."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
AUTHORITY = "AGENTS.md"
# Documents that may point at the policy. Headings and links are checked, never sentence wording.
SOURCES = [
    "AGENTS.md",
    ".agents/skills/next/SKILL.md",
    "docs/agent/MODEL_GUIDE.md",
    "docs/testing/TEST_STRATEGY.md",
    "docs/architecture/SCREENSHOT_REGISTRY.md",
    ".github/PULL_REQUEST_TEMPLATE.md",
]


def slug(heading):
    """GitHub-style anchor for a heading."""
    text = re.sub(r"[^\w\- ]", "", heading.strip().lower())
    return text.replace(" ", "-")


def headings(text):
    return [m.group(1) for m in re.finditer(r"^#{1,6}\s+(.+?)\s*$", text, re.MULTILINE)]


class ReviewPolicyStructureTests(unittest.TestCase):
    def read(self, relative):
        return (ROOT / relative).read_text(encoding="utf-8")

    def test_single_authoritative_review_section(self):
        matches = [h for h in headings(self.read(AUTHORITY)) if h.lower() == "independent review"]
        self.assertEqual(1, len(matches), "AGENTS.md must define exactly one Independent review section")

    def test_no_other_document_defines_a_review_section(self):
        for source in SOURCES:
            if source == AUTHORITY:
                continue
            for heading in headings(self.read(source)):
                with self.subTest(source=source, heading=heading):
                    self.assertNotIn("review policy", heading.lower())
                    self.assertNotEqual("independent review", heading.lower())

    def test_policy_links_resolve_to_authority_headings(self):
        anchors = {slug(h) for h in headings(self.read(AUTHORITY))}
        for source in SOURCES:
            for target in re.findall(r"AGENTS\.md#([a-z0-9-]+)", self.read(source)):
                with self.subTest(source=source, anchor=target):
                    self.assertIn(target, anchors)

    def test_policy_check_runs_in_backlog_doctor(self):
        workflow = self.read(".github/workflows/backlog-doctor.yml")
        self.assertIn("test_review_policy.py", workflow)


if __name__ == "__main__":
    unittest.main()

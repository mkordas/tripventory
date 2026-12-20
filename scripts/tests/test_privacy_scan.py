"""Adversarial tests for scripts/privacy-scan.py.

This file is exempt from the scanner, so it may name reserved sample values. Real-looking samples are built from parts
so that no real address or booking reference appears as a literal here.
"""
import pathlib
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import importlib.util  # noqa: E402

spec = importlib.util.spec_from_file_location("privacy_scan", ROOT / "scripts" / "privacy-scan.py")
privacy_scan = importlib.util.module_from_spec(spec)
spec.loader.exec_module(privacy_scan)

REAL_DOMAIN = "gm" + "ail.com"
TOKEN_BODY = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
RULES = []  # the allow file is exercised separately


def kinds(text, rules=RULES):
    return [kind for kind, _ in privacy_scan.scan_line(text, rules)]


class EmailTests(unittest.TestCase):
    def test_reserved_domains_are_not_flagged(self):
        for address in ["person@example.com", "person@example.org", "person@example.net",
                        "person@mail.example", "person@service.test", "person@host.invalid", "person@localhost"]:
            with self.subTest(address=address):
                self.assertEqual([], kinds(f"owner {address}"))

    def test_real_domains_are_flagged_in_every_encoding(self):
        samples = [
            "jan.kowalski@" + REAL_DOMAIN,
            "jan.kowalski%40" + REAL_DOMAIN,
            "Jan.Kowalski+tag@" + REAL_DOMAIN.upper(),
            "o'brien@" + REAL_DOMAIN,
            "michał.kowalski@" + "przyk" + "ład.pl",
            "a!b@" + REAL_DOMAIN,
        ]
        for text in samples:
            with self.subTest(text=text):
                self.assertEqual(["email"], kinds(f"contact {text}"))

    def test_platform_noreply_is_allowed_through_the_allow_list(self):
        rules = privacy_scan.load_allow()
        self.assertEqual([], kinds("Co-Authored-By: Claude <noreply@anthropic.com>", rules))
        self.assertEqual([], kinds("12345+user@users.noreply.github.com", rules))
        self.assertEqual(["email"], kinds("noreply@" + REAL_DOMAIN, rules))


class BookingReferenceTests(unittest.TestCase):
    def test_synthetic_references_are_not_flagged(self):
        for text in ["PNR ABC123", "PNR XYZ789", "PNR TST000", "PNR: EXA111", "PNR booking SYN42X"]:
            with self.subTest(text=text):
                self.assertEqual([], kinds(text))

    def test_real_looking_references_are_flagged_in_every_form(self):
        cases = ["PNR 7K2QX9", "PNR booking 4NX7QZ", "PNR_4NX7QZ", "PNR:[4NX7QZ]", "PNR%3A4NX7QZ",
                 "PNR „4NX7QZ”", "PNR «4NX7QZ»", "PNR ‘4NX7QZ’", "pnr reference 4nx7qz", "PNR.4NX7QZ"]
        for text in cases:
            with self.subTest(text=text):
                self.assertEqual(["booking-reference"], kinds(text))

    def test_words_without_digits_are_not_treated_as_references(self):
        self.assertEqual([], kinds("PNR CHANGE"))


class ShareTokenTests(unittest.TestCase):
    def test_real_looking_tokens_are_flagged(self):
        self.assertEqual(["share-token"], kinds("tvs_snap_" + TOKEN_BODY))

    def test_marked_synthetic_tokens_are_not_flagged(self):
        for body in [("SYNTH" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6").ljust(43, "q"),
                     ("EXAMPLE" + "Z9y8X7w6V5u4T3s2R1q0P9o8N7m6L5k4").ljust(43, "a"),
                     ("TEST" + "r0S1t2U3v4W5x6Y7z8A9b0C1d2E3f4G5").ljust(43, "k")]:
            with self.subTest(body=body[:12]):
                self.assertEqual(43, len(body))
                self.assertEqual([], kinds("tvs_snap_" + body))


class DiffTests(unittest.TestCase):
    def test_only_added_lines_count_and_line_numbers_are_kept(self):
        diff = "\n".join([
            "diff --git a/a.txt b/a.txt",
            "--- a/a.txt",
            "+++ b/a.txt",
            "@@ -3,0 +4,2 @@",
            "+contact jan.kowalski@" + REAL_DOMAIN,
            "+ok person@example.com",
            "@@ -10 +20 @@",
            "-removed jan.kowalski@" + REAL_DOMAIN,
            "+PNR 4NX7QZ",
        ])
        found = list(privacy_scan.added_lines(diff))
        self.assertEqual([("a.txt", 4), ("a.txt", 5), ("a.txt", 20)], [(p, n) for p, n, _ in found])

class EndToEndTests(unittest.TestCase):
    def _git(self, repo, *args):
        subprocess.run(["git", *args], cwd=repo, check=True, capture_output=True,
                       env={"GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@example.com",
                            "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@example.com",
                            "PATH": "/usr/bin:/bin:/usr/local/bin"})

    def _repo_with_change(self, content):
        repo = pathlib.Path(tempfile.mkdtemp())
        self._git(repo, "init", "-q")
        (repo / "base.txt").write_text("base\n")
        self._git(repo, "add", "base.txt")
        self._git(repo, "commit", "-q", "-m", "base")
        self._git(repo, "branch", "-q", "base-ref")
        (repo / "fixture.txt").write_text(content)
        self._git(repo, "add", "fixture.txt")
        self._git(repo, "commit", "-q", "-m", "change")
        return repo

    def test_range_scan_flags_a_personal_address_introduced_by_a_commit(self):
        repo = self._repo_with_change("contact jan.kowalski@" + REAL_DOMAIN + "\n")
        findings = privacy_scan.scan_range("base-ref", repo=repo, rules=RULES)
        self.assertEqual([("fixture.txt", 1, "email")], [(p, n, k) for p, n, k, _ in findings])

    def test_cli_output_reports_location_and_kind_but_never_the_value(self):
        repo = self._repo_with_change("contact jan.kowalski@" + REAL_DOMAIN + "\n")
        result = subprocess.run([sys.executable, str(ROOT / "scripts" / "privacy-scan.py"),
                                 "--base", "base-ref", "--repo", str(repo)],
                                capture_output=True, text=True, check=False)
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("FAIL privacy fixture.txt:1 email", result.stdout)
        self.assertNotIn("kowalski", result.stdout + result.stderr)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_unresolvable_base_fails_closed(self):
        repo = self._repo_with_change("PNR ABC123\n")
        result = subprocess.run([sys.executable, str(ROOT / "scripts" / "privacy-scan.py"),
                                 "--base", "no-such-ref", "--repo", str(repo)],
                                capture_output=True, text=True, check=False)
        self.assertEqual(2, result.returncode)

    def test_range_scan_is_clean_for_synthetic_fixtures(self):
        repo = self._repo_with_change("PNR ABC123 for person@example.com\n")
        self.assertEqual([], privacy_scan.scan_range("base-ref", repo=repo, rules=RULES))


if __name__ == "__main__":
    unittest.main()

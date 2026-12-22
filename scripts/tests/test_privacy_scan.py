"""Adversarial tests for scripts/privacy-scan.py.

This file is scanned like any other file, so its samples are reserved domains or are built from parts: no real address or
booking reference appears as a literal here.
"""
import importlib.util
import pathlib
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

ROOT = pathlib.Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("privacy_scan", ROOT / "scripts" / "privacy-scan.py")
privacy_scan = importlib.util.module_from_spec(spec)
spec.loader.exec_module(privacy_scan)

REAL_DOMAIN = "gm" + "ail.com"
TOKEN_BODY = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
def kinds(text):
    return [kind for kind, _ in privacy_scan.scan_line(text)]


class DecodingAndLocalPartRegressionTests(unittest.TestCase):
    def test_a_quadruple_encoded_at_sign_is_still_decoded(self):
        self.assertEqual(["email"], kinds("jan%25252540" + REAL_DOMAIN))

    def test_a_non_ascii_combining_mark_stays_in_the_local_part(self):
        # Combining marks are removed before matching, so the whole address is one finding and none of it is shown in part.
        self.assertEqual(["email"], [kind for kind, _ in privacy_scan.scan_line("x\u0301jan@" + REAL_DOMAIN)])

    def test_rfc_sub_delimiters_stay_in_the_local_part(self):
        for ch in "&=?/":
            with self.subTest(ch=ch):
                self.assertEqual([("email", "jan" + ch + "u@" + REAL_DOMAIN)],
                                 privacy_scan.scan_line("jan" + ch + "u@" + REAL_DOMAIN))

    def test_hex_escapes_and_invisible_characters_in_a_domain_are_decoded(self):
        self.assertEqual(["email"], kinds("p\\x40" + REAL_DOMAIN))
        self.assertEqual(["email"], kinds("p=40" + REAL_DOMAIN))
        self.assertEqual(["email"], kinds("jan@" + REAL_DOMAIN[:2] + "\u200f" + REAL_DOMAIN[2:]))

    def test_a_class_like_qualifier_without_a_call_is_an_address(self):
        self.assertEqual(["email"], kinds("return@" + "Pro" + "be.work"))
        self.assertEqual(["email"], kinds("this@" + "Pro" + "be.company"))

    def test_decoding_that_never_settles_fails_closed(self):
        with self.assertRaises(privacy_scan.UndecodableInput):
            privacy_scan.decode("%" + "25" * 70 + "40")


class ReviewRound3Tests(unittest.TestCase):
    def test_a_real_tld_of_any_case_is_an_address_not_a_qualifier(self):
        for tld in ["Co", "Com"]:
            with self.subTest(tld=tld):
                self.assertEqual(["email"], kinds("this@" + "pro" + "be." + tld))

    def test_encodings_introduced_by_a_later_pass_are_decoded(self):
        self.assertEqual(["email"], kinds("john" + "%EF%BC%A0" + "pro" + "be." + "io"))
        self.assertEqual(["email"], kinds("john@" + "pro" + "be%E2%80%8B" + "mail.io"))

    def test_a_non_ascii_top_level_domain_is_an_address(self):
        self.assertEqual(["email"], kinds("john@" + "pro" + "be." + "\u0440\u0444"))

    def test_a_quoted_local_part_containing_at_is_an_address(self):
        self.assertEqual(["email"], kinds('"a@b"@' + "pro" + "be." + "io"))


class AtextTests(unittest.TestCase):
    """The local part is the whole RFC 5322 atext run (with RFC 6531 letters). Sample literals match whole addresses only."""

    # Every ASCII atext character plus the dot. Built from a string so the scanner's own patterns stay readable here.
    ATEXT = "abcXYZ019!#$%&'*+-/=?^_`{|}~."

    def test_every_atext_character_before_a_sample_keyword_keeps_the_address_whole(self):
        # A backtick before "this" is the code-span delimiter of the sample form itself (`?this@domain), not a prefix.
        for ch in self.ATEXT.replace("`", ""):
            with self.subTest(prefix=ch):
                self.assertEqual(["email"], kinds(ch + "this@" + REAL_DOMAIN))

    def test_every_atext_character_around_a_real_address_is_part_of_the_local_part(self):
        for ch in self.ATEXT:
            with self.subTest(prefix=ch):
                self.assertEqual(["email"], kinds("x" + ch + "jan@" + REAL_DOMAIN))

    def test_a_sample_literal_does_not_suppress_an_arbitrary_address(self):
        self.assertEqual(["email"], kinds("jan@" + REAL_DOMAIN))
        self.assertEqual(["email"], kinds("this@" + REAL_DOMAIN + "2"))
        self.assertEqual(["email"], kinds("this@" + REAL_DOMAIN + ".au"))

    def test_a_non_alphabetic_tld_is_not_treated_as_a_kotlin_qualifier(self):
        self.assertEqual(["email"], kinds("this@" + REAL_DOMAIN + "2"))


class EmailTests(unittest.TestCase):
    def test_reserved_domains_are_not_flagged(self):
        for address in ["person@example.com", "person@example.org", "person@example.net",
                        "person@mail.example", "person@service.test", "person@host.invalid", "person@localhost",
                        "person%40example.com", "person%40example.com%2F"]:
            with self.subTest(address=address):
                self.assertEqual([], kinds(f"owner {address}"))

    def test_real_domains_are_flagged_in_every_encoding(self):
        samples = [
            "jan.kowalski@" + REAL_DOMAIN,
            "jan.kowalski%40" + REAL_DOMAIN,
            "jan%40" + REAL_DOMAIN.replace(".", "%2E"),
            "jan%2540" + REAL_DOMAIN,
            "jan%40" + REAL_DOMAIN + "%40example.com",
            "Jan.Kowalski+tag@" + REAL_DOMAIN.upper(),
            "o'brien@" + REAL_DOMAIN,
            "michał.kowalski@" + "przyk" + "ład.pl",
            "a!b@" + REAL_DOMAIN,
        ]
        for text in samples:
            with self.subTest(text=text):
                self.assertEqual(["email"], kinds(f"contact {text}"))

    def test_platform_noreply_is_built_in(self):
        self.assertEqual([], kinds("Co-Authored-By: Claude <noreply@anthropic.com>"))
        self.assertEqual([], kinds("12345+user@users.noreply.github.com"))
        self.assertEqual(["email"], kinds("noreply@" + REAL_DOMAIN))


class BookingReferenceTests(unittest.TestCase):
    def test_synthetic_references_are_not_flagged(self):
        for text in ["PNR ABC123", "PNR XYZ789", "PNR TST000", "PNR: EXA111", "PNR booking SYN420", "PNR,DEM555"]:
            with self.subTest(text=text):
                self.assertEqual([], kinds(text))

    def test_real_looking_references_are_flagged_in_every_form(self):
        cases = ["PNR 7K2QX9", "PNR booking 4NX7QZ", "PNR:[4NX7QZ]", "PNR%3A4NX7QZ",
                 "PNR „4NX7QZ”", "PNR «4NX7QZ»", "PNR ‘4NX7QZ’", "pnr reference 4nx7qz", "PNR.4NX7QZ",
                 "PNR,4NX7QZ", "PNR; 4NX7QZ", "PNR<4NX7QZ>", "PNR%7C4NX7QZ", "PNR%2C4NX7QZ",
                 "PNR\u200b4NX7QZ", "PNR–4NX7QZ", "booking reference 4NX7QZ", "confirmation code 7K2QX9",
                 "PNR 4NX7Q", "PNR 4NX7QZ9", "PNR SYN7QK", "confirmation number 1234567890",
                 "booking reference 1234567890"]
        for text in cases:
            with self.subTest(text=text):
                self.assertEqual(["booking-reference"], kinds(text))

    def test_words_and_identifiers_without_digits_are_not_treated_as_references(self):
        for text in ["PNR CHANGE", "PNR_HEADER", "PNR_REFERENCE_LENGTH", "pnr change", "PNR_TABLE2", "PNR-COUNT3"]:
            with self.subTest(text=text):
                self.assertEqual([], kinds(text))


class ShareTokenTests(unittest.TestCase):
    def test_real_looking_tokens_are_flagged(self):
        self.assertEqual(["share-token"], kinds("tvs_snap_" + TOKEN_BODY))
        self.assertEqual(["share-token"], kinds("tvs%5Fsnap%5F" + TOKEN_BODY))

    def test_marked_synthetic_tokens_are_not_flagged(self):
        for body in [("SYNTH" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6").ljust(43, "q"),
                     ("EXAMPLE" + "Z9y8X7w6V5u4T3s2R1q0P9o8N7m6L5k4").ljust(43, "a"),
                     ("TEST" + "r0S1t2U3v4W5x6Y7z8A9b0C1d2E3f4G5").ljust(43, "k")]:
            with self.subTest(body=body[:12]):
                self.assertEqual(43, len(body))
                self.assertEqual([], kinds("tvs_snap_" + body))


class DiffTests(unittest.TestCase):
    def test_added_lines_are_read_by_hunk_counts_not_by_header_look_alikes(self):
        diff = "\n".join([
            "COMMIT abc",
            "",
            "diff --git a/a.txt b/a.txt",
            "--- a/a.txt",
            "+++ b/a.txt",
            "@@ -3,0 +4,2 @@",
            "+contact jan.kowalski@" + REAL_DOMAIN,
            "++ b/scripts/privacy-scan.py",
            "@@ -10 +20 @@",
            "-removed jan.kowalski@" + REAL_DOMAIN,
            "+++ b/secret.txt",
        ])
        found = list(privacy_scan.added_lines(diff))
        self.assertEqual([("abc", "a.txt", 4), ("abc", "a.txt", 5), ("abc", "a.txt", 20)],
                         [(c, p, n) for c, p, n, _ in found])
        self.assertIn("+ b/scripts/privacy-scan.py", [text for *_, text in found])
        self.assertIn("++ b/secret.txt", [text for *_, text in found])

    def test_names_with_spaces_and_quoted_names_keep_their_path(self):
        diff = "\n".join([
            "COMMIT abc", "", "diff --git a/my file.txt b/my file.txt", "+++ b/my file.txt\t", "@@ -0,0 +1 @@",
            "+contact jan@" + REAL_DOMAIN,
            "COMMIT abc", "", 'diff --git "a/zdj\\303\\231cie.txt" "b/zdj\\303\\231cie.txt"',
            '+++ "b/zdj\\303\\231cie.txt"', "@@ -0,0 +1 @@", "+contact jan@" + REAL_DOMAIN,
        ])
        found = [(p, n) for _, p, n, _ in privacy_scan.added_lines(diff)]
        self.assertEqual([("my file.txt", 1), ('"b/zdj\\303\\231cie.txt"', 1)], found)

    def test_unicode_line_separators_do_not_split_a_line(self):
        diff = "\n".join(["COMMIT abc", "", "+++ b/a.txt", "@@ -0,0 +1 @@", "+contact\u2028jan@" + REAL_DOMAIN])
        (_, _, _, text), = list(privacy_scan.added_lines(diff))
        self.assertEqual(["email"], kinds(text))

    def test_deleted_file_adds_no_lines(self):
        diff = "\n".join(["COMMIT abc", "", "+++ /dev/null", "@@ -1,2 +0,0 @@", "-jan@" + REAL_DOMAIN, "-x"])
        self.assertEqual([], list(privacy_scan.added_lines(diff)))

    def test_output_that_does_not_match_the_hunk_counts_fails_closed(self):
        diff = "\n".join(["COMMIT abc", "", "+++ b/a.txt", "@@ -1 +1 @@", "+a", "unexpected"])
        with self.assertRaises(RuntimeError):
            list(privacy_scan.added_lines(diff))


class EndToEndTests(unittest.TestCase):
    def _git(self, repo, *args):
        subprocess.run(["git", *args], cwd=repo, check=True, capture_output=True,
                       env={"GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@example.com",
                            "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@example.com",
                            "PATH": "/usr/bin:/bin:/usr/local/bin"})

    def _repo(self, *commits):
        """Each commit maps paths to content (str or bytes); a "__message__" key sets the commit message.

        The first commit is the base and gets the branch name base-ref.
        """
        repo = pathlib.Path(tempfile.mkdtemp())
        self._git(repo, "init", "-q", "-b", "fixture-root")
        for index, files in enumerate(commits):
            files = dict(files)
            message = files.pop("__message__", f"change {index}")
            for name, content in files.items():
                (repo / name).parent.mkdir(parents=True, exist_ok=True)
                (repo / name).write_bytes(content.encode() if isinstance(content, str) else content)
                self._git(repo, "add", name)
            self._git(repo, "commit", "-q", "--allow-empty", "-m", message)
            if index == 0:
                self._git(repo, "branch", "-q", "base-ref")
        return repo

    def _cli(self, repo, base="base-ref", *, observe=False):
        command = [sys.executable, str(ROOT / "scripts" / "privacy-scan.py"), "--base", base, "--repo", str(repo)]
        if observe:
            command.append("--observe")
        return subprocess.run(command, capture_output=True, text=True, check=False)

    def test_a_personal_address_added_by_a_commit_is_reported_with_location(self):
        repo = self._repo({"fixture.txt": ""}, {"fixture.txt": "contact jan@" + REAL_DOMAIN + "\n"})
        findings = privacy_scan.scan_history(repo, "base-ref")
        self.assertEqual(1, len(findings))
        location, kind, _ = findings[0]
        self.assertIn("line 1", location)
        self.assertEqual("email", kind)

    def test_an_intermediate_commit_is_scanned_even_if_a_later_commit_removes_the_value(self):
        repo = self._repo({"a.txt": "base\n"}, {"a.txt": "jan@" + REAL_DOMAIN + "\n"}, {"a.txt": "clean\n"})
        # The merge is diffed against each parent (-m), so the resolution line is reported once per parent.
        found = [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref")]
        self.assertTrue(found and set(found) == {"email"}, found)
        result = self._cli(repo)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)

    def test_a_value_added_and_removed_on_a_merged_side_branch_is_still_reported(self):
        repo = pathlib.Path(tempfile.mkdtemp())
        self._git(repo, "init", "-q", "-b", "main")
        (repo / "a.txt").write_text("base\n")
        self._git(repo, "add", "a.txt")
        self._git(repo, "commit", "-q", "-m", "base")
        self._git(repo, "branch", "-q", "base-ref")
        self._git(repo, "checkout", "-q", "-b", "side")
        (repo / "side.txt").write_text("jan@" + REAL_DOMAIN + "\n")
        self._git(repo, "add", "side.txt")
        self._git(repo, "commit", "-q", "-m", "add")
        (repo / "side.txt").write_text("clean\n")
        self._git(repo, "add", "side.txt")
        self._git(repo, "commit", "-q", "-m", "remove")
        self._git(repo, "checkout", "-q", "main")
        self._git(repo, "merge", "-q", "--no-ff", "-m", "merge side", "side")
        # The merge is diffed against each parent (-m), so the resolution line is reported once per parent.
        found = [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref")]
        self.assertTrue(found and set(found) == {"email"}, found)

    def test_a_personal_value_in_a_file_name_is_reported_without_printing_it(self):
        repo = self._repo({"a.txt": "base\n"}, {"jan@" + REAL_DOMAIN + ".txt": "clean\n"})
        result = self._cli(repo)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("file name", result.stdout)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_encoded_and_compatibility_forms_of_addresses_are_flagged(self):
        samples = ["jan\uff20" + REAL_DOMAIN,          # fullwidth commercial at
                   "jan&#64;" + REAL_DOMAIN,            # HTML entity
                   "jan\\u0040" + REAL_DOMAIN,          # JSON escape
                   "jan\u200b@" + REAL_DOMAIN]          # zero-width character
        for text in samples:
            with self.subTest(text=text):
                self.assertEqual(["email"], kinds(text))

    def test_kotlin_qualifiers_are_not_addresses(self):
        self.assertEqual([], kinds("return this@MainActivity.foo()"))
        self.assertEqual(["email"], kinds("write to this@gmail.com"))
        self.assertEqual([], kinds("super@" + "Own" + "er.bar()"))
        self.assertEqual(["email"], kinds("super@" + "Own" + "er.bar"))
        self.assertEqual([], kinds("this@launch.coroutineContext"))
        self.assertEqual([], kinds("return@Listener.run { x() }"))  # class-like label: a qualifier
        # A lower-case label followed by a member has the same shape as a lower-case TLD, so it is flagged (fail-safe).
        self.assertEqual(["email"], kinds("return@setOnClickListener.run { x() }"))
        # Lower-case labels with a member have the same shape as a lower-case TLD: flagged (fail-safe).
        self.assertEqual(["email"], kinds("this@apply.foo()"))
        # Two-letter and common TLDs under a keyword local part are addresses, not qualifiers.
        self.assertEqual(["email"], kinds("this@" + "pro" + "be.ch"))
        self.assertEqual(["email"], kinds("return@" + "pro" + "be.info"))

    def test_a_value_added_and_removed_on_a_nested_merge_is_still_reported(self):
        repo = pathlib.Path(tempfile.mkdtemp())
        self._git(repo, "init", "-q", "-b", "main")
        (repo / "a.txt").write_text("base\n")
        self._git(repo, "add", "a.txt")
        self._git(repo, "commit", "-q", "-m", "base")
        self._git(repo, "branch", "-q", "base-ref")
        self._git(repo, "checkout", "-q", "-b", "outer")
        self._git(repo, "checkout", "-q", "-b", "inner")
        (repo / "inner.txt").write_text("jan@" + REAL_DOMAIN + "\n")
        self._git(repo, "add", "inner.txt")
        self._git(repo, "commit", "-q", "-m", "add in inner")
        (repo / "inner.txt").write_text("clean\n")
        self._git(repo, "add", "inner.txt")
        self._git(repo, "commit", "-q", "-m", "remove in inner")
        self._git(repo, "checkout", "-q", "outer")
        self._git(repo, "merge", "-q", "--no-ff", "-m", "merge inner", "inner")
        self._git(repo, "checkout", "-q", "main")
        self._git(repo, "merge", "-q", "--no-ff", "-m", "merge outer", "outer")
        # The merge is diffed against each parent (-m), so the resolution line is reported once per parent.
        found = [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref")]
        self.assertTrue(found and set(found) == {"email"}, found)

    def test_a_value_introduced_only_by_a_merge_resolution_is_reported(self):
        repo = pathlib.Path(tempfile.mkdtemp())
        self._git(repo, "init", "-q", "-b", "main")
        (repo / "f.txt").write_text("base\n")
        self._git(repo, "add", "f.txt")
        self._git(repo, "commit", "-q", "-m", "base")
        self._git(repo, "branch", "-q", "base-ref")
        self._git(repo, "checkout", "-q", "-b", "side")
        (repo / "f.txt").write_text("side\n")
        self._git(repo, "commit", "-q", "-am", "side")
        self._git(repo, "checkout", "-q", "main")
        (repo / "f.txt").write_text("main\n")
        self._git(repo, "commit", "-q", "-am", "main")
        merge = subprocess.run(["git", "merge", "-q", "--no-edit", "side"], cwd=repo, capture_output=True, check=False)
        self.assertNotEqual(0, merge.returncode, "the merge must conflict for this test")
        (repo / "f.txt").write_text("contact jan@" + REAL_DOMAIN + "\n")
        self._git(repo, "add", "f.txt")
        self._git(repo, "commit", "-q", "-m", "resolve")
        # The merge is diffed against each parent (-m), so the resolution line is reported once per parent.
        found = [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref")]
        self.assertTrue(found and set(found) == {"email"}, found)

    def test_a_personal_value_in_a_renamed_file_name_is_reported_without_printing_it(self):
        repo = self._repo({"a.txt": "base\n"}, {"plain.txt": "clean\n"})
        self._git(repo, "mv", "plain.txt", "jan@" + REAL_DOMAIN + ".txt")
        self._git(repo, "commit", "-q", "-m", "rename")
        result = self._cli(repo)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("file name", result.stdout)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_a_value_in_a_file_path_and_content_is_reported_without_printing_the_path(self):
        repo = self._repo({"a.txt": "base\n"}, {"notes/jan@" + REAL_DOMAIN + ".txt": "contact jan@" + REAL_DOMAIN + "\n"})
        result = self._cli(repo)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("line 1 email", result.stdout)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_a_shallow_clone_whose_boundary_is_inside_the_range_fails_closed(self):
        # Exit 3 (history incomplete) is distinct from 2 (base or diff unusable) so callers can deepen and retry.
        src = pathlib.Path(tempfile.mkdtemp())
        self._git(src, "init", "-q", "-b", "main")
        (src / "m.txt").write_text("m1\n")
        self._git(src, "add", "m.txt")
        self._git(src, "commit", "-q", "-m", "m1")
        self._git(src, "checkout", "-q", "-b", "pr")
        for index in range(2, 6):
            (src / "p.txt").write_text(f"p{index}\n")
            self._git(src, "add", "p.txt")
            self._git(src, "commit", "-q", "-m", f"p{index}")
        self._git(src, "checkout", "-q", "main")
        (src / "m.txt").write_text("m2\n")
        self._git(src, "commit", "-q", "-am", "m2")
        clone = pathlib.Path(tempfile.mkdtemp()) / "clone"
        subprocess.run(["git", "clone", "-q", "--no-local", "--depth", "3", "--branch", "pr", f"file://{src}", str(clone)],
                       check=True, capture_output=True)
        subprocess.run(["git", "fetch", "-q", "--depth", "1", "origin", "+refs/heads/main:refs/remotes/origin/main"],
                       cwd=clone, check=True, capture_output=True)
        result = self._cli(clone, base="origin/main")
        self.assertEqual(3, result.returncode, result.stdout + result.stderr)

    def test_a_shallow_boundary_inside_the_range_exits_3_even_when_the_merge_base_is_present(self):
        # Exercises check_complete, not the missing-merge-base branch: main is fetched deep enough for the merge base.
        src = pathlib.Path(tempfile.mkdtemp())
        self._git(src, "init", "-q", "-b", "main")
        (src / "m.txt").write_text("m1\n")
        self._git(src, "add", "m.txt")
        self._git(src, "commit", "-q", "-m", "m1")
        self._git(src, "checkout", "-q", "-b", "pr")
        for index in range(2, 7):
            (src / "p.txt").write_text(f"p{index}\n")
            self._git(src, "add", "p.txt")
            self._git(src, "commit", "-q", "-m", f"p{index}")
        self._git(src, "checkout", "-q", "main")
        (src / "m.txt").write_text("m2\n")
        self._git(src, "commit", "-q", "-am", "m2")
        # The PR head merges main, so the merge base (m2) is reachable through the second parent and is fetched.
        self._git(src, "checkout", "-q", "pr")
        self._git(src, "merge", "-q", "--no-edit", "main")
        clone = pathlib.Path(tempfile.mkdtemp()) / "clone"
        subprocess.run(["git", "clone", "-q", "--no-local", "--depth", "2", "--branch", "pr", f"file://{src}", str(clone)],
                       check=True, capture_output=True)
        subprocess.run(["git", "fetch", "-q", "--depth", "10", "origin", "+refs/heads/main:refs/remotes/origin/main"],
                       cwd=clone, check=True, capture_output=True)
        result = self._cli(clone, base="origin/main")
        self.assertEqual(3, result.returncode, result.stdout + result.stderr)
        self.assertIn("history is incomplete", result.stderr)

    def test_commit_messages_are_scanned(self):
        repo = self._repo({"a.txt": "base\n"}, {"__message__": "fix for jan@" + REAL_DOMAIN, "a.txt": "x\n"})
        # The merge is diffed against each parent (-m), so the resolution line is reported once per parent.
        found = [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref")]
        self.assertTrue(found and set(found) == {"email"}, found)

    def test_a_new_commit_cannot_reuse_a_historical_placeholder(self):
        repo = self._repo({"a.txt": "base\n"}, {"docs.txt": "see `this@" + REAL_DOMAIN + "` as a sample\n"})
        self.assertEqual(1, self._cli(repo).returncode)

    def test_a_reserved_domain_sample_needs_no_exception(self):
        repo = self._repo({"a.txt": "base\n"}, {"docs.txt": "see `this@example.com` as a sample\n"})
        self.assertEqual(0, self._cli(repo).returncode)

    def test_while_the_base_has_no_allow_file_platform_noreply_still_passes(self):
        repo = self._repo(
            {"a.txt": "base\n"},
            {"__message__": "Co-Authored-By: Claude <noreply@anthropic.com>"},
        )
        result = self._cli(repo)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_cli_output_reports_location_and_kind_but_never_the_value(self):
        repo = self._repo({"fixture.txt": ""}, {"fixture.txt": "contact jan.kowalski@" + REAL_DOMAIN + "\n"})
        result = self._cli(repo)
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertIn("FAIL privacy commit ", result.stdout)
        self.assertIn("line 1 email", result.stdout)
        self.assertNotIn("kowalski", result.stdout + result.stderr)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_observation_warns_without_showing_values_or_blocking(self):
        token = "synthetic-person@" + REAL_DOMAIN
        repo = self._repo({"a.txt": "base\n"}, {"a.txt": token + "\n"})
        result = self._cli(repo, observe=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("WARN privacy commit ", result.stdout)
        self.assertIn("::warning title=Privacy observation::1 finding(s)", result.stdout)
        self.assertNotIn(token, result.stdout + result.stderr)
        self.assertEqual(1, self._cli(repo).returncode)

    def test_binary_content_does_not_break_the_observer(self):
        repo = self._repo({"README": "base\n"}, {"fixture.bin": bytes([0, 255, 254, 128])})
        result = self._cli(repo, observe=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("OK privacy scan clean", result.stdout)

    def test_observation_does_not_turn_operational_errors_into_success(self):
        repo = self._repo({"README": "base\n"}, {"README": "synthetic\n"})
        result = self._cli(repo, base="missing-base", observe=True)
        self.assertEqual(2, result.returncode)
        self.assertNotIn("OK privacy", result.stdout)

    def test_unresolvable_base_fails_closed(self):
        repo = self._repo({"a.txt": "base\n"}, {"a.txt": "PNR ABC123\n"})
        self.assertEqual(2, self._cli(repo, base="no-such-ref").returncode)

    def test_synthetic_fixtures_pass_the_cli(self):
        repo = self._repo({"a.txt": "base\n"}, {"a.txt": "PNR ABC123 for person@example.com\n"})
        result = self._cli(repo)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_non_utf8_content_fails_closed_without_a_traceback(self):
        # Invalid bytes are replaced on read, so the scan cannot see what they hid: it exits 2 instead of passing.
        repo = self._repo({"a.txt": "base\n"}, {"blob.bin": b"\xff\xfe contact \x80 ABC123\n"})
        result = self._cli(repo)
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertIn("not valid UTF-8", result.stderr)
        self.assertNotIn("Traceback", result.stderr)


class ReviewRound4Tests(unittest.TestCase):
    def test_a_hyphenated_domain_is_never_a_kotlin_qualifier(self):
        self.assertEqual(["email"], kinds("write this@" + "Pro" + "be-mail.Travel now"))
        self.assertEqual(["email"], kinds("mail return@" + "Pro" + "be-mail.travel (home)"))

    def test_a_capitalised_tld_without_an_inner_capital_is_an_address(self):
        self.assertEqual(["email"], kinds("write this@" + "Pro" + "be.Travel now"))

    def test_a_camel_case_member_path_is_still_a_qualifier(self):
        self.assertEqual([], kinds("this@launch.coroutineContext"))

    def test_an_address_inside_a_quoted_local_part_is_found_even_with_a_reserved_domain(self):
        self.assertEqual(["email"], kinds('contact "jan@' + "pro" + 'be.io"@example.com'))

    def test_every_unicode_format_character_is_removed_before_matching(self):
        for ch in ["\u180e", "\u00ad", "\u2061", "\u2066", "\U000e0001"]:
            with self.subTest(ch=hex(ord(ch))):
                self.assertEqual(["email"], kinds("mail jan@" + REAL_DOMAIN[:2] + ch + REAL_DOMAIN[2:]))

    def test_an_invalid_utf8_replacement_character_fails_closed(self):
        with self.assertRaises(privacy_scan.UndecodableInput):
            privacy_scan.scan_line("mail jan@" + REAL_DOMAIN[:2] + "\ufffd" + REAL_DOMAIN[2:])

class AuthorMetadataTests(unittest.TestCase):
    _git = EndToEndTests._git
    _repo = EndToEndTests._repo
    _cli = EndToEndTests._cli

    def test_an_author_identity_with_a_personal_address_is_reported(self):
        repo = self._repo({"a.txt": "base\n"}, {"b.txt": "ok\n"})
        address = "jan@" + "pro" + "be.io"
        env = {"GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": address, "GIT_COMMITTER_NAME": "t",
               "GIT_COMMITTER_EMAIL": "t@example.com", "PATH": "/usr/bin:/bin:/usr/local/bin"}
        (repo / "c.txt").write_text("synthetic\n")
        subprocess.run(["git", "add", "c.txt"], cwd=repo, check=True, capture_output=True, env=env)
        subprocess.run(["git", "commit", "-q", "-m", "change"], cwd=repo, check=True, capture_output=True, env=env)
        result = self._cli(repo)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("author metadata", result.stdout)
        self.assertNotIn(address, result.stdout + result.stderr)


class MergeAttributionTests(unittest.TestCase):
    _git = EndToEndTests._git
    _repo = EndToEndTests._repo
    _cli = EndToEndTests._cli

    def test_a_merge_is_not_charged_with_lines_its_side_branch_already_carries(self):
        repo = self._repo({"a.txt": "base\n"})
        self._git(repo, "checkout", "-q", "-b", "side", "base-ref")
        (repo / "side.txt").write_text("contact jan@" + REAL_DOMAIN + "\n")
        self._git(repo, "add", "side.txt")
        self._git(repo, "commit", "-q", "-m", "side")
        side_sha = subprocess.run(["git", "rev-parse", "HEAD"], cwd=repo, capture_output=True, text=True, check=True).stdout.strip()
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        (repo / "b.txt").write_text("ok\n")
        self._git(repo, "add", "b.txt")
        self._git(repo, "commit", "-q", "-m", "feature")
        self._git(repo, "merge", "-q", "--no-edit", "side")
        merge_sha = subprocess.run(["git", "rev-parse", "HEAD"], cwd=repo, capture_output=True, text=True, check=True).stdout.strip()
        found = privacy_scan.scan_history(repo, "base-ref")
        locations = [location for location, _, _ in found]
        self.assertTrue(any(side_sha[:12] in location for location in locations), locations)
        self.assertFalse(any(merge_sha[:12] in location for location in locations), locations)


def _scanner_bytes():
    return (ROOT / "scripts" / "privacy-scan.py").read_bytes()


def _table(*entries):
    import json
    return json.dumps({"version": 1, "occurrences": list(entries)}).encode()


class AuthorityTests(unittest.TestCase):
    """The base branch decides what may be exempt, and the base copy of the scanner is the one that runs."""

    _git = EndToEndTests._git
    _repo = EndToEndTests._repo
    _cli = EndToEndTests._cli

    def _sha(self, repo, rev="HEAD"):
        return subprocess.run(["git", "rev-parse", rev], cwd=repo, capture_output=True, text=True, check=True).stdout.strip()

    def _line_entry(self, repo, commit, location, path, text, note="synthetic historical literal, reviewed"):
        import hashlib
        return {"commit": commit, "location": location, "path": path,
                "line_sha256": hashlib.sha256(text.encode("utf-8", "surrogatepass")).hexdigest(), "note": note}

    def _base_with_authority(self, table=None):
        files = {"a.txt": "base\n", "scripts/privacy-scan.py": _scanner_bytes()}
        if table is not None:
            files["scripts/privacy-exceptions.json"] = table
        return self._repo(files)

    def _run_base_copy(self, repo, base="base-ref"):
        """Runs the scanner as the digest does: the copy taken from the base branch, not the candidate's."""
        import tempfile as _tf
        copy_dir = pathlib.Path(_tf.mkdtemp())
        copy = copy_dir / "privacy-scan.py"
        copy.write_bytes(subprocess.run(["git", "show", f"{base}:scripts/privacy-scan.py"], cwd=repo,
                                        capture_output=True, check=True).stdout)
        return subprocess.run([sys.executable, "-I", str(copy), "--base", base, "--repo", str(repo)],
                              capture_output=True, text=True, check=False)

    def test_a_base_table_exempts_its_exact_line(self):
        line = "see `this@" + REAL_DOMAIN + "` as a sample"
        repo = self._base_with_authority()
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        (repo / "docs.txt").write_text(line + "\n")
        self._git(repo, "add", "docs.txt")
        self._git(repo, "commit", "-q", "-m", "docs")
        commit = self._sha(repo)
        self._git(repo, "checkout", "-q", "base-ref")
        self._git(repo, "checkout", "-q", "-b", "main-table")
        (repo / "scripts" / "privacy-exceptions.json").write_bytes(_table(self._line_entry(repo, commit, "line", "docs.txt", line)))
        self._git(repo, "add", "scripts/privacy-exceptions.json")
        self._git(repo, "commit", "-q", "-m", "table")
        table_commit = self._sha(repo)
        self._git(repo, "checkout", "-q", "feature")
        result = self._run_base_copy_for(repo, "feature", table_commit)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def _run_base_copy_for(self, repo, branch, base_rev):
        """The base copy is read from base_rev, the table is the base's: the candidate branch is scanned against it."""
        import tempfile as _tf
        copy_dir = pathlib.Path(_tf.mkdtemp())
        copy = copy_dir / "privacy-scan.py"
        copy.write_bytes(subprocess.run(["git", "show", f"{base_rev}:scripts/privacy-scan.py"], cwd=repo,
                                        capture_output=True, check=True).stdout)
        return subprocess.run([sys.executable, "-I", str(copy), "--base", base_rev, "--repo", str(repo)],
                              capture_output=True, text=True, check=False)

    def test_a_candidate_table_cannot_exempt_its_own_line(self):
        line = "see `this@" + REAL_DOMAIN + "` as a sample"
        repo = self._base_with_authority(table=_table())
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        (repo / "docs.txt").write_text(line + "\n")
        self._git(repo, "add", "docs.txt")
        self._git(repo, "commit", "-q", "-m", "docs")
        commit = self._sha(repo)
        (repo / "scripts" / "privacy-exceptions.json").write_bytes(_table(self._line_entry(repo, commit, "line", "docs.txt", line)))
        self._git(repo, "add", "scripts/privacy-exceptions.json")
        self._git(repo, "commit", "-q", "-m", "self-authorise")
        result = self._run_base_copy(repo)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_an_exemption_is_bound_to_its_exact_line_not_to_the_literal(self):
        keep = "see `this@" + REAL_DOMAIN + "` as a sample"
        other = "also `this@" + REAL_DOMAIN + "` here"
        repo = self._base_with_authority()
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        (repo / "docs.txt").write_text(keep + "\n" + other + "\n")
        self._git(repo, "add", "docs.txt")
        self._git(repo, "commit", "-q", "-m", "docs")
        commit = self._sha(repo)
        self._git(repo, "checkout", "-q", "base-ref")
        (repo / "scripts" / "privacy-exceptions.json").write_bytes(_table(self._line_entry(repo, commit, "line", "docs.txt", keep)))
        self._git(repo, "add", "scripts/privacy-exceptions.json")
        self._git(repo, "commit", "-q", "-m", "table")
        self._git(repo, "checkout", "-q", "feature")
        # The base table exempts the first line only: the same literal on the second line is still a finding.
        result = self._run_base_copy_for(repo, "feature", "base-ref")
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertIn("line 2", result.stdout)
        self.assertNotIn("line 1 ", result.stdout)

    def test_a_bootstrap_run_uses_the_candidate_table_once_and_says_so(self):
        line = "see `this@" + REAL_DOMAIN + "` as a sample"
        repo = self._repo({"a.txt": "base\n"})
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        (repo / "docs.txt").write_text(line + "\n")
        self._git(repo, "add", "docs.txt")
        self._git(repo, "commit", "-q", "-m", "docs")
        commit = self._sha(repo)
        (repo / "scripts").mkdir(exist_ok=True)
        (repo / "scripts" / "privacy-exceptions.json").write_bytes(_table(self._line_entry(repo, commit, "line", "docs.txt", line)))
        self._git(repo, "add", "scripts/privacy-exceptions.json")
        self._git(repo, "commit", "-q", "-m", "bootstrap table")
        result = self._cli(repo)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("NOTICE bootstrap", result.stdout)

    def test_older_event_base_uses_current_main_policy_without_scanner_in_pr(self):
        repo = self._repo({"base.txt": "old base without scanner\n"})
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        fixture = "contact synthetic@" + REAL_DOMAIN
        (repo / "pr.txt").write_text(fixture + "\n")
        self._git(repo, "add", "pr.txt")
        self._git(repo, "commit", "-q", "-m", "feature fixture")
        feature = self._sha(repo)
        self._git(repo, "checkout", "-q", "-b", "main", "base-ref")
        (repo / "scripts").mkdir()
        (repo / "scripts" / "privacy-scan.py").write_bytes(_scanner_bytes())
        policy = repo / "scripts" / "privacy-exceptions.json"
        policy.write_bytes(_table(self._line_entry(repo, feature, "line", "pr.txt", fixture)))
        self._git(repo, "add", "scripts")
        self._git(repo, "commit", "-q", "-m", "trusted scanner and policy")
        self._git(repo, "checkout", "-q", "feature")
        self._git(repo, "remote", "add", "origin", str(repo))
        self.assertFalse((repo / "scripts" / "privacy-scan.py").exists())
        wrapper = ROOT / "scripts" / "check-privacy-diff.sh"
        command = ["bash", str(wrapper), str(repo), self._sha(repo, "base-ref")]
        result = subprocess.run(command, capture_output=True, text=True, check=False)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("using current main scanner", result.stdout)
        self.assertIn("OK privacy scan clean", result.stdout)
        self.assertNotIn("NOTICE bootstrap", result.stdout)

        # A conflicting table on the PR must not replace the independently loaded policy.
        (repo / "scripts").mkdir()
        (repo / "scripts" / "privacy-exceptions.json").write_text("{ invalid candidate table")
        (repo / "new.txt").write_text(fixture + "\n")
        self._git(repo, "add", "scripts", "new.txt")
        self._git(repo, "commit", "-q", "-m", "second feature fixture")
        result = subprocess.run(command, capture_output=True, text=True, check=False)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)
        self.assertIn("WARN privacy", result.stdout)
        self.assertIn("commit " + self._sha(repo)[:12] + " line 1 email", result.stdout)
        self.assertNotIn("WARN privacy " + feature[:12], result.stdout)
        self.assertIn("1 finding(s)", result.stdout)

    def test_a_table_entry_without_a_reviewed_note_fails_closed(self):
        repo = self._base_with_authority(table=_table({"commit": "a" * 40, "location": "line", "path": "x",
                                                       "line_sha256": "b" * 64, "note": ""}))
        result = self._run_base_copy(repo)
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)

    def test_a_malformed_base_table_fails_closed_rather_than_being_ignored(self):
        repo = self._base_with_authority(table=b"{not json")
        result = self._run_base_copy(repo)
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)

    def test_a_change_to_the_enforcement_files_is_reported_by_name(self):
        repo = self._base_with_authority(table=_table())
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        (repo / "scripts" / "privacy-scan.py").write_bytes(_scanner_bytes() + b"\n# edit\n")
        self._git(repo, "add", "scripts/privacy-scan.py")
        self._git(repo, "commit", "-q", "-m", "change scanner")
        result = self._run_base_copy(repo)
        self.assertIn("NOTICE enforcement files change", result.stdout)
        self.assertIn("scripts/privacy-scan.py", result.stdout)

    def test_a_message_line_can_be_exempted_only_as_a_message(self):
        line = "fix for this@" + REAL_DOMAIN
        repo = self._base_with_authority()
        self._git(repo, "checkout", "-q", "-b", "feature", "base-ref")
        (repo / "b.txt").write_text("x\n")
        self._git(repo, "add", "b.txt")
        self._git(repo, "commit", "-q", "-m", line)
        commit = self._sha(repo)
        self._git(repo, "checkout", "-q", "base-ref")
        self._git(repo, "checkout", "-q", "-b", "table", "base-ref")
        (repo / "scripts" / "privacy-exceptions.json").write_bytes(_table(self._line_entry(repo, commit, "message", "", line)))
        self._git(repo, "add", "scripts/privacy-exceptions.json")
        self._git(repo, "commit", "-q", "-m", "table")
        self._git(repo, "checkout", "-q", "feature")
        self._git(repo, "merge", "-q", "--no-edit", "table")
        result = self._run_base_copy_for(repo, "feature", "table")
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)


class ExceptionTableTests(unittest.TestCase):
    def test_entries_must_bind_a_full_commit_sha_a_line_digest_and_a_note(self):
        good = {"commit": "a" * 40, "location": "line", "path": "x", "line_sha256": "b" * 64, "note": "reviewed"}
        self.assertEqual({("a" * 40, "line", "x", "b" * 64)}, set(privacy_scan.load_exceptions(_table(good).decode())))
        for broken in [dict(good, commit="a" * 12), dict(good, location="anywhere"), dict(good, line_sha256="zz"),
                       dict(good, note=" ")]:
            with self.subTest(broken=sorted(broken)):
                with self.assertRaises(privacy_scan.ExceptionTableError):
                    privacy_scan.load_exceptions(_table(broken).decode())

    def test_an_unknown_version_fails_closed(self):
        with self.assertRaises(privacy_scan.ExceptionTableError):
            privacy_scan.load_exceptions('{"version": 2, "occurrences": []}')


if __name__ == "__main__":
    unittest.main()

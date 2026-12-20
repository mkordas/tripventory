"""Adversarial tests for scripts/privacy-scan.py.

This file is exempt from the scanner, so it may name reserved sample values. Real-looking samples are built from parts
so that no real address or booking reference appears as a literal here.
"""
import importlib.util
import pathlib
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("privacy_scan", ROOT / "scripts" / "privacy-scan.py")
privacy_scan = importlib.util.module_from_spec(spec)
spec.loader.exec_module(privacy_scan)

REAL_DOMAIN = "gm" + "ail.com"
TOKEN_BODY = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
ALLOW_TEXT = (ROOT / "scripts" / "privacy-scan-allow.txt").read_text(encoding="utf-8")
RULES = []


def kinds(text, rules=RULES):
    return [kind for kind, _ in privacy_scan.scan_line(text, rules)]


class DecodingAndLocalPartRegressionTests(unittest.TestCase):
    def test_a_quadruple_encoded_at_sign_is_still_decoded(self):
        self.assertEqual(["email"], kinds("jan%25252540" + REAL_DOMAIN))

    def test_a_non_ascii_combining_mark_stays_in_the_local_part(self):
        self.assertEqual([("email", "x\u0301jan@" + REAL_DOMAIN)],
                         privacy_scan.scan_line("x\u0301jan@" + REAL_DOMAIN, RULES))

    def test_rfc_sub_delimiters_stay_in_the_local_part(self):
        for ch in "&=?/":
            with self.subTest(ch=ch):
                self.assertEqual([("email", "jan" + ch + "u@" + REAL_DOMAIN)],
                                 privacy_scan.scan_line("jan" + ch + "u@" + REAL_DOMAIN, RULES))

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
    SAMPLE = "`?this@" + REAL_DOMAIN.replace(".", "\\.") + "\n"

    def test_every_atext_character_before_a_sample_keyword_keeps_the_address_whole(self):
        rules = privacy_scan.load_allow(self.SAMPLE)
        # A backtick before "this" is the code-span delimiter of the sample form itself (`?this@domain), not a prefix.
        for ch in self.ATEXT.replace("`", ""):
            with self.subTest(prefix=ch):
                self.assertEqual(["email"], kinds(ch + "this@" + REAL_DOMAIN, rules))

    def test_every_atext_character_around_a_real_address_is_part_of_the_local_part(self):
        for ch in self.ATEXT:
            with self.subTest(prefix=ch):
                self.assertEqual(["email"], kinds("x" + ch + "jan@" + REAL_DOMAIN))

    def test_a_sample_literal_does_not_suppress_an_arbitrary_address(self):
        rules = privacy_scan.load_allow(self.SAMPLE)
        self.assertEqual(["email"], kinds("jan@" + REAL_DOMAIN, rules))
        self.assertEqual(["email"], kinds("this@" + REAL_DOMAIN + "2", rules))
        self.assertEqual(["email"], kinds("this@" + REAL_DOMAIN + ".au", rules))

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

    def test_platform_noreply_is_allowed_through_the_allow_list(self):
        rules = privacy_scan.load_allow(ALLOW_TEXT)
        self.assertEqual([], kinds("Co-Authored-By: Claude <noreply@anthropic.com>", rules))
        self.assertEqual([], kinds("12345+user@users.noreply.github.com", rules))
        self.assertEqual(["email"], kinds("noreply@" + REAL_DOMAIN, rules))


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
        self._git(repo, "init", "-q")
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

    def _cli(self, repo, base="base-ref"):
        return subprocess.run([sys.executable, str(ROOT / "scripts" / "privacy-scan.py"),
                               "--base", base, "--repo", str(repo)],
                              capture_output=True, text=True, check=False)

    def test_a_personal_address_added_by_a_commit_is_reported_with_location(self):
        repo = self._repo({"fixture.txt": ""}, {"fixture.txt": "contact jan@" + REAL_DOMAIN + "\n"})
        findings = privacy_scan.scan_history(repo, "base-ref", RULES)
        self.assertEqual(1, len(findings))
        location, kind, _ = findings[0]
        self.assertIn("line 1", location)
        self.assertEqual("email", kind)

    def test_an_intermediate_commit_is_scanned_even_if_a_later_commit_removes_the_value(self):
        repo = self._repo({"a.txt": "base\n"}, {"a.txt": "jan@" + REAL_DOMAIN + "\n"}, {"a.txt": "clean\n"})
        self.assertEqual(["email"], [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref", RULES)])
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
        self.assertEqual(["email"], [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref", RULES)])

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
        self.assertEqual([], kinds("super@Owner.bar"))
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
        self.assertEqual(["email"], [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref", RULES)])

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
        self.assertEqual(["email"], [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref", RULES)])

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

    def test_an_invalid_allow_rule_fails_closed_without_printing_the_rule(self):
        repo = self._repo({"scripts/privacy-scan-allow.txt": "(unclosed\n"}, {"a.txt": "clean\n"})
        result = self._cli(repo)
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertNotIn("unclosed", result.stdout + result.stderr)
        self.assertNotIn("Traceback", result.stderr)

    def test_commit_messages_are_scanned(self):
        repo = self._repo({"a.txt": "base\n"}, {"__message__": "fix for jan@" + REAL_DOMAIN, "a.txt": "x\n"})
        self.assertEqual(["email"], [kind for _, kind, _ in privacy_scan.scan_history(repo, "base-ref", RULES)])

    def test_allow_rules_come_from_the_base_so_a_branch_cannot_allow_its_own_values(self):
        repo = self._repo(
            {"scripts/privacy-scan-allow.txt": "# none\n"},
            {"scripts/privacy-scan-allow.txt": ".+@.+\n", "fixture.txt": "contact jan@" + REAL_DOMAIN + "\n"},
        )
        result = self._cli(repo)
        # A branch may add only exact sample literals; a broad rule fails closed rather than allowing the value.
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_a_branch_allow_file_with_a_broad_rule_hides_nothing(self):
        # Self-allow hole: a PR that adds the allow file must not be able to allow its own personal value.
        repo = self._repo(
            {"a.txt": "base\n"},
            {"notes.txt": "contact jan@" + REAL_DOMAIN + "\n",
             "scripts/privacy-scan-allow.txt": ".+@.+\n"},
        )
        result = self._cli(repo)
        self.assertEqual(2, result.returncode, result.stdout + result.stderr)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_a_branch_may_add_an_exact_keyword_sample_literal(self):
        # The sample literal is allowed; a real-looking address in the same commit is still reported.
        repo = self._repo(
            {"a.txt": "base\n"},
            {"scripts/privacy-scan-allow.txt": "`?this@gmail\\.com\n",
             "docs.txt": "see `this@gmail.com` as a sample\n"},
        )
        self.assertEqual(0, self._cli(repo).returncode)
        repo = self._repo(
            {"a.txt": "base\n"},
            {"scripts/privacy-scan-allow.txt": "`?this@gmail\\.com\n",
             "docs.txt": "contact jan@" + REAL_DOMAIN + "\n"},
        )
        result = self._cli(repo)
        self.assertEqual(1, result.returncode, result.stdout + result.stderr)
        self.assertNotIn(REAL_DOMAIN, result.stdout + result.stderr)

    def test_an_atext_character_before_a_sample_literal_does_not_hide_a_real_address(self):
        for prefix in ["jan&", "jan?", "jan=", "jan%26", "jan/"]:
            repo = self._repo(
                {"a.txt": "base\n"},
                {"scripts/privacy-scan-allow.txt": "`?this@gmail\\.com\n",
                 "docs.txt": "contact " + prefix + "this@gmail.com\n"},
            )
            self.assertEqual(1, self._cli(repo).returncode, prefix)

    def test_a_branch_entry_that_is_not_an_exact_keyword_literal_fails_closed(self):
        for entry in ["jan@gmail\\.com\n", "`?this@.+\n", "`?this@gmail\\.(?:com|org)\n"]:
            repo = self._repo({"a.txt": "base\n"}, {"scripts/privacy-scan-allow.txt": entry})
            self.assertEqual(2, self._cli(repo).returncode, entry)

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

    def test_unresolvable_base_fails_closed(self):
        repo = self._repo({"a.txt": "base\n"}, {"a.txt": "PNR ABC123\n"})
        self.assertEqual(2, self._cli(repo, base="no-such-ref").returncode)

    def test_synthetic_fixtures_pass_the_cli(self):
        repo = self._repo({"a.txt": "base\n"}, {"a.txt": "PNR ABC123 for person@example.com\n"})
        result = self._cli(repo)
        self.assertEqual(0, result.returncode, result.stdout + result.stderr)

    def test_non_utf8_content_does_not_crash_the_scan(self):
        repo = self._repo({"a.txt": "base\n"}, {"blob.bin": b"\xff\xfe contact \x80 ABC123\n"})
        result = self._cli(repo)
        self.assertIn(result.returncode, (0, 1), result.stderr)
        self.assertNotIn("Traceback", result.stderr)


if __name__ == "__main__":
    unittest.main()

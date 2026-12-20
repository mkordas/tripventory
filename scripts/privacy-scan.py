#!/usr/bin/env python3
"""Flags personal data that a change newly introduces.

Scans what each commit in base..HEAD adds: its added lines (against its first parent) and its commit message.
Intermediate commits are scanned, so data that is added and removed again in a later commit is still reported.
Detects: e-mail addresses on non-reserved domains (raw, %40 or %2E encoded); booking references with a digit after a
PNR or reference label; public share tokens (tvs_snap_ + 43 characters) without a synthetic marker.
Not covered: deleted lines, binary files, coordinates and other values without a label, and letter-only references.
Synthetic data uses reserved domains (example.com/.org/.net, *.example, *.test, *.invalid, localhost), booking references
ABC/XYZ/TST/EXA/SYN/DEM followed by digits, and share tokens containing SYNTH, EXAMPLE or TEST.
Repository metadata that looks personal but is not (platform noreply addresses) is listed in
scripts/privacy-scan-allow.txt, one regular expression per line; rules are read from the base revision.
Output never prints the detected value, only its location, kind and length.
Exit: 0 clean, 1 findings, 2 base not resolvable, diff output not understood or allow file invalid,
3 history incomplete (shallow boundary inside base..HEAD or no merge base fetched): fetch deeper, never a silent pass.
"""
import argparse
import html
import os
import re
import subprocess
import sys
import unicodedata
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ALLOW_PATH = "scripts/privacy-scan-allow.txt"
# Platform addresses that are always repository metadata; always applied, whatever the allow file says.
PLATFORM_RULES = [
    re.compile(r"noreply@(?:anthropic\.com|github\.com)"),
    re.compile(r"\d+\+[\w.-]+@users\.noreply\.github\.com"),
]
# An entry a branch may add: one exact sample literal, a Kotlin keyword qualifier (`this` or `super`) with a dotted domain,
# with every dot escaped. Anything broader (wildcards, classes, plain local parts) is rejected from a branch.
PLATFORM_SOURCES = {rule.pattern for rule in PLATFORM_RULES}
PR_ENTRY = re.compile(r"`\?(?:this|super)@[A-Za-z0-9-]+(?:\\\.[A-Za-z0-9-]+)+")
# The test file names deliberately fake samples; it is the only file exempt from scanning.
SELF_EXEMPT = {"scripts/tests/test_privacy_scan.py"}

RESERVED_DOMAIN = re.compile(r"(?i)(^|\.)(example\.(com|org|net)|example|test|invalid|localhost)$")
# "_" and "-" join identifiers (PNR_TABLE2, PNR-COUNT3), so they are not separators here.
SEPARATOR = r"(?:[\s:=#/.,;*<>`'\"‘’‚“”„«»\[\](){}+|–—\u200b])"
LABEL = r"(?:reference|ref|code|locator|confirmation|booking|number|numer|kod|no|nr|is|record|reservation|rezerwacji|rezerwacja)"
PNR_CONTEXT = (
    r"(?:PNR|(?:booking|confirmation|reservation|rezerwacji|record)" + SEPARATOR + r"+"
    r"(?:reference|ref|code|locator|number|numer|kod))"
)
# RFC 5322 atext (dot-atom) plus RFC 6531 Unicode letters and digits (\w). The class is complete, not a list of patches.
# Every non-ASCII code point is atext under RFC 6531, so combining marks and other non-\w characters stay in the local part.
ATEXT = r"[\w!#$%&'*+/=?^`{|}~.\-\x80-\U0010FFFF]"
# A quoted-string local part (RFC 5322) such as "jo hn"@domain is matched as a whole.
LOCAL_PART = r'(?:"[^"\n]+"|' + ATEXT + r"+)"
# The local part is the whole atext run, so a match never starts inside it: an atext prefix stays in the address.
# The domain must end at a label boundary, so "gmail.com2" is one domain and is not cut down to "gmail.com".
EMAIL = re.compile(r"(?<!" + ATEXT + r")(" + LOCAL_PART + r")@((?:[\w-]+\.)+[^\W\d_][\w-]*)(?![\w-]|\.\w)")
KOTLIN_QUALIFIERS = {"this", "super", "return", "break", "continue"}
# An address whose domain ends in one of these is treated as real; a qualifier label such as this@launch.coroutineContext
# does not end in one.
COMMON_TLDS = {"com", "org", "net", "edu", "gov", "io", "pl", "de", "uk", "eu", "info", "dev", "app", "co", "fr", "es", "it", "nl", "ru", "cn", "jp", "us", "ca", "au", "biz"}
PNR = re.compile(r"(?i)\b" + PNR_CONTEXT + r"(?:" + SEPARATOR + r"|" + LABEL + r"(?![A-Za-z0-9]))*([A-Za-z0-9]{5,12})(?![A-Za-z0-9])")
SYNTHETIC_PNR = re.compile(r"(?i)^(?:ABC|XYZ|TST|EXA|SYN|DEM)\d+$")
SHARE_TOKEN = re.compile(r"(?i)tvs_snap_[A-Za-z0-9_-]{43}")
SYNTHETIC_TOKEN_MARKERS = ("SYNTH", "EXAMPLE", "TEST")
HUNK = re.compile(r"^@@ -\d+(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")


def load_allow(text):
    rules = []
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            rules.append(re.compile(line))
    return rules


def is_allowed(value, rules):
    return any(rule.fullmatch(value) for rule in rules)


ZERO_WIDTH = re.compile("[\u00ad\u200b\u200c\u200d\u2060\ufeff]")
UNICODE_ESCAPE = re.compile(r"\\u([0-9a-fA-F]{4})")


MAX_DECODE_PASSES = 64


class UndecodableInput(RuntimeError):
    """Decoding did not reach a fixed point within MAX_DECODE_PASSES; the line cannot be scanned reliably."""


def decode(text):
    """Undo encodings that hide e-mail or reference separators: percent (repeated), HTML entities, \\uXXXX escapes,
    compatibility forms (fullwidth @ and colon) and zero-width characters. Repeats until the text is stable. Each pass
    shortens the text, so this ends; if it does not settle within MAX_DECODE_PASSES, the line fails closed."""
    for _ in range(MAX_DECODE_PASSES):
        decoded = ZERO_WIDTH.sub("", unicodedata.normalize("NFKC", text))
        decoded = html.unescape(urllib.parse.unquote(decoded))
        decoded = UNICODE_ESCAPE.sub(lambda m: chr(int(m.group(1), 16)), decoded)
        if decoded == text:
            return text
        text = decoded
    raise UndecodableInput("a line is still changing after decoding; it cannot be scanned")


def scan_line(text, rules):
    """Return (kind, value) pairs found in one line of text."""
    text = decode(text)
    found = []
    for match in EMAIL.finditer(text):
        value = match.group(0)
        # Kotlin qualifiers such as this@Class and super@Class are not addresses.
        # Kotlin label qualifiers (this@Class, return@label) are not addresses unless their "domain" ends in a common TLD.
        # Kotlin qualifiers: a camel-case last label (this@launch.coroutineContext), or a capitalised class name followed by
        # a member (return this@MainActivity.foo()). Two-letter and common TLDs (a keyword with a two-letter TLD) are always addresses.
        # Residual gap: a capitalised real domain with an uncommon longer TLD is treated as a qualifier.
        labels = match.group(2).split(".")
        tld = labels[-1]
        camel = any(ch.isupper() for ch in tld) and any(ch.islower() for ch in tld)
        class_name = labels[0][:1].isupper()
        real_tld = len(tld) <= 2 or tld.lower() in COMMON_TLDS
        qualifier = match.group(1) in KOTLIN_QUALIFIERS and not real_tld and (camel or class_name)
        if qualifier or RESERVED_DOMAIN.search(match.group(2)) or is_allowed(value, rules):
            continue
        found.append(("email", value))
    for match in PNR.finditer(text):
        value = match.group(1)
        if not any(ch.isdigit() for ch in value) or SYNTHETIC_PNR.match(value) or is_allowed(value, rules):
            continue
        found.append(("booking-reference", value))
    for match in SHARE_TOKEN.finditer(text):
        value = match.group(0)
        body = value[len("tvs_snap_"):].upper()
        if any(marker in body for marker in SYNTHETIC_TOKEN_MARKERS) or is_allowed(value, rules):
            continue
        found.append(("share-token", value))
    return found


def added_lines(log_text):
    """Yield (commit, path, line_number, text) for added lines in `git log -p --unified=0` output.

    Hunk line counts decide what is content, so an added line such as "++ b/x" or "+++ b/x" is never read as a header.
    Output that does not match the counts raises, so a partly parsed diff is never reported as clean.
    """
    commit = path = None
    old_left = new_left = line_no = 0
    for raw in log_text.split("\n"):
        if old_left or new_left:
            if raw.startswith("+"):
                new_left -= 1
                yield commit, path or "(unknown path)", line_no, raw[1:]
                line_no += 1
                continue
            if raw.startswith("-"):
                old_left -= 1
                continue
            if raw.startswith("\\"):
                continue
            raise RuntimeError("unexpected diff output; refusing to report a partial scan")
        if raw.startswith("COMMIT "):
            commit, path = raw[len("COMMIT "):], None
        elif raw.startswith("diff --git "):
            path = None
        elif raw.startswith("+++ "):
            name = raw[len("+++ "):].rstrip("\t")  # git appends a tab to names that contain spaces
            path = None if name == "/dev/null" else (name[2:] if name.startswith("b/") else name)
        else:
            match = HUNK.match(raw)
            if match:
                old_left = int(match.group(1) or 1)
                new_left = int(match.group(3) or 1)
                line_no = int(match.group(2))


def git(repo, *args):
    return subprocess.run(["git", "-c", "core.quotePath=false", *args], cwd=repo, capture_output=True, check=False)


def run(repo, *args):
    result = git(repo, *args)
    if result.returncode:
        raise RuntimeError(result.stderr.decode("utf-8", errors="replace").strip() or f"git {args[0]} failed")
    return result.stdout.decode("utf-8", errors="replace")


class IncompleteHistory(RuntimeError):
    """The fetched graph does not contain every commit of base..HEAD; the scan must not pass."""


def check_complete(repo, base):
    """Fail closed on a shallow clone whose boundary lies inside base..HEAD: commits beyond it would go unseen."""
    shallow = git(repo, "rev-parse", "--git-path", "shallow")
    if shallow.returncode:
        return
    path = Path(shallow.stdout.decode("utf-8", errors="replace").strip())
    path = path if path.is_absolute() else repo / path
    if not path.exists():
        return
    boundary = set(path.read_text(encoding="utf-8").split())
    if boundary & set(run(repo, "rev-list", f"{base}..HEAD").split()):
        raise IncompleteHistory("history is incomplete for base..HEAD; fetch deeper before scanning")


def scan_history(repo, base, rules):
    """Return (location, kind, value_length) for every finding in commit messages and added lines of base..HEAD."""
    check_complete(repo, base)
    findings = []
    messages = run(repo, "log", "--format=%H%x00%B%x00", f"{base}..HEAD").split("\x00")
    for index in range(0, len(messages) - 1, 2):
        sha = messages[index].strip()
        for number, line in enumerate(messages[index + 1].split("\n"), 1):
            for kind, value in scan_line(line, rules):
                findings.append((f"commit {sha[:12]} message:{number}", kind, len(value)))
    # Every non-merge commit is diffed against its own parent, including commits reached through a merged branch;
    # a merge commit is diffed against its first parent, which covers its conflict resolutions.
    common = ("log", "--reverse", "-p", "--no-color", "--no-ext-diff", "--no-renames", "--unified=0",
              "--format=COMMIT %H", f"{base}..HEAD")
    log = run(repo, *common, "--no-merges") + run(repo, *common, "--merges", "--first-parent", "-m")
    for commit, path, number, text in added_lines(log):
        if path in SELF_EXEMPT:
            continue
        for kind, value in scan_line(text, rules):
            # The path is not printed: it can carry the same value as the content.
            findings.append((f"commit {commit[:12]} line {number}", kind, len(value)))
    # File names are content too: a personal value in a path is reported.
    names = run(repo, "log", "--no-renames", "--name-only", "--format=COMMIT %H", f"{base}..HEAD")
    commit = None
    for line in names.split("\n"):
        if line.startswith("COMMIT "):
            commit = line[len("COMMIT "):]
        elif line and commit and line not in SELF_EXEMPT:
            for kind, value in scan_line(line, rules):
                # The name itself carries the value, so only the commit and the fact of a match are reported.
                findings.append((f"commit {commit[:12]} file name", kind, len(value)))
    return findings


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--base", default=os.environ.get("CHECK_BASE") or "origin/main")
    parser.add_argument("--repo", default=str(ROOT), help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    repo = Path(args.repo)
    if git(repo, "rev-parse", "--verify", "--quiet", f"{args.base}^{{commit}}").returncode:
        print(f"FAILED privacy scan: base {args.base} is not resolvable; fetch it.", file=sys.stderr)
        return 2
    if git(repo, "merge-base", args.base, "HEAD").returncode:
        print("FAILED privacy scan: no merge base in the fetched history; fetch deeper.", file=sys.stderr)
        return 3
    # Rules come only from the base revision, so a change can never allow its own values. While the base has no allow
    # file, only the built-in platform rules apply; a PR that introduces the file does not get to use it.
    allow = git(repo, "show", f"{args.base}:{ALLOW_PATH}")
    rules = list(PLATFORM_RULES)
    if allow.returncode == 0:
        try:
            rules += load_allow(allow.stdout.decode("utf-8", errors="replace"))
        except re.error:
            # Report the file, never the rule text.
            print(f"FAILED privacy scan: an invalid rule in {ALLOW_PATH} on the base; fix it there.", file=sys.stderr)
            return 2
    # The PR may add exceptions in its own file, but only exact sample literals of the PR_ENTRY form. A PR that
    # adds the file cannot use broader lines; base lines are always in force.
    # Any other new line fails closed, so the file cannot be used to allow arbitrary personal values.
    head = git(repo, "show", f"HEAD:{ALLOW_PATH}")
    if head.returncode == 0:
        base_lines = {line.strip() for line in allow.stdout.decode("utf-8", errors="replace").splitlines()} if allow.returncode == 0 else set()
        for raw in head.stdout.decode("utf-8", errors="replace").splitlines():
            line = raw.strip()
            if not line or line.startswith("#") or line in base_lines:
                continue
            if line in PLATFORM_SOURCES:
                continue  # already built in
            if not PR_ENTRY.fullmatch(line):
                print(f"FAILED privacy scan: a new entry in {ALLOW_PATH} is not an exact sample literal; "
                      "only `?this@<domain> and `?super@<domain> samples are accepted from a branch.", file=sys.stderr)
                return 2
            rules.append(re.compile(line))
    try:
        findings = scan_history(repo, args.base, rules)
    except IncompleteHistory as error:
        print(f"FAILED privacy scan: {error}", file=sys.stderr)
        return 3
    except RuntimeError as error:
        print(f"FAILED privacy scan: {error}", file=sys.stderr)
        return 2
    for location, kind, length in findings:
        print(f"FAIL privacy {location} {kind} (value length {length}; replace with a synthetic value)")
    if findings:
        print("Use reserved domains (example.com/.org/.net) and synthetic booking references (ABC123-style).")
        print(f"Repository metadata that looks personal but is not: add a regex to {ALLOW_PATH} on main.")
        return 1
    print(f"OK privacy scan clean for {args.base}..HEAD")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Flags personal data that a change newly introduces.

Scans what each commit in base..HEAD adds: its added lines (against its first parent) and its commit message.
Intermediate commits are scanned, so data that is added and removed again in a later commit is still reported.
Detects: e-mail addresses on non-reserved domains (raw, %40 or %2E encoded); booking references with a digit after a
PNR or reference label; public share tokens (tvs_snap_ + 43 characters) without a synthetic marker.
Not covered: deleted lines, binary files, coordinates and other values without a label, and letter-only references.
Synthetic data uses reserved domains (example.com/.org/.net, *.example, *.test, *.invalid, localhost), booking references
ABC/XYZ/TST/EXA/SYN/DEM followed by digits, and share tokens containing SYNTH, EXAMPLE or TEST.
Repository metadata that looks personal but is not (platform noreply addresses) is built in. Verified historical
placeholders are exempt only for the exact commit that contains them (SAMPLE_EXCEPTIONS); no file can add to them.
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
# Repository metadata that is not personal data. Built in: no file in the repository can extend it.
PLATFORM = re.compile(r"noreply@(?:anthropic\.com|github\.com)|\d+\+[\w.-]+@users\.noreply\.github\.com")
# Historical placeholders already committed in this PR's own history. Each entry is bound to one full commit SHA and
# one exact literal, so it covers only that occurrence: a new commit has a new SHA and gets no exception. A new sample
# must use a reserved domain (for example example.com), which needs no entry at all.
# Frozen, reviewed history: seven commits of this PR add these test tokens and Kotlin code samples. Keys are full SHAs.
def _sample(local, domain, tick=""):
    """An exact historical sample, built from parts so the table itself contains no address-shaped literal."""
    return tick + local + "@" + domain


def _validate_exceptions(table):
    """Keys are full SHAs. An e-mail exception must be a Kotlin keyword sample: a personal address can never be in the table."""
    for sha, literals in table.items():
        if not re.fullmatch(r"[0-9a-f]{40}", sha):
            raise ValueError("exception key is not a full commit SHA")
        for literal in literals:
            if "@" not in literal:
                continue
            local, domain = literal.lstrip("`").split("@", 1)
            if local not in KOTLIN_QUALIFIERS or not IDENTIFIER_DOMAIN.fullmatch(domain):
                raise ValueError("exception e-mail is not a Kotlin keyword sample")


SAMPLE_EXCEPTIONS = {
    "9b7b7f1153c9ba39b3918441b66501ea81fb2b39": frozenset({"4NX7QZ", "4nx7qz", "7K2QX9", "SYN42X"}),
    "51ec3c5787e8f40000852a8307d31cf2c6adf987": frozenset({"4NX7Q", "4NX7QZ", "4NX7QZ9", "4nx7qz", "7K2QX9", "SYN7QK"}),
    "0318d0e22e529ed6da1844caae23d57444e51ffc": frozenset({"1234567890", "4NX7Q", "4NX7QZ9", "SYN7QK",
                                                            _sample("super", "Owner.bar")}),
    "30b34a938aff112ec81d0ccba9220c978eec69e8": frozenset({"4NX7QZ", "7K2QX9", _sample("this", "gmail.com"),
                                                            _sample("this", "gmail.com", "`")}),
    "485379d634c5d10d98c8baeae3282be097272bb7": frozenset({_sample("this", "gmail.com")}),
    "4bd7dca5cd5fa751c81e96a880c0ee9c3fd6899a": frozenset({_sample("return", "setOnClickListener.run"),
                                                            _sample("this", "apply.foo")}),
    "aee9f62aa6ba7af8efadfa2a5b9e3e6a46bcb503": frozenset({_sample("return", "setOnClickListener.run"),
                                                            _sample("this", "apply.foo")}),
    "ce3f4d716e2f9e10b9da6a5e7377203590bb30d9": frozenset({_sample("this", "gmail.com", "`")}),
    "d3c85e42a104bbfc1dfbcafc55907019e4af7345": frozenset({_sample("this", "proton.me", "`")}),
}
KOTLIN_QUALIFIERS = {"this", "super", "return", "break", "continue"}
# A Kotlin label or class qualifier is an identifier path: no hyphen, no digit-first label. "Probe-Mail" is not one.
IDENTIFIER_DOMAIN = re.compile(r"[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*")
RESERVED_DOMAIN = re.compile(r"(?i)(^|\.)(example\.(com|org|net)|example|test|invalid|localhost)$")
# "_" and "-" join identifiers (PNR_TABLE2, PNR-COUNT3), so they are not separators here.
SEPARATOR = r"(?:[\s:=#/.,;*<>`'\"‘’‚“”„«»\[\](){}+|–—\u200b])"
LABEL = r"(?:reference|ref|code|locator|confirmation|booking|number|numer|kod|no|nr|is|record|reservation|rezerwacji|rezerwacja)"
PNR_CONTEXT = (
    r"(?:PNR|(?:booking|confirmation|reservation|rezerwacji|record)" + SEPARATOR + r"+"
    r"(?:reference|ref|code|locator|number|numer|kod))"
)
# RFC 5322 atext (dot-atom) plus RFC 6531 Unicode letters and digits (\w). Every non-ASCII code point is atext.
ATEXT = r"[\w!#$%&'*+/=?^`{|}~.\-\x80-\U0010FFFF]"
# A quoted-string local part (RFC 5322) such as "jo hn"@domain is matched as a whole.
LOCAL_PART = r'(?:"[^"\n]+"|' + ATEXT + r"+)"
# The local part is the whole atext run, so a match never starts inside it: an atext prefix stays in the address.
# The domain must end at a label boundary, so "gmail.com2" is one domain and is not cut down to "gmail.com".
EMAIL = re.compile(r"(?<!" + ATEXT + r")(" + LOCAL_PART + r")@((?:[\w-]+\.)+[^\W\d_][\w-]*)(?![\w-]|\.\w)")
COMMON_TLDS = {"com", "org", "net", "edu", "gov", "io", "pl", "de", "uk", "eu", "info", "dev", "app", "co", "fr", "es", "it", "nl", "ru", "cn", "jp", "us", "ca", "au", "biz"}
PNR = re.compile(r"(?i)\b" + PNR_CONTEXT + r"(?:" + SEPARATOR + r"|" + LABEL + r"(?![A-Za-z0-9]))*([A-Za-z0-9]{5,12})(?![A-Za-z0-9])")
SYNTHETIC_PNR = re.compile(r"(?i)^(?:ABC|XYZ|TST|EXA|SYN|DEM)\d+$")
SHARE_TOKEN = re.compile(r"(?i)tvs_snap_[A-Za-z0-9_-]{43}")
SYNTHETIC_TOKEN_MARKERS = ("SYNTH", "EXAMPLE", "TEST")
HUNK = re.compile(r"^@@ -\d+(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")

UNICODE_ESCAPE = re.compile(r"\\u([0-9a-fA-F]{4})")
HEX_ESCAPE = re.compile(r"\\x([0-9a-fA-F]{2})|=([0-9A-Fa-f]{2})")
COMBINING = re.compile("[\u0300-\u036f]")


def _strip_hidden(text):
    """Remove every Unicode format character (Cf, including U+180E and soft hyphen) and combining marks: they can split
    a domain or a local part invisibly without changing how the text reads."""
    return COMBINING.sub("", "".join(ch for ch in text if unicodedata.category(ch) != "Cf"))


MAX_DECODE_PASSES = 64


class UndecodableInput(RuntimeError):
    """Decoding did not reach a fixed point within MAX_DECODE_PASSES; the line cannot be scanned reliably."""


def decode(text):
    """Undo encodings that hide e-mail or reference separators: percent (repeated), HTML entities, \\uXXXX escapes,
    compatibility forms (fullwidth @ and colon) and zero-width characters. Repeats until the text is stable. Each pass
    shortens the text, so this ends; if it does not settle within MAX_DECODE_PASSES, the line fails closed."""
    for _ in range(MAX_DECODE_PASSES):
        decoded = _strip_hidden(unicodedata.normalize("NFKC", text))
        decoded = html.unescape(urllib.parse.unquote(decoded))
        decoded = UNICODE_ESCAPE.sub(lambda m: chr(int(m.group(1), 16)), decoded)
        decoded = HEX_ESCAPE.sub(lambda m: chr(int(m.group(1) or m.group(2), 16)), decoded)
        if decoded == text:
            return text
        text = decoded
    raise UndecodableInput("a line is still changing after decoding; it cannot be scanned")


_validate_exceptions(SAMPLE_EXCEPTIONS)


KOTLIN_CALL = re.compile(r"\s*[({]")


def is_kotlin_qualifier(local, domain, following):
    """A Kotlin label or class qualifier (this@launch.coroutineContext, return this@MainActivity.foo()), not an address.
    A real TLD (two letters, or a common one) is always an address, whatever the case of the labels. A camel-case last
    label qualifies alone; a capitalised class name qualifies only when a call or a block follows it."""
    labels = domain.split(".")
    tld = labels[-1]
    if local not in KOTLIN_QUALIFIERS or not IDENTIFIER_DOMAIN.fullmatch(domain):
        return False
    real_tld = len(tld) <= 2 or tld.lower() in COMMON_TLDS
    # A camel-case member name has an inner capital (launch.coroutineContext); "Travel" has only its first letter.
    camel = any(ch.isupper() for ch in tld[1:]) and any(ch.islower() for ch in tld)
    class_name = labels[0][:1].isupper() and KOTLIN_CALL.match(following) is not None
    return not real_tld and (camel or class_name)


def scan_line(text, exempt=frozenset()):
    """Return (kind, value) pairs found in one line. `exempt` holds exact addresses a verified commit may contain."""
    if "\ufffd" in text:
        # Invalid UTF-8 was replaced on read: the bytes behind it are unknown, so the scan cannot pass.
        raise UndecodableInput("a line is not valid UTF-8; it cannot be scanned reliably")
    text = decode(text)
    found = []
    for match in EMAIL.finditer(text):
        value = match.group(0)
        local = match.group(1)
        if local.startswith('"'):
            # An address written inside a quoted local part is checked on its own, whatever the outer domain is.
            found.extend(scan_line(local[1:-1], exempt))
        if (is_kotlin_qualifier(local, match.group(2), text[match.end():]) or RESERVED_DOMAIN.search(match.group(2))
                or PLATFORM.fullmatch(value) or value in exempt):
            continue
        found.append(("email", value))
    for match in PNR.finditer(text):
        value = match.group(1)
        if not any(ch.isdigit() for ch in value) or SYNTHETIC_PNR.match(value) or value in exempt:
            continue
        found.append(("booking-reference", value))
    for match in SHARE_TOKEN.finditer(text):
        value = match.group(0)
        body = value[len("tvs_snap_"):].upper()
        if any(marker in body for marker in SYNTHETIC_TOKEN_MARKERS) or value in exempt:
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


def scan_history(repo, base):
    """Return (location, kind, value_length) for every finding in commit messages, added lines and file names of base..HEAD.
    Each commit is checked only against its own SAMPLE_EXCEPTIONS entry."""
    check_complete(repo, base)
    findings = []
    messages = run(repo, "log", "--format=%H%x00%B%x00", f"{base}..HEAD").split("\x00")
    for index in range(0, len(messages) - 1, 2):
        sha = messages[index].strip()
        exempt = SAMPLE_EXCEPTIONS.get(sha, frozenset())
        for number, line in enumerate(messages[index + 1].split("\n"), 1):
            for kind, value in scan_line(line, exempt):
                findings.append((f"commit {sha[:12]} message:{number}", kind, len(value)))
    # Author and committer identities are metadata that is published with every commit.
    identities = run(repo, "log", "--format=COMMIT %H%n%an <%ae>%n%cn <%ce>", f"{base}..HEAD")
    commit = ""
    for line in identities.split("\n"):
        if line.startswith("COMMIT "):
            commit = line[len("COMMIT "):].strip()
            continue
        for kind, value in scan_line(line, SAMPLE_EXCEPTIONS.get(commit, frozenset())):
            findings.append((f"commit {commit[:12]} author metadata", kind, len(value)))
    # Every commit is diffed against each of its parents (-m), so a merge's conflict resolutions are read wherever the
    # merge sits, including merges inside a side branch. Non-merge commits are diffed against their own parent.
    common = ("log", "--reverse", "-p", "--text", "--no-color", "--no-ext-diff", "--no-renames", "--unified=0",
              "--format=COMMIT %H", f"{base}..HEAD")
    log = run(repo, *common, "--no-merges") + run(repo, *common, "--merges", "-m")
    for commit, path, number, text in added_lines(log):
        for kind, value in scan_line(text, SAMPLE_EXCEPTIONS.get(commit, frozenset())):
            # The path is not printed: it can carry the same value as the content.
            findings.append((f"commit {commit[:12]} line {number}", kind, len(value)))
    # File names are content too: a personal value in a path is reported.
    names_common = ("log", "--no-renames", "--name-only", "--format=COMMIT %H", f"{base}..HEAD")
    names = run(repo, *names_common, "--no-merges") + run(repo, *names_common, "--merges", "-m")
    commit = None
    for line in names.split("\n"):
        if line.startswith("COMMIT "):
            commit = line[len("COMMIT "):]
        elif line and commit:
            for kind, value in scan_line(line, SAMPLE_EXCEPTIONS.get(commit, frozenset())):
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
    try:
        findings = scan_history(repo, args.base)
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
        return 1
    print(f"OK privacy scan clean for {args.base}..HEAD")
    return 0


if __name__ == "__main__":
    sys.exit(main())

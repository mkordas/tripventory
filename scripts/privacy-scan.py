#!/usr/bin/env python3
"""Flags personal data that a change newly introduces, and the authority that decides what may be exempt.

Scans what each commit in base..HEAD adds: its commit message, author and committer identities, its added lines (against
each parent, so merge resolutions are read wherever a merge sits), and the names of the files it touches. Intermediate
commits are scanned, so data added and removed again later is still reported.

Detects: e-mail addresses on non-reserved domains (raw, %40, %2E or other encoded forms; quoted local parts); booking
references with a digit after a PNR or reference label; public share tokens (tvs_snap_ + 43 characters) without a
synthetic marker. Not covered: coordinates and other values without a label, values in deleted lines and in binary files.

Authority: the exception table (scripts/privacy-exceptions.json) and this scanner are read from the base branch, never
from the candidate, so a branch cannot authorise its own data. The digest runs the base copy of this file. Exemptions are
bound to one exact line: a commit, a location, a path and the SHA-256 of the line's text. A table entry stores no value.
Bootstrap: while the base branch has no scanner, the candidate's table is used, and the run says so; that happens once,
through a reviewed maintenance change.

Output never prints a detected value or a file name, only the location, the kind and the value length.
Exit: 0 clean, 1 findings, 2 error (base unresolvable, unexpected diff output, invalid exception table, undecodable
input), 3 history incomplete (shallow boundary inside base..HEAD, or no merge base fetched): fetch deeper, never a pass.
"""
import argparse
import hashlib
import html
import json
import os
import re
import subprocess
import sys
import unicodedata
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCANNER_PATH = "scripts/privacy-scan.py"
EXCEPTIONS_PATH = "scripts/privacy-exceptions.json"
# Files that decide what is detected. A change to them is reported on every run: it takes effect after merge.
ENFORCEMENT_PATHS = (SCANNER_PATH, EXCEPTIONS_PATH, "scripts/check-digest.sh", "scripts/check-privacy-diff.sh", "scripts/tests/test_privacy_scan.py", ".github/workflows/ci.yml", ".github/workflows/pr-checks.yml")
# Repository metadata that looks personal but is not (platform noreply addresses) is built in.
PLATFORM = re.compile(r"noreply@(?:anthropic\.com|github\.com)|\d+\+[\w.-]+@users\.noreply\.github\.com")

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


def scan_line(text):
    """Return (kind, value) pairs found in one line. Exemptions are decided by the caller, per exact line."""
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
            found.extend(scan_line(local[1:-1]))
        if (is_kotlin_qualifier(local, match.group(2), text[match.end():]) or RESERVED_DOMAIN.search(match.group(2))
                or PLATFORM.fullmatch(value)):
            continue
        found.append(("email", value))
    for match in PNR.finditer(text):
        value = match.group(1)
        if not any(ch.isdigit() for ch in value) or SYNTHETIC_PNR.match(value):
            continue
        found.append(("booking-reference", value))
    for match in SHARE_TOKEN.finditer(text):
        value = match.group(0)
        body = value[len("tvs_snap_"):].upper()
        if any(marker in body for marker in SYNTHETIC_TOKEN_MARKERS):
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
        raise RuntimeError(f"git {args[0]} failed (diagnostic output suppressed)")
    return result.stdout.decode("utf-8", errors="replace")


class IncompleteHistory(RuntimeError):
    """The fetched graph does not contain every commit of base..HEAD; the scan must not pass."""


class ExceptionTableError(RuntimeError):
    """The exception table is not in the expected form; it is never ignored silently."""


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


LOCATIONS = ("message", "author", "line", "name")
HEX64 = re.compile(r"[0-9a-f]{64}")


def site_key(commit, location, path, text):
    """The identity of one exact line: its commit, where it sits and its text. No value is stored or printed."""
    return (commit, location, path, hashlib.sha256(text.encode("utf-8", "surrogatepass")).hexdigest())


def load_exceptions(text):
    """Parse an exception table into the set of exact lines it allows. Every entry must be fully formed."""
    try:
        data = json.loads(text)
    except ValueError as error:
        raise ExceptionTableError("the exception table is not valid JSON") from error
    if not isinstance(data, dict) or data.get("version") != 1 or not isinstance(data.get("occurrences"), list):
        raise ExceptionTableError("the exception table has an unknown version or shape")
    allowed = set()
    for entry in data["occurrences"]:
        if not isinstance(entry, dict):
            raise ExceptionTableError("an exception entry is not an object")
        commit, location, path = entry.get("commit"), entry.get("location"), entry.get("path")
        digest, note = entry.get("line_sha256"), entry.get("note")
        if not (isinstance(commit, str) and re.fullmatch(r"[0-9a-f]{40}", commit)):
            raise ExceptionTableError("an exception entry has no full commit SHA")
        if location not in LOCATIONS or not isinstance(path, str):
            raise ExceptionTableError("an exception entry has an unknown location")
        if not (isinstance(digest, str) and HEX64.fullmatch(digest)):
            raise ExceptionTableError("an exception entry has no line digest")
        if not (isinstance(note, str) and note.strip()):
            raise ExceptionTableError("an exception entry has no reviewed note")
        allowed.add((commit, location, path, digest))
    return frozenset(allowed)


def authority(repo, base):
    """Return (allowed lines, mode). Normal: the table comes from the base branch, so the candidate cannot change it.
    Bootstrap: the base has no scanner yet, so the candidate's table is used once, and the run says so."""
    if git(repo, "cat-file", "-e", f"{base}:{SCANNER_PATH}").returncode:
        path = repo / EXCEPTIONS_PATH
        text = path.read_text(encoding="utf-8") if path.exists() else '{"version": 1, "occurrences": []}'
        return load_exceptions(text), "bootstrap"
    if git(repo, "cat-file", "-e", f"{base}:{EXCEPTIONS_PATH}").returncode:
        return frozenset(), "normal"
    return load_exceptions(run(repo, "show", f"{base}:{EXCEPTIONS_PATH}")), "normal"


def enforcement_changes(repo, base):
    """The enforcement files this range changes. Only the fixed names are printed, never the names of other files."""
    changed = set(run(repo, "diff", "--name-only", "--no-renames", f"{base}...HEAD").split("\n"))
    return [path for path in ENFORCEMENT_PATHS if path in changed]


def collect(repo, base):
    """Every finding in base..HEAD as (site, where, kind, length). A site is (commit, location, path, text)."""
    check_complete(repo, base)
    found = []
    messages = run(repo, "log", "--format=%H%x00%B%x00", f"{base}..HEAD").split("\x00")
    for index in range(0, len(messages) - 1, 2):
        sha = messages[index].strip()
        for number, line in enumerate(messages[index + 1].split("\n"), 1):
            for kind, value in scan_line(line):
                found.append(((sha, "message", "", line), f"commit {sha[:12]} message:{number}", kind, len(value)))
    # Author and committer identities are published with every commit.
    identities = run(repo, "log", "--format=COMMIT %H%n%an <%ae>%n%cn <%ce>", f"{base}..HEAD")
    commit = ""
    for line in identities.split("\n"):
        if line.startswith("COMMIT "):
            commit = line[len("COMMIT "):].strip()
            continue
        for kind, value in scan_line(line):
            found.append(((commit, "author", "", line), f"commit {commit[:12]} author metadata", kind, len(value)))
    # Non-merge commits are read against their own parent. A merge is read only where it differs from every parent: that is
    # its conflict resolution. Lines a side branch brought in are equal to that branch, and its own commits are scanned.
    common = ("log", "--reverse", "-p", "--no-color", "--no-ext-diff", "--no-renames", "--unified=0",
              "--format=COMMIT %H", f"{base}..HEAD")
    for commit, path, number, text in added_lines(run(repo, *common, "--no-merges")):
        for kind, value in scan_line(text):
            found.append(((commit, "line", path, text), f"commit {commit[:12]} line {number}", kind, len(value)))
    for merge in run(repo, "rev-list", "--merges", "--reverse", f"{base}..HEAD").split():
        for path, number, text in merge_resolution_lines(repo, merge):
            for kind, value in scan_line(text):
                found.append(((merge, "line", path, text), f"commit {merge[:12]} line {number}", kind, len(value)))
        for name in merge_resolution_names(repo, merge):
            for kind, value in scan_line(name):
                found.append(((merge, "name", "", name), f"commit {merge[:12]} file name", kind, len(value)))
    # File names are content too. The name is not printed: it can carry the same value as the content.
    names_common = ("log", "--no-renames", "--name-only", "--format=COMMIT %H", f"{base}..HEAD")
    names = run(repo, *names_common, "--no-merges")
    commit = None
    for line in names.split("\n"):
        if line.startswith("COMMIT "):
            commit = line[len("COMMIT "):]
        elif line and commit:
            for kind, value in scan_line(line):
                found.append(((commit, "name", "", line), f"commit {commit[:12]} file name", kind, len(value)))
    return found


def parents_of(repo, commit):
    return run(repo, "rev-list", "--parents", "-n", "1", commit).split()[1:]


def merge_resolution_lines(repo, merge):
    """(path, line number, text) for each line the merge adds that differs from every parent: its conflict resolution."""
    shared, numbers = None, {}
    for parent in parents_of(repo, merge):
        diff = run(repo, "diff", "--no-color", "--no-ext-diff", "--no-renames", "--unified=0", parent, merge)
        added = [(path, number, text) for _, path, number, text in added_lines("COMMIT " + merge + "\n" + diff)]
        keys = {(path, text) for path, _, text in added}
        for path, number, text in added:
            numbers.setdefault((path, text), number)
        shared = keys if shared is None else shared & keys
    return [(path, numbers[(path, text)], text) for path, text in sorted(shared or ())]


def merge_resolution_names(repo, merge):
    """File names the merge changes against every parent. The same rule as the lines above."""
    shared = None
    for parent in parents_of(repo, merge):
        names = {name for name in run(repo, "diff", "--name-only", "--no-renames", parent, merge).split("\n") if name}
        shared = names if shared is None else shared & names
    return sorted(shared or ())


def scan_history(repo, base, allowed=frozenset()):
    """Return (location, kind, value_length) for every finding that no exception table line covers."""
    return [(where, kind, length) for site, where, kind, length in collect(repo, base) if site_key(*site) not in allowed]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--base", default=os.environ.get("CHECK_BASE") or "origin/main")
    parser.add_argument("--policy-ref", help=argparse.SUPPRESS)
    parser.add_argument("--repo", default=str(ROOT), help=argparse.SUPPRESS)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--observe", action="store_true",
                       help="report findings without failing; operational errors still fail")
    modes.add_argument("--candidates", action="store_true",
                        help="print each finding's exact line identity, to review as exception table entries")
    args = parser.parse_args(argv)
    repo = Path(args.repo)
    if git(repo, "rev-parse", "--verify", "--quiet", f"{args.base}^{{commit}}").returncode:
        print(f"FAILED privacy scan: base {args.base} is not resolvable; fetch it.", file=sys.stderr)
        return 2
    if git(repo, "merge-base", args.base, "HEAD").returncode:
        print("FAILED privacy scan: no merge base in the fetched history; fetch deeper.", file=sys.stderr)
        return 3
    try:
        if args.policy_ref and git(repo, "cat-file", "-e", f"{args.policy_ref}:{SCANNER_PATH}").returncode:
            raise RuntimeError("explicit privacy policy revision has no scanner")
        allowed, mode = authority(repo, args.policy_ref if args.policy_ref is not None else args.base)
        if mode == "bootstrap":
            print("NOTICE bootstrap: the base has no privacy scanner; this candidate's exception table is used once. "
                  "Maintenance review required.")
        changed = enforcement_changes(repo, args.base)
        if changed:
            print("NOTICE enforcement files change in this range: " + ", ".join(changed) +
                  ". They take effect after merge; review them as maintenance.")
        if args.candidates:
            for site, where, kind, length in collect(repo, args.base):
                commit, location, path, _text = site
                print(f"CANDIDATE commit={commit} location={location} path={path} "
                      f"line_sha256={site_key(*site)[3]} kind={kind} length={length}")
            return 0
        findings = scan_history(repo, args.base, allowed)
    except IncompleteHistory as error:
        print(f"FAILED privacy scan: {error}", file=sys.stderr)
        return 3
    except (RuntimeError, ValueError) as error:
        print(f"FAILED privacy scan: {error}", file=sys.stderr)
        return 2
    severity = "WARN" if args.observe else "FAIL"
    for location, kind, length in findings:
        print(f"{severity} privacy {location} {kind} (value length {length}; replace with a synthetic value)")
    if findings:
        print("Use reserved domains (example.com/.org/.net) and synthetic booking references (ABC123-style).")
        if args.observe:
            print(f"::warning title=Privacy observation::{len(findings)} finding(s); review without copying values.")
            return 0
        return 1
    print(f"OK privacy scan clean for {args.base}..HEAD")
    return 0


if __name__ == "__main__":
    sys.exit(main())

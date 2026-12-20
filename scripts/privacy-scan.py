#!/usr/bin/env python3
"""Flags personal data that a change newly introduces (added diff lines only).

Detects, in added lines of `base...HEAD`:
- e-mail addresses on non-reserved domains, including percent-encoded "@" (%40);
- PNR booking references that contain a digit and are not synthetic;
- public share tokens (tvs_snap_ + 43 characters) that are not marked synthetic.

Synthetic data uses reserved domains (example.com/.org/.net, *.example, *.test, *.invalid, localhost),
booking references starting with ABC, XYZ, TST, EXA, SYN or DEM, and share tokens containing SYNTH, EXAMPLE or TEST.
Repository metadata that looks personal but is not (platform noreply addresses) is listed in
scripts/privacy-scan-allow.txt, one regular expression per line, matched against the whole value.

Output never prints the detected value, only its kind, location and length. Exit: 0 clean, 1 findings, 2 base not resolvable.
"""
import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ALLOW_FILE = ROOT / "scripts" / "privacy-scan-allow.txt"
# The scanner and its tests contain deliberate sample values; they are exempt from scanning.
SELF_EXEMPT = {"scripts/privacy-scan.py", "scripts/privacy-scan-allow.txt", "scripts/tests/test_privacy_scan.py"}

RESERVED_DOMAIN = re.compile(r"(?i)(^|\.)(example\.(com|org|net)|example|test|invalid|localhost)$")
SEPARATOR = r"(?:[\s:=#/.'\"\[\](){}_+|«»„“”‘’-]|%(?:20|3[ad]|5[bd]|22|27|2b|5f))"
EMAIL = re.compile(r"(?<![\w.%+-])([\w.%+'!#$*^`{|}~-]+)(?:@|%40)((?:[\w-]+\.)+[A-Za-z]{2,})")
PNR = re.compile(
    r"(?i)\bPNR" + SEPARATOR + r"*"
    r"(?:(?:reference|ref|code|locator|confirmation|booking|number|numer|kod|no|nr|is)(?![A-Za-z0-9])"
    + SEPARATOR + r"*)?"
    r"([A-Za-z0-9]{6})(?![A-Za-z0-9])"
)
SYNTHETIC_PNR = re.compile(r"(?i)^(ABC|XYZ|TST|EXA|SYN|DEM)[A-Z0-9]{3}$")
SHARE_TOKEN = re.compile(r"tvs_snap_[A-Za-z0-9_-]{43}")
SYNTHETIC_TOKEN_MARKERS = ("SYNTH", "EXAMPLE", "TEST")


def load_allow(path=ALLOW_FILE):
    if not path.exists():
        return []
    rules = []
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            rules.append(re.compile(line))
    return rules


def is_allowed(value, rules):
    return any(rule.fullmatch(value) for rule in rules)


def scan_line(text, rules):
    """Return (kind, value) pairs found in one added line."""
    found = []
    for match in EMAIL.finditer(text):
        value = match.group(0)
        domain = match.group(2)
        if RESERVED_DOMAIN.search(domain) or is_allowed(value, rules):
            continue
        found.append(("email", value))
    for match in PNR.finditer(text):
        value = match.group(1)
        if not any(ch.isdigit() for ch in value) or SYNTHETIC_PNR.match(value) or is_allowed(value, rules):
            continue
        found.append(("booking-reference", value))
    for match in SHARE_TOKEN.finditer(text):
        value = match.group(0)
        body = value[len("tvs_snap_"):]
        if any(marker in body for marker in SYNTHETIC_TOKEN_MARKERS) or is_allowed(value, rules):
            continue
        found.append(("share-token", value))
    return found


def added_lines(diff_text):
    """Yield (path, line_number, text) for every added line in a unified diff with zero context."""
    path = None
    new_line = 0
    for raw in diff_text.splitlines():
        if raw.startswith("+++ "):
            path = raw[6:] if raw.startswith("+++ b/") else None
        elif raw.startswith("@@"):
            new_line = int(raw.split("+", 1)[1].split(" ", 1)[0].split(",")[0])
        elif raw.startswith("+") and path is not None:
            yield path, new_line, raw[1:]
            new_line += 1


def git(*args, repo=ROOT):
    return subprocess.run(["git", *args], cwd=repo, capture_output=True, text=True, check=False)


def scan_range(base, head="HEAD", rules=None, repo=ROOT):
    rules = load_allow() if rules is None else rules
    diff = git("diff", "--unified=0", "--no-color", "--no-ext-diff", f"{base}...{head}", repo=repo)
    if diff.returncode:
        raise RuntimeError(diff.stderr.strip() or "git diff failed")
    findings = []
    for path, line, text in added_lines(diff.stdout):
        if path in SELF_EXEMPT:
            continue
        for kind, value in scan_line(text, rules):
            findings.append((path, line, kind, len(value)))
    return findings


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--base", default=os.environ.get("CHECK_BASE") or "origin/main")
    parser.add_argument("--repo", default=str(ROOT), help=argparse.SUPPRESS)
    args = parser.parse_args(argv)
    repo = Path(args.repo)
    if git("rev-parse", "--verify", "--quiet", f"{args.base}^{{commit}}", repo=repo).returncode:
        print(f"FAILED privacy scan: base {args.base} is not resolvable; fetch full history.", file=sys.stderr)
        return 2
    try:
        findings = scan_range(args.base, repo=repo)
    except RuntimeError as error:
        print(f"FAILED privacy scan: {error}", file=sys.stderr)
        return 2
    for path, line, kind, length in findings:
        print(f"FAIL privacy {path}:{line} {kind} (value length {length}; replace with a synthetic value)")
    if findings:
        print("Use reserved domains (example.com/.org/.net) and synthetic booking references (ABC123-style).")
        print("Repository metadata that looks personal but is not: add a regex to scripts/privacy-scan-allow.txt.")
        return 1
    print(f"OK privacy scan clean for {args.base}...HEAD")
    return 0


if __name__ == "__main__":
    sys.exit(main())

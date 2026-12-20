#!/usr/bin/env python3
"""Validate ticket status documents against the completion rules in AGENTS.md.

Rules:
1. `**Status:** IMPLEMENTED` must not coexist with a non-empty Open, Blockers, Not entered,
   or External dependency section. Open work is not implemented.
2. PENDING is reserved for a named external dependency: a line that contains PENDING must also
   say "external" or "dependency". Unfinished actionable work is not PENDING.
3. An IMPLEMENTED document must not contain PENDING at all.

Usage: scripts/check-status-doc.py docs/implementation/status/TV-1040.md [...]
Exit 0 when every file passes, 1 when any rule fails, 2 on usage errors.
"""
import re
import sys
from pathlib import Path

OPEN_HEADING = re.compile(r"^##\s+(Open|Blockers|Not entered|External dependency)\b", re.IGNORECASE)
STATUS = re.compile(r"^\*\*Status:\*\*\s+(\S+)", re.MULTILINE)
EXTERNAL = re.compile(r"\b(external|dependency)\b", re.IGNORECASE)


def sections(text: str):
    """Yield (heading, body_lines) for each level-2 section."""
    heading, body = None, []
    for line in text.splitlines():
        if line.startswith("## "):
            if heading is not None:
                yield heading, body
            heading, body = line, []
        elif heading is not None:
            body.append(line)
    if heading is not None:
        yield heading, body


def check(path: Path) -> list[str]:
    text = path.read_text(encoding="utf-8")
    problems = []
    match = STATUS.search(text)
    status = match.group(1).upper() if match else None
    if status is None:
        problems.append("missing '**Status:**' line")
    implemented = status == "IMPLEMENTED"

    if implemented:
        for heading, body in sections(text):
            if OPEN_HEADING.match(heading) and any(line.strip() for line in body):
                problems.append(f"IMPLEMENTED but '{heading}' lists open items")
        if "PENDING" in text:
            problems.append("IMPLEMENTED but the document contains PENDING")

    for number, line in enumerate(text.splitlines(), start=1):
        if "PENDING" in line and not EXTERNAL.search(line):
            problems.append(f"line {number}: PENDING without a named external dependency")
    return problems


def main(argv: list[str]) -> int:
    if not argv:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    failed = False
    for name in argv:
        path = Path(name)
        if not path.is_file():
            print(f"{name}: not a file", file=sys.stderr)
            return 2
        problems = check(path)
        for problem in problems:
            print(f"{name}: {problem}")
        failed = failed or bool(problems)
    if not failed:
        print(f"OK {len(argv)} status document(s)")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

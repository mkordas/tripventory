#!/usr/bin/env python3
"""Reject an explicit local demo seed on the shared default PostGIS test database."""
from pathlib import Path
import re
import sys

KEY = r"tripventory\.local\.demo-data\.enabled"
ENABLE = re.compile(
    rf'"""{KEY}\s*=\s*true"""|"{KEY}\s*=\s*true"|\b(?:registry\.)?add\(\s*"{KEY}"\s*\)\s*\{{\s*(?:"true"|true)\s*\}}'
)
SHARED = re.compile(r'\bSharedPostgisContainer\s*\.\s*jdbcUrlFor\(\s*"tripventory_test"\s*\)')

TOKEN = re.compile(r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|//|/\*')
BLOCK_TOKEN = re.compile(r"/\*|\*/")


def without_comments(source):
    parts = []
    position = 0
    while match := TOKEN.search(source, position):
        parts.append(source[position:match.start()])
        token = match.group()
        position = match.end()
        if token == "//":
            end = source.find("\n", position)
            position = len(source) if end < 0 else end
            parts.append(" ")
        elif token == "/*":
            depth = 1
            while depth and (marker := BLOCK_TOKEN.search(source, position)):
                depth += 1 if marker.group() == "/*" else -1
                position = marker.end()
            if depth:
                position = len(source)
            parts.append(" ")
        else:
            parts.append(token)
    parts.append(source[position:])
    return "".join(parts)


def has_code_match(pattern, source, literals, allow_whole_literal=False):
    for match in pattern.finditer(source):
        containing = next((literal for literal in literals if literal.start() <= match.start() < literal.end()), None)
        if containing is None:
            return True
        if allow_whole_literal and match.span() == containing.span():
            return True
    return False


def violation(source):
    # This intentionally scans one file at a time; it does not associate
    # multiple independent classes or evaluate Kotlin expressions/profiles.
    # An annotation property may be a whole string literal, but signatures
    # inside unrelated string snippets (e.g. raw SQL or sample code) are not calls.
    source = without_comments(source)
    literals = list(TOKEN.finditer(source))
    return (
        has_code_match(ENABLE, source, literals, allow_whole_literal=True)
        and has_code_match(SHARED, source, literals)
    )


def main():
    root = Path(__file__).resolve().parents[1]
    offenders = [
        path.relative_to(root) for path in sorted((root / "backend/src/test/kotlin").rglob("*.kt"))
        if violation(path.read_text(encoding="utf-8"))
    ]
    if not offenders:
        return 0
    for path in offenders:
        print(
            f"{path}: demo data enabled on the shared default PostGIS test database; "
            "disable demo data or use a unique SharedPostgisContainer.jdbcUrlFor suite database.",
            file=sys.stderr,
        )
    return 1


if __name__ == "__main__":
    sys.exit(main())

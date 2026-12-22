#!/usr/bin/env python3
"""Reject an explicit local demo seed on the shared default PostGIS test database."""
from pathlib import Path
import re
import sys

KEY = r"tripventory\.local\.demo-data\.enabled"
ENABLE = re.compile(
    rf'"{KEY}\s*=\s*true"|\b(?:registry\.)?add\(\s*"{KEY}"\s*\)\s*\{{\s*"true"\s*\}}'
)
SHARED = re.compile(r'\bSharedPostgisContainer\s*\.\s*jdbcUrlFor\(\s*"tripventory_test"\s*\)')


def violation(source):
    # This targeted guard covers the literal Spring declarations in our test
    # suites. It does not try to evaluate arbitrary Kotlin or Spring profiles.
    source = re.sub(r"(?m)^\s*//[^\n]*", "", source)
    return bool(ENABLE.search(source) and SHARED.search(source))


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

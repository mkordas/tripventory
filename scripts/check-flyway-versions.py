#!/usr/bin/env python3
"""Reject duplicate Flyway SQL versions without splitting checkout paths."""
from collections import defaultdict
from pathlib import Path
import re
import sys


def canonical_version(version):
    # Flyway compares numeric components; "." and "_" separate equivalent
    # components and omitted components compare equal to trailing zeroes.
    parts = [part.lstrip("0") or "0" for part in re.split(r"[._]", version)]
    while len(parts) > 1 and parts[-1] == "0":
        parts.pop()
    return ".".join(parts)


def main(directory):
    if not directory.is_dir():
        print(f"FAILED migration directory missing: {directory}", file=sys.stderr)
        return 1
    versions = defaultdict(list)
    invalid = []
    for path in sorted(directory.glob("V*__*.sql")):
        if not path.is_file():
            continue
        version = path.name[1:].split("__", 1)[0]
        if not re.fullmatch(r"[0-9]+(?:[._][0-9]+)*", version):
            invalid.append(path.name)
            continue
        versions[canonical_version(version)].append(path.name)
    for name in invalid:
        print(f"FAILED invalid numeric Flyway version: {name}", file=sys.stderr)
    if not versions:
        print(f"FAILED no versioned SQL migrations in {directory}", file=sys.stderr)
        return 1
    duplicates = {version: names for version, names in versions.items() if len(names) > 1}
    for version, names in sorted(duplicates.items()):
        print(f"FAILED duplicate Flyway migration version {version}: {', '.join(names)}", file=sys.stderr)
    return int(bool(invalid or duplicates))


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1])))

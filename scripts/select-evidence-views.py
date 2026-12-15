#!/usr/bin/env python3
"""Select only the exact, explicitly requested PR screenshot view names."""
import argparse
import re
from pathlib import Path


def select_views(root: Path, body: str) -> list[Path]:
    markers = re.findall(r"(?m)^[ \t]*<!-- pr-evidence-views:[ \t]*(.*?)[ \t]*-->[ \t]*\r?$", body)
    if not markers:
        return []
    if len(markers) != 1:
        raise ValueError("Expected one pr-evidence-views marker")
    if not markers[0].strip():
        return []
    names = [name.strip() for name in markers[0].split(",")]
    if any(not re.fullmatch(r"[a-z0-9][a-z0-9_-]*", name) for name in names):
        raise ValueError("Invalid evidence view name; use comma-separated exact basenames")
    if len(set(names)) != len(names):
        raise ValueError("Duplicate evidence view names")
    available = {}
    for path in sorted(root.glob("**/evidence/*.png")):
        if path.is_file() and path.stem in names:
            previous = available.setdefault(path.stem, path)
            if previous != path and previous.read_bytes() != path.read_bytes():
                raise ValueError(f"Ambiguous selected evidence: {path.stem}")
    missing = [name for name in names if name not in available]
    if missing:
        raise ValueError("Missing selected evidence: " + ", ".join(missing))
    return [available[name] for name in names]


def main() -> None:
    import sys

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    args = parser.parse_args()
    try:
        for path in select_views(args.root, sys.stdin.read()):
            print(path)
    except ValueError as exc:
        parser.exit(1, f"{exc}\n")


if __name__ == "__main__":
    main()

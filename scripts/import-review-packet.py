#!/usr/bin/env python3
"""Resolve declared country/import review seams without printing source or writing files."""
import argparse
import json
from pathlib import Path, PurePosixPath
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = "docs/agent/import-review-packets.json"
MAX_MANIFEST = 16 * 1024
MAX_SOURCE = 256 * 1024


def read_bounded(root, name, limit):
    path = PurePosixPath(name)
    if path.is_absolute() or ".." in path.parts or path.as_posix() != name:
        raise ValueError(f"unsafe path: {name}")
    target = root / path
    if target.resolve() != target or not target.is_file():
        raise ValueError(f"not a regular in-tree path: {name}")
    with target.open("rb") as stream:
        raw = stream.read(limit + 1)
    if len(raw) > limit:
        raise ValueError(f"file exceeds byte bound: {name}")
    return raw.decode("utf-8")


def resolve(root, ticket):
    manifest = json.loads(read_bounded(root, MANIFEST, MAX_MANIFEST))
    if manifest["version"] != 1 or ticket not in manifest["tickets"]:
        raise ValueError(f"no declared import packet for {ticket}")
    packet = manifest["tickets"][ticket]
    risks, anchors = packet["risk"], packet["anchors"]
    if not (1 <= len(risks) <= 5 and 1 <= len(anchors) <= 8):
        raise ValueError("review packet exceeds risk or anchor count")
    result = []
    for risk in risks:
        if not isinstance(risk, str) or not (1 <= len(risk) <= 240 and risk.isprintable()):
            raise ValueError("invalid review risk")
        result.append(f"REVIEW_RISK {risk}")
    sources = {}
    seen = set()
    for entry in anchors:
        name, start, after = entry["path"], entry["anchor"], entry["after"]
        if (not name.endswith(".kt") or not (8 <= len(start) <= 120 and start.isprintable())
                or type(after) is not int or not 1 <= after <= 35):
            raise ValueError("invalid source anchor")
        if (name, start) in seen:
            raise ValueError(f"duplicate declared anchor: {name}")
        seen.add((name, start))
        if name not in sources:
            sources[name] = read_bounded(root, name, MAX_SOURCE).splitlines()
        lines = sources[name]
        found = [i for i, line in enumerate(lines, 1) if line.lstrip().startswith(start)]
        if len(found) != 1:
            raise ValueError(f"{name}: expected one anchor {start!r}, found {len(found)}")
        number = found[0]
        result.append(f"READ_RANGE {name}:{number}-{min(number + after, len(lines))}")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ticket", metavar="TV-N")
    args = parser.parse_args()
    if not re.fullmatch(r"TV-[0-9]+", args.ticket):
        parser.error("expected a TV-N ticket")
    try:
        # Resolve all anchors before emitting any packet; no partial success.
        print("\n".join(resolve(ROOT, args.ticket)))
        return 0
    except (OSError, ValueError, TypeError, KeyError) as error:
        print(f"Import review packet unavailable: {error}. Inspect only the declared seam; do not broaden the scan.",
              file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())

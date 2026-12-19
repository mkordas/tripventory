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


def valid_prefix(prefix, anchor):
    # A declaration may gain visibility modifiers, but an interface anchor
    # must not silently match its override implementation.
    if not re.fullmatch(r"\s*(?:(?:public|private|internal|protected|final|open|abstract|actual|expect|inline|tailrec|operator|infix|override)\s+)*", prefix):
        return False
    return "override" not in prefix.split() or anchor.startswith("override ")


def resolve(root, ticket):
    manifest = json.loads(read_bounded(root, MANIFEST, MAX_MANIFEST))
    if not isinstance(manifest, dict) or type(manifest.get("version")) is not int or manifest["version"] != 1 or not isinstance(manifest.get("tickets"), dict):
        raise ValueError("invalid review packet manifest")
    if ticket not in manifest["tickets"]:
        raise ValueError(f"no declared import packet for {ticket}")
    packet = manifest["tickets"][ticket]
    if not isinstance(packet, dict):
        raise ValueError("invalid review packet")
    risks, anchors = packet.get("risk"), packet.get("anchors")
    if not isinstance(risks, list) or not isinstance(anchors, list):
        raise ValueError("invalid review packet lists")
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
        if not isinstance(entry, dict):
            raise ValueError("invalid source anchor")
        name, start, after = entry.get("path"), entry.get("anchor"), entry.get("after")
        if (not isinstance(name, str) or not name.isprintable() or not name.endswith(".kt")
                or not isinstance(start, str) or not (8 <= len(start) <= 120 and start.isprintable())
                or type(after) is not int or not 1 <= after <= 35):
            raise ValueError("invalid source anchor")
        if (name, start) in seen:
            raise ValueError(f"duplicate declared anchor: {name}")
        seen.add((name, start))
        if name not in sources:
            sources[name] = read_bounded(root, name, MAX_SOURCE).splitlines()
        lines = sources[name]
        # Match tokens across formatting changes, without accepting partial identifiers.
        tokens = re.findall(r"\w+|[^\w\s]", start)
        pattern = r"(?<!\w)" + r"\s*".join(
            re.escape(token) + (r"(?!\w)" if token[-1].isalnum() or token[-1] == "_" else "")
            for token in tokens
        )
        source = "\n".join(lines)
        found = [source.count("\n", 0, match.start()) + 1
                 for match in re.finditer(pattern, source)
                 if valid_prefix(source[source.rfind("\n", 0, match.start()) + 1:match.start()], start)]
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
        print(f"Import review packet unavailable: {error}. Resolve the named seam first; widen only when evidence is missing.",
              file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())

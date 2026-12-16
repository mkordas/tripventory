#!/usr/bin/env python3
"""Fingerprint the tracked inputs to the CI production Wasm build."""

import hashlib
import subprocess
import sys

# These trees are not consumed by the production Compose build. Keep all other
# paths (including Gradle scripts, resources, lockfiles and unknown new paths).
EXCLUDED_PREFIXES = (b"docs/", b"backend/src/", b"e2eTest/src/")


def fingerprint(revision="HEAD"):
    tree = subprocess.check_output(
        ["git", "ls-tree", "--full-tree", "-r", "-z", revision, "--"]
    )
    digest = hashlib.sha256()
    for entry in tree.split(b"\0"):
        if not entry:
            continue
        _, path = entry.split(b"\t", 1)
        if not path.startswith(EXCLUDED_PREFIXES):
            digest.update(entry + b"\0")
    return digest.hexdigest()


if __name__ == "__main__":
    print(fingerprint(sys.argv[1] if len(sys.argv) > 1 else "HEAD"))

#!/usr/bin/env python3
"""Fingerprint the tracked inputs to the CI production Wasm build."""

import hashlib
import subprocess
import sys

# Only known non-production trees are excluded. Retain all build scripts,
# dependency locks, commonMain/wasmJsMain resources and unrecognized paths.
EXCLUDED_PREFIXES = (
    b"docs/", b"backend/src/", b"e2eTest/src/",
    b"androidApp/src/", b"iosApp/",
    b"composeApp/src/androidMain/", b"composeApp/src/iosMain/",
    b"composeApp/src/jvmMain/", b"composeApp/src/jvmTest/", b"composeApp/src/commonTest/",
    b"shared/src/androidMain/", b"shared/src/iosMain/",
    b"shared/src/jvmMain/", b"shared/src/jvmTest/", b"shared/src/commonTest/",
    b"scripts/tests/",
)
EXCLUDED_FILES = frozenset({
    b"scripts/run-web-e2e.sh", b"scripts/run-ios-xcode-tests.sh",
    b"scripts/check-pr-body.sh", b"scripts/test-check-pr-body.sh",
    b".github/workflows/pr-title.yml", b".github/workflows/pr-body.yml",
    b".github/workflows/backlog-doctor.yml", b".github/workflows/wasm-build-comparison.yml",
})


def fingerprint(revision="HEAD"):
    tree = subprocess.check_output(
        ["git", "ls-tree", "--full-tree", "-r", "-z", revision, "--"]
    )
    digest = hashlib.sha256()
    for entry in tree.split(b"\0"):
        if not entry:
            continue
        _, path = entry.split(b"\t", 1)
        if path not in EXCLUDED_FILES and not path.startswith(EXCLUDED_PREFIXES):
            digest.update(entry + b"\0")
    return digest.hexdigest()


if __name__ == "__main__":
    print(fingerprint(sys.argv[1] if len(sys.argv) > 1 else "HEAD"))

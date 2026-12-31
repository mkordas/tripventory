#!/usr/bin/env python3
"""Fingerprint the tracked inputs to the CI production Wasm build."""

import hashlib
import json
from pathlib import Path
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
    b"scripts/check-changed.sh", b"scripts/test-check-changed.sh",
    b"scripts/check-pr-body.sh", b"scripts/test-check-pr-body.sh",
    # Verified shell fixtures and the post-test reporter are not production inputs.
    b"scripts/test-check-help.sh", b"scripts/test-run-local-demo-options.sh",
    # Standalone maintenance fixtures run via the digest, selector, or release checks.
    b"scripts/test-backlog-item.sh", b"scripts/test-claim-integration.sh",
    b"scripts/test-ci-changes.sh", b"scripts/test-ci-art-shards.sh",
    b"scripts/test-release-plan.sh", b"scripts/test-wait-ci.sh",
    b"scripts/e2e-run-metrics.py",
    # The place-art launcher only invokes the JVM authoring/classpath task.
    b"scripts/place-art.sh",
    b"scripts/compare-gradle-snapshots.py",
    b".github/workflows/gradle-dependency-snapshot.yml",
    b"scripts/ci-queue-report.py",
    # Coordinate evidence changes do not change any packed coordinates. The
    # importer outputs and all actual catalogue inputs remain fingerprinted.
    b"scripts/data/coordinate-provenance.json",
    # Separate store-readiness validation; it neither builds nor changes Wasm.
    b"scripts/test-store-readiness.py",
    b".github/actions/release-check/action.yml",
    b".github/workflows/pr-title.yml", b".github/workflows/pr-body.yml",
    b".github/workflows/backlog-doctor.yml", b".github/workflows/pr-checks.yml",
    b".github/workflows/wasm-build-comparison.yml",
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


def distribution_manifest(directory):
    root = Path(directory)
    if not root.is_dir() or root.is_symlink():
        raise ValueError(f"Not a production distribution directory: {root}")
    files = {}
    sizes = {}
    for path in sorted(root.rglob("*")):
        if path.is_symlink():
            raise ValueError(f"Unexpected symlink in production distribution: {path}")
        if path.is_dir():
            continue
        if not path.is_file():
            raise ValueError(f"Unexpected file type in production distribution: {path}")
        name = path.relative_to(root).as_posix()
        data = path.read_bytes()
        files[name] = hashlib.sha256(data).hexdigest()
        sizes[name] = len(data)
    if not sizes.get("index.html") or not sizes.get("composeApp.js") or not any(
        name.endswith(".wasm") and size > 0 for name, size in sizes.items()
    ):
        raise ValueError("Production distribution is missing index.html, composeApp.js or a nonempty Wasm file")
    return json.dumps(files, sort_keys=True, separators=(",", ":")) + "\n"


def main():
    args = sys.argv[1:]
    try:
        if len(args) == 2 and args[0] == "--manifest":
            sys.stdout.write(distribution_manifest(args[1]))
        elif len(args) == 3 and args[0] == "--verify":
            if distribution_manifest(args[1]) != Path(args[2]).read_text(encoding="utf-8"):
                raise ValueError("Production distribution does not match the saved manifest")
        elif len(args) <= 1:
            print(fingerprint(args[0] if args else "HEAD"))
        else:
            raise ValueError("Usage: ci-wasm-cache-key.py [revision | --manifest DIST | --verify DIST MANIFEST]")
    except (OSError, ValueError) as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

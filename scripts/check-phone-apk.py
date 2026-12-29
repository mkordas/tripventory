#!/usr/bin/env python3
"""Fail closed unless Android's APK badging identifies the dedicated private phone build."""
import re
import sys


def verify_badging(badging: str, expected: str) -> None:
    if not re.fullmatch(r"[1-9][0-9]*", expected) or int(expected) > 2_000_000_000:
        raise ValueError("Invalid expected phone version code")
    lines = badging.splitlines()
    packages = [line for line in lines if line.startswith("package: ")]
    if len(packages) != 1:
        raise ValueError("Expected one APK package declaration")
    pairs = re.findall(r"([A-Za-z][A-Za-z0-9]*)='([^']*)'", packages[0])
    fields = dict(pairs)
    if len(fields) != len(pairs):
        raise ValueError("Duplicate APK metadata")
    if fields.get("name") != "io.tripventory.app.phone":
        raise ValueError("Refusing to sign or publish a non-phone application")
    if fields.get("versionCode") != expected:
        raise ValueError("APK version code does not match the selected green CI run")
    if not fields.get("versionName", "").endswith(f"-test.{expected}"):
        raise ValueError("APK version name is not the expected test release")
    if any(line.startswith(("application-debuggable", "application-testOnly")) for line in lines):
        raise ValueError("Refusing a debuggable or test-only APK")


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit("Usage: aapt2 dump badging APK | check-phone-apk.py CI_RUN_NUMBER")
    try:
        verify_badging(sys.stdin.read(), sys.argv[1])
    except ValueError as exc:
        sys.exit(str(exc))


if __name__ == "__main__":
    main()

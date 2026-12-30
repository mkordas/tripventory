#!/usr/bin/env python3
"""Verify the dedicated phone APK metadata and pinned signing certificate."""
import base64
import binascii
import hashlib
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


def verify_certificate(output: str, expected: str) -> None:
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        raise ValueError("Invalid expected phone certificate SHA-256")
    # Build Tools 37 uses scheme-qualified signer labels instead of the legacy
    # numbered label. Never trust a source stamp, additional signer or lineage.
    rows = [line for line in output.splitlines() if "certificate SHA-256 digest:" in line]
    if len(rows) != 1:
        raise ValueError("Expected exactly one app signer SHA-256 digest")
    match = re.fullmatch(
        r"(?:Signer #1 certificate|V[1-4]\.[01] Signer: certificate) SHA-256 digest: ([0-9a-f]{64})",
        rows[0],
    )
    if match is None or match.group(1) != expected:
        raise ValueError("APK signer SHA-256 does not match configured certificate")
    blocks = re.findall(
        r"(?m)^-----BEGIN CERTIFICATE-----\r?\n([A-Za-z0-9+/=\r\n]+)\r?\n-----END CERTIFICATE-----\r?$",
        output,
    )
    if (len(blocks) != 1 or output.count("-----BEGIN CERTIFICATE-----") != 1
            or output.count("-----END CERTIFICATE-----") != 1):
        raise ValueError("Expected exactly one signer PEM certificate")
    try:
        der = base64.b64decode("".join(blocks[0].splitlines()), validate=True)
    except binascii.Error as exc:
        raise ValueError("Invalid signer PEM certificate encoding") from exc
    if not der or hashlib.sha256(der).hexdigest() != expected:
        raise ValueError("Signer PEM SHA-256 does not match configured certificate")


def main() -> None:
    try:
        if len(sys.argv) == 3 and sys.argv[1] == "--cert-sha256":
            verify_certificate(sys.stdin.read(), sys.argv[2])
        elif len(sys.argv) == 2:
            verify_badging(sys.stdin.read(), sys.argv[1])
        else:
            sys.exit("Usage: check-phone-apk.py CI_RUN_NUMBER | --cert-sha256 SHA256")
    except ValueError as exc:
        sys.exit(str(exc))


if __name__ == "__main__":
    main()

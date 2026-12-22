#!/usr/bin/env python3
"""Start a reviewed bootJar for owner-only AeroDataBox journey testing."""
import argparse
import hashlib
import hmac
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import zipfile

GUARD = "backend/src/main/resources/db/migration/V1093_2__persist_aerodatabox_journey_budget.sql"
AERO = "TRIPVENTORY_AERODATABOX_"
CAPS = {
    "ENABLED": "true",
    "RAPID_API": "true",
    "BASE_URL": "https://aerodatabox.p.rapidapi.com",
    "JOURNEY_ONLY": "true",
    "JOURNEY_DAILY_REQUESTS": "2",
    "JOURNEY_WINDOW_REQUESTS": "50",
    "JOURNEY_AUTOMATIC_REFRESH": "false",
    "MIN_REQUEST_INTERVAL": "1s",
    "MAX_IN_FLIGHT": "1",
    "MAX_LOCAL_WAIT": "0s",
    "BOARD_RESERVE_REQUESTS": "0",
}


def git(root, *args):
    return subprocess.check_output(
        ["git", "-C", str(root), *args], text=True, stderr=subprocess.DEVNULL,
    ).strip()


def reviewed_checkout(root, expected):
    if not re.fullmatch(r"[a-f0-9]{40}", expected):
        raise ValueError("A full reviewed commit SHA is required.")
    if git(root, "rev-parse", "HEAD") != expected or git(root, "status", "--porcelain", "--untracked-files=no"):
        raise ValueError("Run from the exact reviewed clean checkout.")
    git(root, "cat-file", "-e", f"{expected}:{GUARD}")


def reviewed_jar(path, expected):
    if not re.fullmatch(r"[a-f0-9]{64}", expected):
        raise ValueError("A full independently checked bootJar SHA-256 is required.")
    with path.open("rb") as jar:
        hasher = hashlib.sha256()
        for chunk in iter(lambda: jar.read(1024 * 1024), b""):
            hasher.update(chunk)
        digest = hasher.hexdigest()
    if not hmac.compare_digest(digest, expected):
        raise ValueError("BootJar does not match the reviewed SHA-256.")
    with zipfile.ZipFile(path) as jar:
        if f"BOOT-INF/classes/{GUARD.removeprefix('backend/src/main/resources/')}" not in jar.namelist():
            raise ValueError("BootJar does not contain the durable journey budget migration.")


def owner_secret(path, root):
    # Reject relative paths, git contents, symlinks, device files and shared modes.
    if not path.is_absolute():
        raise ValueError("Secrets must use absolute paths outside the repository.")
    parent = path.parent.resolve(strict=True)
    if parent.is_relative_to(root) or parent.is_relative_to(Path("/workspaces/.codespaces/shared")):
        raise ValueError("Secrets must not be stored in a git checkout or shared Codespaces environment.")
    if parent.stat().st_uid != os.getuid() or stat.S_IMODE(parent.stat().st_mode) != 0o700:
        raise ValueError("Secret directory must be owned by this user with mode 0700.")
    with os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK), "rb") as stream:
        props = os.fstat(stream.fileno())
        if not stat.S_ISREG(props.st_mode) or props.st_uid != os.getuid() or stat.S_IMODE(props.st_mode) != 0o600 or props.st_nlink != 1:
            raise ValueError("Secret file must be owned by this user, mode 0600, and not linked.")
        data = stream.read(1025)
    value = data.removesuffix(b"\n")
    if len(value) not in range(1, 1025) or any(byte < 32 or byte > 126 for byte in value):
        raise ValueError("Expected one nonempty printable secret line.")
    return value.decode("ascii")


def launch(args, root):
    # Fail before touching secrets, including when invoked by unattended jobs.
    if not sys.stdin.isatty() or any(os.environ.get(flag) for flag in ("CI", "GITHUB_ACTIONS")):
        raise ValueError("An interactive owner terminal is required; CI is not supported.")
    if not args.confirm_owner_private:
        raise ValueError("Confirm the checkout, database and access are private and owner-controlled.")
    codespaces = os.environ.get("CODESPACES") == "true"
    if codespaces != (args.mode == "preview"):
        raise ValueError("Use preview mode only in an existing owner-private Codespace.")
    if not re.fullmatch(r"[a-zA-Z0-9_]{1,63}", args.db_name) or not re.fullmatch(r"[a-zA-Z0-9_]{1,63}", args.db_user):
        raise ValueError("Invalid database name or user.")
    if not all(1024 <= port <= 65535 for port in (args.db_port, args.http_port)):
        raise ValueError("Use nonprivileged local HTTP/database ports.")
    jar = args.jar.resolve(strict=True)
    reviewed_checkout(root, args.reviewed_commit)
    reviewed_jar(jar, args.jar_sha256)
    java = shutil.which("java")
    if not java:
        raise ValueError("Java must be installed before launch.")
    env = {
        "HOME": str(Path.home()),
        "LANG": "C.UTF-8",
        "PATH": "/usr/bin:/bin",
        **{AERO + name: value for name, value in CAPS.items()},
        AERO + "JOURNEY_BUDGET_SCOPE": args.mode,
        AERO + "API_KEY": owner_secret(args.key_file, root),
        "SPRING_DATASOURCE_PASSWORD": owner_secret(args.db_password_file, root),
    }
    command = [
        java, "-jar", str(jar), "--spring.profiles.active=local",
        "--spring.config.location=classpath:/",
        f"--spring.datasource.url=jdbc:postgresql://127.0.0.1:{args.db_port}/{args.db_name}",
        f"--spring.datasource.username={args.db_user}",
        "--server.address=127.0.0.1", f"--server.port={args.http_port}",
    ]
    os.chdir("/")
    os.execve(java, command, env)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("local", "preview"))
    parser.add_argument("--confirm-owner-private", action="store_true")
    parser.add_argument("--reviewed-commit", required=True)
    parser.add_argument("--jar", required=True, type=Path)
    parser.add_argument("--jar-sha256", required=True)
    parser.add_argument("--key-file", type=Path, default=Path.home() / ".config/tripventory/aerodatabox.key")
    parser.add_argument("--db-password-file", required=True, type=Path)
    parser.add_argument("--db-name", required=True)
    parser.add_argument("--db-user", required=True)
    parser.add_argument("--db-port", type=int, default=5432)
    parser.add_argument("--http-port", type=int, default=5050)
    args = parser.parse_args()
    try:
        launch(args, Path(__file__).resolve().parents[1])
    except subprocess.CalledProcessError:
        sys.exit("Reviewed commit or durable budget guard could not be verified.")
    except (OSError, ValueError, zipfile.BadZipFile) as exc:
        # Do not print OS errors (they can contain personal paths) or credentials.
        sys.exit(str(exc) if type(exc) is ValueError else "Could not open trusted launch inputs.")


if __name__ == "__main__":
    main()

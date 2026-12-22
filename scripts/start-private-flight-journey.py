#!/usr/bin/env python3
"""Start a reviewed bootJar for owner-only AeroDataBox journey testing."""
import argparse
import hashlib
import hmac
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import zipfile

MIGRATIONS = (
    "db/migration/V1093_2__persist_aerodatabox_journey_budget.sql",
    "db/migration/V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql",
    "db/migration/V1093_4__isolate_live_tracking_by_provider.sql",
)
GIT = "/usr/bin/git"
SAFE_PATH = "/usr/bin:/bin"
JAVA_CANDIDATES = (
    "/opt/homebrew/opt/openjdk@21/bin/java",
    "/usr/local/opt/openjdk@21/bin/java",
    "/usr/lib/jvm/java-21-openjdk-amd64/bin/java",
    "/usr/lib/jvm/msopenjdk-21-amd64/bin/java",
    "/usr/bin/java",
)
AERO = "TRIPVENTORY_AERODATABOX_"
CAPS = {
    "ENABLED": "true",
    "RAPID_API": "true",
    "BASE_URL": "https://aerodatabox.p.rapidapi.com",
    "JOURNEY_ONLY": "true",
    "QUOTA_REQUESTS": "2",
    "QUOTA_WINDOW": "24h",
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
        [GIT, "-C", str(root), *args], text=True, stderr=subprocess.DEVNULL,
        env={"PATH": SAFE_PATH, "LANG": "C"},
    ).strip()


def reviewed_checkout(root, expected):
    if not re.fullmatch(r"[a-f0-9]{40}", expected):
        raise ValueError("A full reviewed commit SHA is required.")
    if git(root, "rev-parse", "HEAD") != expected or git(root, "status", "--porcelain", "--untracked-files=no"):
        raise ValueError("Run from the exact reviewed clean checkout.")
    if git(root, "remote", "get-url", "origin") not in (
        "https://github.com/mkordas/tripventory.git", "https://github.com/mkordas/tripventory",
        "git@github.com:mkordas/tripventory.git",
    ):
        raise ValueError("The reviewed repository must use the official Tripventory origin.")
    git(root, "merge-base", "--is-ancestor", expected, "refs/remotes/origin/main")
    for guard in MIGRATIONS:
        git(root, "cat-file", "-e", f"{expected}:backend/src/main/resources/{guard}")


def reviewed_jar(path, expected, root):
    if not re.fullmatch(r"[a-f0-9]{64}", expected):
        raise ValueError("A full independently checked bootJar SHA-256 is required.")
    with owner_file(path, root, "BootJar") as jar:
        hasher = hashlib.sha256()
        for chunk in iter(lambda: jar.read(1024 * 1024), b""):
            hasher.update(chunk)
        digest = hasher.hexdigest()
        if not hmac.compare_digest(digest, expected):
            raise ValueError("BootJar does not match the reviewed SHA-256.")
        jar.seek(0)
        with zipfile.ZipFile(jar) as archive:
            if any(f"BOOT-INF/classes/{guard}" not in archive.namelist() for guard in MIGRATIONS):
                raise ValueError("BootJar does not contain the durable journey budget and retention migrations.")


def owner_file(path, root, description):
    # Reject relative paths, git contents, symlinks, device files and shared modes.
    if not path.is_absolute():
        raise ValueError(f"{description} must use an absolute path outside the repository.")
    parent = path.parent.resolve(strict=True)
    if parent.is_relative_to(root) or parent.is_relative_to(Path("/workspaces/.codespaces/shared")):
        raise ValueError(f"{description} must not be stored in the checkout or shared Codespaces environment.")
    if parent.stat().st_uid != os.getuid() or stat.S_IMODE(parent.stat().st_mode) != 0o700:
        raise ValueError(f"{description} directory must be owned by this user with mode 0700.")
    if parent != path.parent:
        raise ValueError(f"{description} directory must use its real path, not a symlink.")
    stream = os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK), "rb")
    props = os.fstat(stream.fileno())
    if not stat.S_ISREG(props.st_mode) or props.st_uid != os.getuid() or stat.S_IMODE(props.st_mode) != 0o600 or props.st_nlink != 1:
        stream.close()
        raise ValueError(f"{description} must be a regular owner-only file (0600), not linked.")
    return stream


def owner_secret(path, root):
    with owner_file(path, root, "Secret") as stream:
        data = stream.read(1025)
    value = data.removesuffix(b"\n")
    if len(value) not in range(1, 1025) or any(byte < 32 or byte > 126 for byte in value):
        raise ValueError("Expected one nonempty printable secret line.")
    return value.decode("ascii")


def trusted_java():
    for candidate in JAVA_CANDIDATES:
        if not os.access(candidate, os.X_OK):
            continue
        version = subprocess.run([candidate, "-version"], env={"PATH": SAFE_PATH, "LANG": "C"},
                                 capture_output=True, text=True, timeout=5, check=False)
        if version.returncode == 0 and re.search(r'version "21(?:[."]|$)', version.stderr):
            return candidate
    raise ValueError("Install a trusted JDK 21 in a supported system or Homebrew location.")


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
    jar = args.jar
    reviewed_checkout(root, args.reviewed_commit)
    reviewed_jar(jar, args.jar_sha256, root)
    java = trusted_java()
    env = {
        "HOME": str(Path.home()),
        "LANG": "C.UTF-8",
        "PATH": SAFE_PATH,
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
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
        sys.exit("Reviewed commit or durable budget guard could not be verified.")
    except (OSError, ValueError, zipfile.BadZipFile) as exc:
        # Do not print OS errors (they can contain personal paths) or credentials.
        sys.exit(str(exc) if type(exc) is ValueError else "Could not open trusted launch inputs.")


if __name__ == "__main__":
    main()

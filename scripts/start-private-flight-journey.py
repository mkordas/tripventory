#!/usr/bin/env python3
"""Start a reviewed bootJar for owner-only AeroDataBox journey testing."""
import argparse
from datetime import datetime, timezone
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
from uuid import UUID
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
PSQL_CANDIDATES = (
    "/opt/homebrew/opt/libpq/bin/psql",
    "/usr/local/opt/libpq/bin/psql",
    "/usr/bin/psql",
)
APPROVED_FIXTURE = "scripts/fixtures/preview-live/one-real-flight.json"
LOCAL_FIXTURE_OWNER = "11111111-1111-4111-8111-111111111111"
AERO = "TRIPVENTORY_AERODATABOX_"
CAPS = {
    "ENABLED": "true",
    "RAPID_API": "true",
    "BASE_URL": "https://aerodatabox.p.rapidapi.com",
    "JOURNEY_ONLY": "true",
    "QUOTA_REQUESTS": "1",
    "QUOTA_WINDOW": "24h",
    "JOURNEY_DAILY_REQUESTS": "1",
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


def fixture_epoch(value):
    instant = datetime.fromisoformat(value)
    if instant.tzinfo is None:
        raise ValueError("Approved fixture must use explicit UTC timestamps.")
    return int(instant.timestamp())


def approved_fixture(root, commit, now):
    try:
        fixture = json.loads(git(root, "show", f"{commit}:{APPROVED_FIXTURE}"))
        start = fixture_epoch(fixture["earliestPaidOpenUtc"])
        end = fixture_epoch(fixture["latestPaidOpenUtc"])
        real = fixture["manualFlight"]["flight"]
        synthetic = [item["flight"] for item in fixture["syntheticFlights"]]
        entries = [fixture["manualFlight"], *fixture["syntheticFlights"]]
        identities = [str(UUID(item["clientMutationId"])) for item in entries]
        if (fixture["schema"] != 1 or len(synthetic) != 2 or len(set(identities)) != 3 or real["timePrecision"] != "EXACT_INSTANT" or
                real["status"] != "PLANNED" or not real["flightNumber"] or
                not start <= now.timestamp() < end or end - start > 8 * 3600 or
                any(item["flightNumber"] is not None or item["timePrecision"] != "DATE_ONLY" or
                    item["status"] != "COMPLETED" for item in synthetic)):
            raise ValueError
        return [
            ["MANUAL", identities[0], real["flightNumber"], real["originIata"], real["destinationIata"], "EXACT_INSTANT", "PLANNED",
             fixture_epoch(fixture["scheduledDepartureUtc"]), fixture_epoch(fixture["scheduledArrivalUtc"]), None, None],
            *[["MANUAL", identity, None, item["originIata"], item["destinationIata"], "DATE_ONLY", "COMPLETED",
               None, None, item["departure"]["localDateTime"], item["arrival"]["localDateTime"]]
              for identity, item in zip(identities[1:], synthetic, strict=True)],
        ], (start, end)
    except (subprocess.CalledProcessError, KeyError, TypeError, ValueError):
        raise ValueError("No current one-flight fixture exists on the exact reviewed main commit.") from None


def verify_fixture_database(args, db_password, expected):
    psql = next((path for path in PSQL_CANDIDATES if os.access(path, os.X_OK)), None)
    if psql is None:
        raise ValueError("Install a trusted PostgreSQL client in a supported system or Homebrew location.")
    sql = """SELECT json_build_object(
        'user_count', count(DISTINCT f.user_id), 'owner', min(f.user_id::text),
        'all_active', coalesce(bool_and(a.id IS NOT NULL AND a.user_id = f.user_id AND
                                        a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'), false),
        'flights', json_agg(json_build_array(
            f.provider_code, f.provider_candidate_id, f.flight_number, origin.current_iata_code, destination.current_iata_code,
            f.time_precision, f.flight_status,
            extract(epoch FROM f.scheduled_departure_at)::bigint, extract(epoch FROM f.scheduled_arrival_at)::bigint,
            f.scheduled_departure_date::text, f.scheduled_arrival_date::text)),
        'migrations', (SELECT count(DISTINCT script) FROM flyway_schema_history
            WHERE success AND script IN (
                'V1093_2__persist_aerodatabox_journey_budget.sql',
                'V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql',
                'V1093_4__isolate_live_tracking_by_provider.sql')))
      FROM (SELECT * FROM flight_activity LIMIT 4) f
      LEFT JOIN activity a ON a.id = f.activity_id
      LEFT JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
      LEFT JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id"""
    try:
        output = subprocess.run(
            [psql, "-XAtqw", "-h", "127.0.0.1", "-p", str(args.db_port),
             "-U", args.db_user, "-d", args.db_name, "-v", "ON_ERROR_STOP=1", "-c", sql],
            env={"PATH": SAFE_PATH, "LANG": "C", "PGPASSWORD": db_password, "PGCONNECT_TIMEOUT": "5",
                 "PGOPTIONS": "-c default_transaction_read_only=on -c statement_timeout=5000 -c DateStyle=ISO"},
            capture_output=True, text=True, timeout=8, check=True,
        ).stdout
        actual = json.loads(output)
        canonical = lambda rows: sorted(json.dumps(row, separators=(",", ":")) for row in rows)
        if (actual["user_count"] == 1 and actual["owner"] == LOCAL_FIXTURE_OWNER and actual["all_active"] is True and actual["migrations"] == len(MIGRATIONS) and
                isinstance(actual["flights"], list) and canonical(actual["flights"]) == canonical(expected)):
            return
    except (subprocess.SubprocessError, KeyError, TypeError, ValueError, OSError):
        pass
    raise ValueError("The private database does not match the reviewed one-flight fixture; provider remains off.")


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
    expected, window = approved_fixture(root, args.reviewed_commit, datetime.now(timezone.utc))
    db_password = owner_secret(args.db_password_file, root)
    verify_fixture_database(args, db_password, expected)
    if not window[0] <= datetime.now(timezone.utc).timestamp() < window[1]:
        raise ValueError("The approved fixture window closed during the database check; provider remains off.")
    env = {
        "HOME": str(Path.home()),
        "LANG": "C.UTF-8",
        "PATH": SAFE_PATH,
        **{AERO + name: value for name, value in CAPS.items()},
        AERO + "JOURNEY_BUDGET_SCOPE": args.mode,
        AERO + "API_KEY": owner_secret(args.key_file, root),
        "SPRING_DATASOURCE_PASSWORD": db_password,
    }
    command = [
        java, "-jar", str(jar), "--spring.profiles.active=local",
        "--spring.config.location=classpath:/", "--tripventory.local.demo-data.enabled=false",
        f"--tripventory.local.user-id={LOCAL_FIXTURE_OWNER}",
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

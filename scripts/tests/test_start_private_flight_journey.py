import argparse
from datetime import datetime
import json
from types import SimpleNamespace
import hashlib
import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SPEC = importlib.util.spec_from_file_location(
    "private_launcher", Path(__file__).resolve().parents[1] / "start-private-flight-journey.py",
)
LAUNCHER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(LAUNCHER)


class PrivateJourneyLauncherTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        home = Path(tmp.name).resolve()
        self.root = home / "repo"
        self.root.mkdir()
        self.private = home / "private"
        self.private.mkdir(mode=0o700)
        self.key = self.private / "key"
        self.password = self.private / "db"
        for path, content in ((self.key, "synthetic-rapid-token"), (self.password, "synthetic-db-pass")):
            path.write_text(content)
            path.chmod(0o600)
        self.jar = self.private / "example.jar"
        with zipfile.ZipFile(self.jar, "w") as archive:
            for guard in LAUNCHER.MIGRATIONS:
                archive.writestr(f"BOOT-INF/classes/{guard}", "-- synthetic")
        self.jar.chmod(0o600)
        self.args = argparse.Namespace(
            mode="local", confirm_owner_private=True, db_name="tripventory", db_user="tripventory",
            db_port=5432, http_port=5050, jar=self.jar, reviewed_commit="a" * 40,
            jar_sha256=hashlib.sha256(self.jar.read_bytes()).hexdigest(),
            key_file=self.key, db_password_file=self.password,
        )

    def test_password_and_key_are_only_in_the_backend_environment(self):
        with patch.dict(os.environ, {"UNRELATED_KEY": "never forward", "JAVA_TOOL_OPTIONS": "untrusted"}, clear=True):
            with (patch.object(LAUNCHER.sys.stdin, "isatty", return_value=True),
                  patch.object(LAUNCHER, "reviewed_checkout"),
                  patch.object(LAUNCHER, "trusted_java", return_value="/usr/bin/java"),
                  patch.object(LAUNCHER, "approved_fixture", return_value=([], (0, 10**12))),
                  patch.object(LAUNCHER, "verify_fixture_database"),
                  patch.object(LAUNCHER.os, "chdir"),
                  patch.object(LAUNCHER.os, "execve") as execute):
                LAUNCHER.launch(self.args, self.root)
                executable, argv, env = execute.call_args.args
                self.assertEqual(executable, "/usr/bin/java")
                self.assertIn("--server.address=127.0.0.1", argv)
                self.assertIn("--tripventory.local.demo-data.enabled=false", argv)
                self.assertIn(f"--tripventory.local.user-id={LAUNCHER.LOCAL_FIXTURE_OWNER}", argv)
                self.assertNotIn("synthetic", " ".join(argv))
                prefix = LAUNCHER.AERO
                self.assertEqual(env[prefix + "API_KEY"], "synthetic-rapid-token")
                self.assertEqual(env["SPRING_DATASOURCE_PASSWORD"], "synthetic-db-pass")
                self.assertNotIn("UNRELATED_KEY", env)
                self.assertNotIn("JAVA_TOOL_OPTIONS", env)
                for key, value in {
                    "ENABLED": "true", "JOURNEY_ONLY": "true", "JOURNEY_BUDGET_SCOPE": "local",
                    "QUOTA_REQUESTS": "1", "QUOTA_WINDOW": "24h",
                    "BASE_URL": "https://aerodatabox.p.rapidapi.com", "RAPID_API": "true",
                    "JOURNEY_DAILY_REQUESTS": "1", "JOURNEY_WINDOW_REQUESTS": "50",
                    "JOURNEY_AUTOMATIC_REFRESH": "false", "BOARD_RESERVE_REQUESTS": "0",
                    "MIN_REQUEST_INTERVAL": "1s", "MAX_IN_FLIGHT": "1", "MAX_LOCAL_WAIT": "0s",
                }.items():
                    self.assertEqual(env[prefix + key], value)
                with patch.dict(os.environ, {"CODESPACES": "true"}):
                    self.args.mode = "preview"
                    LAUNCHER.launch(self.args, self.root)
                    self.assertEqual(execute.call_args.args[2][prefix + "JOURNEY_BUDGET_SCOPE"], "preview")

    def test_ci_and_wrong_modes_never_load_any_secret(self):
        for config in ({"CI": "true"}, {"GITHUB_ACTIONS": "true"}, {"CODESPACES": "true"}):
            with (patch.dict(os.environ, config, clear=True),
                  patch.object(LAUNCHER.sys.stdin, "isatty", return_value=True),
                  patch.object(LAUNCHER, "owner_secret") as read):
                with self.assertRaises(ValueError):
                    LAUNCHER.launch(self.args, self.root)
                read.assert_not_called()

    def test_rejects_legacy_or_mismatched_flights_before_reading_provider_secret(self):
        with (patch.dict(os.environ, {}, clear=True),
              patch.object(LAUNCHER.sys.stdin, "isatty", return_value=True),
              patch.object(LAUNCHER, "reviewed_checkout"),
              patch.object(LAUNCHER, "reviewed_jar"),
              patch.object(LAUNCHER, "trusted_java", return_value="/usr/bin/java"),
              patch.object(LAUNCHER, "approved_fixture", return_value=([], (0, 10**12))),
              patch.object(LAUNCHER, "verify_fixture_database", side_effect=ValueError("mismatch")),
              patch.object(LAUNCHER, "owner_secret", return_value="only-db-password") as read,
              patch.object(LAUNCHER.os, "execve") as execute):
            with self.assertRaisesRegex(ValueError, "mismatch"):
                LAUNCHER.launch(self.args, self.root)
            read.assert_called_once_with(self.password, self.root)
            execute.assert_not_called()

    def test_window_expiry_during_database_check_refuses_provider_secret(self):
        with (patch.dict(os.environ, {}, clear=True),
              patch.object(LAUNCHER.sys.stdin, "isatty", return_value=True),
              patch.object(LAUNCHER, "reviewed_checkout"),
              patch.object(LAUNCHER, "reviewed_jar"),
              patch.object(LAUNCHER, "trusted_java", return_value="/usr/bin/java"),
              patch.object(LAUNCHER, "approved_fixture", return_value=([], (0, 100))),
              patch.object(LAUNCHER, "datetime") as clock,
              patch.object(LAUNCHER, "verify_fixture_database") as verify,
              patch.object(LAUNCHER, "owner_secret", return_value="only-db-password") as read,
              patch.object(LAUNCHER.os, "execve") as execute):
            clock.now.side_effect = [datetime.fromtimestamp(99), datetime.fromtimestamp(100)]
            with self.assertRaisesRegex(ValueError, "window closed"):
                LAUNCHER.launch(self.args, self.root)
            verify.assert_called_once()
            read.assert_called_once_with(self.password, self.root)
            execute.assert_not_called()

    def test_verify_database_rejects_extra_owner_wrong_route_and_missing_migration(self):
        rows = [
            ["MANUAL", "real-id", "AB123", "KRK", "CAG", "EXACT_INSTANT", "PLANNED", 100, 200, None, None],
            ["MANUAL", "first-id", None, "KRK", "FRA", "DATE_ONLY", "COMPLETED", None, None, "2019-03-16", "2019-03-16"],
            ["MANUAL", "second-id", None, "FRA", "CDG", "DATE_ONLY", "COMPLETED", None, None, "2019-03-17", "2019-03-17"],
        ]
        data = {"flights": list(reversed(rows)), "user_count": 1, "owner": LAUNCHER.LOCAL_FIXTURE_OWNER,
                "all_active": True, "migrations": 3}
        with (patch.object(LAUNCHER.os, "access", return_value=True),
              patch.object(LAUNCHER.subprocess, "run",
                           return_value=SimpleNamespace(stdout=json.dumps(data))) as query):
            LAUNCHER.verify_fixture_database(self.args, "secret-db-only", rows)
            args, kwargs = query.call_args
            self.assertIn("127.0.0.1", args[0])
            self.assertIn("SELECT * FROM flight_activity LIMIT 4", args[0][-1])
            self.assertNotIn("secret-db-only", args[0])
            self.assertIn("default_transaction_read_only=on", kwargs["env"]["PGOPTIONS"])
            for override in (
                {"flights": [*rows, rows[0]]}, {"flights": [rows[0][:4] + ["LHR"] + rows[0][5:], *rows[1:]]},
                {"flights": [[rows[0][0], "different-identity", *rows[0][2:]], *rows[1:]]},
                {"flights": [["DEMO", *rows[0][1:]], *rows[1:]]},
                {"user_count": 2}, {"owner": "22222222-2222-4222-8222-222222222222"},
                {"all_active": False}, {"migrations": 2},
            ):
                query.return_value = SimpleNamespace(stdout=json.dumps(data | override))
                with self.subTest(override=override), self.assertRaisesRegex(ValueError, "provider remains off"):
                    LAUNCHER.verify_fixture_database(self.args, "secret-db-only", rows)
            query.return_value = SimpleNamespace(stdout="not JSON")
            with self.assertRaisesRegex(ValueError, "provider remains off"):
                LAUNCHER.verify_fixture_database(self.args, "secret-db-only", rows)

    def test_fixture_window_is_left_closed_and_right_open_from_exact_reviewed_commit(self):
        flight = {
            "flightNumber": "AB123", "originIata": "KRK", "destinationIata": "CAG",
            "timePrecision": "EXACT_INSTANT", "status": "PLANNED",
        }
        synthetic = {
            "flightNumber": None, "originIata": "KRK", "destinationIata": "FRA",
            "timePrecision": "DATE_ONLY", "status": "COMPLETED",
            "departure": {"localDateTime": "2019-03-16"}, "arrival": {"localDateTime": "2019-03-16"},
        }
        fixture = {
            "schema": 1, "manualFlight": {"clientMutationId": "00000000-0000-4000-8000-000000000001", "flight": flight},
            "syntheticFlights": [
                {"clientMutationId": "00000000-0000-4000-8000-000000000002", "flight": synthetic},
                {"clientMutationId": "00000000-0000-4000-8000-000000000003", "flight": synthetic | {"destinationIata": "CDG"}},
            ],
            "earliestPaidOpenUtc": "2026-12-22T18:10:00+00:00",
            "latestPaidOpenUtc": "2026-12-23T01:10:00+00:00",
            "scheduledDepartureUtc": "2026-12-22T21:10:00+00:00",
            "scheduledArrivalUtc": "2026-12-22T23:40:00+00:00",
        }
        with patch.object(LAUNCHER, "git", return_value=json.dumps(fixture)) as git:
            self.assertEqual(LAUNCHER.approved_fixture(
                self.root, self.args.reviewed_commit, datetime.fromisoformat(fixture["earliestPaidOpenUtc"]),
            )[0][0][:5], ["MANUAL", "00000000-0000-4000-8000-000000000001", "AB123", "KRK", "CAG"])
            git.assert_called_once_with(self.root, "show", f"{self.args.reviewed_commit}:{LAUNCHER.APPROVED_FIXTURE}")
            with self.assertRaisesRegex(ValueError, "No current one-flight fixture"):
                LAUNCHER.approved_fixture(
                    self.root, self.args.reviewed_commit, datetime.fromisoformat(fixture["latestPaidOpenUtc"]),
                )

    def test_rejects_bad_hash_unsafe_secret_and_wrong_artifact(self):
        with self.assertRaises(ValueError):
            LAUNCHER.reviewed_jar(self.jar, "0" * 64, self.root)
        self.key.chmod(0o644)
        with self.assertRaises(ValueError):
            LAUNCHER.owner_secret(self.key, self.root)
        symbolic = self.private / "symbolic"
        symbolic.symlink_to(self.password)
        with self.assertRaises(OSError):
            LAUNCHER.owner_secret(symbolic, self.root)
        self.jar.unlink()
        with zipfile.ZipFile(self.jar, "w") as archive:
            archive.writestr("BOOT-INF/classes/unrelated", "")
        self.jar.chmod(0o600)
        with self.assertRaisesRegex(ValueError, "retention migrations"):
            LAUNCHER.reviewed_jar(self.jar, hashlib.sha256(self.jar.read_bytes()).hexdigest(), self.root)
        shared = self.root / "app.jar"
        shared.write_bytes(self.jar.read_bytes())
        shared.chmod(0o600)
        with self.assertRaisesRegex(ValueError, "checkout"):
            LAUNCHER.reviewed_jar(shared, hashlib.sha256(shared.read_bytes()).hexdigest(), self.root)


if __name__ == "__main__":
    unittest.main()

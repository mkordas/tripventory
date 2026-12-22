import argparse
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
                  patch.object(LAUNCHER.os, "chdir"),
                  patch.object(LAUNCHER.os, "execve") as execute):
                LAUNCHER.launch(self.args, self.root)
                executable, argv, env = execute.call_args.args
                self.assertEqual(executable, "/usr/bin/java")
                self.assertIn("--server.address=127.0.0.1", argv)
                self.assertNotIn("synthetic", " ".join(argv))
                prefix = LAUNCHER.AERO
                self.assertEqual(env[prefix + "API_KEY"], "synthetic-rapid-token")
                self.assertEqual(env["SPRING_DATASOURCE_PASSWORD"], "synthetic-db-pass")
                self.assertNotIn("UNRELATED_KEY", env)
                self.assertNotIn("JAVA_TOOL_OPTIONS", env)
                for key, value in {
                    "ENABLED": "true", "JOURNEY_ONLY": "true", "JOURNEY_BUDGET_SCOPE": "local",
                    "QUOTA_REQUESTS": "2", "QUOTA_WINDOW": "24h",
                    "BASE_URL": "https://aerodatabox.p.rapidapi.com", "RAPID_API": "true",
                    "JOURNEY_DAILY_REQUESTS": "2", "JOURNEY_WINDOW_REQUESTS": "50",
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

"""Synthetic tests for the protected-main live preview lifecycle. Never provision or use a key."""

import hashlib
import io
import os
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
LAUNCH = ROOT / "scripts" / "preview-live-launch.sh"
RUNTIME = ROOT / "scripts" / "preview-live-runtime.sh"
HEAD = "a" * 40
GUARDS = (
    "db/migration/V1093_2__persist_aerodatabox_journey_budget.sql",
    "db/migration/V1093_3__expire_aerodatabox_tracking_and_bind_leg_cooldown.sql",
    "db/migration/V1093_4__isolate_live_tracking_by_provider.sql",
    "io/tripventory/aviation/infrastructure/aerodatabox/JdbcAeroDataBoxJourneyBudget.class",
    "io/tripventory/aviation/infrastructure/aerodatabox/AeroDataBoxLiveFlightTrackingProvider.class",
    "io/tripventory/aviation/application/LivePreviewFlightSelection.class",
    "io/tripventory/backend/LivePreviewFlightConfiguration.class",
)


class PreviewLiveLifecycleTest(unittest.TestCase):
    def archive(self, path, *, guards=GUARDS, head=HEAD, extra=None):
        jar = io.BytesIO()
        with zipfile.ZipFile(jar, "w") as archive:
            for name in guards:
                archive.writestr("BOOT-INF/classes/" + name, b"synthetic")
        files = {
            "app.jar": jar.getvalue(),
            "head": (head + "\n").encode(),
            "backend-key": (("b" * 64) + "\n").encode(),
            "web/preview-web-mode.txt": b"production-v1\n",
            "web/index.html": b"<html>fixture</html>",
            "web/composeApp.js": b"fixture",
        }
        with tarfile.open(path, "w:gz") as archive:
            for name, body in files.items():
                entry = tarfile.TarInfo("./" + name)
                entry.size = len(body)
                archive.addfile(entry, io.BytesIO(body))
            if extra is not None:
                archive.addfile(extra)
        return hashlib.sha256(path.read_bytes()).hexdigest()

    def verify(self, path, checksum):
        env = os.environ.copy()
        env.pop("GH_TOKEN", None)
        env.pop("TRIPVENTORY_AERODATABOX_API_KEY", None)
        return subprocess.run(
            ["bash", str(LAUNCH), "verify-bundle", str(path), checksum, HEAD],
            capture_output=True, text=True, env=env, check=False,
        )

    def test_exact_archive_with_all_guard_migrations_and_classes_passes(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "preview.tar.gz"
            result = self.verify(path, self.archive(path))
            self.assertEqual(result.returncode, 0, result.stderr)

    def test_wrong_checksum_wrong_head_and_missing_guard_fail_closed(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "preview.tar.gz"
            self.archive(path)
            self.assertNotEqual(self.verify(path, "0" * 64).returncode, 0)
            self.assertNotEqual(self.verify(path, self.archive(path, head="b" * 40)).returncode, 0)
            for guard in GUARDS:
                with self.subTest(guard=guard):
                    checksum = self.archive(path, guards=tuple(item for item in GUARDS if item != guard))
                    self.assertNotEqual(self.verify(path, checksum).returncode, 0)

    def test_archive_rejects_path_escape_and_links_even_with_matching_checksum(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "preview.tar.gz"
            for name, entry_type in (("./web/../../outside", tarfile.REGTYPE), ("./web/linked", tarfile.SYMTYPE),
                                     ("./web/linked", tarfile.LNKTYPE)):
                with self.subTest(entry_type=entry_type):
                    entry = tarfile.TarInfo(name)
                    entry.type = entry_type
                    entry.linkname = "/outside"
                    self.assertNotEqual(self.verify(path, self.archive(path, extra=entry)).returncode, 0)

    def test_scripts_parse_without_using_a_preview_or_credentials(self):
        for script in (LAUNCH, RUNTIME):
            result = subprocess.run(["bash", "-n", str(script)], capture_output=True, text=True, check=False)
            self.assertEqual(result.returncode, 0, result.stderr)


if __name__ == "__main__":
    unittest.main()

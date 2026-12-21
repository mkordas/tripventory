import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class PlaceArtShellTest(unittest.TestCase):
    def test_command_names_are_checked_before_gradle(self):
        launcher = Path(__file__).resolve().parents[1] / "place-art.sh"
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            (root / "scripts").mkdir()
            shutil.copyfile(launcher, root / "scripts/place-art.sh")
            gradle = root / "gradlew"
            gradle.write_text("#!/usr/bin/env bash\ntouch gradle-started\nexit 97\n")
            gradle.chmod(0o755)
            env = dict(os.environ, TRIPVENTORY_VERIFY_MODE="")

            def invoke(*args):
                return subprocess.run(
                    ["bash", "scripts/place-art.sh", *args],
                    cwd=root, env=env, capture_output=True, text=True, check=False,
                )

            for args in [("pak",), ("recognize",), ("recognize", "preapre")]:
                with self.subTest(args=args):
                    result = invoke(*args)
                    self.assertEqual(2, result.returncode, result.stderr)
                    self.assertIn("place-art.sh", result.stderr)
                    self.assertFalse((root / "gradle-started").exists())

            for args in [("--help",), ("recognize", "prepare", "--help")]:
                with self.subTest(args=args):
                    result = invoke(*args)
                    self.assertEqual(0, result.returncode, result.stderr)
                    self.assertIn("Usage:", result.stdout)
                    self.assertFalse((root / "gradle-started").exists())

            self.assertEqual(97, invoke("recognize", "prepare").returncode)
            self.assertTrue((root / "gradle-started").exists())

    def test_build_configuration_edits_invalidate_the_cached_classpath(self):
        self.assert_cache_tracks_config_changes()

    def test_stock_macos_hash_tool_can_read_and_invalidate_cache(self):
        with tempfile.TemporaryDirectory() as work:
            path = Path(work)
            for name in ("awk", "bash", "dirname", "git", "mkdir", "shasum"):
                command = shutil.which(name)
                if command is None:
                    self.skipTest(f"Restricted PATH fixture requires {name}")
                (path / name).symlink_to(command)
            self.assertIsNone(shutil.which("sha256sum", path=work))
            self.assert_cache_tracks_config_changes(path_override=work)

    def assert_cache_tracks_config_changes(self, path_override=None):
        launcher = Path(__file__).resolve().parents[1] / "place-art.sh"
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            (root / "scripts").mkdir()
            shutil.copyfile(launcher, root / "scripts/place-art.sh")
            cache = root / "composeApp/build/place-art"
            cache.mkdir(parents=True)
            (root / "composeApp/build/classes/kotlin/jvm/main").mkdir(parents=True)
            gradle = root / "gradlew"
            gradle.write_text(
                "#!/usr/bin/env bash\nprintf 'build\\n' >> build-count\n"
                "printf 'classpath\\n' > composeApp/build/place-art/classpath.argfile\n"
                "printf '/bin/true\\n' > composeApp/build/place-art/java-bin.txt\n"
            )
            gradle.chmod(0o755)
            subprocess.run(["git", "init", "-q"], cwd=root, check=True)
            (root / "gradle/wrapper").mkdir(parents=True)
            wrapper = root / "gradle/wrapper/gradle-wrapper.properties"
            properties = root / "gradle.properties"
            wrapper.write_text("distributionUrl=first\n")
            properties.write_text("org.gradle.jvmargs=-Xmx512m\n")
            subprocess.run(["git", "add", "."], cwd=root, check=True)
            subprocess.run(
                ["git", "-c", "user.name=Test", "-c", "user.email=test@example.test",
                 "commit", "-qm", "fixture"], cwd=root, check=True,
            )

            env = dict(os.environ, TRIPVENTORY_VERIFY_MODE="", PLACE_ART_REBUILD="0")
            if path_override is not None:
                env["PATH"] = path_override

            def builds():
                subprocess.run(
                    ["bash", "scripts/place-art.sh", "validate", "--shard", "golden"],
                    cwd=root, env=env,
                    capture_output=True, text=True, check=True,
                )
                return (root / "build-count").read_text().splitlines().count("build")

            self.assertEqual(1, builds())
            self.assertEqual(1, builds())
            properties.write_text("org.gradle.jvmargs=-Xmx1024m\n")
            self.assertEqual(2, builds())
            self.assertEqual(2, builds())
            wrapper.write_text("distributionUrl=second\n")
            self.assertEqual(3, builds())

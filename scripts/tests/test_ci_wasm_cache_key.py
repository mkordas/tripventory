"""Cache keys must reuse unrelated edits but invalidate any web build input."""

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "ci-wasm-cache-key.py"


class WasmCacheKeyTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.git("init", "-q")
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.write("composeApp/src/commonMain/App.kt", "initial")
        self.commit()

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.root)

    def write(self, name, content):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    def commit(self):
        self.git("add", "-A")
        self.git("commit", "-qm", "fixture")

    def key(self):
        return subprocess.check_output([sys.executable, str(SCRIPT)], cwd=self.root).strip()

    def test_unrelated_sources_and_docs_do_not_invalidate(self):
        before = self.key()
        for path in ("backend/src/main/resources/catalogue/data.tsv", "e2eTest/src/test/Test.kt", "docs/guide.md",
                     "androidApp/src/main/AndroidManifest.xml", "iosApp/iosApp/App.swift",
                     "composeApp/src/androidMain/Android.kt", "composeApp/src/iosMain/Ios.kt",
                     "composeApp/src/jvmMain/Desktop.kt", "composeApp/src/jvmTest/DesktopTest.kt",
                     "composeApp/src/commonTest/UiTest.kt", "shared/src/commonTest/DomainTest.kt",
                     "shared/src/jvmTest/JvmTest.kt", "shared/src/jvmMain/Jvm.kt",
                     "shared/src/androidMain/Android.kt", "shared/src/iosMain/Ios.kt",
                     "scripts/tests/test_run_web_e2e.py", "scripts/run-web-e2e.sh",
                     "scripts/run-ios-xcode-tests.sh", "scripts/check-changed.sh",
                     "scripts/test-check-changed.sh", "scripts/test-check-help.sh",
                     "scripts/test-run-local-demo-options.sh", "scripts/e2e-run-metrics.py",
                     "scripts/test-backlog-item.sh", "scripts/test-claim-integration.sh",
                     "scripts/test-ci-changes.sh", "scripts/test-ci-art-shards.sh",
                     "scripts/test-release-plan.sh", "scripts/test-wait-ci.sh",
                     "scripts/place-art.sh",
                     "scripts/compare-gradle-snapshots.py",
                     ".github/workflows/gradle-dependency-snapshot.yml",
                     "scripts/ci-queue-report.py",
                     "scripts/data/coordinate-provenance.json", "scripts/test-store-readiness.py",
                     ".github/actions/release-check/action.yml",
                     ".github/workflows/pr-title.yml",
                     ".github/workflows/pr-body.yml", ".github/workflows/backlog-doctor.yml",
                     ".github/workflows/wasm-build-comparison.yml"):
            self.write(path, "changed")
            self.commit()
            self.assertEqual(before, self.key(), path)

    def test_every_build_input_invalidates(self):
        for path in ("composeApp/src/commonMain/App.kt", "composeApp/src/commonMain/composeResources/files/a.svg",
                     "shared/src/commonMain/Domain.kt", "gradle/libs.versions.toml", "gradle.properties",
                     "settings.gradle.kts", "backend/build.gradle.kts", "e2eTest/build.gradle.kts",
                     "kotlin-js-store/wasm/yarn.lock", "unknown-build-input.txt",
                     "composeApp/src/wasmJsMain/resources/index.html", "shared/src/wasmJsMain/Wasm.kt",
                     "composeApp/src/newMain/Future.kt", "androidApp/build.gradle.kts",
                     ".github/workflows/ci.yml", ".github/workflows/new.yml",
                     "scripts/new-build-helper.sh", "scripts/ci-wasm-cache-key.py",
                     "scripts/data/coordinate-provenance-bundled.json",
                     "composeApp/src/commonMain/composeResources/files/coordinate-provenance.json",
                     "scripts/check.sh", "scripts/run-local-demo.sh", "e2eTest/ci-shards.tsv"):
            before = self.key()
            self.write(path, "changed")
            self.commit()
            self.assertNotEqual(before, self.key(), path)

    def test_deletion_and_rename_invalidate(self):
        before = self.key()
        self.git("mv", "composeApp/src/commonMain/App.kt", "composeApp/src/commonMain/New.kt")
        self.commit()
        renamed = self.key()
        self.assertNotEqual(before, renamed)
        self.git("rm", "composeApp/src/commonMain/New.kt")
        self.commit()
        self.assertNotEqual(renamed, self.key())

    def test_move_from_excluded_tree_into_production_invalidates(self):
        self.write("composeApp/src/jvmMain/Move.kt", "moved")
        self.commit()
        before = self.key()
        self.git("mv", "composeApp/src/jvmMain/Move.kt", "composeApp/src/commonMain/Move.kt")
        self.commit()
        self.assertNotEqual(before, self.key())

    def test_key_uses_committed_tree_not_working_directory(self):
        before = self.key()
        self.write("composeApp/src/commonMain/App.kt", "uncommitted")
        self.assertEqual(before, self.key())


class WasmDistributionTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.dist = self.root / "dist"
        self.dist.mkdir()
        self.marker = self.root / "manifest.json"
        for name in ("index.html", "composeApp.js", "app.wasm", "assets/a.bin"):
            path = self.dist / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(name.encode())
        self.marker.write_bytes(self.run_script("--manifest", self.dist).stdout)
        self.assertEqual(0, self.verify().returncode)

    def run_script(self, *args):
        return subprocess.run([sys.executable, str(SCRIPT), *map(str, args)], capture_output=True)

    def verify(self):
        return self.run_script("--verify", self.dist, self.marker)

    def test_exact_content_and_file_set_required(self):
        asset = self.dist / "assets/a.bin"
        original = asset.read_bytes()
        asset.write_bytes(b"corrupt")
        self.assertNotEqual(0, self.verify().returncode)
        asset.unlink()
        self.assertNotEqual(0, self.verify().returncode)
        asset.write_bytes(original)
        extra = self.dist / "extra.txt"
        extra.touch()
        self.assertNotEqual(0, self.verify().returncode)
        extra.unlink()
        self.assertEqual(0, self.verify().returncode)

    def test_missing_manifest_and_incomplete_distribution_fail(self):
        self.marker.unlink()
        self.assertNotEqual(0, self.verify().returncode)
        for name in ("index.html", "composeApp.js", "app.wasm"):
            path = self.dist / name
            original = path.read_bytes()
            path.write_bytes(b"")
            self.assertNotEqual(0, self.run_script("--manifest", self.dist).returncode)
            path.write_bytes(original)

    def test_symlink_is_rejected(self):
        (self.dist / "alias").symlink_to(self.dist / "app.wasm")
        self.assertNotEqual(0, self.run_script("--manifest", self.dist).returncode)


if __name__ == "__main__":
    unittest.main()

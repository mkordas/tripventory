import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class WebE2EAptCacheTest(unittest.TestCase):
    def test_only_web_matrix_restores_and_saves_package_downloads(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        browser = workflow.split("  verify-browser:\n", 1)[1]
        self.assertEqual(workflow.count("web-e2e-apt-cache.sh"), 2)
        names = [
            "Restore Web E2E APT download cache",
            "Seed verified APT archives before installation",
            "Prepare PostGIS image and Mesa software WebGL",
            "Run PostGIS-backed web E2E",
            "Collect Web E2E APT archives",
            "Save reusable Web E2E APT downloads",
        ]
        positions = [browser.index(name) for name in names]
        self.assertEqual(positions, sorted(positions))
        self.assertIn("TRIPVENTORY_E2E_INSTALL_DEPS:", browser)
        self.assertIn("!cancelled() && steps.collect-web-apt.outputs.available == 'true'", browser)

    def test_trusted_screenshot_renderer_reuses_same_cache_without_saving(self):
        renderer = (ROOT / ".github/workflows/render-pr-screenshots.yml").read_text()
        names = [
            "Identify hosted image for the read-only APT cache",
            "Restore Web E2E APT archives (read-only)",
            "Seed verified APT archives using trusted engine",
            "Install software WebGL",
            "Build exact branch production bundle",
            "Capture only requested scenarios",
        ]
        positions = [renderer.index(name) for name in names]
        self.assertEqual(positions, sorted(positions))
        ci = (ROOT / ".github/workflows/ci.yml").read_text()
        ci_key = next(line.strip() for line in ci.splitlines() if "key:" in line and "web-e2e-apt-v1-" in line)
        render_key = next(line.strip() for line in renderer.splitlines() if "key:" in line and "web-e2e-apt-v1-" in line)
        self.assertEqual(
            ci_key.replace("steps.web-apt-image", "steps.screenshot-apt-image")
                .replace("${{ matrix.browser }}", "chromium")
                .replace("hashFiles('gradle/libs.versions.toml')", "hashFiles('target/gradle/libs.versions.toml')"),
            render_key,
        )
        self.assertIn("hashFiles('target/gradle/libs.versions.toml')", renderer)
        self.assertIn('bash engine/scripts/web-e2e-apt-cache.sh restore', renderer)
        self.assertNotIn('actions/cache/save@', renderer)
        self.assertNotIn('web-e2e-apt-cache.sh save', renderer)
        self.assertIn('TRIPVENTORY_E2E_INSTALL_DEPS: "true"', renderer)
        self.assertIn("steps.screenshot-apt-image.outputs.version != ''", renderer)
        self.assertIn('"${VERSION_ID:-}" == 24.04', renderer)

    def test_cache_restore_never_installs_an_unverified_deb(self):
        helper = (ROOT / "scripts/web-e2e-apt-cache.sh").read_text()
        verified = helper.index('grep -qx "SHA256: $digest" <<<"$metadata" || continue')
        self.assertLess(helper.index('apt-cache show "$package=$version"'), verified)
        self.assertLess(verified, helper.index('sudo install -m 0644 -- "$deb"'))
        self.assertNotIn("dpkg -i", helper)

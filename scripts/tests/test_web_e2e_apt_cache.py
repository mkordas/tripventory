import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


class WebE2EAptCacheTest(unittest.TestCase):
    def test_only_web_matrix_restores_and_saves_package_downloads(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        browser = workflow.split("  verify-browser:\n", 1)[1].split("  verify-browser-gate:\n", 1)[0]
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

    def test_cache_restore_never_installs_an_unverified_deb(self):
        helper = (ROOT / "scripts/web-e2e-apt-cache.sh").read_text()
        verified = helper.index('grep -qx "SHA256: $digest" <<<"$metadata" || continue')
        self.assertLess(helper.index('apt-cache show "$package=$version"'), verified)
        self.assertLess(verified, helper.index('sudo install -m 0644 -- "$deb"'))
        self.assertNotIn("dpkg -i", helper)

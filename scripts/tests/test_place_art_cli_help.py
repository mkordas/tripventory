"""Run the place art CLI regression via the regular Python fixture discovery."""
import os
from pathlib import Path
import re
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[2]
KOTLIN_CLI = ROOT / "composeApp/src/jvmMain/kotlin/io/tripventory/compose/art/PlaceArtCliMain.kt"


class PlaceArtCliHelpTest(unittest.TestCase):
    def test_help_before_gradle_and_option_value_positions(self):
        fixture = Path(__file__).with_name("test_place_art_cli_help.sh")
        subprocess.run(["bash", str(fixture)], check=True)

    def test_all_documented_option_values_are_not_mistaken_for_help(self):
        source = KOTLIN_CLI.read_text(encoding="utf-8")
        usage = source.split('private const val USAGE = """', 1)[1].split('"""', 1)[0]
        switches = sorted(set(re.findall(r"(--[a-z][a-z-]+) <[^>]+>", usage)))
        self.assertIn("--out", switches)
        environment = dict(os.environ, TRIPVENTORY_VERIFY_MODE="ci-only")
        for switch in switches:
            with self.subTest(switch=switch):
                run = subprocess.run(
                    ["bash", str(ROOT / "scripts/place-art.sh"), "validate", switch, "--help"],
                    env=environment, capture_output=True, text=True, timeout=5,
                )
                self.assertEqual(2, run.returncode)
                self.assertIn("(CI-only mode)", run.stderr)

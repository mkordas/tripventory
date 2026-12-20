"""Run the place art CLI regression via the regular Python fixture discovery."""
from pathlib import Path
import subprocess
import unittest


class PlaceArtCliHelpTest(unittest.TestCase):
    def test_help_before_gradle_and_option_value_positions(self):
        fixture = Path(__file__).with_name("test_place_art_cli_help.sh")
        subprocess.run(["bash", str(fixture)], check=True)

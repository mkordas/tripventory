import pathlib
import subprocess
import sys
import unittest

CHECK = pathlib.Path(__file__).resolve().parents[1] / "check-phone-apk.py"
GOOD = "package: name='io.tripventory.app.phone' versionCode='42' versionName='0.10.2-test.42' platformBuildVersionName='16'\n"


class PhoneApkTest(unittest.TestCase):
    def run_check(self, text, number="42"):
        return subprocess.run([sys.executable, str(CHECK), number], input=text, text=True, capture_output=True)

    def test_correct_release(self):
        self.assertEqual(self.run_check(GOOD).returncode, 0)

    def test_wrong_package(self):
        self.assertNotEqual(self.run_check(GOOD.replace(".app.phone", ".app")).returncode, 0)

    def test_wrong_code(self):
        self.assertNotEqual(self.run_check(GOOD.replace("versionCode='42'", "versionCode='12'")).returncode, 0)

    def test_wrong_name(self):
        self.assertNotEqual(self.run_check(GOOD.replace("-test.42", "")).returncode, 0)

    def test_debuggable(self):
        self.assertNotEqual(self.run_check(GOOD + "application-debuggable\n").returncode, 0)

    def test_test_only(self):
        self.assertNotEqual(self.run_check(GOOD + "application-testOnly\n").returncode, 0)

    def test_absent_and_ambiguous_metadata(self):
        for text in ("", GOOD + GOOD, GOOD.replace("versionCode='42'", "versionCode='42' versionCode='12'")):
            with self.subTest(text=text):
                self.assertNotEqual(self.run_check(text).returncode, 0)

    def test_invalid_expected_code(self):
        for code in ("0", "04", "2000000001", "4x"):
            with self.subTest(code=code):
                self.assertNotEqual(self.run_check(GOOD, code).returncode, 0)


if __name__ == "__main__":
    unittest.main()

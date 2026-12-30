import base64
import hashlib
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


class PhoneCertificateTest(unittest.TestCase):
    # Synthetic bytes exercise DER hashing without storing a deploy key or cert.
    DER = b"synthetic certificate bytes for parser tests"
    PIN = hashlib.sha256(DER).hexdigest()
    PEM = "-----BEGIN CERTIFICATE-----\n" + base64.b64encode(DER).decode() + "\n-----END CERTIFICATE-----\n"

    def run_check(self, text, pin=None):
        return subprocess.run(
            [sys.executable, str(CHECK), "--cert-sha256", self.PIN if pin is None else pin],
            input=text, text=True, capture_output=True,
        )

    def output(self, label="V3.0 Signer: certificate"):
        return f"{label} SHA-256 digest: {self.PIN}\n{self.PEM}"

    def test_build_tools_37_and_legacy_signer_labels(self):
        for label in ("V3.0 Signer: certificate", "Signer #1 certificate"):
            with self.subTest(label=label):
                self.assertEqual(self.run_check(self.output(label)).returncode, 0)

    def test_rejects_missing_or_multiple_signers(self):
        row = f"Signer #2 certificate SHA-256 digest: {self.PIN}\n"
        for output in ("", self.PEM, self.output() + row, self.output() + self.output()):
            with self.subTest(output=output):
                self.assertNotEqual(self.run_check(output).returncode, 0)

    def test_rejects_source_stamp_and_unknown_signer(self):
        for label in ("Source Stamp Signer certificate", "Signer #2 certificate", "Unknown certificate"):
            self.assertNotEqual(self.run_check(self.output(label)).returncode, 0)

    def test_rejects_unpinned_or_malformed_digest(self):
        for pin in ("0" * 64, "", self.PIN.upper(), "a" * 63):
            self.assertNotEqual(self.run_check(self.output(), pin).returncode, 0)

    def test_rejects_missing_duplicate_invalid_or_mismatched_pem(self):
        for output in (
            self.output().replace(self.PEM, ""),
            self.output() + self.PEM,
            self.output().replace(base64.b64encode(self.DER).decode(), "%%%%"),
            self.output().replace(base64.b64encode(self.DER).decode(), "AAAA"),
            self.output().replace(base64.b64encode(self.DER).decode(), "A==="),
        ):
            with self.subTest(output=output):
                self.assertNotEqual(self.run_check(output).returncode, 0)


if __name__ == "__main__":
    unittest.main()

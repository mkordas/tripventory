from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]


class AndroidCiScopeTest(unittest.TestCase):
    def test_android_keeps_same_build_and_device_tasks(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        android = workflow.split("  verify-android:", 1)[1]
        self.assertIn("verifyAndroidBuild :androidApp:assembleDebugAndroidTest -Ptripventory.androidOnly=true", android)
        self.assertIn("verifyAndroidDevice -Ptripventory.androidOnly=true", android)
        self.assertIn("-Pandroid.testInstrumentationRunnerArguments.notClass=io.tripventory.android.TravelModeDeviceSetup", android)
        self.assertEqual(2, workflow.count("-Ptripventory.androidOnly=true"))

    def test_native_gps_visual_evidence_is_collected_from_connected_test_output(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        android = workflow.split("  verify-android:", 1)[1].split("  verify-ios:", 1)[0]
        self.assertIn("tripventoryGpsSyntheticEvidence=true", android)
        self.assertIn("**/build/outputs/connected_android_test_additional_output/**/tripventory-gps-synthetic-*.png", android)
        self.assertIn("Verify native GPS visual evidence was collected", android)

    def test_android_scope_excludes_unrelated_modules_without_changing_default(self):
        settings = (ROOT / "settings.gradle.kts").read_text()
        self.assertIn("listOf(webOnly, backendOnly, iosSimOnly, jvmOnly, e2eOnly, androidOnly)", settings)
        self.assertIn('val excluded = listOf(":backend", ":e2eTest", ":iosApp")', settings)
        self.assertIn('} else if (androidOnly) {\n    include(":shared", ":composeApp", ":androidApp")', settings)
        self.assertIn('} else {\n    include(":backend", ":shared", ":composeApp", ":androidApp", ":e2eTest")', settings)

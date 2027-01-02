#!/usr/bin/env python3
import plistlib
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def require(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def main() -> None:
    android_build = (ROOT / "androidApp/build.gradle.kts").read_text(encoding="utf-8")
    require("targetSdk = 36" in android_build, "Android target SDK must be 36")
    require("version = release(37) { minorApiLevel = 2 }" in android_build, "Android compile SDK must be 37.2")
    signing_names = {
        "ANDROID_KEYSTORE_FILE",
        "ANDROID_KEYSTORE_PASSWORD",
        "ANDROID_KEY_ALIAS",
        "ANDROID_KEY_PASSWORD",
    }
    for name in signing_names:
        require(f'providers.environmentVariable("{name}")' in android_build, f"Missing {name} signing input")
    require("error(\"Android release signing requires" in android_build, "Partial signing input must fail closed")
    # Google Play asks for a declaration when an upload contains this permission, even if the feature is off.
    if "ACCESS_BACKGROUND_LOCATION" in (ROOT / "androidApp/src/main/AndroidManifest.xml").read_text(encoding="utf-8"):
        readiness = (ROOT / "docs/ops/STORE_READINESS.md").read_text(encoding="utf-8")
        require("ACCESS_BACKGROUND_LOCATION" in readiness, "Store readiness must track the background-location declaration")
    release_plan = (ROOT / "scripts/release-plan.sh").read_text(encoding="utf-8")
    require(":androidApp:bundleRelease" in release_plan, "Release graph must include Android bundle")
    # The disabled hosted preflight checks presence of the existing encrypted secret;
    # only a future authorized signing step may materialize it as a local file.
    hosted_names = (signing_names - {"ANDROID_KEYSTORE_FILE"}) | {"ANDROID_KEYSTORE_B64"}
    match = re.search(r"required=\(([^)]*)\)", release_plan)
    require(match is not None, "Missing provisional release configuration list")
    release_names = set(match.group(1).split())
    workflow = (ROOT / ".github/workflows/release.yml").read_text(encoding="utf-8")
    exported = {name for name, secret in re.findall(r"^\s+(ANDROID_[A-Z0-9_]+):\s*\$\{\{ secrets\.([A-Z0-9_]+) \}\}$", workflow, re.M) if name == secret}
    require({name for name in release_names if name.startswith("ANDROID_")} == hosted_names == exported,
            "Hosted preflight must match workflow secret names; local signing uses a file instead")
    require("ANDROID_KEYSTORE_FILE" not in release_names, "Disabled hosted preflight must not require a materialized key")

    with (ROOT / "iosApp/Tripventory/PrivacyInfo.xcprivacy").open("rb") as manifest_file:
        manifest = plistlib.load(manifest_file)
    require(manifest["NSPrivacyTracking"] is False, "iOS privacy manifest declares tracking")
    require(manifest["NSPrivacyTrackingDomains"] == [], "iOS tracking domains must be empty")
    collected = {entry["NSPrivacyCollectedDataType"]: entry for entry in manifest["NSPrivacyCollectedDataTypes"]}
    expected_collected = {
        "NSPrivacyCollectedDataTypePreciseLocation",
        "NSPrivacyCollectedDataTypeAudioData",
        "NSPrivacyCollectedDataTypeUserID",
        "NSPrivacyCollectedDataTypeEmailAddress",
        "NSPrivacyCollectedDataTypeName",
        "NSPrivacyCollectedDataTypeOtherUserContent",
    }
    require(set(collected) == expected_collected, "iOS collected-data declarations changed unexpectedly")
    for entry in collected.values():
        require(entry["NSPrivacyCollectedDataTypeLinked"] is True, "iOS linked data declaration changed unexpectedly")
        require(entry["NSPrivacyCollectedDataTypeTracking"] is False, "iOS tracking declaration changed unexpectedly")
        require(entry["NSPrivacyCollectedDataTypePurposes"] == ["NSPrivacyCollectedDataTypePurposeAppFunctionality"], "iOS purpose declaration changed unexpectedly")
    require(manifest["NSPrivacyAccessedAPITypes"] == [{
        "NSPrivacyAccessedAPIType": "NSPrivacyAccessedAPICategoryDiskSpace",
        "NSPrivacyAccessedAPITypeReasons": ["E174.1"],
    }], "Only local pre-write capacity checks are declared for local MP4 export")
    movie = (ROOT / "iosApp/Tripventory/MotionMovie.swift").read_text(encoding="utf-8")
    require(".volumeAvailableCapacityKey" in movie and "NativeMotionHost" in movie and
            "isExcludedFromBackup = true" in movie and ".requestAuthorization(for: .addOnly)" in movie,
            "Production native export disk-space and add-only Photos usage must remain local and purpose-limited")
    normal_app = (ROOT / "iosApp/Tripventory/TripventoryApp.swift").read_text(encoding="utf-8")
    require("IosMotionHost.shared.install(host: NativeMotionHost.shared)" in normal_app,
            "Normal application must install the native export host")

    language = (ROOT / "composeApp/src/iosMain/kotlin/io/tripventory/compose/platform/PlatformLanguage.kt").read_text(encoding="utf-8")
    require("NSLocale.preferredLanguages" in language and "AppleLanguages" not in language and "NSUserDefaults" not in language,
            "Use the supported system language API rather than a system-written defaults key")

    with (ROOT / "iosApp/Tripventory/Info.plist").open("rb") as info_file:
        info = plistlib.load(info_file)
    require(info["ITSAppUsesNonExemptEncryption"] is False, "iOS export-compliance key must be false")
    require("choose" in info["NSPhotoLibraryAddUsageDescription"] and "NSPhotoLibraryUsageDescription" not in info,
            "Native video export requires only the explicit add-only Photos purpose")
    when_in_use = info["NSLocationWhenInUseUsageDescription"]
    always = info["NSLocationAlwaysAndWhenInUseUsageDescription"]
    require("Around Me" in when_in_use and "Travel Mode" in when_in_use and "start recording" in when_in_use, "English when-in-use location prompt is incomplete")
    require("Travel Mode" in always and "never leave your device" in always, "English always location prompt is incomplete")

    require("screen is locked" in when_in_use, "Explain locked-screen recording in the initial location prompt")
    with (ROOT / "iosApp/Tripventory/Info-Debug.plist").open("rb") as debug_file:
        debug = plistlib.load(debug_file)
    for config in (info, debug):
        require("location" in config.get("UIBackgroundModes", []), "Route recording requires background location support")
        require(config["NSLocationWhenInUseUsageDescription"] == when_in_use and
                config["NSLocationAlwaysAndWhenInUseUsageDescription"] == always,
                "Debug and release location prompts must match")
        require(config["NSPhotoLibraryAddUsageDescription"] == info["NSPhotoLibraryAddUsageDescription"] and
                "NSPhotoLibraryUsageDescription" not in config, "Debug and release require the same add-only Photos purpose")
    require("$(PRODUCT_BUNDLE_IDENTIFIER).motion.*" in debug.get("BGTaskSchedulerPermittedIdentifiers", []),
            "Debug native movie diagnostics require their background task identifier")

    locale_files = sorted((ROOT / "iosApp/Tripventory").glob("*.lproj/InfoPlist.strings"))
    require([path.parent.stem for path in locale_files] == ["de", "es", "fr", "it", "pl", "pt"], "iOS locale set changed unexpectedly")
    for path in locale_files:
        content = path.read_text(encoding="utf-8")
        require('"NSLocationWhenInUseUsageDescription"' in content, f"{path} missing when-in-use location prompt")
        require('"NSLocationAlwaysAndWhenInUseUsageDescription"' in content, f"{path} missing always location prompt")
        require('"NSPhotoLibraryAddUsageDescription"' in content, f"{path} missing add-only Photos purpose")

    project = (ROOT / "iosApp/Tripventory.xcodeproj/project.pbxproj").read_text(encoding="utf-8")
    require(re.search(r"isa = PBXResourcesBuildPhase;[^}]*PrivacyInfo\.xcprivacy in Resources", project), "Privacy manifest is not in the actual target Resources phase")
    checklist = (ROOT / "docs/ops/STORE_READINESS.md").read_text(encoding="utf-8")
    require("does **not** claim" in checklist, "Checklist must not overclaim store readiness")
    for phrase in ["Draft Android Data safety answers", "Draft iOS App Privacy answers", "Operator handoff", "Unresolved blockers"]:
        require(phrase in checklist, f"Checklist section missing: {phrase}")
    require("Pending review" in checklist and "exact draft state" in checklist, "Keep provider classifications and submission evidence provisional")
    require("TV-1070/R9" in checklist, "Checklist must retain physical release gates")
    secret_pattern = re.compile(r"(storePassword|keyPassword)\s*=\s*\"[^$]")
    require(not secret_pattern.search(android_build), "Android signing contains a literal password")
    print("Store readiness contract passed.")


if __name__ == "__main__":
    main()

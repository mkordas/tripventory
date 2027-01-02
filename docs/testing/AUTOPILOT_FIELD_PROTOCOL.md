# Tripventory Autopilot — Field Qualification & Release Protocol (TV-825 / TV-889 / TV-1066)

> **Important honesty boundary:** Simulator and JVM/Wasm test passes NEVER prove hardware GPS accuracy, OEM background wake reliability, battery drain, or Play/App Store approval. Keep `AutopilotFeatureFlags.autoVisitEnabled = false` in production until every required gate below is signed off with real evidence.

## 1. TV-825 Field Qualification Protocol (Android & iOS)
- **Pilot phase:** minimum **30 positive** visits + **60 negative** non-visits (drive-by beside castle, ferry past island, flyover, queue outside museum, adjacent hotel).
- **Independent held-out phase (per platform):** minimum **100 actual visits** + **300 non-visits** across at least 2 Android phones (Android 12/13 + 14+, ≥1 non-Google OEM) and 2 iOS devices (recent iOS release).
- **Acceptance targets:** **0 false `AUTO` awards** and **≥80% recall** on qualified `AUTO` profiles. Suggestions are reported separately. Report precision, recall, confidence intervals, per-profile errors, device model, and OS version.
- **Fallback:** If a profile or platform misses the target, downgrade that profile/platform to `SUGGEST` or `OFF` and re-run independent held-out qualification.

## 2. Battery Benchmark Protocol (24 h Baseline + Travel Day)
- Run matched control vs Autopilot-enabled sessions on physical Android and iOS hardware with locked screen.
- Record: device model, OS version, battery health, screen-on time, total duration, distance, network condition, ambient temperature, and delta percentage points vs control.
- **Targets (Smart profile):** `< 3 pp` incremental drain over a quiet 24 h baseline; `< 10–15 pp` over a full sightseeing travel day. Measure Precision and Battery Saver separately.

## 3. TV-1066 Real-Flight Verification Checklist
- Verify arming at scheduled departure − 4 h (3 km departure and arrival fences).
- Verify departure evidence, arrival window (`-1 h .. +6 h`), `< 50 km/h` ground speed, `≥ 1,000 km` route guard, 2-min cancellable announce countdown, and 30-min ask expiry.
- Verify no false boarding from terminal dwell, airplane mode, or GPS loss alone.
- Verify clean handling of delay, cancellation, diversion, airside transit, and scenic loop.

## 4. Store Disclosures, Privacy & Encryption (`TV-1199`, `TV-824`, `TV-889`)
- **Encryption at rest:** Android Keystore AES-256-GCM + HMAC-SHA256 (`AutoVisitCryptoBridge`); iOS Keychain `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` + CryptoKit AES-256-GCM (`IosKeychainAutoVisitCipher`). Verify tamper/key-loss turns detection OFF and drops only unsent auto receipts.
- **Google Play:** Complete `ACCESS_BACKGROUND_LOCATION` prominent disclosure video + declaration form before uploading release bundles.
- **App Store:** Confirm localized `NSLocationAlwaysAndWhenInUseUsageDescription`, `PrivacyInfo.xcprivacy`, and Live Activity usage strings.

## 5. Wear OS / Garmin Companion Boundary (`AP16`)
- Phone-side protocol (`WatchCompanionContract`, `WatchCompanionSession`, `WatchCompanionBridge`) is implemented and tested.
- **Blocked on owner decision:** Creating a Wear OS Gradle module or integrating the Garmin Connect IQ SDK requires explicit owner approval for new platform targets, dependencies, and store distribution scope.

## 6. Kill Switches & Rollback (`AP20`)
- Independent switches in `AutopilotFeatureFlags`: `recordingEnabled`, `autoVisitEnabled` (default `false`), `smartFlightSplitEnabled`, `smartAlertsEnabled`, `travelTogetherEnabled`, and per-platform/per-profile `profileOverrides`.
- Rollback never deletes recorded history and never re-enables revoked consents.

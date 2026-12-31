# Android and iOS store readiness (TV-1010)

This checklist prepares evidence only. It does **not** claim that Tripventory has a signed release build, a store account, a completed store form, or installed physical-device evidence.

## Current checked-in state

- Android release configuration is credential-free in Git. `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` must be supplied together from an operator-controlled environment; partial input or a missing file fails configuration. Source: `androidApp/build.gradle.kts`.
- Android currently targets SDK 36 and compiles against Android 37.2; release minification and resource shrinking are enabled. Source: `androidApp/build.gradle.kts`.
- The credential-free release graph includes `:androidApp:bundleRelease` without task execution. Source: `scripts/release-plan.sh`.
- The disabled hosted release preflight checks presence of the existing `ANDROID_KEYSTORE_B64` secret and three accompanying signing names; it does not decode or materialize the key. Local Gradle signing instead requires `ANDROID_KEYSTORE_FILE` and validates a readable file. TV-275 still blocks any actual signing or publication. Source: `scripts/release-plan.sh`.
- iOS bundles `PrivacyInfo.xcprivacy`, declares no tracking domains, and uses the supported `NSLocale.preferredLanguages` API for language selection, without claiming a UserDefaults required-reason exemption. Source: `iosApp/Tripventory/PrivacyInfo.xcprivacy`, `composeApp/src/iosMain/kotlin/io/tripventory/compose/platform/PlatformLanguage.kt`, and `iosApp/Tripventory.xcodeproj/project.pbxproj`.
- iOS declares precise location, audio, internal user ID, optional name/email, and stored user travel content as linked, app-functionality data and no data for tracking. Source: `iosApp/Tripventory/PrivacyInfo.xcprivacy`.
- iOS location prompts explain Around Me, explicitly recorded journeys, and opt-in Travel Mode, including that raw automatic-visit samples do not leave the device. English is in `iosApp/Tripventory/Info.plist`; DE, ES, FR, IT, PL, and PT are in the matching `*.lproj/InfoPlist.strings`.
- iOS export-compliance metadata sets `ITSAppUsesNonExemptEncryption` to `false`: the app uses platform networking and standard Google Sign-In, not custom encryption. Source: `iosApp/Tripventory/Info.plist`, `composeApp/src/iosMain/kotlin/io/tripventory/compose/GoogleAuthProvider.kt`, and `backend/src/main/kotlin/io/tripventory/identity/application/GoogleIdTokenVerifier.kt`.

## Draft Android Data safety answers

These are store-form drafts derived from the TV-1009 engineering-sourced privacy policy. Do not publish them before owner/legal review and a signed build check. The sharing column remains conditional until the actual provider data flows and any service-provider or user-initiated exceptions have been established. The [Google Play Data safety guidance](https://support.google.com/googleplay/android-developer/answer/10787469) governs those classifications.

| Data type | Collected | Optional | Shared with third parties | Purpose and evidence |
|---|---:|---:|---:|---|
| Approximate / precise location | Yes | Yes | Pending review | Around Me and OD-40 local detection use a one-shot or explicit recording flow; recorded road-trip track points are stored for the signed-in account; automatic-visit raw samples are not uploaded. Evidence: `androidApp/src/main/AndroidManifest.xml`, `composeApp/src/androidMain/kotlin/io/tripventory/compose/platform/OneShotLocationBridge.kt`, `androidApp/src/main/kotlin/io/tripventory/android/AndroidGpsLocationRecorder.kt`, `backend/src/main/kotlin/io/tripventory/roadtrips/infrastructure/jdbc/JdbcRoadTripRepository.kt`, and OD-40 in `docs/architecture/OWNER_DECISIONS.md`. |
| Audio | Yes | Yes | Pending review | A short optional spoken note is encoded once for travel-text parsing and is not retained as audio. Evidence: `composeApp/src/commonMain/kotlin/io/tripventory/compose/VoiceInput.kt`, `backend/src/main/kotlin/io/tripventory/intelligence/api/TravelProposalController.kt`, and `backend/src/main/kotlin/io/tripventory/intelligence/application/TravelTextExtractor.kt`. |
| Other user content | Yes | Yes | Pending review | Travel records, flights, visits, imports, proposals, and related content are stored for the signed-in account after user action. Evidence: `docs/legal/PRIVACY_POLICY.md` and its cited API/repository paths. |
| Personal info: User IDs | Yes | No | Pending review | The signed-in account is represented by an internal user ID. Evidence: `backend/src/main/kotlin/io/tripventory/identity/application/GoogleIdTokenVerifier.kt` and `backend/src/main/kotlin/io/tripventory/archive/infrastructure/jdbc/JdbcPersonalArchiveRepository.kt`. |
| Personal info: Name, email | Yes | Yes | Pending review | Optional first name, display name and email returned by the sign-in provider or stored for the account. Evidence: `docs/legal/PRIVACY_POLICY.md`, `GoogleIdTokenVerifier.kt`. |
| Device or other IDs | Pending SDK audit | — | Pending review | Do not classify the account identifier here; inspect actual SDK and device data before submission. |
| App interactions / analytics | No | — | — | First-party analytics from TV-717 is not implemented; do not declare it unless that changes before submission. Evidence: `docs/legal/PRIVACY_POLICY.md`. |
| Financial info, contacts, photos, health, or installed apps | No | — | — | No collection flow is present in the current privacy-policy evidence. |

Deletion answer: the account API provides synchronous hard erasure of user-owned records, the OIDC link, and auth sessions. Evidence: `backend/src/main/kotlin/io/tripventory/archive/api/PersonalArchiveController.kt` and `JdbcPersonalArchiveRepository.kt`. Do not claim end-to-end encryption; transport security follows platform HTTPS/network defaults.

## Draft iOS App Privacy answers

- Precise location: collected, linked to identity, not used for tracking, app functionality, optional.
- Audio data: collected, linked to identity, not used for tracking, app functionality, optional.
- User ID: collected, linked to identity, not used for tracking, app functionality, required for a signed-in account.
- Name, email and other user content: collected when supplied, linked to identity, not used for tracking, app functionality. Reconcile the complete [Apple privacy data categories](https://developer.apple.com/app-store/app-privacy-details/) and SDK manifests before submission.
- No tracking, no tracking domains, and no advertising or first-party analytics declaration.
- Required-reason API: language selection uses supported `NSLocale.preferredLanguages`, not the system-written `AppleLanguages` defaults key. The app-owned manifest does not declare a defaults reason for language selection. The document picker reads only the size of an explicitly selected file to reject oversized imports; review the archive and SDK manifests for any required-reason file metadata API usage against the current Apple list before submission.
- Export compliance: `ITSAppUsesNonExemptEncryption=false` for standard platform networking and Google Sign-In; this draft does not provide legal/export advice.

## Operator handoff

1. Owner or authorized assistant opens the secure secret environment only after TV-1009 legal review is recorded. Never copy a credential, keystore, profile, password, or model prompt into Git, logs, screenshots, artifacts, or this checklist.
2. Android: place the release keystore on a secure operator workstation or secret-runner-backed temporary path. Export all four names from `androidApp/build.gradle.kts` together. If the vault stores base64, decode it to a temporary owner-controlled file outside Git and do not print the command or environment.
3. Android: run `./gradlew --no-configuration-cache :androidApp:bundleRelease`, then `bundletool validate --bundle <aab>` and `jarsigner -verify -verbose -certs <aab>`. Check the explicit signed verification result and matching SHA-256 upload-certificate fingerprint approved by the owner (bundle validation alone does not establish signing). Record the artifact digest without exposing credentials. Run `bundletool dump manifest --bundle <aab>`; if it lists `ACCESS_BACKGROUND_LOCATION`, stop unless the declaration below is recorded.
4. iOS: run the owner-held archive/export flow with `iosApp/Tripventory.xcodeproj`, then inspect the archived app bundle and aggregated SDK privacy report for `PrivacyInfo.xcprivacy`, the seven localized location prompts, and the export-compliance key. Use the owner's signing certificate and provisioning profile only in the approved account/secret flow.
5. Copy the table answers into the draft Play Console and App Store Connect forms. Do not submit, enroll, publish, or release automatically. Record the account, form revision, uploaded artifact digest, operator, date, and screenshots of the exact draft state; submitted/verified state evidence belongs to TV-1070/R9 only after explicit release authorization.
6. Trigger the Ready-only Android and iOS native CI jobs for the exact release HEAD. Keep TV-1070/R9 open until signed builds install and launch on physical Android and iOS devices and the verified store forms are captured.

## Unresolved blockers

- **iOS route recording.** On a fresh install with Travel Mode off, verify that opening Trips does not prompt. Start recording, grant When In Use access and check that recording begins without an Always request or a second tap. Lock the screen, follow a simulated route and check that points from the locked interval appear. Stop, change location access in Settings and confirm the recorder stays idle. Separately test an initial refusal and revocation during capture. Revocation must preserve the recorded route.
- **Android route recording and battery use.** The direct `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` prompt requests a persistent, app-wide exemption. Before Play submission, verify and document that power restrictions impair core recording functionality under [Android's acceptable use cases](https://developer.android.com/training/monitoring-device-state/doze-standby#support_for_other_use_cases). Check on a device with Travel Mode off and battery optimization enabled. Start a route, grant precise location if needed and confirm that the system offers the exemption without another Start tap. Decline and verify recording continues. Stop, start again, allow the exemption, lock the screen and verify new points along a simulated route. Stop and start once more and verify the exemption prompt stays hidden.
- **Android background location (TV-822, TV-824):** `androidApp/src/main/AndroidManifest.xml` contains `ACCESS_BACKGROUND_LOCATION` for Travel Mode. Google Play asks for a [declaration](https://support.google.com/googleplay/android-developer/answer/9799150) as soon as an uploaded build contains this permission, also while the feature is switched off. Do not upload any build with it, to any track, until TV-824 has delivered the in-app disclosure and the declaration is recorded here. Otherwise the release build must leave the permission out. Check the merged release manifest, not only the source file.
- TV-1009 owner/legal review and publication approval remain required.
- Final production region, sub-processor list, incident contact, classification of provider transfers/SDK data (Google sign-in, Gemini AI if enabled, CARTO, Open-Meteo), and analytics shipping decision remain open in TV-1009.
- Play Console's current target-SDK and Data safety wording must be confirmed against the live console at submission; repository configuration alone is not policy evidence.
- Actual signing credentials, store accounts, completed forms, and physical-device installation evidence remain gated for TV-1070/R9.

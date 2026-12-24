# Android Travel Mode: physical-device test (TV-822)

Travel Mode depends on how Android wakes an app in the background. **An emulator run is useful preparation but never satisfies this test.** TV-822 stays IN_PROGRESS until every mandatory case below passes on physical devices and the results are recorded in [TV-822](../implementation/status/TV-822.md). Accuracy, recall and battery targets are a separate field qualification (TV-825).

## What you need

- **Two physical phones**, together covering Android 12 or 13 and Android 14 or newer. One of them must be from a manufacturer other than Google, because vendors add their own battery limits. More devices are welcome.
- A computer with `adb`, and an open outdoor area where you can walk about 400 m away and back.
- A debug build of the exact commit under test. The user-facing switch arrives with TV-824, so the test APK turns Travel Mode on. It does not add a switch to the app: automatic detection stays off by default.
- No real account. The helper uses the local, signed-out profile (in case 12, synthetic test accounts) and one synthetic place. Never write coordinates, place names, photos of the map or `dumpsys location` output into the repository or the pull request.

## Prepare

Build and install both APKs:

```bash
./gradlew -Ptripventory.androidOnly=true :androidApp:installDebug :androidApp:installDebugAndroidTest
```

Pick a test point about 400 m from where you start. Replace `LAT` and `LON` and keep them out of any record:

```bash
adb shell am instrument -w -e class io.tripventory.android.TravelModeDeviceSetup -e travelMode week -e latitude LAT -e longitude LON io.tripventory.app.test/androidx.test.runner.AndroidJUnitRunner
```

`OK (1 test)` means the setup was stored, not that Travel Mode works. Other values of `travelMode` are `today`, `until_off`, `off` and `revoke`.

**Prepare again, with coordinates, before every case.** Each preparation creates a new test place. A place that was already detected is deliberately neither watched nor detected again, so without a new preparation a later case could not detect anything, and a case that expects "nothing happens" would prove nothing. Leave out the coordinates only for `off` and `revoke`.

Then, in this order:

1. In Android settings give Tripventory **Location → Allow all the time**, **Use precise location** on, and **Notifications** on.
2. Open Tripventory once. Android stops an app after an instrumentation run, so nothing is monitored until it is opened.
3. Check that the quiet notification "Travel Mode is on" with **Turn off** appears within about 15 seconds.

To see events without positions while the phone is connected:

```bash
adb shell dumpsys activity services io.tripventory.app
```

`TravelModeGeofenceService` is listed only while a burst runs.

To count the automatic visits that wait in the offline queue, without opening or stopping the app (debug builds only; prints only a number):

```bash
adb shell "run-as io.tripventory.app sh -c 'grep -rho GPS_AUTOMATIC shared_prefs files | wc -l'"
```

Running the helper again also stops the app, so finish the case first and open Tripventory afterwards.

## How often Android looks

Standard Android checks these region alerts only about **every 30 minutes** ([platform source, mirror](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android14-release/services/core/java/com/android/server/location/geofence/GeofenceManager.java); an Android 14 emulator registers the same 30-minute interval). An alert can come earlier when another app asks for a position. Manufacturers may change this. So a short stay can end before the alert.

- **Cases 1 and 13: leave the setting alone.** They measure what a traveller really gets. For case 1, stay until the check starts, at most 45 minutes, and record the minutes between arrival and the check.
- **Case 3 needs the shorter interval. All other cases:** you may shorten the interval on the test phone, so that each arrival is noticed within about a minute:

```bash
adb shell settings put global location_background_throttle_proximity_alert_interval_ms 60000
```

Restore the standard afterwards, and always before cases 1 and 13:

```bash
adb shell settings delete global location_background_throttle_proximity_alert_interval_ms
```

Prepare again after each change. Record which setting was used. If a phone ignores the shorter setting, use the 45-minute wait for every case.

## Mandatory cases

Run every case on each device unless the row says otherwise. Lock the phone and keep it in a pocket for cases 1–3.

**Positive control:** cases 3, 6, 7, 8 and 10 expect that nothing is recorded. They count only if an arrival was detected on the same device, commit and day with the same interval setting.

| # | Case | Steps | Pass when |
|---|---|---|---|
| 1 | Arrival in the background | Prepare 400 m away, press Home, lock the phone, walk to the point and stay until the check starts (at most 45 minutes), then 6 more minutes. **Do it twice:** once like this, and once with the app's process ended, which is its usual state after a few hours: prepare again, press Home, run `adb shell am kill io.tripventory.app`, then `adb shell pidof io.tripventory.app`. Continue only if the last command prints nothing; otherwise wait a minute and kill it again. | Both times a second notification ("checking") appears without touching the phone, ends by itself within 8 minutes, and the count of waiting automatic visits rises by one. **This decides whether Travel Mode works in the background at all.** |
| 2 | Refused start (only if case 1 shows "paused") | Stay another 2 minutes. | Either the single retry starts the check and "paused" disappears, or "paused" stays visible. Record which. A permanent refusal fails case 1: the design must change before release. |
| 3 | Passing by | Use the shorter interval; with the standard one a pass is almost never noticed and proves nothing. Prepare again, then cycle or drive through the area without stopping, clearly faster than walking (above 15 km/h). Do not walk: crossing the 100 m zone on foot takes more than a minute and correctly counts as a visit. Repeat until a check appeared at least once. | At least one check started and ended, and no visit was recorded. |
| 4 | Restart | In this order: prepare, open the app, see "Travel Mode is on", restart the phone, unlock it, do not open the app, walk to the point as in case 1. | The status returns by itself and arrival is detected, or the status asks you to open the app. It never claims to be on while nothing is monitored. |
| 5 | Update | In this order: prepare, open the app, see "Travel Mode is on", install a newer debug build over it, do not open the app, walk to the point. | As case 4. |
| 6 | Force stop | Force-stop the app in Android settings, walk to the point and wait as long as the positive control needed plus 5 minutes. | Nothing happens until the app is opened; then the status returns. |
| 7 | Permissions | One at a time: "Only while using the app", approximate location, location denied, notifications off, phone location off. Reopen the app after each, then restore. | No check runs. Where notifications are allowed, the status says Travel Mode is paused. After restoring and reopening it is on again. No permission is requested by itself. |
| 8 | Turn off | Tap **Turn off** in the notification, once while waiting and once during a check. | Both notifications disappear within 5 seconds and arriving does nothing. |
| 9 | Dismissed status (Android 14+) | Swipe the status away. | It returns silently while Travel Mode is on. |
| 10 | Expiry | Start with `today` shortly before local midnight, or set the phone clock forward past the end. | The status disappears (the alarm may be late by some minutes) and arriving does nothing, also before the alarm fires. |
| 11 | Revoke | After a detected visit that has not synchronized, run the helper with `revoke` and open the app. | The unsent automatic visit is gone; manual edits stay. |
| 12 | Sign-out and account switch | Phone on USB, signed-in build (see below). Sign in with the first account and open Explore once. Run the helper with `week` and **no coordinates** (it uses the signed-in account and keeps the real place list). Open the app, see "Travel Mode is on", sign out, then sign in with the second account. | The status disappears within 5 seconds of signing out and stays away for the second account, also after opening the app again. |
| 13 | A day in the pocket (one device) | Leave Travel Mode on for 24 hours of normal use with the screen mostly off. | At most 3 checks per hour, no crash or "app keeps stopping", and Android does not list the app as a heavy battery user. |

**Signed-in build for case 12.** Android builds have no fixed address for a backend on your computer that a phone can reach. Create the Google client IDs first, and register the SHA-1 fingerprint of your debug certificate for package `io.tripventory.app` ([README](../../README.md#google-sign-in)). Start the backend **without** the `local` profile, because that profile has no sign-in:

```bash
docker compose up -d --wait postgres
```

```bash
GOOGLE_OAUTH_CLIENT_IDS=YOUR_WEB_CLIENT_ID ./gradlew :backend:bootRun
```

A new database fills its place list at the first start; wait for "Started Tripventory". Then forward the port over USB. It is not opened to your network. Repeat this after reconnecting the cable:

```bash
adb reverse tcp:8081 tcp:8081
```

```bash
./gradlew -Ptripventory.androidOnly=true -PtripventoryDebugApiBaseUrl=http://localhost:8081 -PgoogleWebClientId=YOUR_WEB_CLIENT_ID :androidApp:installDebug :androidApp:installDebugAndroidTest
```

The address setting exists only in debug builds. Use two Google accounts made for testing, never a traveller's account.

**What case 12 leaves out:** signing out while a check is running. A signed-in build loads the real place list, which has no reviewed place yet, so no check can start there. `AutoVisitRuntimeTest` covers that signing out ends monitoring; stopping a running check uses the same path as case 8. TV-824 repeats case 12 on a phone during a check.

## Acceptance

TV-822 may be marked IMPLEMENTED only when all of this is true for one commit:

- Cases 1 and 3–12 pass on both devices, case 13 on one. Case 2 applies only after a refusal.
- No visit was recorded in cases 3, 6, 7, 8 or 10.
- No failure is excused as "vendor behaviour" without a tracked decision. A documented Android limit counts as a pass only when the app says it is paused.
- Case 1 passed with the standard interval, and the measured delay is recorded. Whether that delay is good enough for travellers is a separate owner decision (TV-825).
- The table below is complete, and a rerun on the final commit covers every case affected by later changes to `androidApp/.../TravelMode*`, `AndroidTravelMode` or `AutoVisitEngine`.

## Record

Copy this into the TV-822 status file, one row per device and case. Use only the device model, Android version, commit and observed behaviour.

| Commit | Device and maker | Android version, patch date | Case | Result (pass, fail, blocked) | Observed | Tester, date |
|---|---|---|---|---|---|---|

For a failure, add the time and the app's own log lines (`adb logcat --pid=$(adb shell pidof io.tripventory.app)`), after checking that they contain no position.

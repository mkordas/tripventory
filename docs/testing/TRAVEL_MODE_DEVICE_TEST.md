# Android Travel Mode: physical-device test (TV-822)

Travel Mode depends on how Android wakes an app in the background. **An emulator run is useful preparation but never satisfies this test.** TV-822 stays IN_PROGRESS until every mandatory case below passes on physical devices and the results are recorded in [TV-822](../implementation/status/TV-822.md). Accuracy, recall and battery targets are a separate field qualification (TV-825).

## What you need

- **Two physical phones**, together covering Android 12 or 13 and Android 14 or newer. One of them must be from a manufacturer other than Google, because vendors add their own battery limits. More devices are welcome.
- A computer with `adb`, and an open outdoor area where you can walk about 400 m away and back.
- A debug build of the exact commit under test. The user-facing switch arrives with TV-824, so the test APK turns Travel Mode on. It does not add a switch to the app: automatic detection stays off by default.
- No real account. The helper uses the local, signed-out profile (or, in case 12, a synthetic test account) and one synthetic place. Never write coordinates, place names, photos of the map or `dumpsys location` output into the repository or the pull request.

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

## Mandatory cases

Run every case on each device unless the row says otherwise. Lock the phone and keep it in a pocket for cases 1–3.

**Positive control:** cases 3, 6, 7, 8 and 10 expect that nothing is recorded. They count only if case 1 passed on the same device, commit and day, with the same steps otherwise.

| # | Case | Steps | Pass when |
|---|---|---|---|
| 1 | Arrival in the background | Prepare 400 m away, press Home, lock the phone, walk to the point and stay 6 minutes. | A second notification ("checking") appears without touching the phone, ends by itself within 8 minutes, and the count of waiting automatic visits rises by one. **This decides whether Android lets a region alert start the location service.** |
| 2 | Refused start (only if case 1 shows "paused") | Stay another 2 minutes. | Either the single retry starts the check and "paused" disappears, or "paused" stays visible. Record which. A permanent refusal fails case 1: the design must change before release. |
| 3 | Passing by | Prepare again, then cycle or drive through the area without stopping, clearly faster than walking (above 15 km/h). Do not walk: crossing the 100 m zone on foot takes more than a minute and correctly counts as a visit. | No visit is recorded. A short check may appear. |
| 4 | Restart | Restart the phone, unlock it, do not open the app, then repeat case 1. | The status returns by itself and arrival is detected, or the status asks you to open the app. It never claims to be on while nothing is monitored. |
| 5 | Update | Install a newer debug build over the old one while Travel Mode is on. | As case 4. |
| 6 | Force stop | Force-stop the app in Android settings, walk to the point and wait 6 minutes. | Nothing happens until the app is opened; then the status returns. |
| 7 | Permissions | One at a time: "Only while using the app", approximate location, location denied, notifications off, phone location off. Reopen the app after each, then restore. | No check runs. Where notifications are allowed, the status says Travel Mode is paused. After restoring and reopening it is on again. No permission is requested by itself. |
| 8 | Turn off | Tap **Turn off** in the notification, once while waiting and once during a check. | Both notifications disappear within 5 seconds and arriving does nothing. |
| 9 | Dismissed status (Android 14+) | Swipe the status away. | It returns silently while Travel Mode is on. |
| 10 | Expiry | Start with `today` shortly before local midnight, or set the phone clock forward past the end. | The status disappears (the alarm may be late by some minutes) and arriving does nothing, also before the alarm fires. |
| 11 | Revoke | After a detected visit that has not synchronized, run the helper with `revoke` and open the app. | The unsent automatic visit is gone; manual edits stay. |
| 12 | Sign-out and account switch | Needs a build with sign-in and two synthetic test accounts. Sign in with the first and open the app once. Switch on airplane mode but keep location on, so that the test place is not replaced by the real list. Prepare (the helper uses the signed-in account), open the app, arrive, and sign out during the check. Then switch airplane mode off and sign in with the second account. | Checking and status stop at once; the second account sees no consent, place or receipt of the first. |
| 13 | A day in the pocket (one device) | Leave Travel Mode on for 24 hours of normal use with the screen mostly off. | At most 3 checks per hour, no crash or "app keeps stopping", and Android does not list the app as a heavy battery user. |

## Acceptance

TV-822 may be marked IMPLEMENTED only when all of this is true for one commit:

- Cases 1 and 3–12 pass on both devices, case 13 on one. Case 2 applies only after a refusal.
- No visit was recorded in cases 3, 6, 7, 8 or 10.
- No failure is excused as "vendor behaviour" without a tracked decision. A documented Android limit counts as a pass only when the app says it is paused.
- The table below is complete, and a rerun on the final commit covers every case affected by later changes to `androidApp/.../TravelMode*`, `AndroidTravelMode` or `AutoVisitEngine`.

## Record

Copy this into the TV-822 status file, one row per device and case. Use only the device model, Android version, commit and observed behaviour.

| Commit | Device and maker | Android version, patch date | Case | Result (pass, fail, blocked) | Observed | Tester, date |
|---|---|---|---|---|---|---|

For a failure, add the time and the app's own log lines (`adb logcat --pid=$(adb shell pidof io.tripventory.app)`), after checking that they contain no position.

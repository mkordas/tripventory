# Wrapped MP4 validation

The desktop and Android adapters consume the same authorized personal revision, canonical fact snapshot, frame renderer, 60 Hz sampling and managed store. Maps and flag grids without an export grant still fail preflight. There is no audio, cloud worker, codec download at runtime or automatic fallback to a smaller profile.

## Local desktop verification

Use Linux amd64, JDK 21, the local Docker socket and the pinned image built by `.github/workflows/motion-desktop-qualification.yml`. Verify the encoder, probe and libx264 hashes against [the distribution dossier](../legal/MOTION_CODEC_DISTRIBUTION.md). Only use a trusted locally built image. The test takes its immutable ID, never a mutable tag.

```sh
image=$(docker image inspect --format '{{.Id}}' tripventory-motion-spike:7.1.6)
TRIPVENTORY_WRAPPED_TEST_IMAGE_ID="$image" ./gradlew -Ptripventory.jvmOnly=true :composeApp:jvmTest --rerun --tests '*Motion*'
for seconds in 30 60; do
  TRIPVENTORY_MOTION_4K_IMAGE="$image" TRIPVENTORY_MOTION_4K_SECONDS="$seconds" \
    ./gradlew -Ptripventory.jvmOnly=true :composeApp:jvmTest --rerun --tests '*MotionDesktopQualificationTest*' || exit 1
  cp /tmp/tv540-report.md "/tmp/tv540-$seconds.md"
done
```

The first command exercises real Wrapped frames, a PNG poster, file checksums and cancellation in the adapter. The longer runs use the independent TV-540 synthetic scene and check decoded colors, cadence, stream count and image quality. Peak FFmpeg RSS comes from GNU time inside the container. Temporary files are deleted. The test variables are ignored by the application.

## Android verification

```sh
./gradlew -Ptripventory.motionDeviceTests=true :androidApp:assembleDebug :composeApp:assembleAndroidDeviceTest
./gradlew -Ptripventory.motionDeviceTests=true :composeApp:connectedAndroidDeviceTest
```

Use a physical device on API 29 or later. A skip means no hardware codec advertised an eligible profile. The opt-in test checks each eligible format using synthetic personal facts, MediaCodec, MediaMuxer, MediaExtractor and decoded frames 0, 157 and 599. The minimum PSNR is 30 dB. It simulates loss of the activity foreground flag during rendering, then tests explicit cancellation and removal of partial files in a separate run. Collect the MotionTest log with build fingerprint, OS, codec, profile, wall time, sampled process PSS and file size. Record thermal behavior and free disk space separately. PSS sampled during progress callbacks cannot establish a full system peak.

For TV-553 use a reviewed candidate build on the qualifying device. Verify actual foreground loss, insufficient storage, cancellation and retry, expiry, logout, and account change during delivery. Save should publish to MediaStore only after the final scope check. Share should open the system chooser with a read-only URI. Verify the receiving app, including Instagram where installed, and save fallback. Confirm unsupported targets retain vector playback.

## Release status

Desktop activation requires an independently reviewed build, TV-540 evidence and TV-547 rights and distribution clearance. Android uses its own empty release list keyed by OS build fingerprint, codec name and output profile. TV-553 requires device results, OS codec rights, store disclosures and handoff evidence before adding a target. Neither path bundles FFmpeg or makes a release decision from an automated test.

## Local evidence, 2026-12-30

Worktree based on `7a3fd6de48ad01c15dc11e626d1c67b141960282`. The filtered JVM suite passed 202 tests with zero failures or skips. The isolated adapter exported 600 frames per format (953,167 bytes for 9:16 and 723,221 bytes for 4:5), verified the PNG cover and cancelled a third render. The separate measurements below invoked the compiled `MotionDesktopQualificationTest.nativeQualificationLiveBenchmark` on the Gradle test classpath with a 1 GiB JVM heap. The 30 s run overlapped other build and test work. Timings are local observations.

Both Android debug and instrumentation APKs compiled and passed apksigner verification. ADB reported zero devices. No hardware encoding, gallery, chooser or physical lifecycle result is claimed.

The isolated runs passed the one-stream silent AVC, exact cadence, duration, decoded frame count, BT.709 color, swatch, PSNR, memory and cancellation assertions. Both cancellation tests rejected the partial output despite a zero client exit code. No encoder container remained after the runs. Thermal telemetry was unavailable.

### Raw measurements

```text
# TV-540 run
- runner: docker:sha256:d55841a26e84984eb4482fa5d1f25d797361f86dc649beec887fa9cd678e3d97 (isolated)
- JVM 21.0.13.1 on Linux amd64, 4 cpus
- encoder build: ffmpeg version 7.1.6-0+deb13u1 Copyright (c) 2000-2026 the FFmpeg developers
- probe/decode analysis uses host ffmpeg/ffprobe: ffmpeg version 7.1.5-0+deb13u1 Copyright (c) 2000-2026 the FFmpeg developers
  - 9:16 frame 0 PSNR 41.0 dB
  - 9:16 frame 900 PSNR 41.3 dB
  - 9:16 frame 1799 PSNR 41.2 dB
- 9:16 2160x3840@60 30s: 1800 frames, wall 9m 40.292350895s, JVM RSS peak 334 MiB, encoder peak 1122 MiB, MP4 1373236 bytes (1 MiB scratch), thermal: unobservable on this host
  - 4:5 frame 0 PSNR 40.2 dB
  - 4:5 frame 900 PSNR 40.5 dB
  - 4:5 frame 1799 PSNR 40.5 dB
- 4:5 2160x2700@60 30s: 1800 frames, wall 8m 1.868636896s, JVM RSS peak 361 MiB, encoder peak 809 MiB, MP4 1083383 bytes (1 MiB scratch), thermal: unobservable on this host
- cancellation after 30 frames: exit 0, 16.505919805s total

# TV-540 run
- runner: docker:sha256:d55841a26e84984eb4482fa5d1f25d797361f86dc649beec887fa9cd678e3d97 (isolated)
- JVM 21.0.13.1 on Linux amd64, 4 cpus
- encoder build: ffmpeg version 7.1.6-0+deb13u1 Copyright (c) 2000-2026 the FFmpeg developers
- probe/decode analysis uses host ffmpeg/ffprobe: ffmpeg version 7.1.5-0+deb13u1 Copyright (c) 2000-2026 the FFmpeg developers
  - 9:16 frame 0 PSNR 41.0 dB
  - 9:16 frame 1800 PSNR 41.3 dB
  - 9:16 frame 3599 PSNR 41.2 dB
- 9:16 2160x3840@60 60s: 3600 frames, wall 15m 32.866863125s, JVM RSS peak 332 MiB, encoder peak 1124 MiB, MP4 2569253 bytes (2 MiB scratch), thermal: unobservable on this host
  - 4:5 frame 0 PSNR 40.2 dB
  - 4:5 frame 1800 PSNR 40.5 dB
  - 4:5 frame 3599 PSNR 40.5 dB
- 4:5 2160x2700@60 60s: 3600 frames, wall 11m 57.316871705s, JVM RSS peak 350 MiB, encoder peak 808 MiB, MP4 2019886 bytes (1 MiB scratch), thermal: unobservable on this host
- cancellation after 30 frames: exit 0, 16.004379047s total

```

## Interactive Android check

Build with `./gradlew -Ptripventory.mp4Preview=true :androidApp:assembleDebug`. Copy the APK before building other debug variants. This opt-in build uses its own launcher and package `io.tripventory.app.mp4preview`, requires API 29 and has no release variant. It reads no account data. Only the two synthetic 600-frame profiles are offered, and the device capability probe decides which buttons are available.

Select each available aspect ratio. Keep the application visible until validation ends. Record the OS build, displayed codec, dimensions, sample count, elapsed time and minimum PSNR. Verify that Save produces a playable silent MP4 in the gallery and Share opens the system chooser. Selecting a recipient is optional. Start a second render and press Cancel. No partial video may appear in the gallery. Then start a new export, press Home and lock the phone for part of the render. Confirm that notification progress continues, that tapping the notification reopens the same job, and that the validated result remains available after completion. Repeat without notification permission. Verify that cancelling via the notification keeps the previous successful file. Force-stop and an OS kill are outside the background guarantee. Record CPU fallback (YUV) or GPU, device and codec, and compare the reported encode seconds against the previous APK on the same phone and profile. The time excludes decoded-frame validation. The app keeps one private synthetic result until it is replaced or the app is uninstalled. Saved copies remain outside app control. Check actual files and record failures separately. This diagnostic APK cannot approve production activation or establish the behavior of authenticated account transitions.

### Android preview v2 feedback

The owner reported that the v2 preview worked on their phone after testing the revised framing, background export and performance changes. This feedback covers the standalone synthetic build (version code 13). Device model, Android version, codec, timing and per-profile measurements were not supplied. Production qualification and distribution clearance remain separate.

## TV-551 · iPhone preview

In Xcode 27 open `iosApp/Tripventory.xcodeproj`, select **Tripventory MP4** and run Debug on a signed development iPhone (iOS 15+). This scheme passes `-mp4-preview` to the regular app target. Use a test device or a separate development bundle ID if you have an existing installation. No login, network service or Photos read access is needed. The standalone sample screen is Polish, like the Android sample. Release ignores the argument.

1. For each offered format tap **Eksportuj film**. The preflight checks writer settings. Actual hardware encoding and decoded output must still succeed. Expect one silent H.264 track, 2160 × 3840 or 2160 × 2700, 600 samples at n/60 seconds, 10 seconds total. The app decodes all samples and checks RGB PSNR on frames 0, 157 and 599 against the shared renderer at a minimum of 30 dB.
2. Record the device, OS, profile, elapsed time including verification, minimum PSNR and peak memory in Instruments. Repeat under limited disk space, thermal pressure and cancellation during rendering and verification. Only the last verified file should remain after retry. The private temporary file may be evicted by iOS.
3. Press Home and lock the phone. On iOS 26+ the app requests continued processing. If the scheduler declines, or on earlier iOS, UIKit grants only limited time. Verify expiration cancels cleanly and the previous result is playable. Force quit, relaunch via the scheme and check cleanup.
4. Tap **Odtwórz**, **Zapisz w Zdjęciach** and **Udostępnij**. Verify denial of Photos add-only access leaves sharing available. Confirm that no save or upload happens automatically.
5. Run `./gradlew verifyIosXcode` on macOS and the hardware-only `TripventoryLaunchTests/testWrappedMovieOnPhone` on an eligible iPhone. The simulator launch test alone does not qualify an encoder.

This preview uses the same synthetic frame source as Android. TV-554 and the distribution review remain separate from this test. No production iOS export capability is advertised.


### Native product-panel simulator evidence

The Debug **simulator-only** XCUITests
`TripventoryLaunchTests/testProductTravelFilmNativeProfileAndCancellation` and
`TripventoryLaunchTests/testProductWrappedNativeAuthorizationAndCancellation`
exercise the real Compose Travel Film and Wrapped Studio panels. The former
uses a synthetic route and the actual native AVFoundation capability probe;
unsupported motion blur must disable Save and Share with an explicit reason.
If the device can offer the selected profile, the actual controls must be
visible and a cancelled or refused native render must report its outcome.

The Wrapped fixture uses only synthetic history and actual native capability
selection. Its isolated non-writing store and synthetic authority never issue
an approved revision: the real controller must stop at cancellation or an
offline authorization refusal, without exposing Save or Share. If no native
profile is available, the real vector-only notice must be visible. Screenshots
are captured only from the displayed product controls and labelled synthetic;
they are not physical-device encoding, authenticated account, delivery or
distribution clearance evidence. The owner-approved separate physical trial
and TV-554/store gates remain unchanged.

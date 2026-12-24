# Mobile Vector Playback Physical-Device Checklist (TV-1189)

Prepared by **TV-541**. Passing simulated CI checks (Android emulator, iOS simulator, JVM and Web) qualifies the implementation only; **TV-1189** requires positive physical-device evidence on both Android and iOS at the intended release revision before enabling mobile vector playback in production.

## 1. Run metadata (record for each device)

| Field | Android device | iOS device |
| --- | --- | --- |
| Exact git commit SHA | | |
| App version / build number | | |
| Device model & display refresh rate (60 / 90 / 120 Hz) | | |
| OS version | | |
| Test date (UTC) & operator | | |
| Verdict (`PASS` / `FAIL`) | | |

> **Privacy rule:** Use synthetic/sanitized test accounts only. Never attach personal travel history, booking codes, real GPS tracks, tokens or credentials to TV-1189 evidence.

## 2. Preconditions

1. Install the exact release-candidate build on one physical Android device and one physical iPhone.
2. Confirm no desktop encoder or remote video service is running; monitor network traffic (e.g., proxy or device network inspector) during playback.
3. Have two synthetic test accounts (`Account A` and `Account B`) with distinct recorded history available.

## 3. Verification steps

### A. Representative v1 (30 fps) and v2 (60 fps) live playback
- [ ] Open Wrapped Studio → **Video** tab (v1, 30 fps) in both `9:16` and `4:5` formats; verify the portrait frame and transport controls stay together and readable without clipping above system navigation/gesture bars.
- [ ] Play a representative v2 (60 fps) composition; verify smooth vector rendering (text, counters, shapes, scene fades) without pixelation or stutter.
- [ ] Confirm zero MP4 requests, zero media-codec initialization, and zero video download or mobile export buttons appear anywhere in the playback UI (`Saving a video file is not available yet` disclosure is shown instead).

### B. Play, pause, scrub, replay and seek timing
- [ ] Tap **Play**; confirm the time counter advances at accurate wall-clock speed (`0:00` → full duration) and holds cleanly on the final frame without wrapping.
- [ ] Tap **Pause** mid-scene; confirm motion stops immediately without frame drift.
- [ ] Drag the scrub slider forward, backward, to frame 0, and to the last frame; confirm deterministic, glitch-free rendering and accurate `M:SS` counter updates.
- [ ] Tap **Replay** from mid-timeline and from the final frame; confirm playback restarts cleanly from `0:00`.

### C. Adaptive display cadence & hitch resilience
- [ ] Test on a 60 Hz display and, if available, a 90 Hz / 120 Hz ProMotion / high-refresh display; confirm playback speed matches real time (no 2x speedup on 120 Hz, no slow-motion on 60 Hz).
- [ ] Trigger a brief system interruption (notification shade / control center pull-down); confirm playback does not fast-forward across scenes when dismissed.

### D. Accessibility & reduced motion
- [ ] Toggle in-app **Reduce motion** on; confirm fades switch to cuts and counters/scenes settle to static final states.
- [ ] Enable OS-level reduced motion (Android **Remove animations** / Animator Duration Scale = `0x`; iOS **Settings → Accessibility → Motion → Reduce Motion**); confirm the in-app control follows the OS setting and is disabled with the system notice.
- [ ] Enable TalkBack (Android) / VoiceOver (iOS); focus the preview canvas and confirm the live semantic transcript is read aloud; toggle **Scene details** and confirm readable on-screen transcript text.
- [ ] Set OS text size to **200%**; confirm transport controls, counter, scrub bar and disclosures remain usable without overlapping or clipping.

### E. Foreground / background lifecycle
- [ ] Start playback, then send the app to the background (Home gesture / app switcher / screen lock) for at least 5 seconds.
- [ ] Return to the app; confirm playback is **paused** (Play button visible), the timeline did not fast-forward while backgrounded, and tapping Play resumes cleanly from the paused position.

### F. Account switching & memory stability
- [ ] Start playback on `Account A`, then switch to `Account B`; confirm previous playback stops, frame resets to `0:00`, and zero scenes or numbers from `Account A` appear for `Account B`.
- [ ] Perform 10+ consecutive play/scrub/replay cycles and tab switches (Cards ↔ Video); confirm stable memory usage (no unbounded growth, thermal spike, or crash).

## 4. Sign-off

- Both physical Android and physical iOS runs must record `PASS` for every item in Sections 3A–3F at the release revision to close **TV-1189**.
- Any `FAIL` or unexecuted item keeps **TV-1189** open and mobile vector playback disabled for release.

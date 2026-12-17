# Run Tripventory web E2E locally

## Prerequisites

- JDK 21;
- Docker Engine + Compose;
- `./gradlew` bootstrap script (downloads and SHA-256-verifies Gradle 9.8.1);
- Playwright browser(s) installed with the repository's pinned Playwright Java version.

## One-command workflow

The repository exposes a single Gradle entry point that starts PostGIS in the background, builds the backend `bootJar` and Compose Wasm development distribution in a single Gradle invocation, serves them with `java -jar` and JDK 21's `jwebserver`, installs the pinned browser, and runs the suite:

```bash
./gradlew runLocalWebE2E
```

CI (or repeated local runs) can also pass prebuilt artifacts via `TRIPVENTORY_BACKEND_JAR` and `TRIPVENTORY_WEB_DIST_DIR` to skip recompiling the backend and Wasm bundle.

The rest of this guide describes the equivalent manual steps.

## 1. Start PostGIS

```bash
cp .env.example .env
docker compose up -d postgres
```

## 2. Start the Kotlin/Spring backend

```bash
./gradlew :backend:bootRun --args='--spring.profiles.active=local'
```

The API listens on `http://127.0.0.1:8081`. The local profile seeds a demo user and a small synthetic airport catalogue.

## 3. Start the shared Compose Web UI

In another terminal:

```bash
./gradlew :composeApp:wasmJsBrowserDevelopmentRun
```

The web development server is expected at `http://127.0.0.1:8080` and calls the backend at `http://127.0.0.1:8081`.

## 4. Install browser and run the Kotlin Playwright suite

```bash
./gradlew :shared:jvmTest :composeApp:jvmTest :backend:test
./gradlew :shared:koverXmlReport :composeApp:koverXmlReport :backend:koverXmlReport
./gradlew :e2eTest:installPlaywrightBrowsers
./gradlew :e2eTest:test
```

Select browser:

```bash
TRIPVENTORY_E2E_BROWSER=chromium ./gradlew :e2eTest:test
TRIPVENTORY_E2E_BROWSER=firefox ./gradlew :e2eTest:test
TRIPVENTORY_E2E_BROWSER=webkit ./gradlew :e2eTest:test
```

Artifacts are written to `e2eTest/build/e2e-artifacts/`. Default `TRIPVENTORY_E2E_EVIDENCE=standard` records lightweight traces without screenshots, DOM snapshots or sources, exports them at teardown and removes successful traces after the final diagnostics check. Errors observed during context shutdown keep the trace and diagnostic logs; a screenshot is possible only while the page is still open. Failure screenshots and API/JS diagnostics remain available. Use `TRIPVENTORY_E2E_EVIDENCE=debug` for full traces, video and final screenshots of eligible tests (including successful tests). Visual review uses the existing explicit screenshot checkpoint requests, independently of the evidence mode; `visual` is an alias for standard diagnostics. Performance and airline-visual scenarios keep their existing trace/video opt-out.

With prebuilt artifacts the launcher prepares and runs the tests in one Gradle invocation, including browser installation unless explicitly skipped. The serial suite reuses one Playwright/browser process and HTTP client, with a separate browser process for performance measurements. Each test still uses a fresh browser context. Per-test `timing.tsv` records test name, outcome, reset, setup, body, teardown and total milliseconds (reset is included in setup); CI summarizes the slowest tests, session launch timings, launcher wall time, sampled runner-wide peak used memory (including Docker and other runner processes, not exact per-process RSS) and artifact size. A disconnected browser is replaced for the next test; no failed test is retried.

Every E2E test first calls the local-only `POST /__test/reset` endpoint so the demo user's activity history starts empty. The suite is deliberately serial because the current local fixture account is shared. It also checks failed API requests, console errors and uncaught page errors. Scenarios cover flight selection/reload, historical city-ordered trips with selectable travel modes (no route planner/GPS web control), CSV preview/commit, visit history and live collection progress.

Run the full browser matrix locally:

```bash
for browser in chromium firefox webkit; do
  TRIPVENTORY_E2E_BROWSER="$browser" ./gradlew :e2eTest:installPlaywrightBrowsers
  TRIPVENTORY_E2E_BROWSER="$browser" ./gradlew :e2eTest:test
done
```

## Demo data warning

The local provider returns two synthetic, intentionally overlapping KRK-FRA candidates (`TV1001` and `TV1004`) for 15 June 2027. They exist to exercise browser selection and concurrency/conflict validation; they are not real airline timetable data.

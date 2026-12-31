# Run Tripventory web E2E locally

## Quick start

From the repository root, use JDK 21 for the Gradle wrapper and run:

```bash
./gradlew runLocalWebE2E
```

The launcher prepares PostGIS, the backend, the Compose Wasm bundle and the
pinned Playwright browser. With Docker Compose it starts the bundled PostGIS
service; without usable Docker, it can install a local PostGIS under
`.local/demo/` via micromamba. The first run may download tools and browser
binaries. A clean checkout needs no `.env` file.

To debug a single class without running the whole suite, call the launcher
directly so it can forward Gradle's test filter:

```bash
bash scripts/run-web-e2e.sh --tests '*ExploreFiltersWebE2ETest'
```

Use a dedicated local test database with synthetic data: the suite resets its
fixture user's travel data. Do not point it at a shared or production database.
In CI-only mode, use `bash scripts/preflight.sh --summary-only --ci-only` and
the draft PR's CI instead; preflight does not run Playwright.

If you already built matching artifacts, set both `TRIPVENTORY_BACKEND_JAR`
and `TRIPVENTORY_WEB_DIST_DIR` to skip rebuilding the backend and Wasm bundle.

## Manual setup with Docker Compose

Use these steps when you want to keep the backend and UI running in separate
terminals between browser runs. For Docker-free setup, use the launcher above.

## 1. Start PostGIS

```bash
docker compose up -d --wait postgres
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
./gradlew :e2eTest:installPlaywrightBrowsers
./gradlew :e2eTest:test
```

If your change only touches Playwright Kotlin tests, an optional compile check catches type and scope errors without a browser, PostGIS or a Wasm build: `TASK=testClasses scripts/check.sh e2eTest`. It configures only the E2E and shared JVM projects. Never use it as a browser PASS; managed CI-only sessions still leave all Gradle work to CI.

Select browser:

```bash
TRIPVENTORY_E2E_BROWSER=chromium ./gradlew :e2eTest:test
TRIPVENTORY_E2E_BROWSER=firefox ./gradlew :e2eTest:test
TRIPVENTORY_E2E_BROWSER=webkit ./gradlew :e2eTest:test
```

Artifacts are written to `e2eTest/build/e2e-artifacts/`. Default `TRIPVENTORY_E2E_EVIDENCE=standard` records lightweight traces without screenshots, DOM snapshots or sources, exports them at teardown and removes successful traces after the final diagnostics check. Errors observed during context shutdown keep the trace and diagnostic logs; a screenshot is possible only while the page is still open. Failure screenshots and API/JS diagnostics remain available. Use `TRIPVENTORY_E2E_EVIDENCE=debug` for full traces, video and final screenshots of eligible tests (including successful tests). Visual review uses the existing explicit screenshot checkpoint requests, independently of the evidence mode; `visual` is an alias for standard diagnostics. Performance and airline-visual scenarios keep their existing trace/video opt-out.

With prebuilt artifacts the launcher prepares and runs the tests in one Gradle invocation, including browser installation unless explicitly skipped. The `tripventory.e2eOnly` Gradle scope configures only `shared` (JVM target) and `e2eTest`, avoiding a second configuration of product and native targets. Local builds without prebuilt artifacts retain the full preparation graph. The default serial suite reuses one Playwright/browser process and HTTP client, with a separate browser process for performance measurements. Each test still uses a fresh browser context. Chromium CI smoke uses two jobs with two workers each on the same prebuilt revision. Explore and Journeys share one runner. Discovery runs the remaining classes, including performance and fixture isolation. After uploading Chromium reports, the Discovery runner starts WebKit recovery with one worker, a fresh PostGIS volume and separate `web-e2e-webkit-recovery` evidence. Both browser steps must pass. The original explicit debug groups remain in `e2eTest/ci-shards.tsv`; the production balancing overlay is in `e2eTest/build.gradle.kts` and does not change the unsharded suite. Each runner has its own PostGIS and backend. In two-worker jobs each class leases one of two isolated local fixture accounts and owns its Playwright session. Performance and lifecycle regression classes are exclusive within their runner. Each shard uploads separately named evidence; every selected matrix job must pass. Full/cross-browser CI runs remain serial and unsharded. Per-test `timing.tsv` records test name, outcome, reset, setup, body, teardown and total milliseconds (reset is included in setup); CI summarizes the slowest tests, session launch timings, launcher wall time, sampled runner-wide peak used memory (including Docker and other runner processes, not exact per-process RSS) and artifact size. A disconnected browser is replaced for the next test; no failed test is retried.

Every E2E test first calls the local-only `POST /__test/reset` endpoint so its fixture user's activity history starts empty. In the opt-in two-worker mode the loopback-bound local backend accepts only the two exact test origins (`http://127.0.0.1:8080` and `http://localhost:8080`) and maps them to distinct preseeded synthetic users. Missing or unknown origins fail closed. Origin is a fixture routing key, not production authentication; ordinary local and production identity behavior are unchanged. The two origins use the same static web server and database, with fresh contexts and user-scoped resets. It also checks failed API requests, console errors and uncaught page errors. Scenarios cover flight selection/reload, historical city-ordered trips with selectable travel modes (no route planner/GPS web control), CSV preview/commit, visit history and live collection progress.

To reproduce the CI two-worker mode with the standard ports and an isolated local database:

```bash
TRIPVENTORY_E2E_WORKERS=2 TRIPVENTORY_E2E_INCLUDE_TAGS=smoke,performance scripts/run-web-e2e.sh
```

Leave the variable unset (one worker) for ordinary local debugging, manual server startup and screenshot review. Set `TRIPVENTORY_E2E_SHARD=explore-journeys` or `discovery` to select a CI smoke shard. `smoke-explore`, `journeys`, `explore`, `flights`, `wrapped`, `places` and `catalogue` remain available for focused diagnostics. Unset or `all` runs the entire selected suite. Per-test timing sums overlap in the parallel run; use launcher wall time for speed comparisons.

The targeted airline artwork sweep retains all 55 reference carriers at both DPR 1 and DPR 3. Six group classes produce the same named contact sheets in the existing job. The audit seeds real, non-overlapping flights in batches of at most ten, retaining each reference date and duration, and opens each actual detail by its persisted ID. Fresh documents between batches and exact asset-response checks prevent cross-fixture confusion. Capture clips preserve the original device-pixel crops. To run just the sweep locally:

```bash
TRIPVENTORY_AIRLINE_VISUAL_AUDIT=true TRIPVENTORY_E2E_WORKERS=2 scripts/run-web-e2e.sh --tests '*AirlineArtwork*WebE2ETest'
```

Run the full browser matrix locally:

```bash
for browser in chromium firefox webkit; do
  TRIPVENTORY_E2E_BROWSER="$browser" ./gradlew :e2eTest:installPlaywrightBrowsers
  TRIPVENTORY_E2E_BROWSER="$browser" ./gradlew :e2eTest:test
done
```

## Diagnose a Compose input miss before retrying

- **Pointer in a scrollable dialog:** a visible accessibility node can still overlap a fixed footer. In the failing shard's trace, compare the actual pointer coordinates with the dialog's usable content area. If the event missed the action, use the existing bounded Compose scroll/click helpers with enough bottom inset to clear the footer. Keep one real click and assert that specific action's request or resulting state; do not make a second click or replace it with a synthetic DOM event.
- **Touch dispatched, expected action missing:** match the `touchscreenTap` point with the trace snapshot nearest the event and the live control bounds. A later failure screenshot can show a different scroll position. If the tap reached the intended control, check its resulting UI state and side effect separately (for clipboard, compare the pre-tap value and the expected value). A dispatched touch alone proves neither a hit nor a successful copy. If the trace lacks the needed geometry, capture it in the next focused attempt instead of changing timeouts or adding a second tap.
- **Keyboard after a responsive resize:** focus on the semantics overlay does not prove that the matching app control receives Enter. Check the focus target **and** the resulting app state (for example, new clipboard contents and no airport overlay). If the requirement is fresh desktop input rather than focus handoff across widths, open the same saved record at desktop width before using Tab and Enter. If handoff is the requirement, keep the resize in the test and fix the application instead.

- **Click after a debounced edit:** if the follow-on action requires persisted input (for example exporting a named trip), wait for the successful real write with the exact edited value and for the control to be enabled before one click. Do not wait on a guessed debounce delay or accept an earlier success notice for different data. If saving immediately while the edit is still pending is what the scenario promises, keep that interaction and fix the application instead.

## Demo data warning

The local provider returns two synthetic, intentionally overlapping KRK-FRA candidates (`TV1001` and `TV1004`) for 15 June 2027. They exist to exercise browser selection and concurrency/conflict validation; they are not real airline timetable data.

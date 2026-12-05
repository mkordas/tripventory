# Run Tripventory web E2E locally

## Prerequisites

- JDK 21;
- Docker Engine + Compose;
- `./gradlew` bootstrap script (downloads and SHA-256-verifies Gradle 9.8.1);
- Playwright browser(s) installed with the repository's pinned Playwright Java version.

Use `scripts/run-local-build.sh` instead of calling `./gradlew` directly. It selects JDK 21,
fails early when the wrong Java version is active, and supports local mirrors for restricted
networks.

```bash
scripts/run-local-build.sh runLocalWebE2E
```

For an environment that cannot reach Google Maven or Maven Central, configure explicit mirror
URLs and keep the mirror versions aligned with the Gradle/Kotlin/AGP versions in
`gradle/libs.versions.toml`:

```bash
export TRIPVENTORY_ANDROID_MAVEN_URL=https://mirror.example/google
export TRIPVENTORY_GRADLE_PLUGIN_MAVEN_URL=https://mirror.example/gradle-plugin
export TRIPVENTORY_MAVEN_CENTRAL_URL=https://mirror.example/maven-central
scripts/run-local-build.sh runLocalWebE2E
```

Mirrors are opt-in environment configuration. The repository does not depend on a third-party
mirror by default. Do not use an unverified mirror for secrets or production dependencies.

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

Artifacts are written to `e2eTest/build/e2e-artifacts/`. Every E2E test first calls the local-only `POST /__test/reset` endpoint so the demo user's activity history starts empty. The suite is deliberately serial because the current local fixture account is shared. It also checks failed API requests, console errors and uncaught page errors. Scenarios cover flight selection/reload, historical city-ordered trips with selectable travel modes (no route planner/GPS web control), CSV preview/commit, visit history and live collection progress.

Run the full browser matrix locally:

```bash
for browser in chromium firefox webkit; do
  TRIPVENTORY_E2E_BROWSER="$browser" ./gradlew :e2eTest:installPlaywrightBrowsers
  TRIPVENTORY_E2E_BROWSER="$browser" ./gradlew :e2eTest:test
done
```

## Demo data warning

The local provider returns two synthetic, intentionally overlapping KRK-FRA candidates (`TV1001` and `TV1004`) for 15 June 2027. They exist to exercise browser selection and concurrency/conflict validation; they are not real airline timetable data.

# Build verification report

> Historical verification notes from the dates and environments below. They do not describe the current PR, `main`, or what is deployed.

For current PR evidence, follow [the repo's verification workflow](../../AGENTS.md). Use `scripts/wait-ci.sh <pr> --expect-head <pushed-sha> --once --summary-only` for an exact PR status. For `main`, inspect the push workflow for the exact commit instead of carrying forward a prior PR result or a local bootstrap error from this report. A cancelled, skipped, or pending job is not a passed job.

Date: 2026-12-04
Slice: Visited Countries & Territories 0.10.2

## Verified in this environment

- Dependency-light shared Kotlin domain source compiled with the locally installed Kotlin/JVM 1.9.0 compiler as a syntax/type smoke check.
- Backend flight time and flight model source compiled against the shared domain JAR with Kotlin/JVM 1.9.0.
- A smoke executable passed the shared timeline relation checks and local-time/UTC/DST checks.
- `gradle/libs.versions.toml` parsed successfully with Python `tomllib`.
- GitHub Actions workflow parsed successfully with PyYAML; all four expected jobs (JVM/backend, Android, Xcode, browser E2E) are present.
- Android emulator workflow is configured with API 36 and instrumentation test execution.
- iOS workflow is configured for the `xcode-27` runner and invokes both Kotlin framework linking and `verifyIosXcode`.
- Browser workflow matrix contains Chromium, Firefox and WebKit.
- All shell scripts (`gradlew`, `scripts/run-web-e2e.sh`, `scripts/run-ios-xcode-tests.sh`) passed `bash -n` syntax validation.
- Both Unix and Windows bootstrap scripts read the pinned Gradle URL/checksum from `gradle-wrapper.properties`; Windows uses PowerShell `Get-FileHash` before extraction.
- Gradle 9.8.1 SHA-256 is pinned in `gradle-wrapper.properties` and the bootstrap script reads the URL/checksum from that single source.
- Both iOS Info.plist files parsed successfully. Debug allows local-network HTTP for the simulator; Release does not add an App Transport Security exception.
- The Xcode project passed `plutil -lint`; its shared scheme parsed, all 38 referenced PBX identifiers have definitions, and the XCUITest target is present.
- Swift app host and XCUITest sources passed `swiftc -frontend -parse` syntax parsing. This does **not** type-check Apple frameworks or compile the app.
- Android instrumentation source and shared Compose test tags are present; the test uses stable tags rather than positional selectors and includes road-trip capture/retrospective form visibility.
- Production Google/JWT integration test source covers anonymous rejection, wrong issuer, wrong audience, independent Google `sub` identities and normalization of the two documented Google issuer spellings. Google sign-in adapters are present for Web GIS, Android Credential Manager (including authorized-account restore) and iOS Google Sign-In SDK. Google `sub` partitions each device’s offline outbox, preventing edits queued under one account from syncing after switching to another. Test execution and provider type-checking still require the connected platform toolchains.
- Offline common code now stops FIFO sync at the first conflict/retryable failure, fails closed on corrupt persisted queue JSON, and enforces a 10,000-mutation ceiling; JVM/common regression test sources cover FIFO and capacity behavior.
- Road-trip UI restores the next sequence from both server state and locally queued GPS points before capture resumes. Each GPS sample is persisted locally before attempting network sync; local storage failure stops capture and FIFO conflicts pause it.
- CSV preview now rejects imports over 1,000 data rows before staging; a PostGIS integration test asserts no partial batch is written.
- Request correlation filter source returns validated `X-Request-Id` values (or generates a UUID) and places the value in MDC; an HTTP integration test covers response headers.
- Current trip-capture scope is documented and tested as retrospective city order or mobile GPS capture only; browser Record is disabled and no route-planning features are offered. Historical and GPS trips persist the selected mode (car, motorcycle, campervan, train, bus, ferry, bicycle, on foot, hiking or other), and the shared timeline permits only explicit compatible overlaps.
- Xcode project/framework integration uses the Kotlin direct-integration build phase `embedAndSignAppleFrameworkForXcode`.
- Local E2E orchestration recursively stops the backend and web Gradle process trees on exit to avoid leaving development servers behind.
- `verifyIosXcode` invokes an Xcode 27 simulator runner script and writes an `.xcresult` bundle under `iosApp/build`.
- Kotlin 2.5.0 / Gradle / AGP versions were checked against the current Kotlin Multiplatform compatibility table; AGP was corrected to 9.4.1, with Gradle 9.8.1 retained.
- Project version metadata for this slice is 0.10.2 across Gradle, Android `versionCode`/`versionName`, iOS Info.plists and Xcode build settings.
- Static source checks verified the single `X-Request-Id` correlation filter, Google JWT signature/issuer/audience/expiry validation setup, persist-first GPS queueing path and 10,000-mutation outbox ceiling; these checks do not replace Kotlin compilation or integration tests.
- Repository scan found no Java product source, Maven `pom.xml`, or TypeScript product source.

## Not verified

The complete pinned Gradle/Spring/Compose build was not run. The exact command `./gradlew --no-daemon verifyJvm` was attempted after the bootstrapper gained multiple checksum-pinned sources. It tried both `https://downloads.gradle.org/distributions/gradle-9.8.1-bin.zip` and `https://services.gradle.org/distributions/gradle-9.8.1-bin.zip`; both failed with `curl: (6) Could not resolve host`. No local Gradle distribution/cache exists, and the alternative container download attempt also failed. The bootstrapper supports an optional checksum-pinned mirror override, but this environment has no resolvable external hosts to reach one. Docker, Android SDK/emulator and Xcode are also unavailable. Therefore no claim is made that the Playwright, Testcontainers, Spring, Compose Web, Android or iOS suites passed. The 0.6 source changes and test cases have not been type-checked by the pinned Gradle compiler in this environment. The shared `TravelContracts.kt` source independently compiles with the locally installed Kotlin/JVM 1.9.0 compiler, which is not an adequate substitute for the pinned Kotlin 2.5.0 KMP build. In particular, Google SDK platform APIs, the Google JWKS decoder, the WASM GIS button interop, GPS platform integrations and CI task wiring still require the connected CI/device matrix.

The connected CI matrix must execute:

```bash
./gradlew --no-daemon verifyJvm
./gradlew --no-daemon verifyAndroidBuild
./gradlew --no-daemon verifyAndroidDevice
./gradlew --no-daemon linkIosSimulator
./gradlew --no-daemon verifyIosXcode
./gradlew --no-daemon :e2eTest:installPlaywrightBrowsers :e2eTest:test
```

The browser E2E task requires the backend and Compose Wasm development server to be running against a real PostGIS database. `./gradlew runLocalWebE2E` automates this locally; CI provides these services and runs a Chromium/Firefox/WebKit matrix. The Android instrumentation test requires a running emulator; Xcode tests require macOS with the compatible Xcode toolchain.


## City entry and travel statistics slice 0.6.0

- Added a schema migration for optional actual kilometres on each historical city-to-city leg.
- City autocomplete now shows linked country/territory names.
- Road-trip API returns distinct country/territory names and distance plus its provenance/quality description.
- Historical distance prefers user-entered leg kilometres; only when absent does it use straight-line distance between available canonical coordinates. Missing legs are reported as partial/unavailable, never fabricated.
- GPS trip distance sums geodesic distances between ordered PostGIS points. GPS route country attribution is explicitly not inferred.
- Trips UI shows unique countries, unique cities, saved trip count, known kilometres, per-trip country list and distance description.
- Added unit, API-client and Playwright coverage for leg-distance validation, country aggregation and summary display.

Verification in this environment: `RoadTripRules.kt` compiled with the installed Kotlin compiler and a distance-validation smoke test passed. Kotlin parser checks found no syntax errors in the changed backend/UI source files before the time limit. The pinned Gradle task was attempted again and stopped before Gradle startup because DNS could not resolve either `downloads.gradle.org` or `services.gradle.org`; database integration, Compose, Playwright and native tests therefore remain unexecuted.


## GeoNames & multilingual places slice 0.7.0

Source changes include Flyway V13, a streaming/idempotent GeoNames importer, BCP-47 `Accept-Language` negotiation, locale-aware place/airport/visit/road-trip/collection responses, Haversine city-to-city estimates and updated integration tests. `scripts/import-geonames.sh` downloads the live daily source dumps; those large data files are not included in the repository ZIP.

The 0.7.0 source and test changes have **not** been run under the pinned Gradle toolchain in this environment. A direct attempt to run `:backend:compileKotlin`, `:backend:test`, `:shared:jvmTest` and `:composeApp:compileKotlinJvm` stopped at wrapper bootstrap because DNS could not resolve either official Gradle distribution host. The full GeoNames import was also not run: it requires the multi-hundred-megabyte source archives and a running PostgreSQL/PostGIS database. Thus all source-level behavior described here is implemented but remains pending the connected CI/database verification gate.


## Complete UI localization slice 0.8.0

- The shared UI catalogue at the 0.8.0 milestone contained 257 required keys with complete offline packs for `en`, `pl`, `de`, `es`, `fr`, `it` and `pt`. Startup validation fails if any shipped pack omits a required key.
- The in-app language selector supports automatic device/browser language and a persistent local override. Supported regional BCP-47 tags are preserved for API negotiation; unsupported system languages consistently fall back to English in the app and Google sign-in overlay. Ktor API clients send the active BCP-47 language. The Web/Wasm document `lang` attribute and the custom Google sign-in overlay/GIS button follow the selected language; native OS-owned account/permission dialogs follow the platform language.
- Visible flight, trip and visit dates plus decimal distances are formatted for the selected language while ISO-8601 input/API values and CSV column identifiers remain stable.
- CSV issue codes and unknown statuses no longer leak raw English backend text. Trip reorder controls and collection visit state expose localized accessibility labels.
- A standalone Kotlin/JVM 1.9.0 smoke compile of `UiStrings.kt` against minimal platform/domain stubs passed. The smoke executable checked all 257 keys in all seven locales, regional BCP-47 handling and unsupported-language fallback, date and date-time formatting, decimal separators, parameter interpolation and that no template markers remain after rendering. A source-level audit also confirmed every locale had the same 257 keys and the same placeholder indices as English. This is a focused smoke test, not the pinned Kotlin 2.5.0 Gradle build.
- `plutil -lint` passed for the Xcode project, both iOS Info.plists and all six localized `InfoPlist.strings` files. The source catalogue completeness script at that milestone confirmed 257/257 keys in all seven packs.

The pinned `./gradlew --no-daemon :composeApp:jvmTest` task was attempted. It stopped before Gradle startup because DNS could not resolve `downloads.gradle.org` or `services.gradle.org`; therefore the common/JVM tests, full Compose build, Android build/device tests, iOS/Xcode build and browser E2E matrix have not been executed in this environment. A connected CI run remains required before treating the slice as release-verified.


## Visited countries & territories slice 0.10.2

- Added 13 independently selectable country-definition categories; the default includes 193 UN member states and two UN non-member observer states. Headline totals use a distinct union across selected categories, while each category displays its own visited/total count.
- Added map/list/autocomplete UI, locale-aware aliases, per-user category toggles, flag display and direct visit creation with offline outbox fallback. Country progress also counts completed historical road-trip city stops without requiring duplicate visit episodes; GPS tracks are not treated as proof of a visit.
- Added bundled Natural Earth 1:110m geometry for offline map taps. Map boundaries are a cartographic aid, not a sovereignty determination.
- Added curated entities for Montserrat, Saba, Northern Cyprus, Transnistria, Kosovo and Somaliland. ISO entries derive a flag from ISO alpha-2; custom non-ISO entries use bundled vector flags. The API fails fast if an entity has no flag mapping.
- GeoNames map-centre import now recognises political-entity feature codes (`PCLI`, `PCLD`, `PCLF`, `PCLS`, `PCL`) rather than the non-applicable `ADM0` code. City visit attribution covers Saba via admin1 `SB`, Transnistria via admin1 `58`, and Northern Cyprus via a simplified polygon; central Nicosia is excluded because its visit attribution is ambiguous.
- Direct Kotlin/JVM 1.9.0 smoke checks passed for the country category rules and special-territory visit attribution, the 288-ring map hit tests (Northern Cyprus, Kosovo and Somaliland), plus populated-place attribution to Somaliland, the GeoNames importer/catalogue source type-check against lightweight Spring JDBC stubs, and the 266 translation keys across all seven language packs. Added a PostGIS integration test for country progress derived from a historical city stop; it is source-complete but could not be executed without Gradle/Docker.

The full pinned Gradle/Spring/Compose build and PostGIS migration/import were not run. Gradle wrapper bootstrap remains blocked because this environment cannot resolve `downloads.gradle.org` or `services.gradle.org`; Docker/PostGIS, Android SDK and Xcode are also unavailable. The code therefore still requires the repository CI and a real PostGIS import before release.


## World country definitions 0.10.2 checks

- `CountryCategoryRules.kt` compiled with the locally installed Kotlin/JVM compiler against a minimal `CountryItem` test stub.
- A local smoke executable verified 193 UN member-state rule count, UK constituent mappings, Abkhazia/South Ossetia point-in-polygon attribution, Guernsey/Saint Helena expanded units, Bonaire mapping, Western Sahara disputed classification and Crown Dependency classifications.
- Added backend unit-test cases for UK constituent parts, ISO Expanded sub-units, disputed entities, Western Sahara city counting policy and the flag/curated catalogue entries.
- Added a scrollable counting-settings dialog: category toggles and category-specific statistics are hidden from the main country screen; the main screen shows only the aggregate total.
- Added localized labels and descriptions for the two new categories and Western Sahara city-counting option across all seven supported UI languages. The existing completeness test covers every shipped locale and every required key.
- The full Gradle/Spring/Testcontainers/PostGIS/Compose build remains unverified because this environment previously could not resolve the Gradle distribution hosts and has no local Gradle cache. Do not treat the local rule smoke executable as a full application build or database integration test.

## Country definition patch 0.10.2

- Added a forward-only migration placing Somaliland in the independently selectable disputed-area definition as well as de facto.
- Confirmed the independent category settings and their per-category progress remain in the settings dialog; the main country card continues to show only the combined count.
- Kotlin rules and localization smoke checks are run locally; a full Gradle/PostGIS/Compose build still requires a network-enabled build environment with Docker and platform SDKs.

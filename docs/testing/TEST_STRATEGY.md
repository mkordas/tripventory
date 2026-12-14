# Tripventory testing strategy

**Version:** 0.10.1-SNAPSHOT  
**Date:** 2026-12-04

## Testing principle

The web UI is the primary end-to-end testing surface because Android, iOS and web render the same Kotlin `App()` through Compose Multiplatform. This allows one browser suite to exercise the actual shared UI, reducer, Ktor API client, backend HTTP API and PostgreSQL/PostGIS persistence.

This does not replace platform-specific tests for Android/iOS permissions, location services, background execution, secure storage, app lifecycle, or packaging. GPS recording and native launch tests remain platform-specific and must be run on real simulators/devices before release.

## Test pyramid

### 1. Pure shared-domain tests (fast, no I/O)

Location: `shared/src/commonTest` and `composeApp/src/commonTest`

Rarity scale (`TV-204`): `RarityTierTest` pins the TP weights and the one-to-one mapping from `CountryRarity` and `AirportRarity`; `RarityGlowTest` checks that the glow table gets stronger, faster and deeper with rarity and that "no tier" draws as Common.

Aircraft catalogue (`TV-224`): `AircraftRarityTest` (common/JVM) pins the production bands, the retired-classic Mythic rule and the one-to-one `RarityTier` mapping; `AircraftCatalogTest` checks the strict TSV parsers and that the shipped catalogue is ~150 types spanning all six tiers; `AircraftCatalogIntegrationTest` (PostGIS, CI-verified) checks startup seeding and idempotent self-healing reconcile.

Tools:
- Kotlin Test for portable unit tests.
- Kotest property testing for generated invariants, with checked-in deterministic seeds and shrinking.

Coverage:
- flight route/date validation;
- IATA format constraints;
- leap years and invalid calendar dates;
- half-open interval boundaries;
- overlap symmetry;
- valid and invalid overlap explanations;
- same-user timeline scope;
- UI reducer state transitions;
- idempotent replacement of a just-saved activity in view state;
- offline outbox model, fail-closed handling of corrupt persisted data and the 10,000-mutation capacity limit;
- pure-Kotlin UTF-8 `.properties` parsing (`Utf8PropertiesTest`), externalized UI localization pack completeness (`UiStringsTest`), binary world-map decoding and disputed-territory hit-testing (`WorldMapDataTest`), and the `verifyStaticDataPolicy` Gradle guardrail (included in `verifyJvm`).

Property tests must use bounded generated values and an explicit checked-in seed. Kotest reports the seed and shrinks failing inputs. Seeds used here are `127305235` and `2026120301`; each property runs 500 cases in CI.

### 2. Shared API-client tests (JVM target, no network)

Location: `composeApp/src/jvmTest`

Tool: Ktor `MockEngine`.

Coverage:
- exact endpoint paths and HTTP methods;
- `GET /api/v1/flights` current-user history response;
- request serialization for flight search and candidate selection;
- parsing of shared API response DTOs;
- RFC 9457 / Spring `ProblemDetail` mapping, including HTTP 409;
- no real network calls or live services;
- offline sync engine FIFO behavior and conflict stop semantics on the JVM test target.
- GPS sample queuing uses a stable sample UUID before network I/O; retries are idempotent and queued sequence numbers survive restart.

### 3. Backend unit tests

Location: `backend/src/test`

Tools:
- JUnit Platform/Jupiter 6.1.3 with Kotlin Test and an explicit aligned JUnit Platform Launcher runtime dependency.
- Fakes for providers and repositories when testing one application service in isolation.

Coverage:
- local airport time resolution;
- daylight-saving gaps and duplicated local times;
- flight route and scheduled-time invariants;
- service-level validation and candidate selection;
- trip date, city-count, GPS-coordinate, timestamp and sequence rules.

### 4. Backend integration tests with real PostGIS

Location: `backend/src/test`

Tools:
- Spring Boot 4.2 `@SpringBootTest(webEnvironment = RANDOM_PORT)`;
- Testcontainers 2.0.5;
- PostgreSQL/PostGIS image `postgis/postgis:18-3.7`;
- real HTTP calls through JDK `HttpClient`;
- real browser CORS preflight allow/deny verification against the local Spring MVC configuration;
- Flyway migrations against an empty database.

Coverage:
- migration startup from a blank database;
- airport search against canonical GeoEntity records;
- flight search by origin/destination/date;
- candidate selection creates a planned flight;
- repeated selection is idempotent;
- same-user unexplained overlap returns HTTP 409;
- invalid dates return HTTP 400;
- unknown airports return HTTP 404;
- planned flights appear in the user's timeline;
- production JWT security rejects anonymous, wrong-issuer and wrong-audience tokens and scopes distinct subjects to separate internal users;
- first-party refresh-token sessions cover verified Google ID-token exchange, identical internal user scoping, SHA-256 token hashing in PostgreSQL, HttpOnly cookie + CSRF header enforcement, refresh rotation, reuse-detection family revocation, concurrent refresh races, single-session and all-session logout, expired-token rejection, and production CORS preflight with credentials;
- request correlation IDs are returned and invalid client-supplied values are replaced;
- CSV row caps reject oversized imports without staging partial batches;
- empty GPS recordings cannot be completed, GPS sync retries are idempotent and owner isolation is enforced;
- city stop order is retained for retrospective trips; recording is only an explicit current-route GPS capture on mobile, never trip planning; the selected mode (including ferry, bicycle and walking) is persisted for each trip;
- explicit parent visits cannot link across separate stay groups;
- offline GPS mutation replay uses the same server response for duplicate client mutation IDs.

These tests do not mock the database or the HTTP server. The same-user timeline lock is tested by the actual service and repository path.

### 5. Browser E2E tests on the real Compose Web UI

Location: `e2eTest/src/test`

Tools: Playwright Java 1.65.0, Kotlin test code, JUnit 6.1.3, and an explicit JUnit Platform Launcher runtime dependency.

Browser matrix:
- Chromium;
- Firefox;
- WebKit (additional signal for Safari's engine, relevant to iOS web rendering).

Scenarios:
- load the real Compose Wasm UI;
- reload after saving and confirm that the planned flight is fetched from the backend again;
- search and select origin and destination airports;
- enter a departure date;
- receive actual backend candidate results;
- save a planned flight;
- see the newly saved activity in the travel log;
- handle an empty route/date result;
- render a backend conflict problem in the UI;
- prevent same-airport routes through shared domain validation;
- import historical trips by ordered city entry;
- verify the web surface does not offer GPS recording or route-planning features;
- preview/commit CSV, add visit episodes and observe dynamic collection progress;
- keep primary controls visible at a mobile viewport.

Every test resets the local demo user's timeline and uses a fresh browser context. Tests use locator auto-waiting rather than fixed sleeps. Browser failures capture screenshots and Playwright traces; video is enabled for debugging. The suite also fails on failed API requests, uncaught page errors or browser console errors.

### 6. Build and platform checks

- Android debug APK build plus emulator instrumentation smoke tests on Linux CI.
- iOS simulator framework link plus Xcode UI launch smoke test on macOS/Xcode 27 CI.
- Compose Web/Wasm build and E2E browser matrix.
- Shared common source tests.
- Kover reports for shared domain, Compose UI/reducer, and backend Kotlin code.

## Test data policy

- All demo flight candidates are clearly labelled synthetic and are never represented as live timetable data.
- E2E tests use deterministic fixture data and no live third-party flight API.
- Integration tests seed a tiny deterministic airport catalogue through the local profile.
- Never use personal booking emails, actual passenger data, or production secrets in test fixtures.

## Failure artifacts

CI retains:
- JUnit XML/HTML reports;
- Kover XML/HTML coverage reports;
- Playwright traces;
- screenshots;
- recorded browser video;
- backend and web server logs.

## Quality gates

A PR that changes the first Add Flight slice must pass:

```bash
./gradlew verifyJvm
./gradlew verifyAndroidBuild
./gradlew verifyAndroidDevice       # emulator/device required
./gradlew linkIosSimulator          # macOS + Xcode required
./gradlew verifyIosXcode            # macOS + Xcode 27 + simulator required
./gradlew runLocalWebE2E            # Docker + Playwright browser required
```

`runLocalWebE2E` starts PostGIS, the local backend `bootJar`, and the built Compose Wasm distribution before invoking Playwright. The local backend exposes `POST /__test/reset` only while the `local` profile is enabled; the Playwright runner calls it before each test to guarantee isolation. Use `docs/testing/RUN_E2E_LOCALLY.md`.

Coverage is measured with Kover. Coverage percentages are diagnostic and should not be gamed with trivial assertions. Before setting hard percentage gates, establish a stable baseline for domain/application code and exclude generated/adapter code deliberately.


## Cross-feature regression gate

Binding for every applicable PR under [Product Principles §4](../architecture/PRODUCT_PRINCIPLES.md#4-cross-feature-consistency-and-regression-prevention-mandatory). Select applicable rows before implementing; document evidence and test names in the PR. A claim of “not applicable” needs a short reason when the feature touches that concern. These are behavior tests, not coverage-percentage targets.

| Concern | Required regression evidence |
|---|---|
| Canonical identity and multi-facet UI | One fixture with a primary kind, additional verified kind/designation and at least two active sets (e.g. Landmark + UNESCO + World Icons). Assert API/snapshot retains all applicable facets, one canonical result/pin/TP, correct per-set counts, overlapping filters, labels wrapping or accessible overflow and locale fallback. Negative: non-UNESCO lookalike; removed membership; private set; duplicate or serial-component identity. |
| Evidence and eligibility parity | For the same facts, compare entity card affordance, API, canonical footprint and relevant set/map progress. Cover direct visit, qualifying flight stay versus transit/takeoff/airport-only city credit, completed versus transit road-trip stop, curated versus ordinary city, achievement confirmation and qualified GPS evidence where applicable, historical/closed lifecycle, unresolved/one/multiple transboundary sides, legacy derived and soft-deleted evidence, restore and alternate surviving evidence. Test actual state, not just a fixture with a direct visit. |
| Set membership and paging | Real PostGIS fixtures populate both authoritative membership and editorial metadata; include membership without editorial rank, editorial-only orphan, inactive/removed membership, private membership, equal rank/key ties, multiple paths to same entity, empty and invalid cursor. Verify stable order, no duplicates/omissions, no cross-user leakage and no unexpected writes from GET/skip/preview. |
| Atomic writes and retry | Real integration test forces failure of a dependent field/write (e.g. invalid country side) and verifies no partial activity/visit/scope survives. Repeat a confirmation after a lost response and with concurrent requests; verify one committed logical result, no duplicate awards, exact chosen date/side, ordinary repeat-visit behavior, conflict handling and offline replay where supported. |
| Async and invalidation | Controlled fake/deferred responses exercise out-of-order detail and pages, duplicate click, close/skip while loading or saving, error/retry of the original request, stale response after success, switching entity/account, and skipped-all versus actual empty. Assert local list/card and all affected canonical counters refresh; failure leaves progress unchanged. |
| Real UI journey | Changed user-visible interaction has a Compose Web Playwright regression (smoke for primary paths): open actual card/list, see multiple labels on one item, open check-in, select date/side if needed, save, verify removal and updated progress without manual reload, reopen and verify persistence; exercise relevant skip and error states. Use stable tags, no fixed sleeps, no console/page errors. Verify narrow viewport or longer translations for new layouts; shared JVM/common tests cover pure logic. |

Tests should seed independent expected facts, not call the same implementation to derive expected values. Prefer existing fixture helpers, shared fake API and real PostGIS over new duplicated infrastructure. Run focused tests plus the project's normal changed-code and browser gates. A skipped Testcontainers test or unexecuted browser test is not a pass; record exact command/result and environment limitation, and require the relevant CI gate before approval. Do not weaken assertions, hide failing jobs or substitute visual mockups for browser evidence.

## Visual quality gate

Applies to every user-visible PR under [Product Principles §5](../architecture/PRODUCT_PRINCIPLES.md#5-premium-coherent-ui-mandatory). Use the real Compose UI and synthetic/demo fixtures; the relevant unit, browser and native checks remain mandatory.

| Evidence | Acceptance |
|---|---|
| Reference and reuse | Name the nearest existing rendered screen and reused theme/component primitives. Compare the new UI to it in context; document intentional departures. |
| Responsive and theme matrix | Representative 360–400 CSS px phone width and 1280–1440 px wide browser, light and dark, for new screens/major layouts; targeted component and in-context theme renders for small leaf changes with unchanged layout. Include long place names, PL/DE text, larger font scale and overlapping labels where applicable. No clipping, overlap, accidental horizontal scroll or lost action. |
| State matrix | Relevant loading, populated, empty/skipped, error/retry, offline/partial, confirmation and success. Preserve focus, text, scroll and layout continuity as appropriate. Confirm meaningful motion and reduced-motion fallback. |
| Visual and accessible review | Inspect screenshots for hierarchy, rhythm/alignment, typography, theme/shape consistency, art/icon identity, semantic labels, contrast, keyboard focus and touch targets. Record pass/needs work/unverified by criterion and fix visible defects. |
| Regression | Use Playwright interaction assertions and the existing deterministic Compose renderer/layout checks where relevant. Pin fixture data/theme/viewport/locale; use stable locators and wait for actual content, never fixed sleeps. Avoid cross-platform pixel-exact expectations and do not blindly update baselines. |

Embed the actual representative screenshots in the PR description immediately after `What you can try` and state what was inspected; images must not expose personal data. Before/after pairs use matched fixture, viewport, theme and locale. Include phone/wide and light/dark according to the scope in Product Principles §5.3, label the source commit and states, and use compact captures with descriptive alt text. Full CI artifact links are supplementary (an artifact ZIP is not an inline image source); use GitHub attachments or durable approved repo-scoped image URLs and verify the images render for reviewers. Never expose private fixtures or credentials to public image hosts. Keep secondary captures in a details section, and link an accessible motion clip plus inline stills if a GIF cannot represent the interaction. If the visual change is modified after capture, refresh the evidence. A mockup or a green functional test is not proof of visual quality. If rendering or a required target is unavailable, state the blocker and keep that gate pending.

## Mobile and native host smoke layer

### Android

`:androidApp:connectedDebugAndroidTest` launches the actual `MainActivity` on an emulator and asserts that the shared Compose screen and airport/date/search controls are exposed. The emulator job is separate from JVM tests so device failures are visible as their own gate.

### iOS / Xcode

`iosApp/Tripventory.xcodeproj` builds a minimal SwiftUI host and links the static Kotlin framework using the official `embedAndSignAppleFrameworkForXcode` Gradle task. `TripventoryUITests` checks that the shared screen launches; product behavior remains Kotlin. The current XCUITest is still a host smoke test, not a full Core Location permission/background-recording test. CI builds the framework directly and then runs the Xcode UI test on an iOS Simulator.

## Gradle commands

- `verifyJvm`: shared domain, Compose reducer/client and backend tests.
- `verifyAndroidBuild`: Android debug APK build.
- `verifyAndroidDevice`: Android instrumentation tests on an attached device/emulator.
- `linkIosSimulator`: Kotlin/Native simulator framework link.
- `runLocalWebE2E`: starts local PostGIS/backend/Compose Wasm and runs Playwright.
- `verifyIosXcode`: invokes the Xcode 27 simulator runner script, discovers an available iPhone Simulator and saves the `.xcresult` bundle.

### Focused local runs (quiet output)

`scripts/check.sh <module> [test-filter]` wraps `./gradlew :<module>:test --quiet --console=plain` and prints one verdict line plus only the failure cause, compile errors and failed tests (at most 60 lines). `shared` defaults to `:shared:jvmTest`; Wasm, Android and iOS targets are left to CI. Override with `TASK=<gradle task>`. Example: `scripts/check.sh backend '*Dashboard*'`. This does not replace the CI matrix or Definition of Done.

`scripts/check-digest.sh` (run in CI) fails when `docs/agent/CONTEXT_DIGEST.md` does not mention the highest backlog id, so the agent digest cannot silently drift from `NEXT_BACKLOG.md`.

## Historical city entry and country/km statistics

- Backend unit tests validate optional city-leg distances: null and valid finite values are accepted; negative, non-finite and out-of-range values are rejected.
- PostGIS integration coverage creates canonical country-to-city relationships and asserts distinct country aggregation across a historical city sequence, plus Haversine straight-line estimates between seeded city coordinates.
- A spatial integration test adds known canonical city coordinates and asserts the fallback uses geodesic straight-line distance, with the response explicitly labelling it as an estimate rather than road/ferry/cycling distance.
- Place autocomplete integration coverage asserts linked country names and verifies Spanish city/country aliases are returned when `Accept-Language` requests Spanish, while search matches that alias.
- Ktor MockEngine coverage asserts the historical city sequence and returned country list/distance metadata are decoded; `Accept-Language` is included on requests.
- Playwright coverage enters cities in visited order, saves the historical trip and checks its country list, Haversine estimate and aggregate travel stats.
- GPS trip distance is calculated from ordered PostGIS geography segments. GPS country attribution is not tested because no country-boundary catalogue or attribution policy is enabled.


## Country definition coverage (0.10.1)

Country-category tests must cover independent user toggles and per-category progress, the distinct-union aggregate, UN member/observer separation, UK constituent parts, ISO 3166-1 versus ISO Expanded sub-units, Crown Dependencies, de facto/disputed overlaps, and Western Sahara city-visit policy. Map selection and autocomplete must expose small islands and disputed entries even when their polygons are too small at world scale. A saved city stop can contribute to a parent territory according to the user's configured rule; a road/GPS passage without a stop cannot.

## Dashboard summary API

`ConstituentAirportRulesTest` (pure) covers rule precedence, malformed-file rejection and that every shipped constituent key exists in the territory catalogue; `ConstituentAirportCountingIntegrationTest` (PostGIS) verifies the `LOCATED_IN` links, idempotent/healing reconcile, and that LHR/EDI/BFS/SAB/BON/LYR/HLE stays count the constituent with its split category on and the sovereign/composite with it off, while a short connection counts neither (TV-203).

`TV-220` adds `AirportFacetCatalogsTest` (pure manifest parsing, shipped files included) and `AirportFacetIntegrationTest` (PostGIS: OurAirports facet columns, runway import, 150 km hub proximity, CLOSED-only Vault; CI-verified, also run against Docker-free local PostGIS).

`TV-206` adds a pure `escapeLike` unit test and extends `SightCatalogIntegrationTest` (PostGIS, CI-verified) with prefix, trigram-fallback and literal-wildcard place lookups.

`TV-205` is a behaviour-preserving move: the existing `*Country*`/`*RoadTrip*` suites (including the PostGIS integration tests) are the regression net; the repositories add no new test layer, and CI is the verification where Docker is unavailable.

`RoadTripSoftDeleteIntegrationTest` (PostGIS) verifies that deleting a road trip keeps its trip/stop rows, hides it from list/get/country progress and no longer blocks a new GPS recording (TV-202).

`DashboardSummaryServiceTest` covers composition rules without a database (empty history, year/timezone boundary, lifecycle states, missing coordinates, invalid input). The PostGIS-backed `FlightApiIntegrationTest` verifies account isolation, planned/cancelled/unconfirmed/diverted/soft-deleted handling, UTC vs IANA year boundaries, visited places/countries (airport visits excluded), retrospective and GPS road trips, and 400s. `ProductionOidcSecurityIntegrationTest` verifies 401s, account isolation and strict CORS preflight for the endpoint. See [Dashboard summary API](../api/DASHBOARD_SUMMARY.md).

## Web E2E cadence

- Every pull request and push runs the `@Tag("smoke")` Playwright tests on Chromium only (app loads, Overview and its addresses, one add-flight-by-number flow). Keep that set small and stable.
- The full Playwright suite (every test on Chromium, `cross-browser` tests on Firefox and WebKit) runs nightly (`schedule`), on manual dispatch (`full_e2e`, default on) and must be green before a release.
- New e2e tests are not tagged `smoke` unless they are stable and cover a release-critical path.

`TV-223` adds `HistoricalAirportResolverTest` (pure: dated resolution, cutover ambiguity, ICAO override, closure block with source, manifest parsing and vault-date consistency) and `HistoricalAirportLineageIntegrationTest` (PostGIS: lineage seeding, idempotent reseed, persisted historical airport and IATA read-back through `airport_iata_on`).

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

For import confirmation with an optional user answer and an inferred result, cover omission, explicit approval and explicit refusal as distinct inputs at the smallest real handler/service boundary. In the conflicting case (inferred match plus explicit refusal), assert the intended outcome and whether a record was written. Reuse an existing fixture and fake only the extractor if needed; a browser screenshot or a discard-only scenario does not prove that the confirmation path preserves the answer.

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

If a non-modal overlay or sticky control shares the compact shell with persistent navigation, test both on the same real mobile frame. Wait for settled layout, compare the affected control or overlay edge with the actual navigation edge, and exercise an action while the overlay is visible. A control can pass `isVisible` and fit inside the viewport while a different layer covers it. For a modal, assert its intended focus and dismissal instead; it is allowed to block the shell.

Every test resets the local demo user's timeline and uses a fresh browser context.

- Functional navigation and field readiness use stable Compose `testTag` DOM IDs (for example `#navigation-flights`, `#origin-airport-field`), not translated names. Keep text/role/accessible-name assertions for content, localization, accessibility and actual domain data.
- `@Tag("mobile")` starts the context at 390 × 844 CSS px, DPR 1; `@Tag("hidpi")` uses the same viewport at DPR 3. Default desktop remains 1440 × 1000. Use a fresh mobile context for single-viewport scenarios, not a resize of an already-created desktop page.
- Resize only for explicit responsive assertions or registered multi-viewport evidence; retain checkpoint names and wait for actual Compose canvas/semantics geometry before pointer actions. Reuse shared Compose interaction helpers rather than adding sleeps or force clicks.
- After clearing a filter, dismissing an overlay or changing viewports, wait for a positive marker of the destination state before asserting absence or capturing evidence. Compose may briefly unmount a control without applying the action. For example, after clearing the UNESCO facet, first verify the specific previously excluded basilica row returns, then check that the Clear button is gone. For nested lists, prove the intended row is visible inside that list and activate it before checking its detail. Do not retry toggles to make the test pass.
- When a browser test claims a change persists across reload or navigation, register `waitForResponse` before the action that sends the **final write**. Match the method, exact API path and affected record if known, and assert the documented success status. Then reload and verify the same record or changed value from the server. An already-visible result from autosave or optimistic UI does not prove a later Done action has finished. Do not ignore `ERR_ABORTED` for a write that is meant to persist; intentional cancellation of superseded reads is a separate test.

- For a clear, dismiss, cancel, or account-change action that invalidates work, test the race, not just the settled screen: hold the old request with an explicit fixture signal, perform the real action while the request is pending, then verify either cancellation or the effect of deliberately releasing a late response. In both paths, assert the visible state after the request settles; no arbitrary sleeps. For batch changes, assert the actual request contains only surviving visible IDs; a successful mocked response alone does not establish that contract.

Tests use locator auto-waiting rather than fixed sleeps. Browser failures capture screenshots and Playwright traces; video is enabled for debugging. The suite also fails on failed API requests, uncaught page errors or browser console errors.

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

[Principles §4](../architecture/PRODUCT_PRINCIPLES.md#4-cross-feature-consistency-and-regression-prevention-mandatory) are binding; test effort follows changed behavior/risk, not model tier. Inspect existing relevant tests once. Reuse their coverage and add the smallest missing regression; do not duplicate the full matrix per consumer. If changing a canonical owner, contract, schema, privacy or shared component, run the applicable broader matrix; a leaf using an unchanged owner needs a representative integration/interaction assertion, not all upstream permutations. Pure refactor: existing coverage; bug: reproducer; new behavior: positive + relevant negative/boundary tests. Existing normal CI and required smoke gates are unchanged.

| Changed concern | Targeted regression evidence (broader owner changes cover all relevant cases) |
|---|---|
| Identity/facets | One multi-facet landmark/UNESCO/two-set fixture; preserve labels, one ID/pin/TP and independent set counts. Removed/private/orphan memberships, duplicates/components, non-UNESCO lookalike when affected. |
| Evidence/eligibility | API/UI/footprint parity; use representative direct or derived facts. Owner changes cover stay vs transit/takeoff/airport-only, completed vs transit stop, curated city, achievement/GPS, lifecycle, explicit sides, delete/restore and surviving evidence. |
| Membership/paging | Real PostGIS for changed queries; authoritative vs editorial-only/removed/private, equal rank, duplicate paths, cursor/account isolation; read/skip causes no writes. |
| Writes/retry | Changed atomic operation: rollback on invalid dependent input, duplicate/retry/concurrency, preserved date/side, repeat visits, offline replay/conflict when applicable. |
| Async/state | Changed request lifecycle: stale response, duplicate click, error/retry, entity/account switch, skipped vs empty, affected local/global refresh. |
| User journey | New/changed interaction: extend an existing Compose Web Playwright test or add one representative path with stable tags, persistence/refresh and relevant error behavior. Pure visual leaf: existing interaction smoke + visual capture; no redundant E2E. |

If a successful write must refresh shared state, do not dismiss the component that owns the refresh coroutine before it completes. Alternatively, give the refresh a stable account-scoped owner that outlives that component. When the dismissal can dispose the owner, hold the real refresh response in one existing regression and check the affected shared state without a page reload. This differs from cancelling a superseded read, where a late response must not be applied.

Use independent expected facts, existing fixture helpers, fakes and PostGIS. Run focused tests and normal changed-code/CI gates; avoid repeated full suites locally. Cite existing test names/results, not lengthy N/A checklists. Failed/skipped/unexecuted required gates remain pending.

## Review and context budget

Same acceptance criteria at every tier. Review scope follows changed behavior, not an arbitrary token cap. Inspect the complete changed diff, plus relevant call sites/contracts/tests; read more whenever evidence is incomplete. Never use cost to justify an unreviewed security, data-integrity or domain risk. Floor: any new write path, async UI state machine or shared API contract is reviewed at high effort, whatever the ticket tier.

| Actual change risk | Review effort and scope |
|---|---|
| Local, fully specified leaf (copy, icon, data row, pure refactor) | Focused direct review or low/medium review effort; verify relevant invariant, existing tests and rendered result where visual. No separate heavyweight review merely because a PR exists. |
| Ordinary feature, new API consumer or interaction | Medium or high as complexity requires; review changed diff, caller/callee contract, failure paths and targeted regression evidence. |
| Canonical policy, schema/migration, write concurrency, privacy/security, shared design system, complex Motion/GPS, architectural/owner decision | High or extra-high/maximum as needed; independent review when available, broader dependencies/regression matrix and required owner approval. Escalate from any tier when this risk emerges. |

- Keep the current ticket, changed files, selected contract sections and concrete failures in working context; avoid full backlog, entire catalogue/manifests, full raw logs and repeated repository trees. Use symbol/path search, file ranges, compact tool outputs, and deterministic validation for mechanical checks. Do not truncate needed evidence.
- Review initial diff once with appropriate effort. After corrections review the delta and affected dependencies against previous findings; reopen full review when behavior, shared contract, scope, merge or unresolved risks materially change. A different reviewer may need the full changed diff. Never hide findings or reuse a verdict from an invalidated revision.
- Preserve a concise revision-bound handoff: ticket, PR/head, changed contracts/paths, unresolved findings, test command/results and pending checks. On CI wake read only current head/status, new failures and relevant changed context; do not re-ingest completed investigation, images, successful logs or unchanged files. Treat code/fixtures/dependencies/config changes as invalidation of relevant evidence.
- Use the existing quiet scripts and reuse Gradle incremental outputs; focused red/green when useful, one final changed-code gate plus required UI smoke, CI remains authoritative. Avoid duplicating an unfiltered local module run immediately before check-changed. Re-run affected checks after edits/merges; skipped, stale or unavailable checks are not passes. Do not disable mandatory jobs or reduce regression coverage.

### CI handoff and cost

- `/next` consumes one read-only packet (`python3 scripts/next-packet.py --next med`; `--ticket TV-392` previews a known ticket), one reservation attempt and one implementation pass. The packet preserves the complete ticket and prints bounded contract excerpts/ranges and exact source hints; ambiguous or missing requirements block the claim, not the quality gate. Review the actual risk independently of tier.
- For model-facing local output use `bash scripts/preflight.sh --summary-only`. It keeps all selected checks, suppresses the optional local skipped-test retry and prints a concise result and a private log path. The directory also retains untrimmed Gradle outputs, so diagnostics do not require a second run. With `--ci-integration` (the `/next` default), compile backend tests locally and defer the full backend suite and Chromium smoke to existing required CI jobs. Deferrals are explicitly labeled `CI_ONLY`, not test passes. Running without the flag still streams the full terminal output. A skipped or unexecuted check is still incomplete. Finish with one CI snapshot; a pending or failed gate stops the pass, with no automatic reselection, repeated agent call or reduced verification.

- Use `scripts/wait-ci.sh <pr> --expect-head <pushed-sha> --once --summary-only` for a single status check, or omit `--once` to wait quietly with backoff. Exit 2 means pending in single-check mode. Exit 3 means the API or check evidence is unavailable; an ended check without a fingerprint is not still running. Exit 4 requires an updated branch or expected revision (unexpected head or merge conflict); exit 5 requires checking performance scope from the full diff (GitHub truncated the file list), including when the benchmark was explicitly requested. Title, body, backlog, context digest and privacy observation share the `PR checks` workflow. CI tooling self-tests are skipped only when every changed file is in a product source tree they never read. Title and body checks must attest the current text; Tripventory CI and the paired benchmark must attest the synthetic merge SHA they actually tested. A newer `main` or synthetic merge SHA does not invalidate passing checks attached to the unchanged PR HEAD and target branch; GitHub mergeability and protection still apply. Update older branches to include the fingerprinting workflows before using this waiter. After a push, a lagging PR snapshot is pending if the live branch already points to the expected SHA; only a different live tip requires an update. The waiter requires the core PR workflows and applicable performance comparison for the current PR HEAD and target branch; pass `--require-workflow "Name"` for other ticket-specific gates. Its PASS is not merge approval. After marking ready, check again: the waiter revalidates the latest Ready event because Web E2E, Android, iOS and benchmarks are intentionally skipped on drafts. That Ready run keeps the draft run alive, waits for it, and skips JVM, Web and Android jobs that already passed for the unchanged HEAD and target branch (`scripts/ci-reuse.py`); the `Reused … evidence` steps name the source run and the merge SHA it actually tested. Never read old failure logs after the PR revision changes.
- Branches containing only the reservation/status marker already use the lightweight path selector. Keep required benchmark evidence on code/base changes; Ready reuses a completed, passing paired JVM/PostGIS benchmark only with a successful complete-comparison marker for the exact synthetic merge, whose two parents match head and base. An incomplete baseline fails to establish a pass and is never reused. A green workflow with `Selected suites: none` is routing evidence, not a measured improvement. For a browser interaction, cite the affected browser scenario and comparable base/candidate measurements; if absent, state `not measured` instead of rerunning unrelated JVM/PostGIS suites. `BASELINE_NOT_COMPARABLE` means a changed benchmark harness passed on the candidate but could not produce all the measurements on the base. Inspect the base logs; if the harness needs new API or fixtures, land that supporting change with the old compatible harness first, then add the new benchmark in a follow-up. Ready waits behind an in-flight draft run and benchmarks if there is no verified pass to reuse.
- For a local timing comparison from a sparse checkout or Git archive, run both exact revisions with all tracked inputs the measured path reads, including other modules’ fixtures or catalogues. Keep each sample only if the intended checks show their own success receipts on both sides. A known downstream owner block or expected nonzero exit does not prove upstream validation ran successfully; discard incomplete samples and fix the input set before retiming.
- Evaluate cheaper model routing over a small sample of comparable merged PRs: record tier/model, time to first green, repair pushes and substantive review findings. If the client exposes usage, sum input/output including repairs and review per merged PR; compare medians within the same risk and UI class, with first-pass green rate and findings as guardrails. Treat cached-token and image pricing separately where reported; do not infer billed savings from byte counts. Use existing PR/CI timestamps and client usage; no extra tracker, model retry or weaker gate.

## Visual quality gate

[Principles §5](../architecture/PRODUCT_PRINCIPLES.md#5-premium-coherent-ui-mandatory) apply to all visual changes. Choose the smallest sufficient risk class independently of model tier. All visual classes require actual final-state screenshots in the CI-managed PR comment and inspection against the nearest existing screen. No before images or new capture for nonvisual commits.

| Risk | Scope | Final screenshots in PR comment (default) |
|---|---|---|
| V0 | No visible change (backend, tests, internal refactor) | 0 |
| V1 | Local visual leaf, copy, icon, spacing or color fix using existing components | 1 representative in-context view; choose the viewport most affected |
| V2 | New card/section, changed layout or interaction in existing screen | 2–3 dark views covering narrow/wide; add one relevant changed state if needed |
| V3 | New screen, shared design component/theme, major navigation or complex UI flow | 4 representative dark views across narrow/wide and relevant states/screens; add changed states or motion evidence only if needed |

Counts are defaults, not caps on necessary evidence. Verify changed responsive/locale/accessibility/state risks using existing checks or targeted layout/interaction tests; add captures only if they materially help diagnose/review. For V3, exercise relevant empty/error/success states, long text and reduced motion; do not screenshot every Cartesian combination. Use representative phone 360–400 CSS px and wide 1280–1440 px, PL/DE long text where relevant. Apply [design verdict](../architecture/PRODUCT_PRINCIPLES.md#53-visual-acceptance-gate-independent-of-functional-ci) to the same captures. Independent reviewer: MED+ routine UI; HIGH for unresolved/new design, signature art, motion/share. Record `Design verdict: pass/fail/pending` + 1–2 concrete screenshot observations and changed interaction evidence. Actual inspection required; fix/reinspect defects before readiness. No numeric scores, extra captures or duplicate review solely for this verdict.

Reuse the same local browser run, fixture and setup for tests/captures where possible. Plans above 60 views run directly on PR HEAD. Smaller hybrid CI captures prefer an already available exact synthetic-merge bundle and otherwise use PR HEAD; integration CI separately tests the proposed merge. Pin locale, dark app appearance, viewport and revision; verify system preference independence for theme changes; stable locators, no fixed sleeps. Inspect compact screenshots once as a batch (read full-resolution crop only if needed); do not feed unchanged images, videos or entire logs repeatedly into the model. Capture only requested affected views for the current PR head; never copy older images into a new PR. For animation, short clip/GIF only when motion is the feature, with inline stills when needed. Full CI artifacts supplementary. CI publishes real demo captures with alt text and immutable repository-scoped URLs; verify reviewer visibility. No temporary/signed URLs, artifact ZIP as image source, external public hosting without approval, or private data. Required unavailable captures/review remain pending (state the actual blocker, e.g. `Visual gate: pending (image access unavailable)`); no invented evidence. Storage and URL format: [Principles §5.3](../architecture/PRODUCT_PRINCIPLES.md#53-visual-acceptance-gate-independent-of-functional-ci).

### How to capture screenshots

**Reviewer:** [screenshot access contract](../architecture/SCREENSHOT_REGISTRY.md#reviewer-quick-path).

Default: do nothing. The hybrid screenshot workflow maps changed web/shared-Compose UI files to reusable Playwright view groups using [the screenshot registry](../architecture/SCREENSHOT_REGISTRY.md). The review comment is replaced for the current full PR HEAD and frozen selection. Ordinary test diagnostics are never included. No model is used for generation.

- Optional PR body: `Screenshots: flight-detail, airport-card mobile`. Comma-separated group IDs or exact checkpoint IDs; `mobile`/`desktop` restrict a group, `auto` restores diff selection, `none` requests no images (not design approval). Unknown automatic mapping is explicitly incomplete; choose representative known views or add a permanent reusable scenario only for a genuinely new UI state. Existing `<!-- pr-evidence-views: ... -->` markers remain supported when no explicit `Screenshots:` line is present (empty markers use auto). Use the risk matrix to choose evidence. The selector keeps all matching views.
- Authorized maintainers can comment `/screenshots` to refresh, `/screenshots flights mobile` to change selection, or `/screenshots auto` to restore automatic selection. Commands update the PR body field when a selector is supplied and trigger a dedicated read-only capture job, including conflicted same-repository PRs targeting main. Prefer a ready exact synthetic-merge bundle without polling; otherwise use HEAD, with isolated HEAD fallback on merge capture failure. Only selected smoke methods run; integration CI still tests the proposed merge independently. The trusted request freezes the selection and binds it to a digest verified by the trusted publisher. Body selector edits and new commits refresh automatically. Stale head/selection and tampered artifacts cannot publish; movement of main alone does not invalidate evidence. Unmapped paths never generate unrelated screenshots. Resolve merge conflicts for integration CI, not for screenshot delivery. The comment explicitly identifies the actual captured revision and source.
- Local preview: set `TRIPVENTORY_SCREENSHOT_VIEWS` to comma-separated exact checkpoints and `TRIPVENTORY_SCREENSHOT_DIR` to a new empty absolute directory, then run `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`. Local output is for iteration, not manual publication; CI supplies final evidence.
- Only a new reusable view/state needs a registered checkpoint in a smoke scenario. Do not modify test captures for routine PRs. Keep existing functional assertions, stable locators, synthetic data and dark app appearance. Registry consistency and exact artifact checks fail on missing/extra captures.
- Inspect current images once as a batch under [AGENTS.md Independent review](../../AGENTS.md#independent-review), reporting tested revision, review mode and design verdict; fix defects and reinspect affected views. Do not paste image links into PR bodies. Unavailable applicable capture/review remains pending; state the actual blocker (capture, coverage or image access).

The evidence branch live tree keeps the latest published set per PR; immutable links preserve old review history. Older legacy TV paths are not used by the new publisher. No screenshot is merged into main.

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
- `BUNDLE_NOT_VERIFIED` from `scripts/ci-failures.sh` means the Web E2E bundle guard failed before Playwright ran. Read the guard's specific message and compare the consumer checkout to the producer's bundle revision before retrying. Do not retry only the shard against an unverified bundle or count it as a product failure or timing sample. If the bundle is missing or incompatible, use a fresh producer-and-consumer run on the intended integration revision. Keep the revision guard unchanged.

`TV-223` adds `HistoricalAirportResolverTest` (pure: dated resolution, cutover ambiguity, ICAO override, closure block with source, manifest parsing and vault-date consistency) and `HistoricalAirportLineageIntegrationTest` (PostGIS: lineage seeding, idempotent reseed, persisted historical airport and IATA read-back through `airport_iata_on`).

### Private history and GPU recovery regression conditions

- A definitive private-history refusal must remain authoritative across lazy-item recomposition, catalogue revisions and route refreshes; a fresh request after refusal requires an explicit user retry. Tests count the actual HTTP requests, not only the UI notice.
- GPU-loss recovery tests use a deterministic populated route and verify the same document, route, visible data and physical navigation after restoration. First-run onboarding and dismissal are verified separately, not assumed as a prerequisite for GPU recovery.

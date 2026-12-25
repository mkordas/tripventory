# Maintainability refactor plan (client-first)

Status: **proposed** (architecture review, 2026-12-07). Docs only; no product behaviour changes.
Scope: behaviour-preserving structure work. Every step is a separate, small PR.

## Verdict

**Yes — pause feature work for one short, bounded refactor pass (steps 1–6), then resume.**
This is not a rewrite. The domain, backend and expect/actual layers are in reasonable shape; the
pressure is concentrated in a few Compose files that every feature PR touches.

Evidence (measured on `main` at `80e079b`, 244 commits):

| Signal | Value |
| --- | --- |
| `composeApp/.../compose/App.kt` | **65,112 B of the 65,536 B** `verifyStaticDataPolicy` limit (424 B headroom). `App()` is one ~910-line composable (lines 147–1056) with ~45 `remember`/state holders, 26 effects/launches, 3 search jobs, auth, offline sync and all screen loads. Touched by 42 commits. |
| `WorldCountriesCard.kt` | 58,098 B (7.4 KB headroom). ~250 lines are custom flag painting (`drawCustomFlag`, lines 693–938). Contains a **dead, diverged** `updatePreferences` (line 199): no caller, drops `transitThresholdMinutes`/`allowManualCountryMarking`, skips the `UN_MEMBER_STATE` normalisation done in `CountryCountingSettings.kt:97`. |
| `UiStrings.kt` | 49,029 B, 28 commits; `object UiText` (~630 `const val` keys) and the `UiStrings` class live in one file and grow with every feature. |
| `e2eTest/.../AddFlightWebE2ETest.kt` | 52,129 B, **51 commits — the most-churned file in the repo**. One class holds all 25 web E2E tests (3 `smoke`), browser lifecycle, diagnostics and ~20 Compose locator helpers. |
| Change coupling (`git log`) | Of the 46 commits (incl. merges) touching App.kt: 21 also touch `UiStrings.kt`, 18 the E2E file, 12 `FlightApiModels.kt`, 11 `WorldCountriesCard.kt`. 11 of 17 `WorldCountriesCard.kt` commits also touch App.kt. Features cannot land without editing the same 3–4 hot files. |
| Duplicated country-category logic | Included-codes → map overlay flags copy-pasted in `OverviewTravelCard.kt:170-172` and `WorldCountriesCard.kt:368-371` with string literals (`"UK_CONSTITUENT_COUNTRY"`, `startsWith("DE_FACTO")`, `"DISPUTED_AREA"`); `CountryMapPicker` then takes both the derived booleans **and** `includedCategoryCodes` (redundant inputs). Optimistic preview-count/outbox block copy-pasted between `CountryCountingSettings.kt:115-135` and `WorldCountriesCard.kt:218-240`. |
| Duplicated error policy | `statusCode == null \|\| 408 \|\| 429 \|\| >= 500` retry classification copied in `App.kt`, `TravelDataPanel.kt`, `CountryCountingSettings.kt`, `WorldCountriesCard.kt`. |
| Client test density | `composeApp` ≈ 11.6k main lines vs ≈ 2.0k test lines; no unit test covers the client-side category/overlay/optimistic-count logic. |
| Backend layering | `RoadTripService.kt` (553 lines, 61 JDBC/SQL usages) and `CountryCatalogService.kt` (27) sit in `application` packages but run SQL directly, against the "explicit domain/application/infrastructure boundaries" rule. Well covered by Testcontainers, so lower urgency. |
| expect/actual | Healthy: 5 small bridges × 4 targets (`PlatformBridge` 182 lines total). **No action.** |

### Top risks if we do nothing

1. **Next feature PR that touches App.kt fails `verifyJvm`** (424 B headroom); the likely "fix" is
   ad-hoc code dumping into whichever file still fits, worsening coupling.
2. **Country-counting drift between screens.** Overview, Places → Countries, Settings and the map
   derive "what counts" separately with string literals; TV-100/102 rules can silently diverge per
   screen (the dead `updatePreferences` copy already has).
3. **E2E merge conflicts and flaky churn**: every UI PR edits the same 52 KB test file.
4. **Untestable orchestration**: load/sync/search logic inside `App()` can only be tested via E2E.
5. `WorldCountriesCard.kt` and `UiStrings.kt` hit the 64 KB guardrail within 1–3 features.

## Steps (priority order)

Size: XS < 150 changed lines, S < 400, M < 800 (split if bigger). Each PR keeps
`./gradlew -q verifyStaticDataPolicy`, `scripts/check.sh composeApp`, `scripts/check.sh shared`
green; "+ Wasm" means also `TASK=compileKotlinWasmJs scripts/check.sh composeApp`, "+ Android"
means `./gradlew -q verifyAndroidBuild`. iOS link stays in CI. E2E smoke runs in PR CI.

### 1. Buy App.kt headroom by moving leaf composables out — XS, **Standard**
- Goal: ≥ 8 KB headroom without touching `App()` logic.
- Files: `App.kt` → new `AppChrome.kt` (`AppDestination`, `AppDestinationIcon`, `LanguagePicker`,
  `MessageCard`) and `FlightSearchUi.kt` (`AirportSuggestion`, `FlightCandidateCard`,
  `FlightCompletionInput`, DTO→option mappers, lines 1083–end).
- Characterization first: none new (pure move); record test count before/after.
- Acceptance: guardrail + composeApp + Wasm + Android green; identical test count; E2E smoke green;
  `App.kt` < 57 KB. Visibility only widened `private` → `internal`, nothing else.

### 2. Pin country-category client logic with tests, then centralise it — S, **Advanced**
- Goal: one pure helper decides overlay flags and counted state for every screen.
- Characterization tests FIRST (`composeApp/src/commonTest/.../countries/`), against today's code:
  `CountryItemDto.counts()` incl. `replacedByCategories` (UK constituents replace GB), empty set =
  everything counts, overlay flags for `UK_CONSTITUENT_COUNTRY`, `ISO_EXPANDED`, each `DE_FACTO_*`,
  `DISPUTED_AREA`; optimistic visited count after a toggle (distinct by `geoEntityId`).
- Then: add `CountryCategorySelection` (included codes + derived flags + `isCounted(item)`), named
  constants for the category codes and `EXPANSION_TREE`; use it in `OverviewTravelCard`,
  `WorldCountriesCard`, `CountryCountingSettings`; `CountryMapPicker` takes the selection instead of
  three booleans + codes.
- Acceptance: new tests green before and after the switch; guardrail + composeApp + Wasm; E2E smoke.
- Must NOT change which categories count, defaults, or the backend `CountryCategoryRules`.

### 3. Remove the dead preference updater; one optimistic-update function — XS, **Advanced**
- Goal: delete `WorldCountriesCard.updatePreferences` (unused, diverged) and extract the optimistic
  fallback in `CountryCountingSettings` into a pure `CountryProgressDto.withPendingPreferences(...)`.
- Characterization FIRST: test the existing optimistic result (codes normalised with
  `UN_MEMBER_STATE`, transit/manual-mode fields carried over, outbox payload type
  `COUNTRY_PREFERENCES_UPDATE` unchanged).
- Acceptance: composeApp green; `ManualFlightOfflineSyncTest` unchanged and green; E2E smoke.

### 4. One retry/offline classification — XS, **Advanced**
- Goal: `ApiCallException.isRetryableForOffline()` (or a top-level fun on `Throwable`) replaces the 4 copies.
- Characterization FIRST: table test (null, 400, 404, 408, 409, 429, 500, 503).
- Acceptance: composeApp + Wasm green; outbox behaviour unchanged.

### 5. Split WorldCountriesCard and UiStrings files — XS, **Standard**
- Goal: mechanical file moves only.
- Files: `WorldCountriesCard.kt` → `CountryFlag.kt` (`CountryFlag`, `drawCustomFlag`, `drawStar`),
  `CountryReasonLines.kt`; `UiStrings.kt` → `UiText.kt` (the `object UiText` keys) and
  `UiLocalizers.kt` (`localized*` helpers). No renames of keys or functions.
- Characterization: existing `UiStringsTest` (pack completeness) and `WorldMapDataTest`.
- Acceptance: guardrail + composeApp + Wasm + Android green; every product `.kt` < 48 KB.

### 6. Extract App() orchestration into a testable state holder — M (2 PRs), **Advanced**
- 6a (S): pure pieces first — sync-summary → message mapping, "what to reload after sync/save",
  destination → loads map (`LaunchedEffect(selectedDestination…)`, line 658). Tests first in
  `commonTest`.
- 6b (M): `AppSessionController` (plain class: `FlightApi`, outbox, read cache, `CoroutineScope`,
  exposes `StateFlow`s) owning `loadDashboardSummary`, `loadFlightStatistics`, `loadFlightTimeline`,
  `loadMyFlights`, search jobs, `performOfflineSync`, `saveFlightCorrection`. `App()` collects state
  and wires callbacks only. Add jvmTest with fakes: debounce/cancel of airport search, sync reload
  fan-out, account-namespace switch resets state, startup loads run concurrently once
  (guards the `52ba2cb` "no duplicate Overview requests" fix).
- Acceptance: composeApp + Wasm + Android green; Android `androidTest` smoke and E2E smoke green;
  `App.kt` < 40 KB; no change in network requests on startup (assert in the fake).

### 7. Split the E2E file by feature — S, **Advanced** — done (#36)
- Goal: `WebE2ESupport.kt` (browser lifecycle, `withFailureArtifact`, diagnostics, Compose locator
  helpers lines 679–960) + `OverviewWebE2ETest`, `FlightsWebE2ETest`, `CountriesWebE2ETest`,
  `RoadTripsWebE2ETest`.
- Characterization: list of test names and `smoke` tags before/after must be identical (25 / 3);
  fresh browser context per test preserved; no new sleeps.
- Acceptance: E2E smoke green in PR CI; trigger the full nightly matrix once by manual dispatch.

### 8. Backend: SQL out of application services — M per service, **Advanced** (can follow later)
- Goal: `roadtrips/infrastructure/jdbc/JdbcRoadTripRepository`, `countries/infrastructure/jdbc/...`;
  services keep rules, lock usage and validation; repositories keep parameterized SQL only.
- Characterization FIRST: existing Testcontainers integration tests for road trips and countries
  must pass unchanged; add repository-level tests for any query not covered.
- Acceptance: `scripts/check.sh backend '*RoadTrip*'`, `'*Country*'`, `'*Timeline*'` green; no
  migration added; `UserTimelineLock` acquisition order unchanged.

### 9. Optional: early-warning for the size guardrail — XS, **Standard**
- `verifyStaticDataPolicy` prints a warning (not a failure) for product files > 52 KB, so the next
  squeeze is visible before it blocks a feature. Build logic only; limit itself unchanged.

### 10. Fast, cheap build and feedback loop — L (3 PRs), **Advanced**
Evidence (`gh api .../actions/runs`, 2026-12-07):
- The repo is public, so standard hosted CI minutes are free; the cost is agent sessions waiting on,
  reading and re-running CI. `claude/flight-detail-and-routes` needed 13 CI runs (4 failed,
  8 cancelled); every failure was `Web E2E (chromium)`. `scripts/run-web-e2e.sh` hard-requires
  Docker, which cloud agent sessions lack, so agents debug E2E by push-and-wait.
  `scripts/run-local-demo.sh` already runs PostGIS without Docker (micromamba).
- No path filters: docs-only #34 ran all 5 jobs, and its merge push ran them all again.
- The macOS `verify-ios` job is the long pole (6–18 min; 824 s in the build step), and its
  `~/.konan` cache post-step spent 172 s saving a cache, i.e. the cache missed or was evicted.
  If the `xcode-27` label is a larger runner, it is billed even on a public repo: owner to check billing.

10a (S) Path-filtered CI (`.github/workflows/ci.yml`, new `scripts/ci-changes.sh`).
- Goal: a PR runs only the jobs its changes can affect; schedule/dispatch keep the full matrix.
- `scripts/ci-changes.sh <base>` reads `git diff --name-only <base>...HEAD` and prints
  `jvm|web|android|ios=true|false` for `$GITHUB_OUTPUT`; a `changes` job feeds `if:` on each job
  (skipped jobs satisfy required checks; read the branch-protection check names first).
- Rules: only `docs/**`, `*.md`, `.github/*TEMPLATE*` → digest check only. `backend/**` → JVM + web.
  Shared/common Compose application changes → JVM + web + Android (iOS nightly, owner decision
  2026-12-14); explicit shared/Compose `iosMain` and `iosApp` → JVM + iOS.
  `androidMain`/`androidApp` → JVM + Android for Compose/Android; `wasmJsMain`/`e2eTest` → JVM + web
  for Compose/E2E. Screenshot manifests, publisher, renderer and dedicated workflow → web smoke + unconditional screenshot contract tests;
  isolated planner, request and bundle-reuse scripts and their contract-test-only changes → unconditional screenshot contract tests (ordinary product smoke does not execute this control plane). Mixed changes union flags.
  The named check-help and demo-option shell fixtures run through the JVM job’s Python
  discovery; changes to their production scripts still select JVM + web. Unknown scripts
  retain the full-matrix fallback.
  Central CI job-step changes can select only their proven independent job group (JVM, Android,
  iOS or web, including screenshot publication); the exact merge-base and HEAD workflow are compared.
  Global settings, routing/digest/art jobs, job metadata or layout changes, YAML references, unknown
  jobs, the classifier, Gradle and unclassified scripts/workflows remain full-matrix fail-safe.
  Path-only callers lack revision context and conservatively select the full matrix for central CI.
  The YAML-node parser uses PyYAML; CI installs it only if unavailable. Local workflow-scope
  tests require PyYAML (`python3 -m pip install PyYAML==6.0.3`); missing parser at runtime selects all.
  Narrow routing requires both revisions to satisfy the known job dependency and gate contract.
  The art-shard selector shares the workflow proof: isolated platform steps skip the broad art
  sweep; actual art changes still select their shards, and ambiguous/global/art changes select all.
  Workflow and actionlint configuration changes run pinned actionlint in the always-on changes
  job on PRs and pushes (using the push event's before SHA, including multi-commit/force pushes);
  unavailable revisions and nightly/manual runs also lint.
  Local changes to either selector helper run the routing and art regression suites.
  Preserve existing check names and the full nightly matrix.
- Push to `main`: JVM + web smoke only; Android device and iOS run nightly (owner decision
  2026-12-07). Pull requests still run Android and iOS whenever the rules above select them.
- Exact `e2eTest/build.gradle.kts` is Web-only; its test dependency graph is isolated from product JVM and native builds. Exact pinned OpenCode research configuration and trace validator are verified in the required PR context checks, including the actual provider and read-only permission contract. Unknown adjacent tooling and mixed product changes retain their original routes. No change to main/nightly verification.
- Tests FIRST: `scripts/test-ci-changes.sh`, a table of file lists → expected flags (empty diff,
  docs-only, mixed, rename, isolated workflow step edits, global/unknown workflow edits = all).
- Acceptance: test script green; this PR's own run shows the expected jobs; a docs-only PR shows
  only the digest job; nightly job list unchanged.

10b (S) iOS job cost (after 10a).
- Measure first: log `cache-hit` for `~/.konan`; `gh api repos/{owner}/{repo}/actions/cache/usage`
  to check for eviction (10 GB repo limit).
- Use `actions/cache/restore` on every run and `actions/cache/save` only on `main`. Confirm that only
  the `iosSimulatorArm64` debug framework is built on PRs, not `iosArm64` as well.
- Acceptance: median of 3 warm-cache iOS jobs ≤ 8 min, with before/after timings in the PR.

10c (M) Agent feedback loop without CI round-trips (after 10a; never in the same PR as 10a).
- `run-web-e2e.sh`: if `docker` is missing, start PostGIS the way `run-local-demo.sh` does, via a
  shared `scripts/lib/local-postgis.sh`. The Docker path stays byte-for-byte the same in CI.
- `scripts/check-changed.sh`: runs the `scripts/check.sh` subset that `ci-changes.sh` selects for the
  working tree vs `origin/main` (one rule source).
- `scripts/ci-failures.sh <pr|run-id>`: failed job names, failing test names and the first assertion
  line from the JUnit XML artifacts, ≤ 60 lines; never raw logs. Test it on run 47881896958.
- AGENTS.md testing rules and the digest's "Token-efficient workflow": run `check-changed.sh` (and
  web smoke E2E for UI changes) before pushing; read CI failures only via `ci-failures.sh`.
- Acceptance: smoke E2E green in CI and in a cloud session without Docker, with the local output
  in the PR. If the session network blocks the micromamba/conda hosts, list them for the owner
  instead of working around it.
- Out of scope for 10: removing or weakening any test layer or the nightly full matrix
  (Chromium/Firefox/WebKit, Android device, iOS XCUITest); self-hosted runners; Gradle JVM-arg
  tuning without measurements; replacing Testcontainers (backend DB tests stay CI-only without Docker).

## Out of scope

- Any change to counting semantics (TV-100 transit limit, TV-102 de facto toggles/UK replacement),
  category codes, defaults, or the backend `CountryCategoryRules`/catalogue files.
- New features, UI redesign, string changes or translations; Flyway migrations; API contract changes
  in `FlightApiModels.kt` (only moving logic *out* of DTOs is allowed, and only in step 2).
- expect/actual platform bridges, Swift host, Gradle/Kotlin/AGP/Compose versions.
- Splitting modules or services; introducing DI frameworks or new libraries.
- Rewriting `FlightApiIntegrationTest.kt` (106 KB test, not guardrailed) — follow-up only.

### Owner-decision areas that must not change (AGENTS.md)
Canonical entity identity · visit propagation (incl. derived countries from flights/trips) ·
temporal-overlap semantics (timeline locks, overlap checks) · achievement rules · privacy defaults
(manual country marking stays opt-in/off) · deletion semantics (soft delete of flights). If a step
appears to require touching one of these, stop and ask the owner.

## Order constraints and PR rules

- Step 1 goes first and alone: it unblocks every other PR (guardrail headroom).
- Steps 2 → 3 in order (3 relies on the constants/tests from 2). Step 4 is independent.
- Step 5 after 2–3 (they edit `WorldCountriesCard.kt`); avoid parallel PRs on the same file.
- Step 6a before 6b; 6b only after 1 and 4. Step 7 is done (#36).
- Step 10 is independent of 1–9 and should go first: every later PR gets cheaper CI and local E2E.
  10a → 10b; 10c after 10a. Never put workflow changes (10a/10b) in the same PR as scripts/docs (10c).
- Step 8 is independent of client work and may be scheduled after feature work resumes.
- **Never combine** a mechanical move (Standard steps) with a logic change in one PR — moves must be
  reviewable as pure diffs. Never combine a refactor PR with a feature, string, migration or
  backlog item. Characterization tests land in the same PR as the refactor but in a commit before it.
- Each PR description: files moved/changed, test count before/after, commands run, file sizes.

## Exit criteria (resume feature work)

Steps 1–6 merged; no product `.kt` above 48 KB; App.kt < 40 KB; category logic in one tested helper;
CI green including one full nightly E2E matrix.

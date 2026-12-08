# Tripventory agent instructions

## Language and platform

- Kotlin is the required product-code language across backend, shared domain, Android, iOS shared logic/UI, and web.
- Gradle Kotlin DSL only. Do not introduce Java, TypeScript, Maven, or npm product-source workflows without explicit owner approval.
- Keep Kotlin, Compose Multiplatform, Gradle, AGP and Xcode versions pinned in the version catalog/wrapper. Recheck the official Kotlin Multiplatform compatibility table before changing any one of them; never infer that matching version numbers imply compatibility.
- For Android KMP libraries, use the official `com.android.kotlin.multiplatform.library` plugin; keep the installable Android application as a separate thin `com.android.application` host. Account for AGP 9 built-in Kotlin instead of adding a legacy Kotlin Android plugin.
- A minimal Swift iOS/Xcode app bootstrap is permitted only to launch the Kotlin framework; no product logic or duplicate UI in Swift.
- Android, iOS and web should use the same Compose `App()` and shared Kotlin domain/API contracts wherever platform capabilities allow.

## Product vision and scope guard

- Before proposing or implementing product work, read `docs/agent/CONTEXT_DIGEST.md` (compact summary of the three documents below), then only the relevant backlog item via `scripts/backlog-item.sh TV-xxx`. Read the full `docs/product/PRODUCT_VISION.md`, `docs/architecture/PRODUCT_PRINCIPLES.md` and `docs/implementation/NEXT_BACKLOG.md` only when the task is ambiguous, touches a core domain concept, or the digest conflicts with the code. The full documents remain the source of truth; update the digest when they change.
- Run focused tests with `scripts/check.sh <module> [test-filter]` (quiet output); leave the full target matrix to CI.
- Treat the Product Vision as the long-term product direction, not as a claim that every pillar is already implemented.
- Keep implementation status explicit: shipped/verified, implemented but not fully verified, in progress, planned, blocked or requires owner decision.
- Do not label Achievements, AI Travel Intelligence, Travel Wrapped or Community as out of scope; they are future vision pillars. Do not implement them ahead of their backlog priority and required owner decisions.
- Reject scope drift into route planning/navigation, expenses/accounting, passive GPS or a full user photo gallery unless the owner changes direction.
- The latest explicit owner decision wins over older docs. If an ambiguity changes a core domain concept, stop and ask rather than silently reconciling it.

## Accepted domain rules

1. No mandatory parent `Trip` entity. The user's history consists of independent activities and visit episodes.
2. A flight is one flight segment. A multi-leg itinerary is multiple independent flight records.
3. Candidate selection creates a `PLANNED` flight, never an implicitly completed flight.
4. A `GeoEntity` has one canonical identity. Collections point to it; they do not duplicate it.
5. A visit belongs to an entity, never to a collection membership.
6. Geographic containment does not automatically imply a visit. Propagation uses explicit policy.
7. Airport arrival never counts as a city visit. A country is derived from a completed flight only when the stay after landing reaches the user's transit limit (default 6 h, owner decision 2026-12-07, TV-100); a shorter connection counts nothing. Marking a country by hand is an opt-in profile mode.
8. Historical airports may have no current IATA code; they remain catalogue entities but cannot be chosen as flight endpoints in this Add Flight flow. Airports that had an IATA code within roughly the last 40 years stay in the catalogue and the offline snapshot with their lifecycle status (for example `CLOSED`) and remain selectable, because users import old flights. Reject a flight for a closed airport only when a confirmed closure date and source exist; without one, never block (owner decision 2026-12-05, TV-098).
9. Large/distributed places can have multiple geometries. A qualifying visit to one accepted component may mark the collection item visited.
10. Do not create every sub-attraction inside a park, city or UNESCO property.
11. No home/base location, days-away-from-home feature, expenses, budgets or payment entities without approval.
12. GPS tracking is explicitly started by the user; no passive always-on location collection.
13. Do not use AI to deduplicate, invent, merge or silently mutate core records. Deterministic validation/matching owns structural integrity.
14. CSV/transport intervals must not contain unexplained overlaps. Never shift times automatically. A visit/stop may overlap transport only with a semantically valid explicit relation.
15. Email bookings may refer to family members. Confirm passenger identity before adding a booking to the account owner's flight history.
16. Preserve local flight time, IANA zone, UTC offset and UTC instant; use UTC for interval comparison.
17. Manual user correction takes precedence over imported values; preserve field provenance.
18. Collections are dynamic. Current achievement eligibility may disappear when collection memberships/classifications change.
19. Mobile offline operation is a first-class requirement.
20. Transport activities support two optional capture flows: retrospective entry of the main cities/stops in visited order with an explicit transport mode, or explicit user-started GPS recording on Android/iOS. Supported modes include car, motorcycle, campervan, train, bus, ferry, bicycle, walking, hiking and other. The activity is an independent timeline record. Never add planning, navigation, route optimization, route search or POI suggestions.

## Testing rules

- Before pushing run `scripts/check-changed.sh` (the `scripts/check.sh` subset that `scripts/ci-changes.sh` selects vs `origin/main`), plus `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh` for UI changes. `run-web-e2e.sh` starts PostGIS without Docker (`scripts/lib/local-postgis.sh`, micromamba) when Docker is unusable, so agent sessions need no push-and-wait. Read CI failures only via `scripts/ci-failures.sh <pr|run-id>`, never raw logs.
- Prefer pure common-domain tests for deterministic business rules.
- Use property-based tests for algebraic/time interval invariants; bound generators and preserve reproducible seeds.
- Test the shared Ktor client with `MockEngine`, never a live provider.
- Use fakes for focused application-service unit tests.
- Use Testcontainers with real PostgreSQL/PostGIS for repository, transaction, migration and HTTP integration tests. Do not substitute H2 for PostGIS.
- Use Kotlin Playwright on the real Compose Wasm UI as the primary cross-platform E2E surface. Pull requests and pushes run only the `smoke`-tagged tests on Chromium; the full suite runs on Chromium/Firefox/WebKit nightly, on manual dispatch, and must be green before a release. Android/iOS use the same UI composable, but platform-specific APIs still need platform-specific verification.
- Keep Android host coverage in `androidTest` with Compose UI testing on an emulator. Keep the Xcode project as a thin SwiftUI host that links `ComposeApp.framework` through `embedAndSignAppleFrameworkForXcode`; XCTest is host smoke-test glue only.
- Test browser CORS preflight explicitly whenever API routes, methods, headers, or allowed origins change. Never use wildcard origins in production configuration.
- E2E tests must use locators/auto-waiting, fresh browser contexts, no arbitrary fixed sleeps, and retain traces/screenshots/videos on failure.
- Assert no uncaught page errors or browser console errors during a clean flow.
- Test real race conditions: idempotency for same candidate and prevention of two different overlapping activities under concurrent requests.
- No test depends on a live flight provider, real booking mail or personal travel data.

## Engineering rules

- Keep backend a modular monolith until there is an evidenced reason to split services.
- Use package-by-feature and explicit domain/application/infrastructure boundaries.
- Keep business rules out of controllers and SQL mappers.
- Use Flyway for forward-only migrations; never edit an already-applied migration.
- Add database constraints for concurrency-safe invariants. Use user timeline row locks + deterministic checks for overlap rules that allow explicit typed relations; do not add a blanket exclusion constraint that blocks a legitimate visit during a stop.
- Use parameterized SQL only.
- Keep IDs stable; never use display names or IATA codes as primary keys.
- Make provider fixtures obviously synthetic and local-only.
- Do not expose local profile/demo identity publicly. Non-local API requests fail closed unless a Google ID token signature, expiry, issuer and audience are validated and mapped by canonical `(issuer, sub)` to an internal user. Configure the Web, Android and iOS OAuth client IDs before production login; email is never an identity key.
- Never commit secrets, database dumps, booking emails or identifiable travel data.
- Follow `docs/architecture/STATIC_DATA_STORAGE.md`: do not embed large static datasets (UI translation packs, country/airline/aircraft tables, polygon coordinates) as Kotlin source literals or inline Flyway `V*__.sql` catalogue dumps. Use UTF-8 `.properties` (parsed via `Utf8Properties`, never `java.util.Properties`) for flat 1:1 maps and UI locales, `.tsv`/`.json` manifests in `backend/src/main/resources/catalogue/` for structured curated catalogues seeded into PostGIS, compact binary/vector files in `composeResources` for client map geometry/artwork, and out-of-git streaming importers for bulk gazetteers.

## Commit and PR conventions

- Follow `CONTRIBUTING.md`: Conventional Commit subjects `<type>(<scope>): <summary> (TV-xxx)` for every commit and for the PR title (CI-enforced), PR body from `.github/PULL_REQUEST_TEMPLATE.md`, merge commits on merge.

## Definition of done

1. Acceptance criteria and product-owner decisions are clear.
2. Implementation is covered by the appropriate test layer(s).
3. Flyway migrations are forward-only and tested against PostgreSQL/PostGIS.
4. KMP common/JVM tests pass; Android/Web/iOS build checks pass when affected.
5. The pinned Gradle distribution checksum is verified by the bootstrapper, and CI runs the relevant target-specific test matrix.
6. API and testing documentation are updated.
7. A PR lists changed files, test commands, artifacts, known limitations and follow-up tasks.

## Autonomy boundaries

Agents may implement approved backlog items. Stop and request owner input before changing canonical entity identity, visit propagation, temporal-overlap semantics, achievement rules, privacy defaults, or deletion semantics.

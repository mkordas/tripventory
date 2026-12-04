# Remaining delivery gates after Google Sign-In & Travel Modes 0.5

Implementation is separated from external configuration and execution gates. A source change is not considered verified until the configured CI jobs pass on their target runners.

## P0 - First connected build and release gate

### TV-020 - Run the pinned Gradle and CI matrix end-to-end

**Status: BLOCKED BY THE CURRENT BUILD ENVIRONMENT**

Acceptance criteria:
- Kotlin 2.5.0 / Gradle 9.8.1 / AGP 9.4.1 / Compose Multiplatform 1.13.0 resolve together.
- `:shared:jvmTest`, `:composeApp:jvmTest` and `:backend:test` pass.
- Kover reports complete for shared, Compose and backend.
- Android debug APK and emulator instrumentation tests pass.
- iOS simulator framework links and Xcode UI launch test passes on macOS.
- Compose Wasm build and Playwright Chromium/Firefox/WebKit matrix pass.
- Test reports, coverage, browser traces, screenshots, videos and service logs are retained.

## P1 - External provider activation

### TV-022 - Activate licensed flight schedule provider

**Status: ADAPTER IMPLEMENTED; EXTERNAL RIGHTS/CONFIGURATION REQUIRED**

Acceptance criteria:
- Product owner supplies a provider plan/license that permits the intended application and display use.
- API key is injected through a deployment secret manager.
- Search returns provider-backed candidates with checked local times, IANA zones and UTC instants.
- Timeout/rate-limit/provider failures are monitored and mapped to stable API errors.
- Synthetic fixtures are never present outside the `local` profile.

## P2 - Core travel data slices

### TV-021 - Google Sign-In, first-party refresh-token sessions and verified API identity

**Status: IMPLEMENTED IN SOURCE; PLATFORM CLIENT CONFIGURATION AND CONNECTED VALIDATION PENDING**

- Google Identity Services button on Web; Credential Manager / Google ID token and previously authorized-account restore on Android; Google Sign-In SDK and session restore via a thin Swift bridge on iOS.
- Backend verifies JWT signature against Google's JWKS, token expiry, both documented Google issuer values and an explicit OAuth client-ID audience allowlist.
- `sub` is canonical external account identity. The two valid issuer spellings normalize to one identity; email is never an identity key.
- First-party rotating refresh-token sessions (`POST /api/v1/auth/sessions/{google,refresh,logout}`, Flyway `V19`): verified Google ID tokens exchange for short-lived in-memory opaque access tokens (`tvs_at_*`) and SHA-256-hashed rotating refresh tokens (`tvs_rt_*`). Web uses `HttpOnly`, path-scoped cookies with `X-Tripventory-Session: 1` CSRF verification; Android encrypts refresh tokens with Android Keystore AES-256-GCM and falls back to Credential Manager restore if revoked. Reusing a rotated refresh token durably revokes the entire session family and its active access tokens.
- Local demo identity is absent outside the `local` profile. Production security integration tests cover anonymous rejection, issuer/audience mismatch, issuer alias normalization, first-party session exchange/rotation/logout, reuse-detection revocation, concurrent refresh races, token expiry, and CORS preflight with credentials.
- Real Web/Android/iOS OAuth client registrations and the matching `GOOGLE_OAUTH_CLIENT_IDS` / `TRIPVENTORY_WEB_ALLOWED_ORIGINS` deployment configuration still need to be supplied before public launch.

### TV-023 - Flight search resilience and observability

**Status: IMPLEMENTED IN SOURCE**

- Connect/read timeouts, bounded retries with Retry-After handling and circuit breaker.
- Micrometer provider latency, result, error and circuit metrics.
- `X-Request-Id` correlation is returned to clients and added to the logging MDC.
- Verify the actual metric export and alert thresholds in the connected deployment.

### TV-024 - Complete flight history lifecycle

**Status: IMPLEMENTED IN SOURCE**

- Planned/completed/cancelled/diverted/unconfirmed lifecycle.
- Actual times and aircraft metadata retain per-field provenance.
- Manual corrections use row versions and audit entries.
- Planned and unconfirmed flights are not asserted as completed trips.

### TV-025 - Deterministic CSV import preview

**Status: IMPLEMENTED IN SOURCE**

- RFC-4180 parser preserves source rows and row numbers.
- Local time, zone, offset, route and overlap validation.
- Duplicates are identified deterministically; ambiguous cases require review.
- Preview/review/skip/commit are transactional and idempotent; maximum 1,000 data rows per import.

### TV-026 - Visit Engine v1 and collections

**Status: IMPLEMENTED IN SOURCE**

- Exact/range/month/year precision and explicit stay groups.
- Canonical relationship graph with opt-in typed propagation rules.
- Airport does not imply city/country visit unless a deliberately enabled rule says otherwise.
- Same-stay parent/child consistency is enforced.
- Collection progress derives dynamically from current visits and membership.

### TV-027 - Trip capture

**Status: IMPLEMENTED TO THE CLARIFIED PRODUCT SCOPE**

Only two flows are supported:
1. Add a trip that already happened by entering cities in visited order, trip dates and a chosen travel mode.
2. Press Record on Android/iOS to collect the current GPS track with a chosen mode fixed for that recording.

Do **not** add itinerary planning, route search, navigation, route optimization or along-the-way POI suggestions. Next quality gates are native-device verification, background-process behavior and the optional user-facing GPS track map/export.

### TV-028 - Offline edits and travel-log sync

**Status: IMPLEMENTED IN SOURCE; FIRST CONNECTED DEVICE VALIDATION PENDING**

- Stable client mutation IDs and server-side idempotent replay.
- Offline-supported flight, correction, visit and GPS mutations.
- FIFO ordering; stop at conflict or retryable transport failure.
- GPS samples are committed to the local outbox before network transmission; sample UUID is the stable idempotency key.
- Queue size is capped at 10,000 mutations. Capture pauses on a blocking conflict and stops if local persistence fails.
- Conflicts remain visible and can be discarded; manual edit/rebase UX can be improved.
- Corrupt outbox content fails closed to avoid overwriting locally stored edits.

## Explicitly outside the current product scope

Achievements/badges, community/social features, Travel Wrapped, expenses, booking-email/Gmail ingestion and production GCP infrastructure have not been described sufficiently to implement as product requirements. Do not create speculative product behavior for these areas.

## Before public release

- Execute `./gradlew verifyJvm`, `verifyAndroidBuild`, `verifyAndroidDevice`, `linkIosSimulator`, `verifyIosXcode` and `runLocalWebE2E` on connected runners.
- Register Google OAuth clients for Web, Android and iOS; configure the allowed Web/server audience IDs, production origins and secret manager.
- Confirm commercial flight-data usage rights and provider SLA.
- Review privacy disclosures, retention and deletion behavior for location tracks.
- Define the production deployment target, database backup, monitoring and incident ownership.


## Focused follow-up: city-based trip statistics

Implemented in the current working slice: canonical city autocomplete displays linked country names; historical city stops accept optional actual kilometres from the previous stop; API returns per-trip distinct countries and distance method; Trips summary shows unique countries and dependent territories and summed kilometres; GPS trip distance uses ordered PostGIS geography segments. Straight-line estimates are only used when city catalogue coordinates exist and are labelled as estimates.

Remaining data-quality work: enrich canonical city coordinates and city-to-country relationships from a vetted geography catalogue. GPS country detection requires country boundary polygons and a separate explicit spatial attribution policy; it must not be inferred from airport or nearby-city records.

# Implementation status

**Current slice:** Visited Countries & Territories 0.10.2-SNAPSHOT  
**Language:** Kotlin-first (Swift is a thin iOS app host only)  
**Date:** 2026-12-04

## Alignment with Architect Vision v1.0

This section distinguishes shipped foundations from long-term product pillars. "Not implemented" is not the same as "out of scope".

### Implemented foundations (source exists; verification caveats below)
- Kotlin-first multiplatform stack, shared Compose UI, modular Kotlin backend and PostgreSQL/PostGIS.
- User identity/session security, flight search/lifecycle, flight CSV staging/review, canonical airport/place foundations.
- Visit episodes with explicit typed propagation, user-owned dynamic collections and multi-definition country/territory catalogue.
- Optional retrospective city-stop capture and explicit GPS recording for multiple travel modes.
- Deterministic timeline validation, provenance, offline mutation outbox and idempotent sync.
- Offline world-country map data and bundled localized UI packs.

### Partially implemented / materially narrower than the vision
- **Personal Travel Logbook:** flights, visits and multi-mode transport-activity capture exist, but there is not yet one complete chronological activity/visit timeline across all event types.
- **Global Explorer:** GeoNames populated places and country/territory definitions exist. A curated global attraction catalogue (UNESCO, Top 1000, islands, parks, peaks, caves, etc.) and multi-geometry place model are not yet delivered as a complete feature.
- **Aviation Ecosystem:** airport/flight foundations and air-distance statistics exist. Airline/operator history, aircraft catalogue/registrations, historic airport workflows and Airport Intelligence/connection-risk features remain absent or limited.
- **Offline-first:** an offline mutation outbox and bundled world map assets exist. Full local browsing of downloaded history/catalogues/statistics and broad offline CRUD are not yet equivalent to the vision's offline product requirement.
- **Dashboard:** travel-first responsive dashboard (`DashboardOverviewPanel` wired to `GET /api/v1/dashboard/summary`), flight distance statistics, yearly travel recap and 12-month flight activity chart exist; user-configurable widget layout and the full dashboard/navigation information architecture are not implemented.
- **Visit intelligence:** explicit propagation and airport exclusions exist. The complete airport-transit duration guidance, confirmation UX and all visit-episode scenarios in the vision are not yet implemented.

### Not implemented yet, but explicitly part of the long-term vision
- Achievement engine, TP points, trophies, levels and rankings.
- AI Travel Intelligence for reconstruction, evidence interpretation and uncertainty questions.
- Travel Wrapped and social export formats.
- Community profiles, following, discovery and granular sharing/privacy.
- Full Airport Intelligence and advanced aviation reference data.
- Curated UNESCO/Top 1000 and broader traveller-focused attraction catalogue.
- Complete transport activity ecosystem beyond the current flight and current retrospective/GPS capture flows.
- Granular visibility controls across activities, places, dates, maps and GPS traces.
- Freemium packaging and pricing (not yet decided).

### Potential policy/architecture drift to watch
- The current backend transport-capture implementation still has legacy road-specific internal identifiers. Product-facing documentation now uses the neutral "transport activity" concept; a data-preserving package/API/storage rename is tracked separately in TV-096.
- Do not let the current transport-capture persistence model turn into a mandatory parent `Trip` for unrelated activities. It is acceptable as a specialized aggregate for one transport activity; flights and independent visits must remain recordable without it.
- Do not treat the current user-owned collections as a substitute for the global curated catalogue. Canonical place identity and collection membership are separate concepts.
- Do not treat the offline outbox as completion of offline-first browsing and local data access.
- Do not describe the AI, achievements, Wrapped or Community pillars as implemented merely because their future scope is documented.
- Historical/inactive airports are retained in the catalogue, but the current Add Flight flow excludes airports without a current IATA code. Confirm whether historical flight import/manual-entry paths satisfy the vision before claiming complete historical airport coverage.

## Implemented in source

### Platform and build

- Kotlin Multiplatform domain contracts and deterministic timeline validator.
- Compose Multiplatform UI shared by web, Android and iOS.
- Kotlin/JVM Spring Boot backend, PostgreSQL/PostGIS migrations and Ktor clients.
- Gradle 9.8.1 bootstrap with pinned SHA-256; Kotlin 2.5.0 + AGP 9.4.1 + Compose Multiplatform 1.13.0 version alignment.
- Android application host, foreground location service and Compose instrumentation tests.
- Xcode project/scheme linking the Kotlin simulator framework; Swift code is limited to launching the shared Compose view.
- Kotlin Playwright suite for Chromium, Firefox and WebKit.

### Identity and security

- Local fixed identity is registered only under the `local` Spring profile.
- Non-local profile uses stateless OAuth2 resource-server JWT security.
- Google Sign-In is integrated into the Compose app on Web (Google Identity Services rendered button), Android (Credential Manager) and iOS (Google Sign-In iOS SDK through the minimal Swift host). Google ID tokens are validated by the backend with Google's rotating JWKS, both documented issuer spellings, expiry and configured audience allowlist. Canonical `(issuer, sub)` maps to a stable internal user ID; email is display-only.
- Catalogue mutation endpoints require `SCOPE_tripventory.catalogue.write`.
- Production-profile integration test covers anonymous 401, wrong issuer 401, wrong audience 401, independent OIDC subjects, first-party session exchange/rotation/logout, HttpOnly cookie + CSRF header enforcement, refresh-token reuse family revocation, concurrent refresh races, token expiry, and CORS preflight with credentials.
- First-party refresh-token sessions are implemented in source (`V19__first_party_refresh_token_sessions.sql`, `/api/v1/auth/sessions/{google,refresh,logout}`). Web keeps access tokens in memory and stores rotating refresh tokens in `HttpOnly`, path-scoped cookies with `X-Tripventory-Session: 1` CSRF checks; Android encrypts rotating refresh tokens with Android Keystore AES-256-GCM and falls back to Credential Manager authorized-account restore if revoked; iOS continues restoring and refreshing via the Google SDK. Offline outbox storage remains partitioned by Google `sub`, preventing edits queued under one account from syncing into another. Real OAuth client IDs still must be registered/configured per platform before production deployment.
- CORS origins are explicit (wildcards rejected, credentials allowed only for configured origins); request correlation IDs are returned as `X-Request-Id` and placed in MDC logging context.

### Flights and data ingestion

- Airport autocomplete and flight candidate search by route + local departure date.
- Searchable global airport directory (`/api/v1/airports/directory`) and canonical airport profile (`/api/v1/airports/{identifier}`) by IATA, ICAO or OurAirports identifier (`V20__airport_reference_enrichment.sql`), including sanitized external links, live NOAA AviationWeather METAR/TAF caching with negative backoff (`AirportWeatherService`), optional disabled-by-default AeroDataBox FIDS delay indicator (`AirportDelayIndexCalculator` excluding codeshares), and shared `AirportExplorerPanel` UI localized across all seven bundled packs. Historical/non-IATA airports are viewable in the airport explorer while remaining excluded from active flight-route search. See `docs/api/AIRPORT_INTELLIGENCE.md` and `docs/implementation/AIRPORT_INTELLIGENCE_VERIFICATION.md`.
- Candidate selection creates one `PLANNED` user-owned flight segment with timeline conflict protection and deterministic idempotency.
- AeroDataBox adapter is implemented with local airport time-zone validation, bounded retry/Retry-After handling, timeout, circuit breaker and Micrometer metrics. It is disabled by default and requires user-supplied provider credentials and an appropriate licence/plan.
- Flight lifecycle supports planned, completed, cancelled, diverted and unconfirmed values. Actual times/aircraft/destination retain field provenance and change audit; manual corrections use optimistic versions.
- Flight distance statistics (`GET /api/v1/flights/statistics`, `FlightDistanceCalculator`, `FlightStatisticsAggregator`, `FlightStatisticsService`, and shared `FlightStatisticsCard` in Overview) compute current calendar-year and all-time airport-to-airport Haversine great-circle estimates (`R = 6371.0088 km`, explicitly marked as estimates rather than actual flown GPS distance). Segments are joined by canonical airport `geo_entity_id` (supporting historical airports without current IATA codes), deduplicated per segment to avoid multi-leg double counting, attributed to calendar years via effective departure instant in the requested IANA time zone (default `UTC`), and partitioned by explicit lifecycle eligibility (`COMPLETED` + `DIVERTED` flown using actual destination when known, `PLANNED` separate, `UNCONFIRMED` imports separate, `CANCELLED` excluded, missing coordinates flagged as partial). See `docs/architecture/FLIGHT_DISTANCE_METHODOLOGY.md`.
- CSV importer uses RFC-4180 parsing, stores original source rows, validates time zones/offsets and overlap, detects duplicates, supports review/skip, caps uploads at 1,000 data rows and commits as `UNCONFIRMED`.

### Visits and collections

- Visit episodes support exact day, date range, month and year precision.
- Explicit stay groups and canonical relationships govern parent/child links.
- Airport arrival does not imply a city/country visit. Propagation is opt-in through typed rules.
- OurAirports import records canonical city-airport and country-city relationships where the relevant entities are known; those edges alone do not create visits.
- Collections and collection membership are user-owned; progress is calculated dynamically from the current visit log.
- Curated starter Top Sights (`TOP_1000_SIGHTS`, 15 starter attractions) pair offline `.properties` resource bundles across all seven supported languages (compiled into `TopSightsCatalog` in `:shared`) with canonical PostGIS `ATTRACTION` entities, multilingual search aliases, primary point geometries, and multi-country `LOCATED_IN` reconciliation (`V21__curated_sight_catalogue.sql`, `/api/v1/sights/top-1000/progress`, and Overview `HomeWorldCollections`). See `docs/api/SIGHTS_CATALOGUE.md`.

### Transport activity capture

- A historical trip stores ordered canonical city stops, date range, optional notes and the user-selected travel mode. No manual distance input is stored.
- City autocomplete displays localized country names from explicit city-to-country catalogue relationships. Each trip returns a distinct country/territory list; the travel-log header counts unique countries and dependent territories across saved historical city trips.
- Historical distance sums Haversine great-circle estimates between consecutive GeoNames populated-place coordinates. It is labelled as straight-line distance, not road/ferry/route distance; missing coordinate legs are reported as partial or unavailable.
- GPS-recorded distance is calculated from ordered PostGIS geography segments between recorded points. GPS route country detection is not inferred. The summary keeps the distance method visible to avoid implying that straight-line estimates are road/ferry/cycling distances.
- GPS recording creates an active capture session with a fixed travel mode; device samples are validated, timestamped, sequenced and stored in PostGIS.
- Supported user selections are car, motorcycle, campervan, train, bus, ferry, bicycle, on foot, hiking and other. The chosen value maps to a distinct timeline activity type.
- Android uses a foreground location service and requires precise location. The service is not auto-restarted as a phantom GPS task after process death.
- iOS Core Location logic is Kotlin/Native and requests Always authorization for background capture.
- Offline queue sequence restoration considers both server state and locally queued GPS points. Every GPS sample is persisted locally before the network is attempted, with the sample UUID reused as the idempotency key.
- Capture pauses when a FIFO conflict blocks synchronization; capture stops rather than silently dropping samples if local persistence fails. A 10,000-mutation queue ceiling prevents unbounded local growth.
- Product scope is strictly retrospective city entry or explicit GPS recording. There is no route planner, navigation, route optimizer or POI recommendation.


### Visited countries and territories

- The country catalogue supports 13 independent, overlapping definitions: UN members, UN observer states, sovereign states, ISO 3166-1 entities, UK constituent parts, ISO Expanded sub-units, dependent territories, Crown Dependencies, associated states, special administrative regions, de facto entities, disputed areas and special areas. Each definition has its own user-controlled toggle.
- Every category's visited/total statistic is calculated independently and shown in the country-definition settings, not on the main country card. The main card shows only the aggregate count. That aggregate is a distinct union of visited entities across the user's enabled definitions; an entity assigned to several definitions is counted once. A composite ISO entry and its separately expanded sub-units remain different geographic entities.
- UK constituent parts are tracked separately as England, Scotland, Wales and Northern Ireland (the latter is a province rather than one of the three UK countries). Jersey, Guernsey and the Isle of Man are separately tracked Crown Dependencies and are not part of the UK. Guernsey's ISO grouping can be expanded into Guernsey, Alderney and Sark.
- The country panel supports both an offline world map and a searchable list/autocomplete. Search matches canonical and multilingual GeoNames aliases and special curated aliases, irrespective of display language. Micro-territories can be selected through list/search and map-centre markers.
- A direct country/territory visit is stored as a normal visit episode, with retryable failures queued through the shared offline outbox. Completed historical transport activities entered as ordered city stops also contribute to visited-country progress, even when no separate visit episode exists. Visit attribution follows the recursive geographic parent hierarchy, so a direct visit to a sub-territory can also count its parent unit. Airport transit is excluded before hierarchy expansion. GPS recording deliberately does not infer a country visit from a track alone. Airport transit alone is excluded from automatic country inference.
- Montserrat, Saba, Northern Cyprus, Transnistria, Kosovo, Somaliland, Abkhazia, South Ossetia and Western Sahara have explicit catalogue entries and category membership. Western Sahara belongs to ISO 3166-1 and disputed areas; Somaliland belongs to de facto and disputed areas. A per-user option controls whether an explicit city visit such as Dakhla counts Western Sahara; a drive-through or GPS track without a saved stop never counts. ISO entities use alpha-2 flag emoji; non-ISO curated entities and split ISO sub-units use bundled custom flags. The API rejects a catalogue entry without either an ISO-derived flag or a bundled flag asset. City visits in Saba and Transnistria are attributed through GeoNames administrative codes; Northern Cyprus and Somaliland use curated simplified polygons. Central Nicosia remains deliberately ambiguous. Natural Earth 1:110m polygons are bundled for offline map selection and rendered with their de facto boundary convention; map display does not assert legal recognition.
- The country-category labels/descriptions and flag accessibility labels are included in the seven bundled language packs (266 UI keys total).

### Offline sync

- Shared multiplatform outbox stores stable mutation IDs for flight selection, manual correction, visits and GPS samples.
- Server-side sync endpoint reserves unique per-user mutation IDs and caches responses for idempotent retries.
- Sync preserves FIFO: it stops at the first conflict or retryable failure so later dependent track points cannot pass it.
- A persisted queue that cannot be decoded now fails closed and is not silently treated as empty.
- The outbox enforces a 10,000 pending mutation ceiling and checks duplicate mutation IDs before capacity, preserving idempotent retry behavior at the limit.
- Conflicts remain visible; user can explicitly discard a conflicted mutation. A more ergonomic edit/rebase UI remains a follow-up.

### Global geography and localization

- Added a streaming, repeatable importer for GeoNames `allCountries.zip`, `alternateNamesV2.zip` and `countryInfo.txt`. It imports feature class `P` (populated places), country/territory records, coordinates, population, administrative codes, time zones and country containment edges.
- GeoNames IDs are retained as external source identifiers; deterministic Tripventory UUIDs keep references stable across re-imports. Alternate names are stored as separate rows with BCP-47 language tags and source metadata rather than duplicating city entities.
- `Accept-Language` parsing respects quality weights and selects names by exact locale, base language, English fallback, then canonical name. The shared app detects the device/browser language and sends it from the Ktor clients. Place search still matches aliases across all imported languages, regardless of the selected display locale.
- Localized naming is wired through place/airport search, transport-activity city and country labels, visit history and collection members. Adding another data language does not require a schema or app-code change; it requires source aliases to exist in GeoNames.
- The current `App(languageTag = ...)` entry point permits an embedding host to override automatic device/browser language. UI copy is shipped as seven complete offline packs (English, Polish, German, Spanish, French, Italian and Portuguese), with a persistent in-app language picker and system-language default.
- The complete pack covers all 266 shared UI copy keys in all seven shipped locales, including authentication (including the web Google sign-in overlay/button), flights, corrections, offline sync, retrospective/recorded trips, visits, collections, CSV import/review, GPS permission/error states, recording notifications and accessibility labels. Unknown server issue/status codes are converted to localized generic messages instead of leaking English backend text.
- User-visible dates and decimals use the selected locale's formatting conventions; ISO-8601 remains the wire/input format and CSV headers remain fixed machine-readable identifiers. The Web/Wasm host document `lang` attribute updates with the selected language for browser accessibility.
- Android foreground recording notification text follows the selected app language. iOS system-owned location permission prompts and native Google sign-in UI, plus Android Credential Manager account selection, follow the OS language and cannot be overridden by an in-app preference.

## Tests added

- Shared common tests: temporal boundaries, overlap semantics, property checks with fixed seeds, offline queue corruption behavior, and `.properties`-generated `TopSightsCatalog` completeness across all seven languages (`TopSightsCatalogTest`).
- Shared JVM test: offline sync FIFO stops at conflicts and preserves later mutations.
- Compose common/JVM tests: reducer transitions, Ktor MockEngine contracts (flights, travel data, airport directory & curated top sights) and UI localization completeness, BCP-47 fallback, date/decimal formatting and interpolation for all seven shipped locales.
- Backend unit tests: flight search/filter/sort/dedup, selection/idempotency/overlap, airport/time-zone validation, airport delay-index & NOAA weather service caching, AeroDataBox FIDS `MockRestServiceServer` contract, and transport-activity capture rules.
- PostGIS integration tests: OIDC identity and production JWT security (including airport directory/profile and curated sights endpoints), CORS, request correlation, flight search/selection/concurrency/lifecycle, airport directory/profile/OurAirports re-import (`V20`), curated Top Sights schema/geometry/multilingual search/GeoNames reconciliation (`V21`), CSV preview/commit/row limit, visit propagation/stay groups, collections, localized place search, historical transport-activity city stops counting towards country progress without duplicate visit episodes, historical transport-activity country aggregation and Haversine city-to-city distance, GPS retry/empty-session/ownership and sync mutation idempotency.
- Android instrumentation: shared flight UI and transport-activity capture/retrospective controls.
- XCUITest: shared Compose host launch.
- Playwright: flight flow, airport directory search & profile flow, Top Sights Home progress & browse dialog flow, page reload, retrospective transport-activity city order, no GPS control on web, CSV/visit/collection flow, conflicts, accessibility and mobile viewport.

## External prerequisites / not complete end-to-end

- AeroDataBox code is not proof of permission to use/display data. A suitable subscription, rights review and API key must be provided before enabling it in production.
- Google Sign-In, Google ID-token verification, and first-party rotating refresh-token sessions (Web HttpOnly cookie + Android Keystore AES-256-GCM) are implemented in source. Real Web/Android/iOS OAuth client registrations, production Web origin allowlists and backend audience configuration are still required before production launch.
- GeoNames import code is implemented, but the large source dumps must be downloaded and imported into a migrated database. Country political classification is a small explicit override map and still needs a maintained review workflow; GeoNames is supplied as-is. City-to-admin-region hierarchy and richer attraction/UNESCO sources are future catalogue enrichment.
- Production GCP deployment, achievements, community, Wrapped, expense ledger and booking-email ingestion are not part of the current defined slice.
- GPS route samples are stored and retrievable through the API. A user-facing route map/export and resilient platform-native capture under all process-kill conditions are not yet implemented.

## Build verification caveat

JDK 21, Kotlin compiler 1.9.0, Swift parser and local static validation tools are available. Gradle itself, Docker, Android SDK, Xcode and Playwright browser binaries are unavailable in this environment. The latest `./gradlew --no-daemon verifyJvm` attempt tried both `downloads.gradle.org` and `services.gradle.org`; DNS could not resolve either host, so the pinned Gradle distribution could not be retrieved. The pinned Gradle build, Testcontainers/PostGIS suite, Android emulator tests, Xcode build and Playwright matrix have **not** been run here. Their presence in source/CI must not be interpreted as a passing execution. See `BUILD_VERIFICATION.md`.


## World country definitions 0.10.2

- Added independently selectable `UK_CONSTITUENT_COUNTRY` and `ISO_EXPANDED` definitions alongside UN member, UN observer, ISO 3166-1, de facto, disputed and other existing definitions.
- Per-category visited/total statistics and the toggles now live inside the counting-settings dialog. The main country screen shows only the aggregate count selected by the user.
- Added Abkhazia and South Ossetia as explicit de facto and disputed catalogue entities; Western Sahara remains an ISO/disputed entity; Kosovo remains a separately selectable de facto/disputed unit.
- Added the four UK constituent parts independently of the United Kingdom's own UN/ISO entity. Jersey, Guernsey and the Isle of Man remain Crown Dependencies, not UK constituent parts.
- Expanded composite ISO entries BQ, GG, SH and SJ into separately selectable geographic units, including Bonaire, Sint Eustatius, Saba, Guernsey, Alderney, Sark, Saint Helena, Ascension Island, Tristan da Cunha, Svalbard and Jan Mayen.
- Added a per-user Western Sahara rule for whether a saved city visit such as Dakhla is sufficient. A route or GPS trace without an explicit stop does not create a visit.
- Added bundled flag artwork for curated non-ISO and expanded units; ISO entities use their alpha-2 flag mapping.
- GeoNames importer restores the city-to-expanded-unit and expanded-unit-to-parent relationships after country reference imports.

- Added Somaliland to both the de facto and disputed definitions; it remains a separate catalogue entry with its bundled flag.

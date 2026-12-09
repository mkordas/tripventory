# Tripventory delivery backlog

Prioritized, implementation-ready backlog. Each autonomous run selects exactly one highest-priority actionable item, avoids duplicate open PR work, adds tests, and updates this file only when the work is genuinely complete.

## Product priorities
1. Trustworthy travel history: flights, visits, places, countries/territories, corrections and imports.
2. Personal travel statistics, especially air distance and flight activity.
3. Fast capture, review and offline use.
4. Collections and exploration of the user's own travel footprint.
5. Multi-mode transport activities as an important complementary capture capability, not the product's only or main identity.
6. Accessibility, operational readiness and release polish.

A missing historical transport-activity record is normal. It is not evidence that the user has not travelled. Do not let zero recorded transport distance dominate the dashboard or make the product look empty. Do not require GPS recording or reconstruction/import of old GPX tracks.

## Delivery rules
- No direct pushes to main by autonomous feature work. Use focused branches and PRs.
- Never disable tests, weaken assertions, use continue-on-error or hide failures.
- If required CI is red, fix CI before starting another feature.
- No duplicate work already covered by an open PR.
- Stop for owner input on canonical entity identity, visit propagation, temporal-overlap semantics, achievement rules, privacy defaults or deletion semantics.
- Product code remains Kotlin-first; shared Compose UI is the default across Android, iOS and web.

## P0 - Travel-first dashboard and statistics

### TV-030 - Flight distance statistics: current year and all time
**IMPLEMENTED (VERIFIED IN JVM/POSTGIS & CHROMIUM E2E; FULL CI MATRIX PENDING PR)**
- Aggregate eligible flight-segment distance using canonical airport coordinates and a documented method (`FlightDistanceCalculator`, `FlightStatisticsAggregator`, `FlightStatisticsService`, `GET /api/v1/flights/statistics`).
- Expose current calendar-year and all-time totals separately; account timezone policy documented in [../architecture/FLIGHT_DISTANCE_METHODOLOGY.md](../architecture/FLIGHT_DISTANCE_METHODOLOGY.md).
- Exclude cancelled flights; distinguish planned/unconfirmed from completed; handle diverted flights using actual route when known.
- Avoid multi-leg double counting. Covered by shared unit/property tests, backend unit/PostGIS integration/security tests, MockEngine tests and Playwright E2E.

### TV-031 - Dashboard summary API
**IMPLEMENTED (VERIFIED ON MAIN)** — composes FlightStatisticsService, VisitedCountryCounter, and bounded repository aggregates.
- User-scoped aggregation using existing domain services/repositories (`GET /api/v1/dashboard/summary`).
- Includes flight counts and air-distance totals for current year and all time, visited places/countries and secondary transport-activity metrics.
- Covered by service, security and PostGIS HTTP integration tests; documents units and empty/partial semantics.

### TV-032 - Travel-first dashboard hierarchy
**IMPLEMENTED (JVM/UNIT VERIFIED; FULL CI MATRIX PENDING PR)**
- Wires `GET /api/v1/dashboard/summary` into `DashboardOverviewPanel` leading with visited countries/territories, visited places, flight activity and air distance (current year & all time).
- Transport-activity metrics are strictly secondary; zero recorded transport activities renders a neutral optional invitation, never a zero-distance warning.
- Localized across all 7 shipped locales and responsive across compact and wide viewports.

### TV-033 - Flight distance methodology and explainability
**IMPLEMENTED (VERIFIED IN JVM/POSTGIS & CHROMIUM E2E; FULL CI MATRIX PENDING PR)**
- Defined airport-to-airport Haversine great-circle estimate (`R = 6371.0088 km`, `actualFlownGpsDistance = false`); never labelled as actual flown GPS distance.
- Documented coordinate provenance, canonical historical airport identity and partial/missing-data behavior in [../architecture/FLIGHT_DISTANCE_METHODOLOGY.md](../architecture/FLIGHT_DISTANCE_METHODOLOGY.md) and in the shared Compose methodology disclosure.
- Covered by known-pair, antimeridian, antipodal, invalid-coordinate and seeded property tests.

### TV-034 - Flight lifecycle dashboard eligibility
**IMPLEMENTED (VERIFIED IN JVM/POSTGIS & CHROMIUM E2E; FULL CI MATRIX PENDING PR)**
- Explicitly defined distance/count eligibility (`COUNTED_AS_FLOWN`, `PLANNED_NOT_FLOWN`, `UNCONFIRMED_REVIEW_REQUIRED`, `EXCLUDED_CANCELLED`) for completed, planned, unconfirmed, cancelled and diverted flights.
- Preserves scheduled route for audit; uses actual destination for diverted completed flights when coordinates are available (marks partial otherwise).
- Covered across every lifecycle transition in shared, backend unit and PostGIS integration tests.

### TV-035 - Dashboard loading, empty, partial and error states
**IMPLEMENTED (JVM/UNIT VERIFIED; FULL CI MATRIX PENDING PR)**
- Dedicated `DashboardUiState`, `DashboardDisplayState` and `DashboardReducer` distinguish loading, genuinely empty history, partial statistics and API errors.
- Preserves cached summary during transient refresh failures; API failure never renders as zero; account switch resets cached state.
- Covered by shared reducer unit tests and Ktor `MockEngine` contract tests.

## P1 - Flight history and ingestion

### TV-036 - Flight history timeline
**IMPLEMENTED (VERIFIED ON MAIN)**
- Chronological paginated timeline, grouped by date, without inventing parent trips.
- Shows route, local times, status and provenance with year/airline/airport/status filters.
- Tested for pagination, stable ordering and timezone boundaries.

### TV-037 - Flight detail and correction UX
**IMPLEMENTED (JVM/UNIT VERIFIED; FULL CI MATRIX PENDING PR)**
- `GET /api/v1/flights/{id}` with scheduled vs actual values, per-field provenance and `manualCorrectionAt` (`docs/api/FLIGHT_DETAIL_AND_CORRECTION.md`); stale-version and concurrent-correction PostGIS integration tests (not run locally: no Docker; CI is the first run).
- Shared Compose `FlightDetailSummary` on every saved-flight card: scheduled vs actual departure, arrival, aircraft and destination, the source of each actual value and the last manual correction, with the existing change-history panel below it. Pure row logic in `flightDetailRows` is covered by common tests; all 7 UI locales are translated.
- A diverted arrival is labelled with the landing airport's catalogue zone (owner decision: zones come from the airport database) and its offset is validated against that zone; the UTC instant still comes from the explicit offset.
- Not covered yet: Playwright E2E for the detail view and for the correction-conflict message.

### TV-038 - Additional flight CSV adapters
**PLANNED**
- Add adapters only for documented real export formats with fixtures.
- Preserve original rows, source identifiers and provenance; reuse preview/review/commit.
- Imported flights are not silently marked completed.

### TV-039 - Import review quality
**IMPLEMENTED (JVM/POSTGIS/WASM VERIFIED; FULL CI MATRIX PENDING PR)**
- Structured source-row references (`sourceRowNumber`, `relatedRowNumbers`, `relatedActivityId`) on `CsvImportIssue` / `CsvImportIssueDto` for duplicate-in-file, already-imported, ambiguous and timeline-overlap issues, with localized explanations across all 7 UI locales and jump-to-row chips (`docs/api/CSV_FLIGHT_IMPORT.md`).
- Batch keep/skip (all pending or multi-selected rows), paged/filtered preview (`CsvFlightImportCard`, `CsvImportReviewLogic`), accessible keyboard navigation (`Up`/`Down`/`J`/`K`, `Space`/`X`, `Enter`/`Y`, `Del`/`S`), active batch resumption via `OfflineReadCache`, idempotent retry of `review`/`commit`, and `POST /api/v1/imports/flights/csv/{batchId}/reset-review` for restarting review before commit.
- Optimized large-file preview (cached airport lookups, single flight lookup query, batched row inserts) and verified 1,000-row CSV preview/commit, concurrent & repeated commits, idempotent review/reset, and CORS preflight in PostGIS integration tests (`FlightCsvImportIntegrationTest`) plus client unit tests (`CsvImportReviewLogicTest`).

### TV-040 - Flight data quality inbox
**IMPLEMENTED (JVM/POSTGIS/WASM VERIFIED; FULL CI MATRIX PENDING PR)**
- Deterministic flight data quality evaluator (`FlightQualityRuleEvaluator` in `:shared`) with stable rule IDs (`MISSING_AIRPORT`, `IMPOSSIBLE_DURATION`, `AMBIGUOUS_ZONE`, `UNCONFIRMED_IMPORT`), detail codes and proposed-correction codes localized across all 7 UI locales (`FlightQualityInboxLogic`, `FlightQualityInboxDialog` opened as a modal popup during CSV import in `CsvFlightImportCard`, `docs/api/FLIGHT_DATA_QUALITY_INBOX.md`).
- Persisted `flight_quality_issue` table (`V35__flight_data_quality_inbox.sql`) keeping `proposed_correction` separate from `flight_activity` until explicit user confirmation, with `GET /api/v1/flights/quality-inbox`, `POST .../resolve`, `POST .../dismiss`, and `POST .../reopen` endpoints (`FlightQualityInboxService`, `FlightQualityInboxController`).
- Verified rule detection, separate proposed corrections, confirm/resolve with `MANUAL_USER` audit trail, resolve-without-applying, dismiss/reopen lifecycle, external-fix auto-resolution, invalid state transitions, user isolation and CORS preflight in PostGIS integration tests (`FlightQualityInboxIntegrationTest`), pure domain tests (`FlightQualityInboxTest`), and client/MockEngine tests (`FlightQualityInboxLogicTest`).

### TV-041 - Airline and aircraft reference enrichment
**PLANNED**
- Stable airline/operator and aircraft references from vetted sources only.
- Preserve source and effective dates; do not infer historical operator from current branding.
- Add importer and referential-integrity tests.

### TV-042 - Licensed flight provider production readiness
**EXTERNAL CONFIG REQUIRED**
- Confirm commercial rights and provider plan; inject API key through secret manager.
- Add quota/rate alerts and runbook. Test provider failures with MockEngine, never live provider in CI.

## P1 - Visits, places and country catalogue

### TV-043 - Visit history timeline
**PLANNED**
- Combine direct visits and valid linked activity-derived visits.
- Preserve date precision, source and confidence; distinguish saved stops from transit/GPS pass-through.
- Add ordering and localization tests.

### TV-044 - Country/territory catalogue maintenance
**PLANNED**
- Record source, review date and rationale for curated entities and memberships.
- Validate duplicate IDs, invalid memberships and missing flags; deterministic updates only.
- Add catalogue validation tests.

### TV-045 - Place catalogue enrichment
**PLANNED**
- Improve canonical city coordinates, country/admin links and localized aliases from vetted sources.
- Retain source IDs/licensing/import timestamps; make re-import safe.
- Add fixture importer and relationship tests.

### TV-046 - Visit search and edit
**PLANNED**
- Search visits by place/date; edit precision and notes while preserving audit/provenance.
- Avoid silent deduplication; ask for explicit review.
- Add service and UI tests.

### TV-047 - Country progress explanation
**PLANNED**
- Explain distinct-union counting and enabled definitions.
- Show why an entity counts, including parent/expanded relationships.
- Keep per-definition detail in settings. Test overlapping categories and ISO expansions.

### TV-048 - Offline visit editing and conflict resolution
**PLANNED**
- Support safe metadata edits offline; explicit conflict review/rebase/discard.
- Never silently drop or overwrite queued mutations.
- Test restart, corruption, ordering and conflicts.

## P1 - Multi-mode transport activity capture

### TV-049 - Retrospective transport-activity entry polish
**PLANNED**
- Make entering the main cities/stops of a completed transport activity in visited order fast and clear.
- Explain straight-line city estimates versus actual travelled distance for each transport mode.
- Keep the flow optional and secondary to travel history. Add E2E coverage.
- Owner decision (2026-12-06, supersedes the earlier same-day exemption): a retrospective (city-list) transport activity may carry optional local start/end hours (HH:mm, device IANA zone, V28). With hours it occupies a UTC interval on the timeline and is checked like a GPS recording and a flight: it may not overlap any other dated activity (409, times never shifted; nonexistent or repeated clock-change times are rejected). Two trips on one day are fine when their hours do not overlap. A layover between two flights is free time (flights only occupy their air time), so a trip fits there without a special relation. Date-only and undated trips stay unchecked because they have no interval to compare.

### TV-050 - GPS recording reliability
**PLANNED**
- Verify explicit start/stop, permission denial, background behavior and process termination on physical Android/iOS.
- Persist samples locally before network I/O; visible recording/sync health.
- Never restart tracking without explicit user action.

### TV-051 - Recorded transport track map and GPX import/export
**PLANNED**
- Display user-recorded geometry and metadata; validate GPX with preview and duplicate review.
- Keep retrospective transport-activity entry available for users without GPS history.
- No route planning, navigation, optimization or POI recommendations.

### TV-052 - Transport-activity presentation
**PLANNED**
- Show each transport activity as an independent timeline entry, with explicit mode.
- Distinguish retrospective city-stop estimates from GPS-recorded distance.
- Never mix land distance into air-distance totals.

### TV-053 - Multi-mode transport-activity history
**PLANNED**
- Filter by car, motorcycle, campervan, train, bus, ferry, bicycle, walking, hiking and other.
- Preserve ordered stops and selected transport mode for both capture flows.
- Test mappings and UI.

## P2 - Personal travel insights

### TV-054 - Yearly travel recap
**IMPLEMENTED (JVM/UNIT VERIFIED; FULL CI MATRIX PENDING PR)**
- `MonthlyFlightActivityCard` summarizes flights, estimated air distance, planned exclusions and partial-coordinate caveats per calendar year with year-stepper navigation (`availableYears` + `year` query parameter).
- Keeps non-flight transport data separate and optional; tested across IANA timezone year/month boundaries.

### TV-055 - Monthly flight activity chart
**IMPLEMENTED (JVM/UNIT VERIFIED; FULL CI MATRIX PENDING PR)**
- `FlightStatisticsAggregator` emits all 12 calendar months (`MonthlyFlightActivity`, including empty months) for the selected year in the caller's IANA time zone.
- `MonthlyFlightActivityCard` renders proportional bars for all 12 months with localized short month labels in all 7 languages and accessible `contentDescription` text alternatives.

### TV-056 - Flight route map
**IMPLEMENTED (JVM/UNIT VERIFIED; FULL CI MATRIX PENDING PR)** — great-circle and antimeridian-safe geometry plus the route builder are pure shared code (`FlightRouteGeometry`, `FlightRouteMapBuilder`, 9 tests); the flight overlay is a generic layer (`drawFlightRoutes`) that any atlas-based map can draw; `CountryMapPicker` takes an optional `flightRoutes`. Owner decision (2026-12-06): one global map on the Overview ("Your world", `GlobalTravelMapCard`) shows visited countries and every flown flight together, with flights as great-circle arcs along the real shortest path; a second flights-only map stays behind a toggle on the Flights screen. Both work offline from the cached country progress, cached and queued flights and the on-device airport copy. Completed/diverted solid, planned dashed, unconfirmed dotted, cancelled not drawn; a diverted flight goes to its actual destination. Lines and dots never mark visits. Tapping a route on either map opens a small popup with origin and destination (IATA, city, airport name), status and flight count (`FlightRouteHitTest`, `FlightRoutePopup`; a route tap never selects a country). Known limits: no Playwright E2E, airports without coordinates are counted but not drawn.
- Antimeridian-safe great-circle geometry; distinguish completed/planned/unconfirmed.
- Airport markers and overflight lines never infer visits.
- Add geometry/render tests.

### TV-057 - Personal aviation milestones
**NEEDS OWNER APPROVAL**
- Candidate milestones: first flight of year, flight counts, distance and airport diversity.
- No public leaderboards by default. Eligibility remains dynamic; obtain approval before achievement semantics.

### TV-109 - Airport rarity tiers (same vocabulary as country rarity)
**IN PROGRESS** (shared function + tests pass on JVM; UI not exercised in a browser or on a device). Owner request (2026-12-07): reward flights to uncommon airports with a rarity mark. Owner decision (2026-12-08): airports use the same wording and visual language as TV-108 country rarity (six tiers Mythic, Legendary, Epic, Rare, Uncommon, Common; same pill badge, tier colours and glow), not a separate scale.
- Tiers come from the annual passenger figure only (`AirportRarity`, a mirror of `CountryRarity`): Mythic < 10 k, Legendary < 50 k, Epic < 250 k, Rare < 1 M, Uncommon < 5 M, Common ≥ 5 M. A derived label, never stored, computed offline from the airport snapshot (domain rule 18). No figure or a non-ACTIVE airport means no tier, never a guess.
- Informational only: no points, achievements or ranking semantics, and it never changes what counts as visited. Turning rarity into achievements stays under TV-085/TV-057 and needs owner-approved rules.
- Data: `catalogue/airport-passengers.tsv` filled from Wikidata P3872 (CC0) joined on IATA P238 (4 358 airports; latest year, skipping 2020-2021 when another year exists). Coverage of small airports in poorly documented countries is uneven, so "no tier" can hide a genuinely rare airport.
- UI: `RarityBadge` (the country pill) on the flight page airport columns and in the largest-unvisited list; the new "Rarest airports you have visited" list (`RarestVisitedAirports`, visited = TV-099 definition) shows each airport as a card framed and softly glowing in its tier colour (`AirportRarityCard`, `rarityGlow`), like the country card.
- Open: figures older than 2015 (202) and under 1 000 passengers (about 1 000) are unvetted; tag on the airport profile page (its DTO has no passenger figure yet); a "rarest airport" Overview tile; curated "distinction" tags (extreme runway, island landing); community rarity (needs Community and privacy decisions); tuning the bands after reviewing the real distribution (Mythic is the largest group); `CountryInfoCard` still carries its own copy of the glow constants.

### TV-058 - Travel time/pace statistics
**NEEDS PRODUCT DECISION**
- Explore time travelling only where dates and interval semantics are reliable.
- No home/base location or days-away-from-home feature without approval.

### TV-059 - Data export and personal archive
**PLANNED**
- Export flights, visits, collections and transport activities with provenance, IDs, timezone data and schema version.
- Provide import-back validation and privacy/ownership tests.

### TV-060 - Collections usability
**PLANNED**
- Improve create/search/order/progress explanation.
- Make dynamic progress recalculation visible. Do not freeze historical editions without approval.
- Test ownership and membership.

### TV-061 - Travel data completeness insights
**PLANNED**
- Optional dismissible suggestions for incomplete flight metadata or missing visit dates.
- Never imply unrecorded transport activities are missing obligations; deterministic rules only.
- Prove no silent mutation in tests.

## P2 - Shared UI and platform experience

### TV-062 - Material 3 design-system parity
**IN PROGRESS**
- Use latest stable Android Material 3 guidance/components supported by pinned Compose Multiplatform versions.
- One shared design system on Android/iOS/web by default.
- Native controls only when low-complexity, meaningfully better and not a source of significant divergence/maintenance.
- Centralize tokens, typography, shapes, states, accessibility; verify light/dark and responsive layouts.

### TV-063 - Adaptive navigation and information architecture
**IN PROGRESS**
- Bottom navigation on compact widths; rail/drawer on larger layouts where appropriate.
- Predictable back behavior; primary travel-history destinations ahead of secondary transport-activity capture.
- Add navigation and viewport tests.

### TV-064 - Accessibility semantics
**PLANNED**
- Meaningful labels/roles/state descriptions, focus order, touch targets and contrast.
- Keyboard and screen-reader checks on web and native hosts.

### TV-065 - Localization and formatting completeness
**PLANNED**
- Shared language packs, pluralization, locale-aware units/dates/numbers.
- Test long translations, all shipped locales and RTL readiness.

### TV-066 - Responsive dashboard
**IMPLEMENTED (JVM/UNIT VERIFIED; FULL CI MATRIX PENDING PR)**
- `DashboardOverviewPanel` and `MonthlyFlightActivityCard` adapt between compact single-column stacks (`< 720.dp` / `< 500.dp`) and balanced multi-column grids on wide screens while capping max width (`1040.dp`).
- Prevents horizontal overflow on narrow mobile viewports and overly stretched cards on wide screens.

### TV-067 - UI performance and state restoration
**PLANNED**
- Avoid redundant recomposition/network loads; restore safe navigation state after recreation.
- Keep credentials out of persistent UI state; add measurable regression tests.

## P2 - Backend and operational quality

### TV-068 - Dashboard aggregation efficiency
**PLANNED**
- Avoid N+1 queries/full scans; use bounded user-scoped aggregates and indexes.
- Measure query count/latency and test with Postgres/PostGIS.

### TV-069 - API contract and error consistency
**PLANNED**
- Standardize pagination, validation errors, correlation IDs and localization.
- Maintain OpenAPI and contract/security tests.

### TV-070 - Database indexing review
**PLANNED**
- Review user/time, route, visit and collection indexes.
- Forward-only Flyway migrations tested against real Postgres/PostGIS; capture query plans.

### TV-071 - Observability and alerting
**PLANNED**
- Actionable latency, error, provider quota and sync-conflict metrics.
- No personal identifiers/high-cardinality travel data in metric labels.

### TV-072 - Authentication session lifecycle
**PLANNED**
- Evaluate secure renewal/revocation across platforms; no tokens in logs or unencrypted storage.
- Define sign-out/device behavior and security tests.

### TV-073 - Account deletion and retention
**BLOCKED FOR OWNER POLICY**
- Define deletion/retention for account, visits, flights, GPS tracks, audit data and backups.
- No destructive implementation without explicit approval.

## P3 - Release readiness

### TV-074 - Production deployment architecture
**PLANNED**
- Compare managed Postgres/PostGIS, backend hosting, storage, secrets and observability.
- Google Cloud is a candidate after core development, not a prerequisite. Include cost, backup and rollback.

### TV-075 - Location privacy transparency
**PLANNED**
- Explain explicit GPS collection, start/stop and sync; visible recording state.
- Never passive always-on location; add permission tests/privacy review.

### TV-076 - Release pipeline and signing
**PLANNED**
- Separate debug/internal/release configs and signing secrets.
- Verify Android bundle, iOS archive and web artifact provenance; retain reports.

### TV-077 - Backup and disaster recovery
**PLANNED**
- Encrypted backups, retention, restore drills, RPO/RTO and operational runbook.
- Test restore into isolated Postgres/PostGIS.

### TV-078 - Privacy-safe product analytics
**NEEDS OWNER APPROVAL**
- Minimal feature/reliability event taxonomy only.
- No precise location, route geometry, flight or country history in analytics events.

### TV-079 - Store listing and onboarding
**PLANNED**
- Explain travel-history value before asking for data.
- Explain imports/retrospective entry; transport-activity recording is optional, not the first mandatory setup step.

### TV-080 - Import portability guide
**PLANNED**
- Document supported sources/schemas/limitations and safe migration from other logs.
- Keep docs aligned with implemented adapters only.

## Product boundaries (not delivery backlog)

These are intentionally outside the product direction unless the owner explicitly changes it:
- Route planning, turn-by-turn navigation, route optimization/search and POI recommendations.
- Mandatory/passive GPS tracking.
- Home/base location and days-away-from-home analytics.
- Expenses, budgets, payments and group settlement.
- A full user photo gallery/RAW/EXIF/portfolio module in the initial scope.
- A full booking marketplace.
- AI-driven deduplication, invented records, canonical identity changes or silent mutation of travel facts.

Do **not** classify Achievements, AI Travel Intelligence, Travel Wrapped or Community as out of scope: they are explicit long-term vision pillars and have backlog items below. Their absence today means "not implemented", not "not wanted".

## P4 - Complete the long-term product vision

### TV-081 - Canonical activity and visit timeline
**PLANNED**
- Unify independent flights, transport activities and visit episodes in one chronological personal history.
- Support explicit semantic relations (e.g. a visit during a transport-activity stop) without requiring a parent Trip container.
- Preserve per-event identity, provenance, date precision, repeat-visit episodes and explainable derived visits.
- Verify that no screen or API requires users to create a parent trip to record an activity or visit.

### TV-082 - Curated global place catalogue and geometry
**PLANNED**
- Extend canonical GeoEntity beyond populated cities and airports to curated attractions, UNESCO properties, islands, parks, peaks, caves, waterfalls and other traveller-relevant places.
- Support one canonical place with multiple points/polygons and disconnected or cross-border geometry.
- Count a qualifying component as a visit to the canonical collection item; avoid synthetic sub-attractions.
- Add source/licence/provenance and catalogue QA.

### TV-083 - Full transport activity coverage
**PLANNED**
- Model flights, rail, bus, ferry/maritime, road and other transport as independent user-owned activities.
- Reuse shared timeline validation, provenance, offline sync and explicit relation semantics.
- Do not require one transport-capture workflow to represent every land or sea journey.

### TV-084 - Aviation ecosystem depth
**PARTIALLY IMPLEMENTED**
- [x] Add a searchable worldwide airport directory and airport profile by IATA, ICAO or OurAirports identifier, with source links and NOAA aviation weather where available. See `docs/api/AIRPORT_INTELLIGENCE.md`.
- [x] Add an optional AeroDataBox FIDS adapter for departures/arrivals and a transparent short-window delay indicator; live data remains dependent on provider coverage and subscription.
- [ ] Add airline/operator history, aircraft manufacturer/family/type/variant and tail-registration catalogue with effective dates and vetted sources.
- [ ] Add curated airport intelligence: terminal maps, transfers, city transport, lounges, showers, rest areas and spotting locations. Do not infer this content from coordinates.
- [ ] Add connection/transfer analysis and risk with explainable data sources.
- Preserve the simple origin/destination/departure-date flight-add flow and manual fallback.

### TV-085 - Achievement engine, points and rankings
**PLANNED**
- Data-driven achievement families, levels, thresholds, rarity, TP points and trophies across places, collections and transport.
- Retroactive eligibility from imported history.
- Recalculate current eligibility when dynamic collections/classifications change; do not freeze historical editions.
- Define private-by-default ranking and privacy rules before community exposure.

### TV-086 - AI Travel Intelligence
**PLANNED**
- Propose probable visits, distinguish transit from sightseeing, interpret transport stops and help reconstruct imported history.
- Show evidence/confidence and ask targeted questions for ambiguous cases; user can override.
- Keep validation, conflict detection, calculations and deduplication deterministic; AI must not silently write core facts.

### TV-087 - Travel Wrapped
**PLANNED**
- Generate activity/month/year/lifetime and domain-specific summaries for flights, places, countries, collections, transport and achievements.
- Support 9:16 Stories and 4:5 post exports with user-selected slides and granular data disclosure.
- Test partial-history caveats, privacy redaction, localization and deterministic figures.

### TV-088 - Community and granular sharing
**PLANNED**
- Profiles, following, achievement sharing, traveller/collection discovery and global/regional/topic/friends rankings.
- Separate visibility controls for profile, activities, places, stats, achievements, maps, GPS traces, exact dates and locations.
- Sharing an achievement must not expose its source history or GPS evidence by default.

### TV-089 - Offline-first local history and maps
**PLANNED**
- Persist and browse downloaded travel history, activities, visits, catalogue/collections and basic statistics offline, not only queued mutations.
- Allow supported basic activity/visit edits and explicit GPS capture offline, with idempotent conflict-aware sync.
- Provide an offline base world map; regional detail packs may be downloaded separately.
- Verify restart, account isolation, conflict recovery and storage limits on Android/iOS.

### TV-090 - Configurable dashboard and product navigation
**PLANNED**
- Configurable widget layout/order/content/appearance for map, countries, activities, upcoming flights, aviation stats, collections, achievements, AI suggestions and rankings.
- Keep primary navigation aligned to Dashboard, Explore, My Travel, Achievements and Profile/Community; Aviation, AI and Wrapped are first-class modules.
- Transport-activity metrics remain secondary to the complete travel history.
- Add responsive/adaptive layout, persistence and accessibility tests.

### TV-091 - Travel statistics and derived-data engine
**PLANNED**
- Expand beyond flight distance into explainable lifetime/year/month statistics for places, visits, transport and collections.
- Keep each transport distance/method distinct; expose partial-history and missing-data caveats.
- Ensure one confirmed visit/activity cascades into all eligible statistics, collection progress and achievements.
- API failure must never be represented as zero.

### TV-092 - Reversible history operations and audit
**PLANNED**
- Standardize reversible deletion/restoration for visits and supported activities.
- Preserve operation history and source evidence where appropriate.
- Recalculate dependent progress/statistics after restore/delete and test idempotency.

### TV-093 - Airport transit and visit episode decision coverage
**PLANNED**
- Implement and test the agreed airport-duration guidance (<2h, 2–6h, >6h, >=12h) as suggestions/confirmation, never as silent proof.
- Preserve explicit airside/transit confirmation and airport-only visit semantics.
- Verify repeat stays, multiple attraction visits in one stay and explicit land visits to states without passenger airports.

### TV-094 - Privacy and freemium policy
**NEEDS PRODUCT DECISION**
- Define granular visibility defaults and public/private behavior across every shareable entity.
- Define Free/Premium capabilities, limits and pricing only after core value and infrastructure costs are understood.
- No public exposure or monetization behavior without owner approval.

### TV-095 - Offline visual identity
**PLANNED**
- Create lightweight, consistent vector/optimized illustrations for countries, cities and key curated places.
- Keep these catalogue illustrations separate from user photography or gallery features.
- Verify readability at small sizes and offline asset footprint.

### TV-096 - Normalize transport-activity domain and API naming
**PLANNED**
- Replace legacy road-specific terminology in backend packages, controllers, services, DTOs, API routes, persistence identifiers, tests and client contracts with neutral transport-activity terminology.
- Preserve existing user data with forward-only Flyway migrations; define API compatibility/deprecation before changing externally consumed routes.
- Keep the transport mode explicit and extensible; do not constrain the aggregate to land travel.
- Verify old records, offline queued mutations, sync idempotency and all supported modes after migration.

### TV-097 - Offline airport catalogue and offline flight/airport-visit capture
**IN PROGRESS** (all 4 stages implemented; PostGIS integration tests run in CI only, nothing verified on device/browser, no E2E). Owner decisions (2026-12-05): the offline catalogue holds only airports with a current IATA code; it is downloaded from the backend as a versioned snapshot (never committed to git); adding a *specific provider flight with auto-filled times* stays online-only; a manually added flight gets its status from its date and time (landing in the past on the device clock = completed, otherwise planned).
- Stage 1 (backend): `GET /api/v1/airports/snapshot` with content-derived version/ETag (`docs/api/AIRPORT_SNAPSHOT.md`).
- Stage 2 (client): `shared/.../offline/airports` - strict text codec, chunked checksummed store in the existing `OfflineCacheStorage` (new generation written before the manifest switch, so a failed update keeps the old copy), diacritic-insensitive in-memory search, serialized refresh with `If-None-Match`/304, and a lazy `AirportOfflineCatalogue`. `App.kt` falls back to it when online airport search fails. No new database dependency (decision in `docs/api/AIRPORT_SNAPSHOT.md`; revisit with TV-089 if data grows). Cold load + index of 9k airports measured at ~80 ms on JVM; not yet measured on Wasm/phone.
- Stage 3 (backend): `POST /api/v1/flights/manual` and sync mutation `FLIGHT_MANUAL_CREATE` (idempotent by request id, zones from the airport catalogue, status PLANNED/COMPLETED sent explicitly, timeline overlap = 409 never shifted); see `docs/api/MANUAL_FLIGHT.md`. The client outbox mutation and UI are stage 4. Open: flight number is required.
- Stage 4 (client): `OfflineAirportCapturePanel` (Flights screen) adds a manual flight and marks an airport visited from the on-device airport copy. Both are queued in the offline outbox first (`FLIGHT_MANUAL_CREATE`, `VISIT_CREATE`) and synced in the background, so a weak connection never blocks the UI. Shared `ManualFlightPlanner` validates offline (zones from the catalogue, skipped/repeated local times reported, status from the device clock). An airport visit has no stay group and never propagates to a city or country. Not verified in a real browser/device; no Playwright E2E yet. Open: optional flight number, visible list of locally queued flights, conflict resolution UI for a rejected manual flight (currently discard only).

## Existing delivery gates
- TV-020 - Pinned Gradle/CI matrix: **BLOCKED BY CURRENT BUILD ENVIRONMENT**. Required JVM/backend, Android/instrumentation, iOS/Xcode, Wasm and Playwright Chromium/Firefox/WebKit.
- TV-021 - Google Sign-In, first-party rotating refresh-token sessions (Web/Android) and API identity: **IMPLEMENTED IN SOURCE; PLATFORM CLIENT CONFIGURATION/CONNECTED VALIDATION PENDING**.
- TV-022 - Licensed flight provider: **ADAPTER IMPLEMENTED; EXTERNAL RIGHTS/CONFIGURATION REQUIRED**.
- TV-023 - Flight resilience/observability: **IMPLEMENTED IN SOURCE**.
- TV-024 - Flight lifecycle: **IMPLEMENTED IN SOURCE**.
- TV-025 - CSV preview/commit: **IMPLEMENTED IN SOURCE**.
- TV-026 - Visit Engine/collections: **IMPLEMENTED IN SOURCE**.
- TV-027 - Transport-activity capture: **IMPLEMENTED TO CLARIFIED SCOPE**.
- TV-028 - Offline edits/sync: **IMPLEMENTED IN SOURCE; CONNECTED DEVICE VALIDATION PENDING**.

See [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md), [BUILD_VERIFICATION.md](BUILD_VERIFICATION.md) and [../architecture/PRODUCT_PRINCIPLES.md](../architecture/PRODUCT_PRINCIPLES.md).
### TV-098 - Historical airport codes (last 40 years) and closure-date validation
**REQUIRES OWNER DATA / PLANNED.** Owner decisions (2026-12-05): the catalogue and the offline snapshot must keep airport IATA codes that existed in roughly the last 40 years even when the airport is no longer active, because users import old flights; the data source is OurAirports `closed` entries only (no dates); when a code maps to different airports at different times it is resolved by code plus flight date; a flight to an airport with a *confirmed* closure date earlier than the flight is blocked with the date and source, and with no confirmed date nothing is blocked.
- Already true: the snapshot lists every airport that has an IATA code regardless of lifecycle status, so a `CLOSED` airport with a code is selectable offline and online; the picker labels non-active airports.
- Gap 1 (data): OurAirports closed entries rarely carry an IATA code, and `OurAirportsImportService` keeps only the first airport for a duplicated code, so reused codes are not represented. Needs a measured count of closed airports with codes before deciding on a fix.
- Gap 2 (validity): no validity periods exist for codes (the generic `geo_entity_identifier` table has `valid_from`/`valid_to`, `airport_detail.current_iata_code` does not), so code plus date resolution and the closure-date check cannot be built without a dated source. OurAirports provides no dates; a Wikidata importer or an owner-supplied CSV would, and needs the owner's go-ahead per the static-data policy.
- Do not add the validation or schema until a dated source is approved; a validator with no data would imply a guarantee the catalogue cannot give.
### TV-099 - Airport passenger counts and "largest airports you have not visited"
**IMPLEMENTED; DATA LOADED 2026-12-07 (TV-109).** Code, schema (V27), loader, snapshot fields (TVAP2 codec, TVAP1 still readable) and the "Largest unvisited airports" page are in place and tested; `catalogue/airport-passengers.tsv` is header-only, so the page shows an explanatory empty state until real figures (`iata`, `passengers`, `year`, `source`) are added; nothing is invented. Visited = COMPLETED flights (origin, actual/diverted destination), airport visit episodes, and queued offline flights/visits; city/country visits never count. Known limitation: the page is computed when shown and does not live-refresh after a queued edit. Owner request (2026-12-05): attach an annual passenger count (any year; only used to rank) to airports, available offline, so a page can list the top 10/100 largest airports the user has not visited yet; a visit comes from flights through the airport or an airport visit (never from a city/country visit).
- Source candidates: Wikidata `P3872` (passengers per year, dated by `P585`; CC0, keyed by IATA `P238`) is the best open fit; ACI data is not open; Wikipedia lists are CC BY-SA and need attribution; data.gov.au covers Australia only. The agent environment cannot reach `query.wikidata.org` (the owner declined to allow the host), and no open per-airport passenger CSV is reachable from it, so no data has been fetched. Owner options: allow the host, or supply a CSV (`iata`, `passengers`, `year`, `source`).
- Planned shape once data exists: a curated `catalogue/airport_passengers.tsv` (a few thousand rows, provenance and licence in the header) seeded to PostGIS, a nullable `passengers` and `passengersYear` on the airport snapshot entry (stays a full snapshot, version changes with it), and a client ranking computed offline from the local airport copy plus the user's visited airports. The client function and tests do not depend on the data and can be built first.
- Open: how to treat airports sharing a city, and whether the ranking should be per country as well.

### TV-100 - Countries derived from flights and trips; manual marking is opt-in
**IMPLEMENTED (BACKEND SQL VERIFIED ONLY IN CI; UI NOT YET EXERCISED IN A BROWSER).** Owner decision (2026-12-07), which supersedes the earlier "an airport arrival never implies a country visit" wording for countries (cities and attractions are unchanged):
- A country is counted from **completed flights**: the country of the landing airport (the actual airport for a diverted flight) counts when the stay after landing is not a connection. Connection = the user's next non-cancelled flight leaves the same airport less than the **transit limit** after landing (default 6 h, settable 30 min to 24 h in profile settings; exactly the limit counts as a stay). No onward flight, or one from another airport, is a stay. The take-off country of a flight is never counted by itself. Planned, unconfirmed, cancelled and deleted flights count nothing.
- A **road-trip city stop** counts its country unless the stop is flagged **Transit** (per stop, default off). Transit stops stay on the trip. This is the main way to count microstates (San Marino, Vatican City, Andorra, Monaco, Liechtenstein) and territories such as Transnistria.
- **Marking a country by hand** (map tap or search) is a profile mode, **off by default**; the server refuses a manual country visit (409) until it is switched on. When on, dates are optional behind a small "+ date" control. Existing manual visits keep counting.
- Schema V29: `user_country_counting_options.transit_threshold_minutes` / `allow_manual_country_marking`, `road_trip_city_stop.is_transit`. Settings travel with the country preferences (offline outbox `COUNTRY_PREFERENCES_UPDATE`).
- Local demo data (`catalogue/local-demo`) includes the corner cases: exact-limit and just-under layovers, Aruba, Saba, Sint Maarten, Curaçao, Bonaire, Transnistria, microstates, a transit Liechtenstein pass-through, a planned flight that does not count yet, and mostly undated by-hand marks.
- Known limits: superseded by TV-101 (per-country explanation and the add-flight preview now exist; a preview of a *queued offline* flight still needs a connection).

### TV-101 - Why a country counts, flight-add preview, override, routed screens and flight page
**IMPLEMENTED (BACKEND SQL AND BROWSER FLOWS VERIFIED ONLY IN CI).** Owner request (2026-12-07):
- **Explanation.** `GET /api/v1/countries/flight-reasons` lists, per visited country, the landings that count it; the country card shows "Counted because of flight LX1328 (KRK → ZRH)" (first three, "+N more", each opens the flight). A country with no counted flight is counted by a trip or by hand.
- **Preview of a flight being added.** `POST /api/v1/flights/country-impact` (same body as `/flights/manual`) runs the real manual-flight create inside a transaction that is always rolled back and returns the countries the flight would **add** and **remove** (a new onward flight can shorten a stay below the transit limit), the causing landings with their stay, and whether the new landing itself is only a connection. A flight that cannot be added returns the same reason as the add would (`problem`) instead of an error. Losses are never silent: the add form shows each with its cause.
- **Transit is always overridable.** `PUT /api/v1/flights/{id}/country-stay` (`COUNT`, `TRANSIT`, `AUTO`) stores a per-landing override (V30 `flight_country_stay_override`); it wins over the transit limit in every count. The add form offers "Keep counting <country>" (sets `COUNT` on the causing landings, then re-previews); the flight page offers count / transit / use-my-limit. `GET /api/v1/flights/{id}/country-stay` returns the landing, its stay, the limit used and the override.
- **Routes.** Overview is the default screen. Every screen has a URL fragment that survives refresh, Back/Forward and pasted links: `#/overview`, `#/flights`, `#/flights/<id>`, `#/trips`, `#/places[/countries|visits|collections|import]`. Fragments (not path URLs) because the static web hosts have no server-side fallback; native hosts keep the route in memory.
- **Flight list and page.** The list item shows date, flight number, a curved status pill (ARRIVED, SCHEDULED, CANCELLED, DIVERTED), IATA codes, city names and local times only. A tap opens the flight page: zoomed route map, "scheduled in N days", airline (offline carrier-code catalogue), booking code (V30 `flight_booking_detail`, `GET/PUT /flights/{id}/booking`), full time-zone change (zones, UTC offsets, "no time change" / clocks ahead or behind), aircraft type and registration, weather now at both airports (Open-Meteo, only on tap, only airport coordinates sent), country-count explanation with override, scheduled-versus-actual details and editor, share as text (selectable dialog, copy), add to calendar (RFC 5545 download, web), and remove flight. The per-flight change-history button was removed (obsolete).
- **Remove flight** (`DELETE /api/v1/flights/{id}`) is a soft delete with the same semantics as road trips (`activity.status = SOFT_DELETED`, `deleted_at`); the flight leaves lists, statistics, overlap checks and country counts. No new deletion semantics were introduced; the owner asked for the button.
- Known limits: calendar export and clipboard copy work on the web only (Android/iOS show the text; native share sheet and `.ics` hand-off are follow-ups); the preview needs a connection and covers manual flights (provider-candidate selection creates a planned flight and is not previewed yet); weather needs a connection; a country counted only by a trip or by hand shows a generic reason.

### TV-102 - De facto groups, UK replacement, full rule lists and selectable text

- Settings list the de facto section right after UN observers: Kosovo first, then Northern Cyprus, Abkhazia + South Ossetia (one switch), Taiwan, Transnistria and Somaliland, each toggled independently (V31 categories `DE_FACTO_*`; the old umbrella `DE_FACTO_ENTITY` stays in the database for compatibility but is hidden).
- A category may *replace* entities (`country_category_replacement`, V31): switching on the UK constituent countries adds England, Scotland, Wales and Northern Ireland and removes the United Kingdom, so the net is +3 and the UI states it. Every added and removed country is listed, not a sample.
- Known limit: while the constituents are on, a flight landing in GB counts nothing, because an airport cannot tell which constituent it belongs to.
- All web screens allow mouse text selection (`SelectionContainer` around the main list; dropdown menus opt out so clicks work).

### TV-103 - Overview figures under the map

- `GET /api/v1/dashboard/overview-stats?year=&timeZone=` returns share of the world visited, visited countries (with flags), flown flights, great-circle distance, distinct airports, time in the air and distinct airlines. All time by default; a year chip narrows every figure to that calendar year (year of effective departure in the caller's time zone).
- Flown = COMPLETED or DIVERTED, not deleted. Airlines = distinct operating carrier, else marketing carrier, else the flight-number prefix. Time in the air = effective arrival minus effective departure.
- Countries follow the user's counting rules: all time uses the visited list; a single year uses only countries whose counted landing was in that year (road-trip countries are not yet attributed to a year). The percentage is visited over the countries in the user's current counting set.
- The last answer per year is cached for offline use.

### TV-104 - Add a flight by flight number

- The first Add Flight box accepts an origin airport or a flight number (two letters/digits, two to four digits, optional letter: `LH1363`, `DS 1283`). Airports, cities and IATA codes keep the airport flow and show the destination box; a flight number hides it and lists the legs that number flies on the chosen local departure date, each addable as a planned flight through the existing candidate selection.
- `POST /api/v1/flights/search-by-number` `{flightNumber, departureDate}` queries the configured real schedule source (AeroDataBox `GET /flights/number/{number}/{date}?dateLocalRole=Departure`; every local/UTC pair is validated against the airport's IANA zone, legs with airports outside the catalogue are skipped). With no provider configured it answers 503 and never invents a flight; the local profile uses the synthetic demo fixture only.
- Known limits: needs the provider enabled with a licensed key (TV-022/TV-042) and a connection; the offline path still only supports manual entry; codeshare numbers return what the provider returns.

### TV-105 - One clean Overview: unified travel card and interactive map

- The Overview holds one travel card instead of repeated widgets: figures (world %, countries + flags, flights flown, distance, airports, time in the air, airlines; all time or one year), the world map with every flown route, then the monthly activity and the neutral transport invitation. The separate visited-countries, air-statistics and offline-sync widgets and the map captions were removed; nothing is shown twice.
- The map is fully interactive: the mouse wheel zooms while hovering (no click needed, point under the cursor stays fixed), pinch/drag as before. Selecting a country shows a small panel; with manual country marking off it links to Settings to unlock it, with it on a country can be marked visited directly from the Overview.
- Large numbers are grouped by locale (`12,345` en, `12.345` de/es/it, no-break space elsewhere).
- Known limits: wheel zoom is applied to the country map; the single-flight route maps keep their current gestures.

### TV-106 - Weather without a tap; calendar and copy on every platform

- Current weather from Open-Meteo loads by itself on the flight page (both airports) and on the airport page; only the airport's public coordinates are sent and nothing is stored. The "show weather" button is gone.
- "Add to calendar" hands the `.ics` file to the platform: a download on the web, the system share sheet on Android (FileProvider, cache only) and iOS (`UIActivityViewController`). Copying flight text uses the browser clipboard (with a fallback for non-secure pages) and the Compose clipboard on Android/iOS.
- Known limits: the Android and iOS paths are compiled in CI but not exercised by a device test yet; weather needs a connection and says so when offline.

### TV-107 - Flight list filters on top, ISO Expanded groups

- The Flights screen no longer has the separate "Flight history timeline". "My flights" is the only list; its filters sit at the top (search by number, route or airline; year, airline, from, to, any airport, country, status, aircraft; clear). They are applied on the device to the flights already loaded, so they work offline and send no request.
- ISO Expanded is four groups, each replacing the composite ISO entity it splits: Caribbean Netherlands BQ (+2: Bonaire, Sint Eustatius, Saba), Bailiwick of Guernsey GG (+2: Guernsey, Alderney, Sark), Saint Helena SH (+2: Saint Helena, Ascension, Tristan da Cunha), Svalbard and Jan Mayen SJ (+1) — +7 together. One "ISO Expanded" row switches all four; its + button lists the groups so only some can be split. The map draws exactly the split groups. Migration V32 moves the units to the group categories, adds the replacements and keeps anyone who had ISO Expanded on with all four groups on.
- Known limits: the old `/flights/timeline` API endpoint stays but the client no longer calls it; backend counting of the new groups is covered by an integration test that runs in CI only.

### TV-108 - Overview: flag rarity, stat tiles, months chart and country card

- Every country carries an estimated number of international tourist arrivals per year (`backend/src/main/resources/catalogue/tourist-arrivals.properties`, rounded editorial estimates, not official statistics). From it `CountryRarity` gives six tiers on estimated leisure tourists a year (arrivals times a per-country leisure share, so family visits, business, pilgrimage and day trips do not count; `tourist-leisure-share.properties`): Mythic (< 10k), Legendary (< 50k), Epic (< 250k), Rare (< 800k), Uncommon (< 3M), Common. Tapping a flag opens an animated popup (name, ISO codes, UN/de facto/dependent status, visitors, rarity). The map comes first on the Overview, the flag shelf below it; the rarity legend is a multi-select filter that also narrows the map and its flight lines. The country card and popup also show population and yearly visitors (bars rank the country against all others), a subtle seven step travel safety tier (Safe haven to No-go zone; `travel-safety.properties`, an editorial snapshot of public government advisories, display only and not official advice) and, on the map card, whether the country counts under the user's definition with one-tap include/exclude/split changes. The world-visited banner opens a dismissible list of the countries still missing under the user's country definition, most visited first. Rarity is presentation only; it never changes what counts as visited.
- The Overview flag collection lists the visited countries rarest first, each flag framed in its tier colour. On the web, hovering a flag names the country with its tier and visitors a year; on touch, long-press shows the same and a tap opens a country card. Beyond 36 flags the rest sit behind "Show all".
- Figures are modern tiles: world-explored banner plus flights, distance, airports, time in the air, airlines, times around the Earth, share of the way to the Moon, average/longest/shortest flight, favourite airport/route/airline, busiest month and rarest country (`GET /dashboard/overview-stats` gained `monthly`, `longestFlight`, `shortestFlight`, `topAirport`, `topRoute`, `topAirline`, and per-country `annualVisitors`).
- The old "Yearly travel recap" and "Transport activities" cards are removed; one 12-month chart sits in the travel card: all years combined by default, the chosen year's months when a year is selected.
- The map's country card shows flag, tier, visitors a year and says visits are best recorded through flights and trips, with "Add a flight" / "Add a trip"; marking by hand (profile mode) is a small secondary action.
- Fixed: choosing a year left flight arcs of other years on the Overview map; routes are now filtered by departure year like the figures.
- Local demo data gained flights to the rarest places (Tuvalu, Nauru, Kiribati, North Korea, Turkmenistan, Saint Helena, Svalbard, Somaliland, Kosovo, Northern Cyprus and more) and by-hand marks for places with no airport.
- Known limits: the figures are rough estimates; the integration test for the new stats fields runs in CI only; hover tooltips rely on Compose pointer hover (web/desktop) and long-press (touch).

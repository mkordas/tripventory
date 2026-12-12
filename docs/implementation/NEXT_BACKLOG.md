# Tripventory v2.0 execution backlog

Prioritized implementation roadmap (`2026-12-09` reset). Query one ticket at a time via `scripts/backlog-item.sh TV-2xx` or list open work via `scripts/backlog-item.sh --open`; do not read this entire file during routine single-ticket sessions.

## Shared execution contract (applies to every ticket)
- **1-call dispatch:** Run `scripts/backlog-item.sh --next <low|med|high>` (or `--ready` / `--wave`). Low = fully specified, low-risk mechanical/leaf work (Haiku Medium; Luna Medium for trivial edits). Med = ordinary features within established contracts (Hydrogen Medium; Sonnet Medium alternative). High = cross-module contracts, difficult algorithms, data correctness, security/privacy, migrations with semantic risk, or architectural decisions (Sol or Neon Medium; Opus Medium for design/review). Tier is reasoning/risk, not ticket size, priority, or model reasoning setting. Keep the same acceptance and CI gates at all tiers. Default `/next` is Med; an explicit tier never falls back to another. Escalate a misclassified ticket explicitly before coding rather than guessing; keep approval gates intact. For the full workflow, see the [shared next skill](../../.agents/skills/next/SKILL.md). Open [OWNER_DECISIONS.md](../architecture/OWNER_DECISIONS.md), [ROADMAP_ARCHITECTURE.md](../architecture/ROADMAP_ARCHITECTURE.md), [PRODUCT_VISION.md](../product/PRODUCT_VISION.md), or [PRODUCT_PRINCIPLES.md](../architecture/PRODUCT_PRINCIPLES.md) only on domain ambiguity.
- **Zero-conflict parallel PRs (`< 350` net LOC target, `< 500` max):** Branch kebab-case (never push to `main`); commit & PR title `<type>(<scope>): <imperative summary> (TV-2xx)` (`<= 72` chars). Record completion & test notes **only** in `docs/implementation/status/TV-2xx.md` (and any dedicated `docs/api/*.md`); **do not edit** `NEXT_BACKLOG.md`, `IMPLEMENTATION_STATUS.md`, `TEST_STRATEGY.md`, or `CONTEXT_DIGEST.md` in routine feature PRs. Name new Flyway migrations `V<ticket>__<slug>.sql` (e.g., `V211__...`; `out-of-order` is enabled so parallel branches never collide).
- **File & static-data guardrails:** Keep every product `.kt` file **`< 48 KB`** (`./gradlew -q verifyStaticDataPolicy` warns `> 52 KB`, fails `> 64 KB`); split into new feature `.kt` files rather than growing hot files. Zero datasets/i18n/polygons in `.kt` or Flyway `V*__.sql` ([STATIC_DATA_STORAGE.md](../architecture/STATIC_DATA_STORAGE.md)): use `Utf8Properties.parseStrict` for `.properties` (update all 7 UI locales `en,pl,de,es,fr,it,pt` atomically under logical section anchors, not all at EOF; never branch on `language == "pl"`), `.tsv`/`.json` (`< 512 KB`) in `backend/src/main/resources/catalogue/`, binary/vectors in `composeResources`, and reproducible scripts for large open datasets. Do not modify [libs.versions.toml](../../gradle/libs.versions.toml) or add npm/JS toolchains without owner approval.
- **Epistemic & `O(U)` footprint laws:** Separate primary facts (`A`), read-time derived projections (`B`, never materialized as synthetic `visit_episode` rows, `RV-01`), zero-authority staging/inbox proposals (`C`), user confirmations/overrides (`D`), and honest unknowns (`E`, never fabricate `12:00` times, `"XX000"` flight numbers, or unvetted visitor counts). Never load full `geo_entity` / `geo_entity_relationship` graphs into memory—query only the user's `U` touched `geo_entity_id`s + 1–2 hop ancestors in indexed SQL (`infrastructure/jdbc`), then apply pure `:shared` policy. Keep `geo_entity.entity_type` fixed at `('TERRITORIAL_UNIT','CITY','ATTRACTION','AIRPORT','TRANSPORT_HUB')`.
- **Reversible soft-delete & verification:** Deletions set `activity.status = 'SOFT_DELETED', deleted_at = now()` (never hard-delete child trip/stop/GPS rows except on `DELETE /api/v1/account`); every active query filters `a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'`. Lock timed intervals via `UserTimelineLock` + `TimelineValidator`. Test migrations/SQL/CORS preflight on Testcontainers PostGIS; before pushing run `scripts/check-changed.sh` (plus `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh` for UI changes).
- **Visible-or-ticketed rule (mandatory review gate):** every ticket that adds backend/shared behaviour must either ship the Compose UI to exercise it or name an existing open ticket that does; if none exists, the author adds follow-up UI tickets (with priority/`Depends:`) in the same PR. A PR whose `## What you can try` says "not visible yet" without a real TV-xxx is a bug and must not be merged.

## Parallel execution contract

`Depends:` is a hard implementation prerequisite. `IntegratesWith:` is informational; `ReleaseRequires:` is a mandatory publication/release gate, not permission to ship unfinished functionality. Use `--release-ready TV-xxx` before publication; staged-only tickets must have a separate hard-dependent publication ticket. A consumer may use fixtures only where its spec explicitly permits this. Keep integration tickets and their verification intact. Use explicit narrow `Lanes:` for every new ticket, including cross-cutting hot-file reservations (`file/<name>`); parent lanes reserve all children. Read-only use of a module does not reserve it. Run `scripts/backlog-item.sh --doctor` for graph integrity, readiness, lane pressure, stale branch reservations and critical paths; `--wave [low|med|high]` selects a deterministic high-cardinality batch, not a proof of maximum concurrency. Do not delete external approval gates to increase counts.

## Recommended first five implementation slices
1. **Slice 1 (`TV-201, TV-202, TV-206`):** `UiText` headroom, non-destructive soft-delete across all services, and `pg_trgm` million-row search scaling.
2. **Slice 2 (`TV-203, TV-204, TV-205`):** UK/ISO-Expanded airport constituent links, shared `RarityTier` + `TP` weights, and backend JDBC repository extraction.
3. **Slice 3 (`TV-210..TV-214`):** `O(U)` `UserFootprintEngine` (`WITHIN_CITY_BOUNDARY` city derivation, multi-source yearly countries, mixed-entity collections, 30-day Trash/Restore API) plus its hands-on UI (`TV-216, TV-217`).
4. **Slice 4 (`TV-220..TV-225`):** Airport Collector 2.0 (`150 km` hub cap + `+1` extremity + `VAULTED` historic + dated IATA cutovers + graduated states) & `AircraftRarity` fleet.
5. **Slice 5 (`TV-230..TV-235` -> `TV-250..TV-252`):** `#/explore` Omni-Search & World Sets (Capitals, scripted ~1,200 UNESCO, 1-tap check-in) + `DATE_ONLY` flights & auto-detecting CSV imports.

## E0 - Foundation integrity, search scale and shared rarity

### TV-201 - Split UiText, add 52 KB warning and remove hardcoded language branches
**IMPLEMENTED** · Med · XS · Depends: none
- **Touch:** `composeApp/.../UiText.kt` (+ new `UiTextAviation.kt`, `UiTextWorld.kt`), `TravelDataPanel.kt`, `backend/.../RoadTripService.kt`, `build.gradle.kts`, 7 `i18n/*.properties`.
- **Spec:** Split `UiText` keys so each `.kt` < 25 KB; emit non-fatal warning > 52 KB in `verifyStaticDataPolicy`; replace `language == "pl"` branches with typed methodology enum codes localized in all 7 packs.
- **Verify:** `./gradlew -q verifyStaticDataPolicy && scripts/check.sh composeApp UiStringsTest && scripts/check.sh backend '*RoadTrip*'`

### TV-202 - Fix destructive RoadTripService.delete and enforce uniform soft-delete filtering
**IMPLEMENTED** · High · S · Depends: none
- **Touch:** `backend/.../RoadTripService.kt`, `CountryCatalogService.kt`, `VisitEpisodeService.kt`, `CollectionService.kt`.
- **Spec:** Remove `DELETE FROM road_trip_entry` in `RoadTripService.delete`; preserve child trip/stop/GPS rows and mark only `activity` (`status = 'SOFT_DELETED', deleted_at = now()`). Join `activity` (`deleted_at IS NULL AND status <> 'SOFT_DELETED'`) in every read, count, `★` first-time, overlap, and collection query.
- **Verify:** `scripts/check.sh backend '*RoadTrip*' && scripts/check.sh backend '*Country*' && scripts/check.sh backend '*Collection*'`

### TV-203 - Link UK and ISO-Expanded airports to constituent TERRITORIAL_UNIT rows
**IMPLEMENTED** · High · S · Depends: TV-202
- **Touch:** `backend/src/main/resources/catalogue/constituent-airport-rules.tsv`, `OurAirportsImportService.kt`, `ConstituentAirportRules.kt` / `ConstituentAirportLinker.kt` (replaces the planned `TerritoryCatalogSyncService.kt` edit: a startup runner at `@Order(35)` runs after the demo airports exist), `CountryCatalogService.kt`.
- **Spec:** Map `GB` (`GB-ENG/SCT/WLS/NIR`) and `BQ/GG/SH/SJ` airports to existing constituent `TERRITORIAL_UNIT` entities (`V16..V32`, no `ADMIN_REGION` rows) via `geo_entity_relationship` (`LOCATED_IN`). Walk `airport -> constituent -> sovereign` in `FLIGHT_STAY_SQL` so `LHR/EDI/BFS/BON/SAB/LYR/HLE` stays count constituents when split toggles are ON and sovereigns when OFF.
- **Verify:** `scripts/check.sh backend '*Country*'`

### TV-204 - Shared RarityTier enum with TP weights and unified Compose rarity styles
**IMPLEMENTED** · Med · S · Depends: TV-201
- **Touch:** New `shared/.../domain/RarityTier.kt`, `CountryRarity.kt`, `AirportRarity.kt`, `composeApp/.../RarityStyle.kt`, `CountryInfoCard.kt`.
- **Spec:** Define `RarityTier(entityTp, trophyBonusTp)` (`COMMON(10,25)`, `UNCOMMON(25,50)`, `RARE(60,125)`, `EPIC(150,300)`, `LEGENDARY(400,750)`, `MYTHIC(1000,2000)`) in `:shared`; map `CountryRarity`/`AirportRarity` to `RarityTier?`; deduplicate glow constants in `CountryInfoCard.kt`.
- **Verify:** `scripts/check.sh shared && scripts/check.sh composeApp`

### TV-205 - Extract JDBC repositories out of CountryCatalogService and RoadTripService
**IMPLEMENTED** · Med · M · Depends: TV-203
- **Touch:** `backend/.../countries/infrastructure/jdbc/JdbcCountryCatalogRepository.kt`, `roadtrips/infrastructure/jdbc/JdbcRoadTripRepository.kt`.
- **Spec:** Behaviour-preserving move of parameterized SQL from `application` services into `infrastructure/jdbc` repositories (`REFACTOR_PLAN.md` Step 8), keeping `UserTimelineLock` ordering identical.
- **Verify:** `scripts/check.sh backend '*Country*' && scripts/check.sh backend '*RoadTrip*'`

### TV-206 - Add pg_trgm indexes and prefix-first two-stage place search
**IMPLEMENTED** · High · S · Depends: none
- **Touch:** Flyway `V37__pg_trgm_place_search_indexes.sql`, `PlaceController.kt`, new `geography/infrastructure/jdbc/JdbcPlaceSearchRepository.kt`.
- **Spec:** Enable `pg_trgm`; add `gin_trgm_ops` + `lower(name) text_pattern_ops` indexes on `geo_entity(canonical_name)` and `geo_entity_name(name)`. Query exact/prefix matches first and fall back to trigram substring only when results `< limit`, eliminating `ILIKE '%q%'` full scans on 10M+ GeoNames rows.
- **Verify:** `scripts/check.sh backend '*Place*'`

### TV-207 - Reusable RarityFilterBar and CollectibleEmblems vector icons
**IMPLEMENTED** · Low · S · Depends: TV-204
- **Touch:** New `composeApp/.../rarity/RarityFilterBar.kt`, `composeApp/.../icons/CollectibleEmblems.kt`, `composeApp/src/commonTest/.../RarityFilterBarTest.kt`.
- **Spec:** Extract a standalone, reusable multi-select 6-tier `RarityFilterBar` + `collected / total` rarity distribution strip and crisp pure-Kotlin Compose `ImageVector` category emblems (`< 15 KB` total: `UNESCO, LANDMARK, CAPITAL, ISLAND, NATIONAL_PARK, MOUNTAIN_PEAK, VOLCANO, WATERFALL, CAVE, DESERT, TRANSPORT_HUB`, tinted via `RarityStyle`) ready for `TV-234` and `TV-236` without touching `App.kt` or `.properties` packs.
- **Verify:** `./gradlew -q verifyStaticDataPolicy && scripts/check.sh composeApp`

## E1 - Scalable O(U) UserFootprintEngine and dynamic set schema

### TV-210 - Pure shared FootprintPolicy over bounded O(U) user-touched entities
**IMPLEMENTED** · High · S · Depends: TV-204
- **Touch:** New `shared/.../domain/footprint/{FootprintModels.kt,FootprintPolicy.kt}`, `FootprintPolicyTest.kt`.
- **Spec:** Pure KMP policy evaluating a user's `U` touched facts (`FlightSegmentFact` [timed or `DATE_ONLY`], `TripStopFact`, `DirectVisitFact`) + 1–2 hop ancestor edges: track `(flownTakeoffs, qualifyingStayLandings, transitLandings, groundVisits)` separately (take-off never counts a country); default `DATE_ONLY` same-day onward same-airport departure to `TRANSIT` and next-day+ to `STAY` (`RV-02`, locked); propagate `ATTRACTION -> CITY` iff `WITHIN_CITY_BOUNDARY`; propagate `CITY/ATTRACTION -> TERRITORIAL_UNIT` respecting transboundary scope, Western Sahara, Integral Overseas, and Category Replacements.
- **Verify:** `scripts/check.sh shared '*Footprint*'`

### TV-211 - Boundary migration, read-time propagation switch and JdbcUserFootprintRepository
**IMPLEMENTED** · High · M · Depends: TV-205, TV-210
- **Touch:** Flyway `V211__within_city_boundary_and_read_time_propagation.sql`, `backend/.../footprint/{UserFootprintService.kt,JdbcUserFootprintRepository.kt}`, `VisitEpisodeService.kt`.
- **Spec:** Add `'WITHIN_CITY_BOUNDARY'` to `geo_entity_relationship` check and create `visit_episode_country_scope(visit_episode_id, country_geo_entity_id)`. Retire write-time `DERIVED_PROPAGATION` insertion in `VisitEpisodeService` and soft-delete legacy note-free synthetic rows in `V211` (`RV-01`, locked). Query only the user's `O(U)` touched entities + 1–2 hop ancestors in indexed SQL and run `FootprintPolicy`.
- **Verify:** `scripts/check.sh backend '*Footprint*' && scripts/check.sh backend '*Visit*'`

### TV-212 - Multi-source yearly Overview countries and multi-source country reasons
**IMPLEMENTED** · High · S · Depends: TV-211
- **Touch:** `OverviewStatsService.kt`, `CountryCatalogService.kt`, `composeApp/.../CountryReasonLines.kt`.
- **Spec:** Back `OverviewStatsService` (`?year=YYYY` countries & repeat `visits` counts) and `GET /api/v1/countries/reasons` (keeping `/flight-reasons` compatible) with `UserFootprintService` so yearly filters and country cards reflect Trips and Sight/City Visits alongside Flights.
- **Verify:** `scripts/check.sh backend '*Overview*' && scripts/check.sh composeApp`

### TV-213 - Universal CollectionService footprint evaluation and WorldSet schema
**IMPLEMENTED** · High · S · Depends: TV-211
- **Touch:** Flyway `V213__unified_world_sets_and_collections.sql`, `CollectionService.kt`, `backend/.../sights/...`.
- **Spec:** Evaluate `CollectionService` against `UserFootprintService` (fixing `0/N` progress for Countries, curated cities (capitals + Top Cities 250), and Airports; no other city progress, `OD-11`). Unify curated system sets (`SYSTEM_SET`) and personal lists (`USER_COLLECTION`) over any `GeoEntity` type, migrating `V21` `sight_collection` while keeping `/api/v1/sights/top-1000` compatible until `TV-234`.
- **Verify:** `scripts/check.sh backend '*Collection*' && scripts/check.sh backend '*Sight*'`

### TV-214 - Visit edit/soft-delete and universal 30-day Activity Trash/Restore API
**IMPLEMENTED** · High · S · Depends: TV-211
- **Touch:** `VisitController.kt`, `VisitEpisodeService.kt`, new `ActivityTrashController.kt`.
- **Spec:** Add `PATCH /api/v1/visits/{id}` (precision incl. `UNKNOWN`, dates, transboundary countries, notes with `row_version`), `DELETE /api/v1/visits/{id}` (soft-delete `activity`), `GET /api/v1/activities/trash`, and `POST /api/v1/activities/{id}/restore` (re-checking `TimelineValidator` under `UserTimelineLock`). Test CORS preflight.
- **Verify:** `scripts/check.sh backend '*Visit*'`

### TV-216 - Visit edit and delete UI on the visit timeline (client API + edit sheet)
**IMPLEMENTED** · Med · S · Depends: TV-214
- **Touch:** `composeApp/.../TravelDataApi.kt` (PATCH/DELETE visit client), new `VisitEditSheet.kt`, existing visit/timeline list item, `UiText` section anchors in all 7 locales.
- **Spec:** Make TV-214 usable by hand: an *Edit* and *Delete* action on each visit in the visit timeline. Edit sheet covers date precision (incl. *Not sure when*), dates, notes and the optional country side for transboundary sights; stale `row_version` shows a reload prompt. Delete shows an *Undo* snackbar that calls restore. Never fabricate dates for `UNKNOWN`.
- **Verify:** `scripts/check.sh composeApp && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-217 - Trash page with 30-day Restore (#/trash)
**IMPLEMENTED** · Med · S · Depends: TV-214, TV-216
- **Touch:** new `ActivityTrashPage.kt`, `TravelDataApi.kt` (trash list/restore), navigation entry in Settings/Profile, `UiText` anchors in 7 locales.
- **Spec:** A *Trash* page listing deleted visits (and other activity types as they gain delete) with deleted date, days left, and *Restore*; show the server's overlap/stay-group conflict message when restore is refused. Empty state explains the 30-day window.
- **Verify:** `scripts/check.sh composeApp && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-215 - Universal first-time discovery (star) badges on Flights and Visits
**IMPLEMENTED** · Low · S · Depends: TV-212
- **Touch:** `FlightHistoryService.kt`, `composeApp/.../FlightListItem.kt`, `FlightDetailPage.kt`.
- **Spec:** Surface `UserFootprintService` earliest-source `★` unlocks on Flights that first unlocked a Country or `Rare..Mythic`/`VAULTED` Airport, matching Trip `★` badges.
- **Verify:** `scripts/check.sh backend '*Flight*' && scripts/check.sh composeApp`

## E2 - Airport Collector 2.0 and aircraft fleet heritage

### TV-220 - Airport physical facets, PostGIS 150 km hub-proximity cap and VAULTED manifest
**IMPLEMENTED** · High · S · Depends: TV-204
- **Touch:** Flyway `V38__airport_collector_facets.sql`, `backend/src/main/resources/catalogue/{airport-historic-vault.tsv,airport-special-approaches.tsv}`, `OurAirportsImportService.kt`.
- **Spec:** Add `scheduled_service`, `elevation_meters`, `shortest_commercial_runway_meters`, `unusual_surface_code`, `within_150km_major_hub` (computed via PostGIS `ST_DWithin` `150 km` to active `>=1M`-pax airports), `special_approach_code`, and `vaulted_historic_tier` on `airport_detail`; seed closed commercial legends (Kai Tak, Tempelhof, Tegel, Ellinikon, Stapleton, Fornebu).
- **Verify:** `scripts/check.sh backend '*Airport*'`

### TV-221 - Explainable AirportRarity v2, Aviation Traits and TVAP3 snapshot codec
**IMPLEMENTED** · High · S · Depends: TV-220
- **Touch:** `shared/.../AirportRarity.kt`, `AirportSnapshotCodec.kt`, `backend/.../AirportSnapshotService.kt`.
- **Spec:** Implement Commercial Gate (GA -> `null`) -> Passenger Base -> `150 km` Hub Cap at `RARE` -> `+1` Extremity Promotion -> `VAULTED` Historic Tier, emitting `(tier, isVaulted, traits, explanationCode)` in backward-compatible `TVAP3` offline snapshot.
- **Verify:** `scripts/check.sh shared '*Airport*' && scripts/check.sh backend '*AirportSnapshot*'`

### TV-222 - Graduated Airport Collector UI (FLOWN_GATEWAY, FLOWN_TRANSIT, GROUND_VISITED, VAULTED)
**IMPLEMENTED** · Med · M · Depends: TV-210, TV-221
- **Touch:** `VisitedAirports.kt`, `RarestVisitedAirportsPanel.kt`, `AirportExplorerPanel.kt`, `OverviewStatTiles.kt`.
- **Spec:** Render graduated airport states, verbatim rarity explanation, `VAULTED` Golden Crest, Trait pills, and personal takeoff/stay/transit counts on Airport Profiles, Flight detail cards, Rarest Flown Airports shelf, and a new Overview *"Rarest Airport"* tile.
- **Verify:** `scripts/check.sh composeApp && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-223 - Dated historical IATA code lineage and cutover disambiguation
**IMPLEMENTED** · High · S · Depends: TV-220
- **Touch:** `backend/src/main/resources/catalogue/airport-historical-codes.tsv`, `HistoricalAirportResolver.kt`, `ManualFlightService.kt`.
- **Spec:** Seed `geo_entity_identifier` (`valid_from`, `valid_to`, source) for reused/retired IATA codes (`HKG`, `IST`, `TXL`, `THF`, `DEN`, `OSL`, `MUC`, `ATH`); resolve `iata + flightDate` automatically and block flights dated after a confirmed closure date with cited source.
- **Verify:** `scripts/check.sh backend '*HistoricalAirport*'`

### TV-224 - Airline and aircraft production catalogue plus AircraftRarity domain
**IMPLEMENTED** · High · S · Depends: TV-204
- **Touch:** Flyway `V39__airline_and_aircraft_catalogue.sql`, `backend/src/main/resources/catalogue/{airlines.tsv,aircraft-types.tsv}`, `shared/.../domain/AircraftRarity.kt`.
- **Spec:** Seed ~150 commercial ICAO aircraft types (manufacturer, family, propulsion, documented airframe production count) and historical airline active dates; compute 6-tier `AircraftRarity` (`>=2,000` Common .. `<10` active/retired classic Mythic).
- **Verify:** `./gradlew -q verifyStaticDataPolicy && scripts/check.sh shared '*Aircraft*' && scripts/check.sh backend '*Aircraft*'`

### TV-225 - Personal Aircraft Fleet shelf, Airport Sets and Connection Risk UI
**IMPLEMENTED** · Med · M · Depends: TV-213, TV-222, TV-224
- **Touch:** `backend/src/main/resources/catalogue/sets/airport-sets.json`, `shared/.../flight/ConnectionAnalyzer.kt`, `composeApp/.../aviation/{PersonalFleetCard.kt,ConnectionRiskCard.kt}`.
- **Spec:** Render *Personal Aircraft Fleet* collector cards (`AircraftRarity` glow + repeat tail registrations), seed curated Airport World Sets (*Mega-Hubs 30, Extreme Approaches & STOL, Polar Runways, Vaulted Legends*), and display `PLANNED` connection-risk warnings (`<60m` dom / `<90m` intl / co-terminal transfers).
- **Verify:** `scripts/check.sh shared '*Connection*' && scripts/check.sh composeApp`

## E3 - Curated Global Explorer (#/explore) and dynamic World Sets

### TV-230 - place_detail taxonomy, multi-geometry components and PlaceRarity/CityRarity
**IMPLEMENTED** · High · S · Depends: TV-204, TV-213
- **Touch:** Flyway `V230__place_detail_and_multi_geometry.sql`, `shared/.../domain/{PlaceRarity.kt,CityRarity.kt}`, `WorldSetSyncService.kt`.
- **Spec:** Add `place_detail` (`category_code` for landmarks, parks, islands, peaks, volcanoes, waterfalls, caves, glaciers, deserts, canyons, capes; nullable cited `annual_visitors` + `visitors_source`, `nearest_hub_km`, `elevation_meters`, `is_roadless_island`, `unesco_ref`) and `COMPONENT_POINT` geometries. Derive `PlaceRarity` (and `CityRarity` for the capitals + Top Cities 250 only, `OD-11`) from cited visitors when published, else Geographic Accessibility (`RV-03`, locked).
- **Verify:** `scripts/check.sh shared '*PlaceRarity*' && scripts/check.sh backend '*WorldSet*'`

### TV-231 - World Sets I: World Capitals, World Top Cities 250 and Microstates
**IMPLEMENTED** · High · S · Depends: TV-230
- **Touch:** `backend/src/main/resources/catalogue/sets/{world-capitals.tsv,top-cities.tsv,microstates.json}`, `sets-i18n/*.properties`.
- **Spec:** Seed all ~195 national capitals (linked to GeoNames `CITY` entities; plus a hand-curated `World Top Cities 250` list, editorially vetted and not population-ranked, `OD-11`) and microstates/enclaves across all 7 locales with referential-integrity tests.
- **Verify:** `./gradlew -q verifyStaticDataPolicy && scripts/check.sh backend '*WorldSet*'`

### TV-232 - Scripted UNESCO World Heritage (~1,200 sites) and city-boundary manifest
**IMPLEMENTED** · High · M · Depends: TV-211, TV-230
- **Touch:** `scripts/generate-unesco-manifest.py`, `backend/src/main/resources/catalogue/sets/{unesco-sites.tsv,unesco-components.tsv}`, `unesco-i18n/*.properties`, `docs/data/UNESCO_SOURCES.md`.
- **Spec:** Generate (do not hand-type) the ~1,200 official UNESCO properties (`< 512 KB`/file) from UNESCO/Wikidata CC0 coordinates + localized labels, including transboundary `countryCodes`, serial `COMPONENT_POINT`s, and `WITHIN_CITY_BOUNDARY` links where Wikidata `P131` matches a municipal `CITY`.
- **Verify:** `./gradlew -q verifyStaticDataPolicy && scripts/check.sh backend '*Unesco*'`

### TV-233 - World Sets II: World Icons 250, Islands, Parks, Peaks, Volcanoes, Waterfalls, Caves and Deserts
**IMPLEMENTED** · High · M · Depends: TV-230
- **Touch:** `scripts/generate-curated-nature-sets.py`, `backend/src/main/resources/catalogue/sets/{world-icons-250,islands,national-parks,peaks-volcanoes,waterfalls-caves-deserts}.tsv`, `sets-i18n/*.properties`.
- **Spec:** Retire the 15-item `top-sights.json` stub; seed complete landmark/nature sets plus coordinate-derived spatial sets (*Arctic Circle >66.56°N, Equatorial Belt, High-Altitude >3,000m, Four Hemispheres*).
- **Verify:** `./gradlew -q verifyStaticDataPolicy && scripts/check.sh backend '*WorldSet*'`

### TV-234 - Explore (#/explore) primary destination and Omni-Search
**IMPLEMENTED** · Med · M · Depends: TV-206, TV-207, TV-225, TV-231
- **Touch:** `AppRoute.kt`, `AppChrome.kt`, new `composeApp/.../explore/{ExploreScreen.kt,OmniSearchBar.kt,WorldSetCard.kt}`.
- **Spec:** Replace `Places` in primary nav with `Explore` (`#/explore`, redirecting `#/places/...`; moving `CsvFlightImportCard` to `#/flights/import`). Wire unified Omni-Search across Countries, Cities, UNESCO/Nature, and Airports plus `RarityFilterBar` (`TV-207`).
- **Verify:** `scripts/check.sh composeApp && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-235 - Collectible Entity Card page (#/explore/<id>) and 1-tap human check-in
**IMPLEMENTED** · Med · M · Depends: TV-214, TV-234
- **Touch:** `backend/.../geography/api/EntityDetailController.kt` (`GET /api/v1/entities/{id}`), `composeApp/.../explore/{EntityDetailPage.kt,HumanCheckInSheet.kt}`.
- **Spec:** Collector card page (`RarityBadge`, glow, `+TP`, scarcity explanation, geometry map, sets, parent/child graph, `because` provenance) + 1-tap **Mark Visited** (*Today · Exact Date/Range · Month/Year · Undated past*), automatic temporal stay-grouping (no exposed `stayGroupId` UUIDs), cascade preview (*"Also collects Rome & Italy"*), and transboundary country-side picker.
- **Verify:** `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-236 - Map collected-landmark layer and universal Quick Capture sheet
**IMPLEMENTED** · Med · S · Depends: TV-207, TV-235
- **Touch:** `CountryMapPicker.kt`, new `QuickCaptureSheet.kt`, `App.kt`.
- **Spec:** Wire `CollectibleEmblems` (`TV-207`) into a toggleable *Collected Landmarks* pin layer on Overview/Explore maps, and upgrade the FAB into a universal `+` Quick Capture sheet (*Add Flight · Add Trip · Check In Place · Import*).
- **Verify:** `./gradlew -q verifyStaticDataPolicy && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-238 - Publish manually confirmed attraction achievements in Explore
**PLANNED** · High · M · Depends: TV-233, TV-235
- **Touch:** Approved attraction-achievement catalogue and loader, Explore entity card, seven UI locale files.
- **Spec:** Review criteria and access restrictions, publish approved entries with titles and criteria in all seven locales, and show a separate achievement checklist on the attraction card. Let users confirm or undo each entry and optionally supply their observation date, territory and elevation. Show achievement progress separately from attraction progress.
- **Verify:** PostGIS catalogue integration tests and an Explore smoke flow covering confirmation, reload and undo.

### TV-283 - Flatten Explore: fold Countries and Collections tabs into the hub
**IMPLEMENTED** · Med · S · Depends: TV-234
- **Touch:** `composeApp/.../explore/ExploreScreen.kt`, `shared/.../domain/AppRoute.kt` (`EXPLORE_SECTIONS`), `UiText*` anchors in all 7 locales, e2e smoke.
- **Spec:** Remove the Countries and Collections sub-tabs; the Explore hub becomes one scrolling page: Omni-Search, rarity filter, World Set cards, **My collections**, **My countries** (the existing `CollectionsCard` / `WorldCountriesCard`, always shown on the page; the Countries set card no longer navigates anywhere). Keep `#/explore/countries` and `#/explore/collections` working as links that open the hub. Keep the Visits tab until `TV-235` (1-tap Mark Visited) and `TV-216` (edit/delete) ship; then `TV-235` removes it and links visit history from entity cards and the Logbook (`TV-244`).
- **Verify:** `scripts/check.sh composeApp && scripts/check.sh shared '*AppRoute*' && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-284 - Entity card geometry map, rarity for countries/cities/airports and visit edit on the card
**IMPLEMENTED** · Med · M · Depends: TV-235, TV-216
- **Touch:** `composeApp/.../explore/EntityDetailPage.kt`, `composeApp/.../map/`, `backend/.../geography/infrastructure/jdbc/JdbcEntityDetailRepository.kt`.
- **Spec:** On the Collectible Entity Card (`TV-235`) draw the entity geometry (point, polygon, `COMPONENT_POINT` set) on a small map, show rarity + `TP` for countries, capitals/Top-250 cities and airports (reusing `CountryRarity`, `CityRarity`, `AirportRarity`, with `because`), and let each listed visit be edited or deleted in place via the `TV-216` sheet.
- **Verify:** `scripts/check.sh composeApp && scripts/check.sh backend '*EntityDetail*' && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

## E4 - 6-tier Rarity Trophies, TP, Vault and Life Logbook

### TV-240 - Declarative 6-tier Rarity Achievement manifest and pure AchievementEvaluator
**IMPLEMENTED** · High · M · Depends: TV-210, TV-221, TV-224, TV-230
- **Touch:** `backend/src/main/resources/catalogue/achievements.json`, `achievements-i18n/*.properties`, `shared/.../domain/achievements/{AchievementEvaluator.kt,TpScoreCalculator.kt}`.
- **Spec:** ~18 Achievement Families progressing `COMMON..MYTHIC` (*UN-193, ISO-249, Extended Atlas, Airport Rarity, Vaulted Time-Traveller, Fleet Collector, UNESCO, Capitals, Islands & Nature, Orbits/Moon, Polar/Hemispheres, Multi-Mode & Border Crosser*). `TpScoreCalculator` sums canonical entity `TP` + Trophy bonuses without sovereign/constituent double-counting.
- **Verify:** `scripts/check.sh shared '*Achievement*'`

### TV-241 - Backend Achievements, Explorer Rank and TP breakdown API
**IMPLEMENTED** · Med · S · Depends: TV-212, TV-240
- **Touch:** `backend/.../achievements/{AchievementController.kt,AchievementService.kt}`.
- **Spec:** Expose `GET /api/v1/achievements` returning Explorer Rank, domain `TP` totals, unlocked/next-tier trophies with qualifying evidence IDs, and Rarity Vault highlights. Test CORS preflight.
- **Verify:** `scripts/check.sh backend '*Achievement*'`

### TV-242 - Achievements (#/achievements) destination, Trophy Cabinet and Rarity Vault
**IMPLEMENTED** · Med · M · Depends: TV-234, TV-241
- **Touch:** `AppRoute.kt`, `AppChrome.kt`, `composeApp/.../achievements/{AchievementsScreen.kt,RarityVaultSection.kt,TrophyCard.kt}`.
- **Spec:** Add 5th primary destination `#/achievements` with Explorer Rank/`TP` banner, **Multi-Domain Rarity Vault** (collected `Mythic/Legendary/Epic/VAULTED` Countries, Airports, Landmarks, Capitals, Aircraft), filterable 6-tier Trophy Cabinet, and `Epic..Mythic` unlock toast.
- **Verify:** `scripts/check.sh composeApp && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-243 - Personal all-time records and geographic extremes grid
**IMPLEMENTED** · Med · S · Depends: TV-221, TV-230
- **Touch:** `shared/.../domain/records/PersonalRecordsCalculator.kt`, `composeApp/.../achievements/PersonalRecordsGrid.kt`.
- **Spec:** Compute home-free personal records: N/S/E/W & highest-elevation Airport/Place, Rarest Country/Airport/Place/Aircraft, Longest/Shortest Flight, Most-Flown Route/Aircraft/Tail/Airline, Busiest Month/Year, and Longest Trip (GPS vs. straight-line labelled).
- **Verify:** `scripts/check.sh shared '*Records*' && scripts/check.sh composeApp`

### TV-280 - Feed place, country, trip and elevation data into Personal Records
**IMPLEMENTED** · Med · S · Depends: TV-243, TV-233
- **Touch:** `composeApp/.../achievements/PersonalRecordsGrid.kt`, airport snapshot elevation field if absent.
- **Spec:** TV-243 computes place/country/trip records and "Highest" but the grid only feeds airports and flights. Supply visited places (with `place_detail` elevation and tier), country tiers, trips (GPS vs straight-line km) and airport elevation so those tiles appear.
- **Verify:** `scripts/check.sh composeApp`

### TV-285 - Save all Wrapped slides at once
**PLANNED** · Med · XS · Depends: TV-270
- **Touch:** `composeApp/.../wrapped/WrappedStudioScreen.kt`, `PlatformBridge.kt` (`rememberSaveBinaryFile`).
- **Spec:** TV-270 saves and shares one slide as a PNG (browser download / Web Share, Android and iOS share sheet). Add "Save all slides" that renders every slide of the current deck and hands them over in one go (one ZIP on the web, one multi-file share sheet on Android/iOS), keeping the redaction chips in force.
- **Verify:** `scripts/check.sh composeApp '*Wrapped*'` + `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-290 - Achievement membership sources, Explorer Rank rule and Vault highlights
**IMPLEMENTED** · High · M · Depends: TV-241, TV-242
- **Touch:** `backend/.../achievements/infrastructure/AchievementConfiguration.kt`, `AchievementService.kt`, `docs/architecture/OWNER_DECISIONS.md`.
- **Spec:** `#/achievements` (TV-242) can only show `UN_193_COUNTRIES` today; every other family is "not tracked yet". Add membership sources (ISO-249, capitals, UNESCO, airports by rarity tier/`VAULTED`, aircraft, top cities), supply country/airport tiers to entity `TP`, and lock the Explorer Rank rule with the owner (needs an `OWNER_DECISIONS.md` entry) so the banner shows a real rank. Use indexed `O(U)` SQL, never full graphs.
- **Verify:** `scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp`

### TV-244 - Keyset-paginated chronological Life Logbook, Era scrubber and stop-visit links
**IMPLEMENTED** · High · M · Depends: TV-212
- **Touch:** `backend/.../timeline/{LogbookController.kt,LogbookService.kt}`, `composeApp/.../timeline/LifeLogbookPanel.kt`.
- **Spec:** Interleave Flights, Trips, and Visits in one keyset-paginated stream (`#/trips?view=logbook`), supporting explicit `ActivityRelation` (`VISIT_DURING_TRANSPORT_STOP`, `TREKKING_DURING_TRIP`) without parent `Trip` containers, plus cumulative Year/Era map scrubbing on Overview.
- **Verify:** `scripts/check.sh backend '*Logbook*'`

### TV-245 - Lightweight Overview section visibility switches
**IMPLEMENTED** · Low · XS · Depends: TV-242
- **Touch:** `OverviewTravelCard.kt`, new `OverviewSectionPrefs.kt`.
- **Spec:** Persist simple show/hide switches per account namespace for secondary Overview bands (*Active World Sets, Rarity Vault Preview, 12-Month Chart*).
- **Verify:** `scripts/check.sh composeApp`

## E5 - Cold-start historical ingestion, World Reveal and Discovery Inbox

### TV-250 - Historical flights backend/shared: optional flight number and DATE_ONLY precision
**IMPLEMENTED** · High · S · Depends: TV-211
- **Touch:** Flyway `V250__date_only_and_optional_number_flights.sql`, `ManualFlightPlanner.kt`, `ManualFlightService.kt`, `FlightCountryImpactService.kt`.
- **Spec:** Allow nullable `flight_number` (with optional carrier code) and `time_precision IN ('EXACT_INSTANT','DATE_ONLY')` (`occupied_* = NULL`, zero fabricated `12:00` times; same-day onward same-airport `DATE_ONLY` departure = `TRANSIT` default, next-day+ = `STAY`, overridable `COUNT/TRANSIT`).
- **Verify:** `scripts/check.sh shared '*ManualFlight*' && scripts/check.sh backend '*ManualFlight*'`

### TV-251 - Historical flights Compose UI (DATE_ONLY switch and optional flight number)
**IMPLEMENTED** · Low · S · Depends: TV-250
- **Touch:** `OfflineAirportCapturePanel.kt`, `FlightCountryImpactCard.kt`.
- **Spec:** Add *"Times not remembered (date only)"* toggle and optional flight-number/airline inputs to manual/offline flight capture with live country-impact preview.
- **Verify:** `scripts/check.sh composeApp && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-277 - Show DATE_ONLY flights in the flight list, detail and map
**IMPLEMENTED** · Low · S · Depends: TV-251
- **Touch:** `FlightListScreen`/flight detail Compose files, `FlightApi.kt`, flight list/detail endpoints (date-only rows).
- **Spec:** List and open flights saved with *"Times not remembered (date only)"* (no clock times, optional number/airline shown as "unknown"), reachable from the flight list so a saved historical flight can be seen, overridden (`COUNT/TRANSIT`) and soft-deleted.
- **Verify:** `scripts/check.sh composeApp && scripts/check.sh backend '*Flight*'`

### TV-278 - Overview Era scrubber: cumulative Year/Era map scrubbing
**IMPLEMENTED** · Med · S · Depends: TV-244
- **Touch:** `OverviewTravelCard.kt`, `OverviewStatsService.kt` (`?through=YYYY`), `composeApp/.../timeline/LogbookApi.kt` (`eras`).
- **Spec:** Drag/tap an Era (year) scrubber on Overview so the map, country count and stat tiles show everything reached *up to and including* that year (cumulative, not single-year); reuse `LogbookEraDto` years from `/api/v1/logbook`; undated trips/visits count for "all time" only.
- **Verify:** `scripts/check.sh backend '*Overview*' && scripts/check.sh composeApp`

### TV-252 - CSV schema auto-detector plus myFlightradar24 and OpenFlights adapters (5k rows)
**IMPLEMENTED** · High · M · Depends: TV-223, TV-250
- **Touch:** `backend/.../imports/domain/{CsvSchemaDetector.kt,Fr24CsvAdapter.kt,OpenFlightsCsvAdapter.kt}`, `FlightCsvImportService.kt`.
- **Spec:** Auto-detect CSV headers, resolve dated historical IATA codes (`TV-223`), preserve `DATE_ONLY` rows when clock times are absent, and raise batch limit to 5,000 rows with batched lookups.
- **Verify:** `scripts/check.sh backend '*CsvImport*'`

### TV-257 - Import screen: detected CSV layout, date-only rows and 5,000-row review
**IMPLEMENTED** · Med · S · Depends: TV-252
- **Touch:** `composeApp/.../` CSV import screen, `shared/.../FlightApiModels.kt` (`sourceSchema`, `timePrecision`), 7-locale i18n.
- **Spec:** Show which export was recognised (Tripventory template, myFlightradar24, OpenFlights), label date-only rows "date only, no time" and surface the `TIMES_NOT_USED_DATE_ONLY` note; review/commit a 5,000-row list without paging stalls and update the "up to 1,000 rows" copy.
- **Verify:** `scripts/check.sh composeApp && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-253 - Flighty and App in the Air CSV adapters plus RFC-5545 .ics flight importer
**IMPLEMENTED** · High · M · Depends: TV-252
- **Touch:** `backend/.../imports/domain/{FlightyCsvAdapter.kt,AppInTheAirCsvAdapter.kt,IcsFlightExtractor.kt}`, `FlightIcsImportController.kt`, `composeApp/.../imports/FlightImportHubScreen.kt`.
- **Spec:** Add *Flighty* and *App in the Air* CSV adapters plus deterministic `.ics` `VEVENT` flight extraction into staging with mandatory passenger-identity confirmation before commit.
- **Verify:** `scripts/check.sh backend '*Import*'`

### TV-254 - GPX 1.1 import/export, GPS track polyline map and dwell-stop confirmation
**IMPLEMENTED** · High · M · Depends: TV-202, TV-211
- **Touch:** `shared/.../journey/GpxCodec.kt`, `backend/.../roadtrips/RoadTripGpxController.kt`, `RoadTripMap.kt`, `RoadTripDetailPage.kt`.
- **Spec:** Draw recorded GPS polylines on Trip maps and add GPX export + previewed GPX import suggesting candidate canonical Cities/Landmarks at endpoints/dwell clusters (`> 20 min` within `3 km`) as user-confirmable stops (unconfirmed GPS points never infer visits).
- **Verify:** `scripts/check.sh shared '*Gpx*' && scripts/check.sh backend '*Gpx*'`

### TV-279 - GPX file picker and Landmark candidates for GPX stop suggestions
**IMPLEMENTED** · Med · S · Depends: TV-254
- **Touch:** `composeApp/.../RoadTripGpxImportPanel.kt`, `backend/.../roadtrips/infrastructure/jdbc/JdbcGpxCityCandidateRepository.kt`, platform file-open bridge in `PlatformBridge.kt`.
- **Spec:** Replace the paste box of the GPX import with a real file picker (web, Android, iOS) and also propose canonical `ATTRACTION` candidates (within `1 km`) next to the City candidates; landmark picks stay user-confirmed and propagate to city/country at read time only.
- **Verify:** `scripts/check.sh backend '*Gpx*' && scripts/check.sh composeApp '*Gpx*'`

### TV-255 - Post-import World Reveal summary (Your World, Reconstructed)
**IMPLEMENTED** · High · M · Depends: TV-222, TV-234, TV-242, TV-252
- **Touch:** `backend/.../imports/application/ImportRevealService.kt`, `composeApp/.../imports/WorldRevealModal.kt`.
- **Spec:** Compute pre/post-import footprint & trophy delta and present an interactive **World Reveal**: newly unlocked Countries (noting excluded short-transit hubs), `Epic..Mythic` & `VAULTED` Airports, `AircraftRarity` fleet highlights, populated World Sets, and retroactively unlocked 6-tier Trophies + `TP`.
- **Verify:** `scripts/check.sh backend '*Reveal*' && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-293 - Import the UNESCO World Heritage manifest into geo_entity and place_detail
**PLANNED** · High · M · Depends: TV-232
- **Touch:** `backend/.../geography/` UNESCO importer (idempotent, from `catalogue/sets/unesco-*.tsv`), `geo_entity` / `place_detail` component points, `WITHIN_CITY_BOUNDARY` links.
- **Spec:** TV-232 shipped only the static manifest; this loads it as `ATTRACTION` entities with `COMPONENT_POINT` geometry and transboundary country links, idempotently, without duplicating existing entities. Needed before UNESCO-based prompts (TV-256) and sets can resolve real entities.
- **Verify:** `scripts/check.sh backend '*Unesco*'` (PostGIS integration)

### TV-294 - UNESCO World Heritage set in Sets and Explore (visible, checkable)
**PLANNED** · Med · M · Depends: TV-293, TV-234
- **Touch:** `backend/.../sights/` (`WORLD_UNESCO` system set built from imported `place_detail.unesco_ref` entities), `composeApp/.../explore/WorldSetCard.kt`, `UiText*.kt` + 7 locale files.
- **Spec:** TV-293 loads the 1,273 UNESCO properties as canonical attractions but no screen lists them as a set yet. Add a UNESCO World Heritage set (collected / total, transboundary country label, serial-site component count) to Sets and Explore with one-tap check-in, and city links only via official boundaries (`OD-01`). Also reconcile curated World Set sights that are UNESCO sites (Colosseum, Machu Picchu, ...) through an explicit reviewed slug-to-UNESCO-id mapping (never name/distance auto-merge), and retire entities for properties dropped from a later snapshot.
- **Verify:** `scripts/check.sh backend '*Unesco*' && scripts/check.sh composeApp`

### TV-256 - Deterministic Discovery Inbox extending FlightQualityInbox (Epistemic Tier C)
**IMPLEMENTED** · High · M · Depends: TV-232, TV-252
- **Touch:** Flyway `V256__discovery_inbox_dismissals.sql`, `shared/.../domain/intelligence/DiscoveryPromptDetector.kt`, `FlightQualityInboxService.kt`, `FlightQualityInboxCard.kt`.
- **Spec:** Extend shipped `FlightQualityInbox` (`TV-040`, `V35..V36`) with dismissible Tier C prompts: `6h–12h` borderline & same-day `DATE_ONLY` layovers, open-jaw airport overland gaps, and `Rare..Mythic`/UNESCO wonders within `80 km` of multi-day destination stays.
- **Verify:** `scripts/check.sh shared '*DiscoveryPrompt*' && scripts/check.sh composeApp`

### TV-289 - Answer open-jaw Discovery prompts in place (overland leg)
**PLANNED** · Med · S · Depends: TV-256
- **Touch:** `composeApp/.../DiscoveryPromptsSection.kt`, `DiscoveryPromptLogic.kt`, the optional road-trip stop entry flow.
- **Spec:** TV-256 shows `OPEN_JAW_GAP` prompts that can only be opened or dismissed (sight prompts already register a visit in place). Add the user-initiated answer "Add the overland leg", which opens the optional road-trip stop entry prefilled with both airports. Nothing is written until the user taps; dismissal stays as is.
- **Verify:** `scripts/check.sh composeApp '*DiscoveryPrompt*' && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

## E6 - Zero-npm chunked offline store and AI staging parser

### TV-260 - Pure-KMP checksummed chunked local store (eliminating 5 MB Settings cliff)
**IMPLEMENTED** · High · M · Depends: TV-210
- **Touch:** `shared/.../offline/store/{ChunkedLocalStore.kt,PlatformBlobStorage.kt}` (`expect/actual`: Android/iOS app files, JVM disk, Wasm IndexedDB via Kotlin/Wasm interop—zero npm), `OfflineReadCache.kt`.
- **Spec:** Generalize `AirportLocalStore` atomic generation-manifest storage to account-partitioned flights, trips, GPS buffers, visits, and sets; migrate legacy `Settings` cache keys once and surface explicit quota errors instead of silent `runCatching` drops.
- **Verify:** `scripts/check.sh shared && TASK=compileKotlinWasmJs scripts/check.sh composeApp`

### TV-261 - Offline World Sets and core cities snapshot (ETag sync + prefix index; city search/pick only, never a city stat, `OD-11`)
**PLANNED** · High · M · Depends: TV-231, TV-260
- **Touch:** `backend/.../geography/api/PlaceSnapshotController.kt` (`GET /api/v1/places/snapshot`), `shared/.../offline/places/PlaceOfflineCatalogue.kt`.
- **Spec:** Serve ETag-versioned snapshot of World Set entities (`RarityTier` + `WITHIN_CITY_BOUNDARY` parent IDs) + Capitals + top ~8,000 cities (~650 KB) into `ChunkedLocalStore` with diacritic-insensitive prefix search for 100% offline Trip stops and Check-Ins.
- **Verify:** `scripts/check.sh shared '*PlaceOffline*' && scripts/check.sh backend '*PlaceSnapshot*'`

### TV-262 - Causal-stream offline outbox, optimistic local Footprint/TP and Conflict Drawer
**PLANNED** · High · M · Depends: TV-240, TV-261
- **Touch:** `OfflineOutbox.kt`, `SyncMutationService.kt`, `composeApp/.../offline/{LocalFootprintState.kt,SyncConflictDrawer.kt}`.
- **Spec:** Add offline `TRIP_HISTORICAL_UPSERT`, `VISIT_UPDATE`, `ACTIVITY_SOFT_DELETE`, and `COLLECTION_MEMBER_TOGGLE`; partition FIFO streams (`TIMELINE`, `TRIP_TRACK:<id>`, `ENTITY:<id>`, `PREFS`); project `FootprintPolicy` + `TpScoreCalculator` optimistically over `(local store + outbox)`; add Conflict Drawer (*Edit Times · Save Date-Only · Discard*).
- **Verify:** `scripts/check.sh shared '*Offline*'`

### TV-295 - Show offline-aware Footprint and TP on Overview, local store feed for the projection, Edit Times from the Conflict Drawer
**PLANNED** · Med · M · Depends: TV-262
- **Touch:** `composeApp/.../offline/LocalFootprintState.kt` (feed `LocalFootprintBase` from `OfflineReadCache` + `PlaceOfflineCatalogue`), `OverviewStatTiles.kt`, `UiText*.kt` + 7 locale files, `SyncConflictDrawer.kt`.
- **Spec:** TV-262 ships the projection (`LocalFootprintProjection`), its state holder and the Conflict Drawer, but no screen reads the projected country/TP numbers yet and *Edit Times* only navigates to the owning screen. Load the user's touched facts into `LocalFootprintBase` while offline, show the projected countries/TP on Overview with the `offline.footprint_pending` hint ("Includes N edit(s) not synced yet"), and open the flight / road-trip editor pre-filled from the conflicted payload so *Edit Times* resolves via `OfflineOutbox.resolveConflict`.
- **Verify:** `scripts/check.sh composeApp` + `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-299 - Load every airport of the world offline into the local demo
**PLANNED** · High · S · Depends: none
- **Touch:** `scripts/run-local-demo.sh`, `scripts/lib/` (new `ourairports-offline.sh` next to `geonames-offline.sh`), `OurAirportsImportService.kt` (called through the existing startup or admin import, no new endpoint).
- **Spec:** The demo already imports about 235,000 cities offline, but only ~120 hand-picked airports exist, so flights and the AI text parser (TV-264) cannot match most real airports. Fetch OurAirports `airports.csv` (and `runways.csv`) once from a pinned, checksummed source with an offline fallback like the GeoNames copy, import all commercial and scheduled-service airports through `OurAirportsImportService`, and link each to its city. One-time and idempotent (marker file), skippable with `--no-airports`; the CI smoke check skips it. The hand-picked demo airports keep their stable ids.
- **Verify:** `scripts/check.sh backend '*OurAirports*'` + `scripts/run-local-demo.sh --smoke`

### TV-298 - Choose the real flight for a proposed route and date (AeroDataBox)
**PLANNED** · High · M · Depends: TV-264
- **Touch:** `backend/.../intelligence/api/TravelProposalController.kt` (route options endpoint), `FlightSearchProvider` (route + date search), `composeApp/.../imports/PasteTravelTextCard.kt`.
- **Spec:** A pasted trip such as "London to Kraków on 25 May 2025" already becomes a proposal with an origin airport, a destination airport (alternatives in the same city are offered) and a date. Add a **Show flights that day** action that asks the flight provider for every flight between the chosen airports (or the two cities) on that date and lets the user pick one, which fills the flight number and local times. Disabled without a provider key; offline or provider errors leave the proposal as it is; nothing is added until the user confirms.
- **Verify:** `scripts/check.sh backend '*Proposal*'` + `scripts/check.sh composeApp`

### TV-297 - Dictate past travel by voice on Android and iOS
**PLANNED** · Med · S · Depends: TV-264
- **Touch:** `composeApp/.../platform/VoiceInput.android.kt`, `VoiceInput.ios.kt` (record 16 kHz mono WAV, microphone permission).
- **Spec:** The web app already records a short clip, sends it once to the stateless parser and shows the transcript in the paste box (TV-264). Provide the same `platformStartVoiceInput` / `platformStopVoiceInput` actuals on Android (`AudioRecord`) and iOS (`AVAudioEngine`) so the **Speak** button appears there too. Audio and transcript are never stored; nothing is added until the user confirms.
- **Verify:** `scripts/check.sh composeApp` + a manual device check

### TV-296 - Add past road trips offline (queue `TRIP_HISTORICAL_UPSERT` from the Road Trips screen)
**PLANNED** · Med · S · Depends: TV-295
- **Touch:** `composeApp/.../RoadTripPanel.kt` (past-trip form), `OfflineOutbox` enqueue helper, `UiText*.kt` + 7 locale files.
- **Spec:** TV-262/TV-295 handle `TRIP_HISTORICAL_UPSERT` in the sync, the Footprint projection and *Edit Times*, but no screen queues one yet, so a past trip added offline is not possible and the trip branch of *Edit Times* cannot be tried by hand. Queue the past-trip form as `TRIP_HISTORICAL_UPSERT` while offline (optional times, IANA zone kept, no invented `12:00`), show it in the trip list as "waiting to sync", and let it feed the Overview pending Footprint hint.
- **Verify:** `scripts/check.sh composeApp` + `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-263 - AI proposal staging table and deterministic gatekeeper
**PLANNED** · High · S · Depends: TV-214, TV-256
- **Touch:** Flyway `V263__import_staging_proposals.sql`, `backend/.../intelligence/{StagedProposal.kt,ProposalVerificationService.kt}`.
- **Spec:** Tier C staging table (`FLIGHT_PROPOSAL`, `TRIP_PROPOSAL`, `VISIT_PROPOSAL`) enforcing canonical `GeoEntity` matching, `TimelineValidator` conflict pre-checks, confidence metadata, and mandatory passenger-name confirmation before writing any `activity` row.
- **Verify:** `scripts/check.sh backend '*Proposal*'`

### TV-264 - Stateless opt-in AI booking and travel-note parser into Discovery Inbox
**PLANNED** · High · M · Depends: TV-263
- **Touch:** `backend/.../intelligence/GeminiTravelParserAdapter.kt` (`MockEngine`/wiremock tested, disabled without key), `composeApp/.../imports/PasteTravelTextCard.kt`.
- **Spec:** Opt-in paste card for booking emails or free-text historical notes -> stateless structured extraction -> `ProposalVerificationService` -> Discovery Inbox review cards (*Confirm / Edit / Dismiss*), discarding raw prompt PII after staging.
- **Verify:** `scripts/check.sh backend '*TravelParser*'`

### TV-265 - Offline copy status notice for storage-full saves (UI)
**PLANNED** · Low · S · Depends: TV-260
- **Touch:** `composeApp/.../TravelDataPanel.kt`, `composeApp/.../OverviewTravelCard.kt`, shared strings in `composeApp/src/commonMain/resources` (all 7 locales).
- **Spec:** Show a dismissible notice (*Offline copy not updated: device storage is full · Free space and retry*) when `OfflineReadCache.save` returns `LocalWriteResult.QuotaExceeded` or `Failed`, instead of silently keeping stale data; clear it on the next `Stored` result.
- **Verify:** `scripts/check.sh composeApp '*TravelData*' && TASK=compileKotlinWasmJs scripts/check.sh composeApp`

### TV-266 - Platform blob storage behind ChunkedLocalStore (removes the Settings 5 MB ceiling)
**PLANNED** · High · M · Depends: TV-260
- **Touch:** `shared/.../offline/store/PlatformBlobStorage.kt` (`expect`/`actual`: Android/iOS app files, JVM disk, Wasm IndexedDB via Kotlin/Wasm interop, zero npm), wiring in `OfflineReadCache.kt`.
- **Spec:** Back `ChunkedLocalStore` with a platform blob store so payloads no longer share the `localStorage`-sized `Settings` quota; keep the same generation-manifest and checksum contract and the `LocalWriteResult` quota signal.
- **Verify:** `scripts/check.sh shared '*ChunkedLocalStore*' && TASK=compileKotlinWasmJs scripts/check.sh composeApp`

## E7 - Travel Wrapped, privacy, cloud launch and horizon

### TV-270 - Travel Wrapped and 9:16 Rarity Collector Card Studio
**PLANNED** · High · M · Depends: TV-242, TV-243
- **Touch:** `shared/.../domain/wrapped/WrappedDeckBuilder.kt`, `composeApp/.../wrapped/{WrappedStudioScreen.kt,CollectorCardCanvas.kt}`.
- **Spec:** Deterministic slide builder + offscreen Compose `ImageBitmap` exporter (`1080x1920` 9:16 & `1080x1350` 4:5) for *Year/Lifetime Passport, Airport Collector & Fleet Recap, World Set Milestone*, and **Single Mythic/Legendary/Vaulted Collector Cards**, with redaction switches (*Hide dates · Hide flight numbers · Figures & Rarity only*).
- **Verify:** `scripts/check.sh shared '*Wrapped*' && scripts/check.sh composeApp`

### TV-271 - ONLY_ME granular visibility engine and redacted snapshot share links
**IMPLEMENTED** · High · M · Depends: TV-241
- **Touch:** Flyway `V271__privacy_scopes_and_redacted_snapshots.sql`, `backend/.../privacy/...`, `composeApp/.../settings/PrivacySettingsSection.kt`.
- **Spec:** Fail-closed `ONLY_ME` defaults across all scopes; issue revocable public snapshot tokens for shared Wrapped/Trophy cards containing pre-aggregated summary figures only—zero flight records, booking codes, timestamps, or GPS tracks.
- **Verify:** `scripts/check.sh backend '*Privacy*'`

### TV-272 - Personal data archive export/import and GDPR account erasure
**IMPLEMENTED** · High · M · Depends: TV-214
- **Touch:** `backend/.../archive/PersonalArchiveController.kt` (`GET /api/v1/account/export`, `DELETE /api/v1/account`), `composeApp/.../settings/AccountDataSection.kt`.
- **Spec:** Versioned JSON/ZIP personal archive export (flights, trips, GPX tracks, visits, sets, overrides, provenance) with round-trip import validator + synchronous cascading `DELETE /api/v1/account` leaving zero PII or auth sessions.
- **Verify:** `scripts/check.sh backend '*Account*'`

### TV-273 - Large-history pagination, PostGIS query budgets and API error consistency
**IMPLEMENTED** · High · S · Depends: TV-212, TV-244
- **Touch:** Flyway `V273__footprint_and_logbook_covering_indexes.sql`, `ApiExceptionHandler.kt`.
- **Spec:** Verify `p95 < 50 ms` (`EXPLAIN ANALYZE`) on 3,000-flight + 1,000-visit + 10M-alias PostGIS dataset across Overview, Footprint, Sets, and Logbook; standardize localized error envelopes + `X-Request-Id`.
- **Verify:** `scripts/check.sh backend '*Performance*'`

### TV-281 - Localized API error details and on-screen support code
**IMPLEMENTED** · Med · S · Depends: TV-273
- **Touch:** `ApiExceptionHandler.kt` (resolve `detail` by `Accept-Language`, 7 locales), `composeApp/.../common/ErrorBanner.kt`.
- **Spec:** Error banners show the localized message plus the `requestId` support code from the TV-273 error envelope ("Copy code"); no stack/internal text.
- **Verify:** `scripts/check.sh backend '*ApiExceptionHandler*'`, `scripts/check.sh composeApp '*ErrorBanner*'`

### TV-282 - Overview, Footprint and Sets query budget timings
**IMPLEMENTED** · Med · S · Depends: TV-273
- **Touch:** `backend/src/test/.../performance/QueryBudgetPerformanceTest.kt`.
- **Spec:** Extend the TV-273 `p95 < 50 ms` benchmark to the Overview, Footprint and Sets endpoints on the same dataset; add indexes if any exceed budget.
- **Verify:** `scripts/check.sh backend '*Performance*'`

### TV-292 - Achievement membership sources for capitals, top cities, UNESCO, nature, spatial and airport-trait sets
**IMPLEMENTED** · High · M · Depends: TV-290
- **Touch:** `backend/.../achievements/infrastructure/AchievementConfiguration.kt`, `FlightAchievementMembership.kt`, `docs/implementation/status/TV-292.md`.
- **Spec:** TV-290 resolves `UN_193_COUNTRIES`, `ISO_249_TERRITORIES`, airports (RARE or better, `VAULTED`) and aircraft. Resolve the remaining sets: `NATIONAL_CAPITALS` and `WORLD_TOP_CITIES_250` (read-time city propagation, `OD-11`), `UNESCO_SITES`, `WORLD_ICONS_250`, `ISLANDS_AND_NATURE`, `EXTENDED_ATLAS_UNITS`, spatial sets, `BORDER_CROSSINGS` and the mega-hub / extreme-approach / remote-island airport traits. Each set is `O(U)` indexed SQL; credit entity `TP` for cities and attractions at their tier. Trophies on `#/achievements` then stop saying "not tracked yet".
- **Verify:** `scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp`

### TV-291 - Bring Overview and Sets reads under the 50 ms p95 budget
**PLANNED** · High · M · Depends: TV-282
- **Touch:** `CountryCatalogService.progress` / `JdbcCountryCatalogRepository.findCountries` (recursive visit CTE + `FLIGHT_STAY_SQL`), `OverviewStatsService`, `CollectionService`, `QueryBudgetPerformanceTest.kt`.
- **Spec:** TV-282 measured on the TV-273 dataset: Overview p95 ~225 ms (`countries.progress` alone ~157 ms), Sets list p95 ~62 ms (footprint recomputed per call). Cut both to `< 50 ms` without changing results: avoid recomputing the footprint several times per request (share one projection per request), and rework the `findCountries` CTE/flight-stay query for `O(U)` work with indexes. Then replace the interim budgets in `QueryBudgetPerformanceTest` with `50 ms`.
- **Verify:** `scripts/check.sh backend '*QueryBudget*'`, `scripts/check.sh backend '*Country*'`

### TV-274 - Accessibility, contrast and 7-locale responsive audit
**IMPLEMENTED** · Med · S · Depends: TV-234, TV-242
- **Touch:** `composeApp/...`, `e2eTest/.../AccessibilityWebE2ETest.kt`.
- **Spec:** Audit `>= 48.dp` targets, light/dark contrast across all 6 rarity palettes, screen-reader labels on maps/charts/collector cards, keyboard focus order, and string-expansion layout across all 7 locales.
- **Verify:** `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-275 - GCP Cloud Run + Cloud SQL PostGIS deployment, mobile signing and cutover
**EXTERNAL CONFIG REQUIRED** · High · M · Depends: TV-262, TV-272, TV-273, TV-714, TV-715, TV-720
- **Touch:** `deploy/gcp/`, `.github/workflows/release.yml`, `docs/ops/PRODUCTION_RUNBOOK.md`.
- **Spec:** Deploy previously prepared TV-714 Cloud Run + Cloud SQL PostGIS IaC only after budget/project approval, PII-free Micrometer metrics (`OP-02`), encrypted backup/restore drill, Android/iOS release signing & location disclosure, production OAuth/CORS & licensed AeroDataBox cutover only after approved subscription and credentials (`OP-01`), and full Chromium/Firefox/WebKit Playwright release gate.
- **Verify:** `./gradlew -q verifyAndroidBuild` + isolated PostGIS restore drill + full Playwright matrix

### TV-276 - Opt-in traveller profiles and canonical baseline rankings
**POSTPONED** · High · M · Depends: TV-271, TV-275
- **Touch:** `backend/.../community/...`, `composeApp/.../community/...`.
- **Spec:** Post-launch horizon after single-player collection & Wrapped sharing are proven: optional handles and opt-in leaderboards strictly on canonical baselines (*Explorer TP, Mythic/Legendary Count, UN-193, UNESCO, Flown Airports*), keeping `ONLY_ME` users invisible.
- **Verify:** `scripts/check.sh backend '*Community*'`

## E9 - Next Horizon

Use the ticket and its linked contract section; [pinned interfaces](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces) are binding for every slice. The [proposal index](../product/NEXT_HORIZON.md#execution-coverage) records exclusions and owner gates. P0 (below) delivers the first confirmed discovery and dispatches before E8; P1/P2 follow E8 under *Next Horizon collection, recall and export*. Enumerated lanes reserve all named surfaces together. A destination lane (`compose-ui/<destination>`) owns its existing host, feature API/DTOs, tests and locale section; `compose-ui` reserves all of them plus `App.kt`, `AppRoute.kt`, navigation and account wiring. `compose-ui/travel-data` covers `TravelDataApi.kt` and its shared fakes. Put independent E2E cases in feature-named files. The shared execution contract above and [API, presentation and cost](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost) apply to every slice. Run the pre-push gate and UI smoke in addition to the focused commands below. A blocked ticket becomes PLANNED only after its cited approval is recorded.

### TV-324 - Define the Next Horizon execution contracts and backlog
**IMPLEMENTED** · High · M · P0 · Depends: TV-238 · Lanes: docs
- **Touch:** Product index, roadmap architecture, execution backlog and dispatcher.
- **Spec:** Documentation and dispatch only. The product slices below have their own status.

### TV-371 - Classify every flight landing with one shared rule
**PLANNED** · High · M · P0 · Depends: TV-250 · Lanes: backend-footprint, shared-domain
- **Source:** NH-03/08, AW-01 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** shared `FootprintPolicy.classify/classifyAmong`, `countries/infrastructure/jdbc/{JdbcCountryFlightLandings,CountryOnwardFlights}`, their tests.
- **Spec:** Extract the pinned landing classifier as one pure shared function and make both `FootprintPolicy` and `JdbcCountryFlightLandings` call it; delete the duplicate selection logic. Inputs stay as each caller reads them today (TV-325 changes the footprint's flight set). No new override path, setting or SQL classifier.
- **Accept:** Table-driven shared tests: intervening departure at another airport then same-airport departure (STAY), DATE_ONLY same-day same-airport departure after an intervening one (TRANSIT), timed onward DATE_ONLY same date (TRANSIT), next-day/no onward (STAY), threshold ±1 minute, COUNT/TRANSIT overrides, equal-instant ties by ID, UNCONFIRMED/CANCELLED onward ignored. Existing country tests unchanged except documented corrections.
- **Verify:** `scripts/check.sh shared '*Footprint*'`, `scripts/check.sh backend '*Country*'`

### TV-325 - Align actual endpoint and stop eligibility across the atlas and Sets
**PLANNED** · High · M · P0 · Depends: TV-371, TV-238, TV-291 · Lanes: backend-footprint, shared-domain
- **Source:** NH-03/08, AW-01 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** `footprint/infrastructure/jdbc/JdbcUserFootprintRepository.{flights,stops,flightAirportIds}`, shared `FlightSegmentFact`/`FootprintPolicy.evaluate`, `JdbcCountryFlightLandings` (`footprintDestinationId`/`footprintAirportIds` workaround).
- **Spec:** Apply the pinned footprint facts: eligible COMPLETED/DIVERTED segments at their actual endpoint, PLANNED flights as classifier context only, stops only from COMPLETED road trips. Remove the reader's footprint-airport workaround once both agree. Keep null occupied times and OD-01/03/15; never infer a city or visit from a plan. Offline (`LocalFootprintBaseBuilder`) is unchanged.
- **Accept:** Sets/footprint and country reasons agree on: diverted landing, same-day planned onward, UNCONFIRMED imported flight (no credit), RECORDING trip stop (no credit), independent visit, last-source delete/restore. Parent feat credit survives without country credit. Preserve existing footprint/Overview budgets.
- **Verify:** `scripts/check.sh shared '*Footprint*'`, `scripts/check.sh backend '*Country*'`, `scripts/check.sh backend '*Footprint*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-326 - Page staged flight imports and preserve row selection
**PLANNED** · Med · M · P0 · Depends: TV-253, TV-257 · Lanes: backend-imports/review, file/flight-api-models
- **Source:** FS-01/02, NH-25 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** new `imports/application/FlightImportRowReader.kt` (keep `FlightCsvImportService` < 48 KB), `FlightCsvImportService.review`, `FlightIcsImportService`, CSV/ICS controllers, `shared/api/FlightApiModels.kt`, `docs/api/CSV_FLIGHT_IMPORT.md`. UI in TV-329.
- **Spec:** Implement the pinned compact views and row pages for CSV and ICS without calling `readPreview`. Let `review` skip/reselect a never-reviewed READY row; invalid and DUPLICATE rows stay immutable; the ICS passenger gate still guards commit. Legacy callers keep current payload/behavior.
- **Accept:** 5,000 rows reviewable at default 30/max 100. Decisions keep stable row numbers across refresh/retry; a stale decision cannot resurrect a removed/committed row. Mixed partial commit retains review rows; compact ICS commit without passenger confirmation still 409. Other accounts isolated; no raw originals in compact results. Record response size and query count vs full preview.
- **Verify:** `scripts/check.sh backend '*FlightCsvImport*'`, `scripts/check.sh backend '*Ics*'`, `scripts/check.sh shared`

### TV-327 - Read bounded set intersections and member pages
**PLANNED** · High · M · P0 · Depends: TV-291, TV-294 · Lanes: backend-places
- **Source:** NH-07/11/12, PI-08, LW-13/14/17 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `collections/application/CollectionService`, `CollectionController`, new `CollectionProgressReader`, `JdbcSightCatalogRepository` and `UnescoWorldSetSync` (edition bump), `V327__collection_member_entity_index.sql`. Consumers TV-330/331/334/335.
- **Spec:** Implement the pinned set editions and set reads. Collected IDs come from one footprint load per request (`visitedEntityIds`). Existing list/members DTOs unchanged without `filter`. No new membership store.
- **Accept:** IDs and counts equal existing Sets on overlap, removed members, inactive UNESCO and private collections; a foreign private ID is UNAVAILABLE. Re-running an unchanged sync keeps the edition token; one membership change bumps it once. Stable pages with tied names; cursor rejected after filter/edition change. EXPLAIN for touched-first and set-first plans, constant SQL count, TV-291 budget.
- **Verify:** `scripts/check.sh backend '*Collection*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-328 - Start an empty atlas from an import or one real memory
**PLANNED** · Med · S · P0 · Depends: TV-236, TV-253, TV-257 · Lanes: compose-ui/overview, file/dashboard-overview, file/app-route, file/quick-capture
- **Source:** NH-01/02, FS-01/03 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** new `overview/FirstAtlasEntry.kt`, `DashboardOverviewPanel`, `QuickCaptureSheet`, `AppRoute.FlightImport`, existing travel-text status (`GET /api/v1/proposals/travel-text/status`); copy from `NEXT_HORIZON_FIRST_90_SECONDS.md`.
- **Spec:** Show the entry only when the loaded Overview has zero non-deleted activities and zero visits of any status (planned-only history bypasses it). Offer flight import with export help, the existing single flight/place capture and, when the travel-text status is available, the existing paste card. One manually marked country only through the existing opt-in (`VisitEpisodeService` enforces it). Dismissal is session-only. No batch marking, guest account, questionnaire or sample writes.
- **Accept:** Loading/error/offline-unknown never shows a false empty atlas; soft-deleted-only history counts as empty. Label any example; no personal reward until server confirmation. Auth cancellation clears the draft; skip opens the ordinary atlas. All locales, keyboard/200% font, mobile/wide.
- **Verify:** `scripts/check.sh composeApp`, Overview web smoke

### TV-329 - Review a selected CSV or calendar file through to its actual outcome
**PLANNED** · Med · M · P0 · Depends: TV-326 · Lanes: compose-ui/imports, file/flight-import-panel, file/flight-api-models, file/flight-api-client
- **Parallelization:** The existing import hub can be implemented independently of the empty-atlas entry TV-328. TV-355 verifies their joint first-session path.
- **Source:** NH-01/02/25, FS-01/02 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** new `imports/ImportRowPager.kt` (keep `CsvFlightImportCard` < 48 KB), `CsvImportReviewLogic`, `imports/FlightImportHubScreen`, `FlightApi`, `rememberOpenTextFile` as used by `RoadTripGpxImportPanel`.
- **Spec:** Pick one text file with the existing picker; reject above the server's 5,000,000-character limit before decoding; keep paste. Route by contents (`BEGIN:VCALENDAR` → ICS with its passenger step, else CSV). Render TV-326 pages with selected/excluded/needs-review counts. Committed DATE_ONLY rows show as completed facts; timed rows show as awaiting confirmation with a link to TV-357/flight correction; unresolved and duplicates separate. Keep the existing post-commit reveal call until TV-332 replaces it.
- **Accept:** 100 and 5,000 mixed rows, BOM/CRLF, oversize file, cancelled picker, invalid layout, foreign passenger, offline, timeout then refresh, partial and duplicate-only batches, timed-only file (zero unlocks, honest pending count). No import content in route, logs or across account changes.
- **Verify:** `scripts/check.sh composeApp '*Import*'`, Flights web smoke

### TV-330 - Use the cabinet’s resolved membership for actual score comparisons
**PLANNED** · High · M · P0 · Depends: TV-325, TV-327, TV-292 · Lanes: backend-achievements/scoring, file/achievement-evaluator, file/achievement-service
- **Source:** NH-03/05/08/11 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `achievements/application/{AchievementService,FlightAchievementMembership}`, `achievements/infrastructure/AchievementConfiguration`, shared `AchievementEvaluator`/`TpScoreCalculator`.
- **Spec:** Introduce the pinned `AchievementInputs` and evaluate any supplied inputs with the cabinet's country mapping, airport rarity, aircraft and resolved Icons/Nature memberships. Look up airports by touched ID instead of `snapshot().airports`; load the country catalogue at most once per request. Unresolved families stay explicitly unavailable. Do not activate families or change weights. TV-331/372 consume it.
- **Accept:** Cabinet totals unchanged; equivalent supplied inputs give equal totals, including category toggles, sovereign/constituent replacements, confirmed parent feat, two nature memberships, GA and vaulted exceptions. A removed input revokes a tier. Document fixture membership and before/after scores.
- **Verify:** `scripts/check.sh backend '*Achievement*'`, `scripts/check.sh shared '*TpScore*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-331 - Return attributable discoveries from an import confirmation
**PLANNED** · High · M · P0 · Depends: TV-326, TV-330, TV-255, TV-392 · Lanes: backend-imports/confirmation, file/import-writers, file/flight-api-models
- **Parallelization:** Use TV-392 wire DTO and pure diff; this ticket owns transactional capture and real scoring.
- **Source:** NH-02/03/04, FS-02/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** new `imports/application/ConfirmedChangeCapture.kt`, `FlightCsvImportService.commit`, `FlightIcsImportService.commit` (lock order), CSV/ICS controllers, `shared/api` `ConfirmedChangeDto`. UI TV-332; legacy GET TV-372.
- **Spec:** Implement the pinned confirmed-change capture and return it from compact commit with `?view=result`. Only rows transitioned by this call count; timed UNCONFIRMED rows are pending. Diff countries, airports, collection completions (TV-327) and trophy tiers (TV-330) at one edition; FIRST_ITEM when F had no eligible fact. If capture fails, commit still succeeds with attribution UNAVAILABLE.
- **Accept:** Partial then retry (second call zero discoveries), duplicate file, rollback, other user's batch, timed-only batch, diversion, adjacent landing reclassified by a new row, ICS confirm-passenger racing a CSV commit (no deadlock). More than 100 discoveries returns 100 stable keys plus exact total. Measure 100/5,000 rows with 0/1/100+ discoveries.
- **Verify:** `scripts/check.sh backend '*Import*'`, `scripts/check.sh backend '*Reveal*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-372 - Make the saved import summary count only flown rows
**PLANNED** · Med · S · P0 · Depends: TV-330 · Lanes: backend-imports/review, file/import-writers
- **Source:** NH-03/04 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** `ImportRevealService.reveal/buildAchievementSets/buildTpEntities`, `JdbcImportRevealRepository.loadBatchFlights/loadSystemSets`.
- **Spec:** Keep `GET /{batchId}/reveal` as a quiet current summary for new and legacy batches: count only eligible flown rows (not `flight_status <> 'CANCELLED'`), replace all-system-member loading with `CollectionProgressReader`, and replace reveal-local scoring with TV-330 inputs. Response shape unchanged.
- **Accept:** UNCONFIRMED rows no longer appear as flown; totals equal the cabinet and Sets for the same history; bounded SQL independent of system-set size; repeated GET identical.
- **Verify:** `scripts/check.sh backend '*Reveal*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-332 - Show First Stamp and review a batch in the existing cabinet
**PLANNED** · Med · M · P0 · Depends: TV-329, TV-331 · Lanes: compose-ui/reveal, file/world-reveal, file/achievements-screen, file/flight-import-panel, file/app-route
- **Parallelization:** Use TV-392 contract; production reveal still requires the live writer and import flow.
- **Source:** NH-02/03/04, FS-09, LW-29 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** `imports/WorldRevealModal` (both hosts: `CsvFlightImportCard`, `FlightImportHubScreen`), `achievements/AchievementsScreen`, App navigation (extract before editing `App.kt`).
- **Spec:** Render the commit's `ConfirmedChangeDto` in `WorldRevealModal` so both hosts share one branch; final counts and close on frame one. FIRST_ITEM shows First Stamp; attribution UNAVAILABLE or zero discoveries shows a factual summary. One next action: pending confirmations if any, else discoveries or atlas. Pass the discovery keys as an optional highlight parameter to the existing Achievements screen, held in app memory for the session only; revalidate against the current cabinet, show each key once, preserve back scroll. More than 100 keys or after session loss opens the ordinary cabinet labelled as current. Each discovery's 'Why' opens the existing trophy evidence or set detail. No unread counter or forced tour.
- **Accept:** 100 accepted yielding 12 trophy tiers + 8 completed sets → 20 discoveries. Zero/retry/resume/restore never replay; no fabricated completion date. Account switch clears keys; withdrawn award, stale detail, error/back, keyboard, reduced motion, wrapped text, all locales incl. plurals and the unavailable state.
- **Verify:** `scripts/check.sh composeApp '*Reveal*'`, `scripts/check.sh composeApp '*Achievement*'`, import→cabinet smoke

### TV-356 - Confirm imported flights as actually flown, one by one or all past at once
**PLANNED** · High · M · P0 · Depends: TV-331 · Lanes: backend-imports/confirmation, file/import-writers, file/flight-api-models, file/flight-correction-service
- **Source:** FS-02, NH-02/03 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal) · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** `FlightCorrectionService.correct` (extract a typed internal apply step that assumes the caller holds the timeline lock), new `imports/application/ImportedFlightConfirmation.kt`, CSV/ICS controllers `POST .../{batchId}/confirm-flown`. UI TV-357.
- **Spec:** Two request shapes for one own batch. (a) Up to 100 selected rows, each with `activityId`, `rowVersion` (TV-326) and actual departure/arrival entered by the user. (b) `affirmFileTimes: ALL_PAST` with the batch's expected eligible count from TV-326: every timed UNCONFIRMED row whose file arrival instant is before now records its file departure/arrival as actual, with provenance `USER_AFFIRMED_FILE_TIMES` (Tier D). DATE_ONLY rows are already completed. Lock the user timeline, then the batch (CSV commit order); revalidate; apply all or none through the shared apply step with the existing validators and history; return one TV-331 result. The old commit/status mapping is unchanged.
- **Accept:** Reject foreign or mixed batch IDs, duplicate selections, DATE_ONLY, cancelled/diverted, soft-deleted or incomplete rows. (b) skips future-arrival rows, returns 409 when the eligible count changed, and never overwrites a later manual correction. A version or overlap conflict rolls back the whole request (409) and leaves rows reviewable. A retry after success transitions nothing and never double-awards. Two simultaneous requests; a 5,000-row batch in one request within the existing commit time budget; no per-row re-projection.
- **Verify:** `scripts/check.sh backend '*FlightCsvImport*'`, `scripts/check.sh backend '*Correction*'`, `scripts/check.sh backend '*Reveal*'`

### TV-357 - Confirm all past imported flights with one tick
**PLANNED** · Med · S · P0 · Depends: TV-332, TV-356 · Lanes: compose-ui/imports, file/flight-import-panel, file/world-reveal, file/flight-api-client
- **Source:** FS-02, NH-25 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** `imports/ImportRowPager.kt`, `imports/FlightImportHubScreen`, `CsvImportReviewLogic`, `FlightApi`, `WorldRevealModal`, seven locales.
- **Spec:** After commit, when the batch has past timed flights awaiting confirmation, show one checkbox "These past flights happened at these times" and a button "Confirm N past flights" (N from the server). The button sends TV-356 (b). Below, the paged list keeps a checkbox and inline actual departure/arrival per row (max 100 selected, message at the cap), reusing the flight detail correction fields, for flights whose times differ. Ineligible rows link to individual flight correction. On success show TV-332's reveal; on 409 refresh and explain, without silent retry.
- **Accept:** 92 awaiting/5 duplicates/3 unresolved (TV-326 row states) are visibly different; future flights are excluded from N and say so. The button stays disabled until the tick. An unconfirmed passenger disables both actions. Duplicate submit, offline, cancellation and stale counts leave truthful numbers. 5,000 rows stay paged.
- **Verify:** `scripts/check.sh composeApp '*Import*'`, Flights smoke

### TV-370 - Show the first confirmed stamp after a single manual memory
**PLANNED** · High · M · P0 · Depends: TV-332 · Lanes: backend-footprint/visit-write, backend-aviation/manual-flight, compose-ui/capture, file/world-reveal, file/quick-capture
- **Source:** NH-01/02/03, FS-03/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `VisitEpisodeService.create`, `ManualFlightService`, `overview/FirstAtlasEntry.kt`, `QuickCaptureSheet`, `WorldRevealModal`.
- **Spec:** With `?view=result`, visit create and completed manual-flight create return the TV-331 result for this one fact. Flights use `clientMutationId`/`ManualFlightResult.created`: a replay returns zero discoveries. A visit merged into an existing stay (return a merged flag) or a PLANNED flight returns zero discoveries. Offline/outbox items show saved/pending only. Returning users can skip straight to the atlas.
- **Accept:** Unknown-date first place or reviewed DATE_ONLY flight updates sets and atlas once; one feat creates no city/country credit outside policy. Double tap, rejected side, auth cancel, invalid flight, replay, logout, silent sync and a pre-existing independent fact never duplicate a stamp. After offline sync the atlas reflects actual facts.
- **Verify:** `scripts/check.sh backend '*Visit*'`, `scripts/check.sh backend '*ManualFlight*'`, `scripts/check.sh composeApp`

### TV-355 - Exercise first-session discovery and accessible recovery
**PLANNED** · Med · M · P0 · Depends: TV-370 · Lanes: tests/first-session
- **Source:** NH-25, FS-01/02/03/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** new `e2eTest/.../FirstSessionWebE2ETest.kt`, `WebE2ESupport`, seeding via `LocalE2eSupportController`; moderated-task script and observations in `status/TV-355.md`.
- **Spec:** Exercise empty authenticated user → DATE_ONLY file review or one manual memory → verified first discovery → normal atlas; returning, planned-only and parser-unavailable users bypass the personal reward. Write EN/PL moderated task instructions in the status file; record local timings to first confirmed fact and first personal discovery separately, labelling observations vs untested hypotheses. Tests stay deterministic, with no timing assertions about the user.
- **Accept:** Keyboard/200% fonts, narrow/wide, reduced motion, focus after error, offline/cancel/duplicate-only and retry after reload. Demo/sample seed never counts or triggers a reward. No telemetry SDK, stopwatch UI or 90-second SLA; no invented usability results.
- **Verify:** `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`, `scripts/check.sh composeApp`

### TV-378 - Keep your first name in your profile
**PLANNED** · High · S · P0 · Depends: none · Lanes: backend-identity, compose-ui/settings
- **Source:** OD-09 · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** new `V378__app_user_first_name.sql`, `GoogleIdTokenVerifier` (read `given_name`), `FirstPartySessionService` exchange, new `identity/application/UserProfileService.kt`, new `GET/PUT /api/v1/account/profile`, `settings/AccountDataSection`, seven locales.
- **Spec:** Add `app_user.first_name VARCHAR(100) NULL` and `first_name_source` (`GOOGLE`/`USER`). On each Google sign-in or exchange, store the trimmed `given_name` claim, or else the first word of `name`. Overwrite only while the source is not `USER`. Settings → Account shows "Your first name" with edit and clear actions; a user edit sets `USER` and always wins. In the local profile the name starts empty. The name is used only for booking matching (TV-354). It never appears in logs, share snapshots or public pages, and account deletion removes it with the user row.
- **Accept:** Google with `given_name`, with only `name`, and with neither (stays empty); a user edit survives the next sign-in; clear then sign-in refills from Google; names with diacritics and surrogate pairs round-trip; over-long input is rejected with a message. Another user's profile is unreachable.
- **Verify:** `scripts/check.sh backend '*Profile*'`, `scripts/check.sh backend '*Google*'`, `scripts/check.sh composeApp '*Settings*'`

### TV-354 - Match pasted bookings to your first name before confirming
**PLANNED** · High · S · P0 · Depends: TV-264, TV-378, TV-394 · Lanes: backend-imports/ai, compose-ui/proposals
- **Parallelization:** Use the pure matching policy from TV-394; retain profile and parser integration.
- **Source:** NH-01/23, FS-05, OD-09 · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** `GeminiTravelParserAdapter` prompt and response, `StagedProposal`, `TravelProposalController`, `ProposalVerificationService`, `imports/PasteTravelTextCard` (`passengerNameMatches = true`), seven locales.
- **Spec:** The parser also returns the given names of listed travellers. The server compares them in memory with the TV-378 first name using TV-394's pure policy (case- and accent-insensitive, whole word, first name only) and stores only a verdict on the staged proposal: `MATCH`, `OTHER_NAME` or `NO_NAME` (also used when the profile has no first name). The names themselves are never stored, logged or returned. `MATCH` confirms without a question and the card shows "Booked for you". `OTHER_NAME` asks "This booking is in another name. Is this trip yours?", and `NO_NAME` asks "Is this trip yours?". Only "Yes" sends `MATCHES`, and "No" discards the proposal. The server still rejects confirmation without `MATCHES` unless the verdict is `MATCH`. This replaces the TV-264 assumption that the user is always the passenger.
- **Accept:** "Łukasz"/"LUKASZ"/"Lukasz Nowak" match "Łukasz"; "Łucja" does not; several travellers match if any one does; no name in text; empty profile; a partial date, ambiguous airport, timeout/cancel or auth change leaves core facts untouched. No raw text or name persisted or logged (log capture test).
- **Verify:** `scripts/check.sh backend '*Proposal*'`, `scripts/check.sh backend '*Gemini*'`, `scripts/check.sh composeApp '*Travel*'`, Quick Capture smoke

## E8 - Motion Engine, video Wrapped and AI-directed editorial stories

Architecture and product contracts: [Motion Engine](../architecture/MOTION_ENGINE.md) and [Motion Studio](../product/MOTION_ENGINE.md). Independent Motion Engine epic reserved in the TV-500–599 range; the initial tranche TV-500–524 is ordered by dependencies; TV-525–533 extend it with external script authoring, compositional vector scenes and an independent creator release gate. Preserve the existing TV-2xx roadmap and dispatch priorities. Cross-epic dependencies refer to the unchanged core IDs. TV-501 is an approval/feasibility gate for export only; common preview can proceed without an encoder. TV-510 plans the story before TV-511 preview; TV-512 reconstructs authoritative private facts before TV-513 jobs. TV-515 is first MP4; TV-517 editorial; TV-518 core release gate; TV-524 advanced release gate; TV-529 external script import; TV-531 creator release gate (after Motion Doctor TV-532–533). TV-507/TV-508/TV-509 are independent Standard scene-family slices after the Advanced registry, intended for cheaper implementation models; TV-511 assembles their contributions and the map. Split M-sized work into claim-safe PRs if needed; preserve existing PNG/ZIP exports.

### TV-500 - Design Motion Engine and video roadmap
**IMPLEMENTED** · High · S · Depends: none
- **Touch:** docs/product/MOTION_ENGINE.md, docs/architecture/MOTION_ENGINE.md.
- **Spec:** Document product, existing seams, renderer ADR gate, privacy, scene catalogue, milestones and acceptance criteria; no runtime changes.
- **Acceptance:** Design documents and digest agree with dispatchable backlog; every dependency exists, precedes its consumer, has a path to visible UI, and no new production dependency is approved here.
- **Verify:** scripts/check-digest.sh; scripts/test-backlog-item.sh; inspect E8 dependency DAG and source seams.

### TV-501 - Prove renderer feasibility and record approved local encoder direction
**IMPLEMENTED** · High · S · P0 · Depends: TV-500, TV-270 · Lanes: compose-ui/motion/spike
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing JVM spike and renderer ADR.
- **Spec:** Historical 1080p/30 feasibility verified; owner accepts isolated Debian FFmpeg/libx264 as local candidate, conditional on licensing. 4K/60 qualification TV-539/540; clearance TV-547. No production release claim.
- **Accept:** Preserve reproducible 90/900-frame evidence and distinguish feasibility, direction and actual clearance.
- **Verify:** Existing verified spike and decision ledger.

### TV-502 - Define MotionScript v1 and deterministic timeline
**PLANNED** · High · S · Depends: TV-500
- **Touch:** new shared/.../domain/motion/.
- **Spec:** Strict Kotlin-serializable tagged scene types, integer frame ranges, validated format/locale/seed, bounded inputs, structured errors, fixed easing and seeded particles; reject unknown versions, props and unsafe references. No rendering, I/O or AI.
- **Acceptance:** Define concrete serializable script, scene props, fact/asset references, frame schedule, manifest, format, purpose, typed StoryContext selector and privacy policy; schema registry, strict decoder (unknown/duplicate keys, limits, typed field errors), canonical hash, deterministic timeline including overlap, seeded RNG and invalid examples. No UI/IO or library change without approval.
- **Verify:** scripts/check.sh shared '*Motion*'; round-trip, malformed-input and fixed-seed property tests; UI TV-511.

### TV-503 - Extract reusable collector drawing and motion tokens
**PLANNED** · Med · S · Depends: TV-502, TV-270
- **Touch:** composeApp/.../wrapped/CollectorCardCanvas.kt, new composeApp/.../motion/.
- **Spec:** Lift reusable canvas primitives, typography, palette, emblems, flags and safe-area layout without altering existing PNG exports; frame clock independent of wall time; preview/static-frame parity and reduced-motion preset.
- **Acceptance:** Extract frame-index drawing helpers and tokens without adding backend→Compose dependency or altering Wrapped PNG pixels/layout. Reuse TripventoryTheme, WrappedFilterCard/Chip, Inter, per-kind WrappedPalette, existing icon/flag/emblem assets and RarityTier.accent() only for collector-specific art; retain neutral Wrapped palette and no public tier labels. Share safe-zone and text overflow rules; pure reduced-motion variant; frame 0, middle, end and static parity tests. If headless drawing gate is unresolved, implement common preview only.
- **Verify:** scripts/check.sh composeApp '*Wrapped*'; scripts/check.sh composeApp '*Motion*'; UI TV-511.

### TV-504 - Adapt Wrapped facts into a redacted motion snapshot
**PLANNED** · High · S · Depends: TV-270, TV-271, TV-534 · Lanes: shared-domain/motion/facts, shared-domain/wrapped, file/wrapped-input-loader
- **Parallelization:** TV-534 owns the typed snapshot/fixture contract. Adapt real Wrapped data and verify redaction here.
- **Touch:** shared/.../domain/wrapped/, shared/.../domain/motion/, composeApp/.../wrapped/WrappedInputLoader.kt.
- **Spec:** Reuse WrappedDeckBuilder and WrappedRedaction, preserve period, precision, method, baseline, source provenance and unknowns; build bounded typed fact IDs and safe render input, strip all hidden data before rendering. No new analytics or core writes.
- **Acceptance:** Pure reusable adapter from already loaded WrappedInput/deck into typed scoped fact snapshot; distinguish current/lifetime/year, exact/approx/unknown and method; deterministic opaque IDs; apply redaction before generating any manifest, including map coordinates/labels, headline, poster/filename metadata. Aggregate preset cannot leak named geometry; no individual itinerary/GPS or exact dates/flight IDs. Treat WrappedInputLoader/WrappedMoreLoader cache absence as unknown, lastVisitedOn as not acquisition or annual history, omit lifetime-only facts from annual claims; use stable canonical IDs or text-only fallback, never guess from localized labels/IATA. Test zero data vs unknown cache, year/timezone, country definitions, offline staleness and 7 locales. Local preview only; TV-512 owns authoritative server reconstruction.
- **Verify:** scripts/check.sh shared '*Wrapped*'; scripts/check.sh shared '*Motion*'; scripts/check.sh composeApp '*Wrapped*'; UI TV-511.

### TV-505 - Render geographic motion with existing atlas geometry
**PLANNED** · Med · M · Depends: TV-503, TV-236, TV-534 · Lanes: compose-ui/motion/map, compose-ui/map
- **Parallelization:** Build against synthetic typed facts; TV-511 integrates real redacted inputs.
- **Touch:** composeApp/.../map/, new composeApp/.../motion/map/.
- **Spec:** World/region fit, deterministic pan/zoom, sequential country fills, airport pins and route traces; reuse WorldMapData, WorldMapProjection, AntimeridianUnwrap and FlightRouteGeometry; support split territories, explicit multi-country visit sides (OD-15), islands, dateline and collision-safe labels; retain existing point-role/feature geometry semantics (OD-12). Missing geometry uses approved point or text fallback, no imaginary borders.
- **Acceptance:** Render normalized viewport using only pinned map assets and permitted resolved geometry, deterministic label ranking, transitions and projection; tests for tiny countries, multipolygons, antimeridian, missing outline, split territories and label overflow. Personal aggregate maps may show only allowed country-level highlights; individual route traces reserved for public editorial/illustrative data. Redacted names imply no identifying geometry; no tile/network fetching.
- **Verify:** scripts/check.sh composeApp '*MotionMap*'; scripts/check.sh shared '*FlightRouteGeometry*'; synthetic frame goldens; UI TV-511.

### TV-506 - Implement frame scene registry and basic editorial scenes
**PLANNED** · Med · S · Depends: TV-535 · Lanes: compose-ui/motion/scene-registry
- **Parallelization:** TV-535 owns the frame/contribution interface; build basic scenes against synthetic facts.
- **Touch:** new composeApp/.../motion/scenes/{MotionSceneRegistry,HookScene,StatScene,EndCardScene}.kt.
- **Spec:** Implement render dispatch using TV-535's common frame/contribution contract; hook, stat/count-up/comparison of scalar values and end/CTA/credits, using shared TV-503 tokens. Register leaf implementations through explicit contributions, not a mutable global registry; do not edit map, Wrapped screen or platform bridges.
- **Acceptance:** Registry validates required facts, formats, min/max frame duration, privacy/fallback and supports explicit deterministic frame input; implement basic scenes with no unsupported props, safe zones, locale-aware number/text layout, empty/long text and unknown-value fallback. Provide fixture API and separate leaf registration slots; final assembly (including map) TV-511, no stub scenes reported supported.
- **Verify:** scripts/check.sh composeApp '*MotionScene*'; first/middle/last-frame and invalid/fallback fixtures, both formats, reduced motion; UI TV-511.

### TV-507 - Render existing Wrapped cards, rankings and charts as motion scenes
**PLANNED** · Med · S · Depends: TV-535 · Lanes: compose-ui/motion/scenes/cards
- **Parallelization:** Implement a leaf contribution using the pinned fixture interface; TV-511 assembles it with the core registry.
- **Touch:** new composeApp/.../motion/scenes/{WrappedCardScene,RankedListScene,ChartScene}.kt and matching commonTest leaf files.
- **Spec:** Use TV-506 registry contract and TV-503 drawing adapters for existing redacted WrappedRenderModel; deterministic entry/fade of card, stagger rows and bars with fixed scale; no new analytics or duplicate formatter. No modifications to existing card export or shared registry file; supply leaf contribution for TV-511.
- **Acceptance:** Static final frame matches Wrapped visual semantics; max 8 ranked rows, deterministic order/ties, zero/missing/empty data safe, no divide by zero, no fake count or hidden labels, long locale strings fit; reduced-motion static variant. Test frame 0/middle/end and 9:16/4:5.
- **Verify:** scripts/check.sh composeApp '*Motion*'; scripts/check.sh composeApp '*Wrapped*'; UI TV-511.

### TV-508 - Render flags and public visual comparisons
**PLANNED** · Med · S · Depends: TV-535 · Lanes: compose-ui/motion/scenes/flags
- **Parallelization:** Implement a leaf contribution using the pinned fixture interface; TV-511 assembles it with the core registry.
- **Touch:** new composeApp/.../motion/scenes/{FlagGridScene,ComparisonScene}.kt and matching commonTest leaf files.
- **Spec:** Reuse canonical flag resources and localized values from allowed facts, two-card comparison and bounded staggered flag grid; scene contributions independent of other files. Do not fetch flags or compare unrelated units/definitions; no private data beyond approved facts.
- **Acceptance:** Grid handles 1–12 entries, wrapping and small territories, falls back to localized name when flag absent; comparison labels units/method and does not infer a winner from missing/incomparable data. Preserve source/credit slot, safe-zone and reduced motion. Verify 7 locales with long names, both formats and redacted geometry/name fallback.
- **Verify:** scripts/check.sh composeApp '*Motion*'; UI TV-511.

### TV-509 - Render collection and trophy reveal scenes
**PLANNED** · Med · S · Depends: TV-535 · Lanes: compose-ui/motion/scenes/collectibles
- **Parallelization:** Implement a leaf contribution using the pinned fixture interface; TV-511 assembles it with the core registry.
- **Touch:** new composeApp/.../motion/scenes/{CollectionRevealScene,AchievementRevealScene}.kt and matching commonTest leaf files.
- **Spec:** Reuse six-tier RarityStyle, CollectibleEmblems and existing allowed progress/trophy facts; controlled glow, seeded particles, progress ring and clear copy. No new rarity/achievement logic, no new state/event persistence. Supply independent scene contributions.
- **Acceptance:** Distinguish current progress, confirmed completion and earned-in-period only with evidence; unresolved/unknown or revoked items degrade to truthful progress/record or skip. Vaulted historic status separate from tier; no unexplained internal tier names on Wrapped, no sound, no flash. Reduced-motion static and golden frames for all six tiers, both formats and 7 locales.
- **Verify:** scripts/check.sh composeApp '*Motion*'; scripts/check.sh shared '*Achievement*'; UI TV-511.

### TV-510 - Select personalized story highlights and milestone beats
**PLANNED** · Med · S · Depends: TV-504, TV-292, TV-255 · Lanes: shared-domain/motion/story
- **Touch:** shared/.../domain/motion/story/, backend/.../motion/application/.
- **Spec:** Deterministic salience, diversity, period correctness, provenance and novelty; no year claim without reliable acquisition time, no per-import replay storm, skip unresolved trophies; rank facts with explainable rules. Current progress never treated as historical award event.
- **Acceptance:** Deliver pure deterministic planner before first preview: eligible facts → scored story beats → bounded 15/30s MotionScript (stable tie-break, topic diversity, pacing, skip invalid scenes, truthful fallback). Annual versus lifetime/current distinct, no unproved first-time or award date. Contextual selection uses explicit activity scope, not mandatory Trip. Import batch event attribution remains TV-255 authority; if no coherent before/after, show current state only. Use existing deck ordering and truthful eligible domains (passport, flights, country/airport collection, fleet, sets, personal records); prioritize coherent story over rarity alone. No Explorer Rank if disabled, no acquired trophy date from current progress. Use same planner for later server and AI fallback.
- **Verify:** scripts/check.sh shared '*MotionStory*'; synthetic empty/small/large histories, ties, unknown rarity/date, same input stable plan; UI TV-511 and TV-519.

### TV-511 - Preview animated Wrapped in the existing Studio
**PLANNED** · Med · M · Depends: TV-505, TV-506, TV-510, TV-285, TV-507, TV-508, TV-509 · Lanes: compose-ui/motion/preview, compose-ui/wrapped, file/wrapped-studio
- **Touch:** composeApp/.../wrapped/WrappedStudioScreen.kt, new motion preview and controls, 7 locale packs.
- **Spec:** Add Video tab to existing Achievements > Wrapped; deterministic 15/30s template, year/lifetime, 9:16/4:5, play/pause/scrub/replay, redaction preview and reduced motion. Existing Save slides remains intact. No AI or MP4 promise yet.
- **Acceptance:** Extend AchievementsScreen → WrappedOpenBanner → WrappedStudioScreen; Cards default, Video adjacent; preserve five destinations, original year/lifetime/format controls, existing WrappedFilterCard/Chip and tags, back navigation, selected card and privacy state (stricter video defaults visible, no silent changes to card settings). No prompt/theme wizard. Assemble the registered map and TV-507/TV-508/TV-509 leaf scenes, use planner from TV-510 and local redacted snapshots; 15/30s presets, year/lifetime, 9:16/4:5, play/pause/scrub/replay, safe-zone toggle and accessible reduced motion, cancellation when leaving/identity switch. No data uploads or remote render. Android/iOS and Web use live vector playback; no mobile MP4 control in this ticket (later TV-552). Preserve Cards, PNG and ZIP, handle offline/empty/no eligible scene, explain incomplete history; no MP4 button until TV-515.
- **Verify:** scripts/check.sh composeApp '*Motion*'; scripts/check.sh composeApp '*Wrapped*'; TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh.

### TV-512 - Resolve authoritative redacted facts for local export
**PLANNED** · High · M · P1 · Depends: TV-504 · Lanes: backend-motion/private-facts, file/overview-stats-service
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** backend motion facts and existing owner projections.
- **Spec:** Resolve only authorized aggregate facts, coherent period/timezone/rules/catalogue and privacy snapshot hash. No server encoder. Authoritative immutable manifest input for TV-513 and local TV-515; re-preview changed facts, refuse unknown/unapproved data.
- **Accept:** Bounded O(U), no cross-owner IDs or raw rows, stale local facts require explicit new revision, no identifying geometry under redaction, no invented dates/achievement/physical extrema.
- **Verify:** scripts/check.sh backend '*Motion*'

### TV-513 - Persist authorized motion projects and immutable revisions
**PLANNED** · High · M · P1 · Depends: TV-512 · Lanes: backend-motion/projects, shared-domain/motion/project-api
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** MotionApiModels, backend motion project API/persistence, V513 migration.
- **Spec:** Persist redacted project and immutable revisions indefinitely until explicit deletion or account erasure. Server verifies identity, scope, fact/asset/rights references and hash; optimistic revision and archive integration. No render jobs, worker, MP4, leases or server artifact storage. TV-538/545 handle local jobs and artifacts; TV-515 uses exact authorized manifest.
- **Accept:** Cross-account 404, stale revision 409, archive round-trip, delete/erase and privacy invalidation, no raw prompt or raw history, no arbitrary paths/public links. TV-517/515 expose workflow.
- **Verify:** scripts/check.sh backend '*Motion*' && scripts/check.sh backend '*Account*'

### TV-514 - Encode local desktop video with the isolated qualified adapter
**PLANNED** · High · M · P1 · Depends: TV-540, TV-545, TV-505, TV-506, TV-507, TV-508, TV-509 · Lanes: compose-ui/motion/desktop-encoder
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** JVM local frame adapter, restricted process launcher and desktop artifact adapter.
- **Spec:** Use TV-540 qualification and common TV-539/538 contracts. Render on device, bounded streaming frames to isolated pinned Debian FFmpeg/libx264 on compatible desktop/Linux, fixed args, no network, atomic local output, checksum, cancellation, no audio. Synthetic development tests only where lawful. Never call cloud encoder; production distribution behind TV-547.
- **Accept:** True 4K/60 supported profile, 9:16/4:5, decoded cadence/colors/dimensions, no audio, capped scratch/memory/CPU, clean failure/cancel, explicit unsupported platform; no hidden downgrade. TV-515 integrates UI.
- **Verify:** scripts/check.sh composeApp '*MotionRenderer*'

### TV-515 - Export from Wrapped with local desktop capability and controls
**PLANNED** · Med · M · P1 · Depends: TV-511, TV-513, TV-545, TV-539 · Lanes: compose-ui/motion/export, compose-ui/wrapped, file/wrapped-studio, file/platform-bridge
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** Wrapped Studio, shared local encoder port, PlatformBridge and 7 locales.
- **Spec:** Show local desktop capability, 4K/60 profile, expected device resource use, explicit render/cancel/retry and progress. Use exact authorized revision and local state/artifact store, OS share/download; fake adapter for UI tests. Production export visible only on qualified target with TV-547 clearance; TV-514 supplies desktop adapter. Android/iOS vector playback initially; later personal Wrapped MP4 sharing TV-550–554. Web preview unless optional TV-546 qualifies. No remote encode or cloud artifact.
- **Accept:** Honest unsupported/offline/evicted state, no cloud fallback, preserve PNG/ZIP, identity switch and deletion, no audio, no auto downgrade, 7-day managed local artifact retention and disclosure for exported copies.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-516 - Compose stories from verified catalogue facts
**PLANNED** · Med · S · Depends: TV-534 · Lanes: backend-motion/public-facts, shared-domain/motion/facts
- **Parallelization:** Public fact resolution is independent of renderer and scene UI; TV-517 verifies end-to-end rendering.
- **Touch:** backend/.../motion/application/catalogue/, shared/.../domain/motion/.
- **Spec:** Typed public fact resolver for entities, curated world sets, geometry and sourced attributes; enforce license/attribution, dates, methods and honest unknowns. No personal data in editorial mode. Stable IDs, bounded lookups, deterministic editorial templates.
- **Acceptance:** Public-only fact resolver implements same typed snapshot contract; allow canonical entities/sets and independently verified public attributes with unit, scope, source, as-of, license and credit, bounded query/asset resolution. Reuse existing Explore GeoEntity names, catalogue taxonomy, airport traits/sets and shape assets; OD-12 point/elevation role and OD-13 source hierarchy/rights required, no unverified scientific data copied. No invented set, geography or current rules; exclude unknown claims and unlicensed assets. Benelux and two sourced airport elevation facts are deterministic fixtures, with editorial approval for time-sensitive claims. No personal data dependency.
- **Verify:** scripts/check.sh backend '*MotionCatalogue*'; source/rights/staleness, public-vs-private scope, unsupported claims and canonical entity tests; UI TV-517.

### TV-517 - Add product-owner-only editorial reel workflow
**PLANNED** · High · M · P1 · Depends: TV-516, TV-513, TV-511 · Lanes: compose-ui/motion/editor, backend-motion/editor
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing Studio editorial controls and server managed owner identity.
- **Spec:** Only product owner, configured stable identity and default deny, can create/edit arbitrary-topic editorial projects, select approved public subjects, preview, adjust and approve source/rights. No private history in editorial mode, no self-assigned role, no provider or publish. Use local export integration TV-515/529 later.
- **Accept:** Ordinary user denied every editorial route, no client role trust, both sourced public fixtures, 7 locales, provenance approval, local vector playback independent of codec.
- **Verify:** scripts/check.sh backend '*Motion*' && scripts/check.sh composeApp '*Motion*'

### TV-518 - Qualify local desktop 4K/60 motion export for first release
**PLANNED** · High · M · P1 · Depends: TV-514, TV-515, TV-517, TV-547, TV-274, TV-542 · Lanes: tests/motion-release, ops/motion
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** desktop devices, local adapter, release checks and runbook.
- **Spec:** Verify desktop exact native 4K/60 profiles and device measurements. No server render infra. Android/iOS initial playback is independently qualified by TV-541; later optional personal Wrapped sharing TV-550–554 does not block this release. Browser export is optional TV-546; neither is an encoder prerequisite. Ensure licences, signing, local artifact cleanup and privacy.
- **Accept:** 30/60s both formats, actual cadence, memory, thermals/battery/disk, cancel/background, 7-day lifecycle, offline/auth, no audio or upload, 7 locales/200% UI, preview parity; no silent downgrade or public video URL. Release flag off until real approvals.
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh backend '*Motion*'; desktop qualification

### TV-519 - Offer Trip Recap and achievement share videos
**PLANNED** · Med · M · Depends: TV-515, TV-375, TV-238, TV-278, TV-280 · Lanes: compose-ui/motion/recap, shared-domain/motion/story
- **Touch:** composeApp/.../wrapped/, achievements/, explore/, timeline/, imports/, Overview context adapters, motion/, backend/.../motion/application/facts/, 7 locale packs.
- **Spec:** Add selected period/activities recap (reuse TV-375's period scope) (no mandatory parent Trip), milestone/collection quick share and bounded import highlight montage. Explicit user initiation; batch reveal single summary and optional browse, no autoplay sound or queued modals.
- **Acceptance:** Context entry points in existing Overview (same selected lens/scope, not cumulative era as annual), EntityDetailPage and sets, TrophyCard/records, completed Flights/Road Trips/LifeLogbook selection, WorldRevealModal; TV-238 confirmed AttractionAchievementChecklist experience (separate from visit, no summit inference; undo removes eligibility). Add server-resolved StoryContext adapters to TV-512 fact contract as needed (authorization, provenance, redaction, exact revision), use one Studio and preserve origin selection/back; date ranges via existing StepDateRangeField (OD-15). Split surface adapters into claim-safe PRs; no future NH features promoted automatically. Reuse shared templates; explicit share never automatically starts local render. Align merged NEXT_HORIZON_COLLECTORS_MOMENT proposal: one nonblocking foreground batch only, static on background/correction/restore/reduced motion; only attributable delta, no grant table, no duplicate replay, max 700 ms and five preview emblems, all results accessible immediately. No future/planned achievement. Separate any unapproved next-horizon feature.
- **Verify:** scripts/check.sh composeApp '*Motion*'; scripts/check.sh composeApp '*Wrapped*'; smoke E2E with 100→20 import, no delta, duplicate, background and accessibility.

### TV-520 - Implement bounded external-authoring domain operations without AI provider
**PLANNED** · High · M · P1 · Depends: TV-516 · Lanes: backend-motion/authoring, shared-domain/motion/authoring-contract
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** public-only capability/fact/draft validation service and fixtures.
- **Spec:** Replace embedded AI director with deterministic, provider-free operations for product owner: capabilities, approved fact query, bounded draft and validation, safe typed revisions, no LLM key or inference. TV-523 exposes authenticated MCP adapter, TV-529 file/paste stays independent.
- **Accept:** No personal data in editorial tools, no arbitrary code/network, injected source text inert, invalid facts and unapproved claims fail closed, no render or publish action, fake client only.
- **Verify:** scripts/check.sh backend '*Motion*'

### TV-521 - Add manual owner storyboard revision controls
**PLANNED** · Med · M · P1 · Depends: TV-517 · Lanes: compose-ui/motion/editor
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing editorial Studio and 7 locales.
- **Spec:** Compact reorder/remove/replace/edit approved components, bounded copy edits, localize, undo as new revision, strict field feedback and template fallback. No embedded prompt, paid AI, consent for nonexistent provider or generic chatbot. Owner-only editing; personal deterministic templates unchanged.
- **Accept:** Revision conflicts, stale approval, accessible keyboard and mobile layouts, no automatic export/publish, preview exact revision; external file/paste integration TV-529.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-522 - Add silent captions cover and share packaging
**PLANNED** · Med · S · P1 · Depends: TV-537, TV-515 · Lanes: compose-ui/motion/captions, shared-domain/motion/captions
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** caption/SRT, cover PNG, post caption and credit packaging.
- **Spec:** Silent MP4 only, no music/SFX/AAC/audio library/beat sync/voice. Use TV-537 text timing and existing renderer for accessible burned-in captions, optional SRT, cover, localized post caption/credits. Users add music in Instagram.
- **Accept:** No audio stream in validated output, locale timing bounds, caption legibility and safe areas, exact cover and credit attribution; never auto post.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-523 - Implement authenticated owner-only MCP adapter for external authoring
**PLANNED** · High · M · P1 · Depends: TV-520, TV-517 · Lanes: backend-motion/tool-adapter
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** versioned MCP transport/API, docs/api/MOTION_TOOLS.md.
- **Spec:** Approved direction: external ChatGPT via least-privilege delegated owner identity, public-only capabilities/facts/draft/validate/revise/status. No embedded provider or arbitrary private data. No autonomous render/publish; explicit device action. Fake client and transport security tests; production activation TV-548.
- **Accept:** Deny ordinary users, scopes/revocation/replay/CSRF/confused deputy, no secrets exposed, no claim auto-approval, no arbitrary URL/code, fail closed. File/paste always works without MCP.
- **Verify:** scripts/check.sh backend '*MotionTools*'

### TV-524 - Release contextual motion and external creation capabilities
**PLANNED** · High · M · P1 · Depends: TV-519, TV-522, TV-531 · Lanes: tests/motion-release, ops/motion
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** release flags and runbook.
- **Spec:** Release contextual personal videos and owner-only external file creator after local export qualification. MCP independently gated by TV-548; no paid AI or audio. Do not hold deterministic Wrapped on external connection.
- **Accept:** Exact redaction/revision, silent output, local-only artifact lifecycle, owner gating, no hosted video or autonomous publish; independent rollback and 7 locale/device verification.
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh backend '*Motion*'

### TV-525 - Design the external prompt-to-motion creator contract
**IMPLEMENTED** · High · S · Depends: TV-500
- **Touch:** docs/architecture/MOTION_CREATOR_CONTRACT.md, Motion Engine/product references, E8 roadmap and digest.
- **Spec:** Define a vector-first compositional authoring workflow that extends v1 and can be used from external AI without an internal provider or MCP.
- **Acceptance:** Reference fixture, typed composition, portable script import, canonical facts, source approval, shared rendering and creator release gate specified; no runtime claim.
- **Verify:** Inspect contract and dependency graph; UI TV-529.

### TV-526 - Define compositional MotionScript v2 and authoring pack
**PLANNED** · High · M · Depends: TV-525, TV-539 · Lanes: shared-domain/motion/schema
- **Touch:** shared/.../domain/motion/, docs/api/ motion schema and authoring examples.
- **Spec:** Implement additive typed scene graph and versioned 60 fps timing (preserve v1 30 fps semantics; TV-539 supplies profile contract), groups/layout, text spans, asset/fact slots, typed animation tracks and bounded keyframes per creator contract. Preserve strict v1 decoder and migrate only explicitly; lower to common frame model. Generate discoverable JSON Schema/capabilities and compact external AI prompt/example pack from actual supported types; never advertise unimplemented components.
- **Acceptance:** Canonical round-trip/hash, integer timing, semantic layout constraints, typed property validation, cumulative resource budgets, explicit diagnostics, deterministic seek, unknown version rejection, backwards-compatible v1 fixtures. Draft schema and runtime capability version distinguish implemented rendering. No arbitrary code, SVG, remote assets, expressions or private literals bypass.
- **Verify:** scripts/check.sh shared '*Motion*'; schema/examples conformance, malformed/oversized input, random seek; UI TV-529.

### TV-527 - Draw compositional vector scenes with the shared frame renderer
**PLANNED** · High · M · Depends: TV-526, TV-535 · Lanes: compose-ui/motion/vector, shared-domain/motion/frame
- **Parallelization:** Implement the compositional frame path against TV-535 fixtures; TV-529 integrates it into editor and local export.
- **Touch:** composeApp/.../motion/ composition/layout/drawing, shared frame compiler as needed.
- **Spec:** One frame evaluator and vector canvas path for live UI and local desktop rasterizer. Implement layout, text spans, clip/mask, shapes, transforms, layering, tracks, supported transitions and accessible reduced motion; reuse map, card and design tokens, no per-frame images or video fetch.
- **Acceptance:** Random-order seek parity, 9:16/4:5 reflow, stable safe zones, cached geometry/fonts, bounded draw cost, semantic transcript, no Wrapped PNG regression; registry explicitly reports supported nodes/tracks. Test local JVM parity before claiming export.
- **Verify:** scripts/check.sh composeApp '*Motion*'; scripts/check.sh composeApp '*Wrapped*'; platform preview and pinned JVM goldens; UI TV-529.

### TV-528 - Build reusable travel and editorial motion components
**PLANNED** · Med · M · Depends: TV-527, TV-505, TV-508, TV-509 · Lanes: compose-ui/motion/components
- **Touch:** composeApp/.../motion/components/, shared typed component contracts and pack examples.
- **Spec:** Add composable boarding pass, airline/airport card, phone/message bubbles, fictional payment-card silhouette, warnings/stamps, highlights, timeline, icon row, travel/collector/map/chart adapters and CTA; split into disjoint claim-safe leaf PRs if needed. Use approved local assets, semantic design tokens and source-backed facts.
- **Acceptance:** Build synthetic airline-awareness and geographic stories using JSON only, no fixture-specific Kotlin; timed row reveals, highlight spans, phone notifications, stamp overlay and shared background. Seven locales, format reflow, reduced motion and unknown asset fallback; fictional identities, no live contact URLs or real private fields. Registry/pack examples match runtime.
- **Verify:** scripts/check.sh composeApp '*Motion*'; schema fixture validation and frame goldens; UI TV-529.

### TV-529 - Import external MotionScript and preview live vectors
**PLANNED** · Med · M · P1 · Depends: TV-528, TV-521 · Lanes: compose-ui/motion/editor, backend-motion/editor
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner Studio, project validation/catalogue and authoring pack.
- **Spec:** Download supported pack, paste/import strict bounded .motion.json, dry-run, resolve approved public facts and reviewed drafts, play vector preview, revise and re-export script. Keep provider-free and independent of encoding; TV-549 connects local export after validation.
- **Accept:** New topic script from external ChatGPT with no code changes; owner-only, no arbitrary code/URLs/private data; immutable authorized revision, source approval, v1 compatibility, live playback on mobile and web; no paid provider or codec dependency.
- **Verify:** scripts/check.sh backend '*Motion*' && scripts/check.sh composeApp '*Motion*'

### TV-530 - Enable external tool-directed compositional creation
**PLANNED** · High · S · Depends: TV-529, TV-523 · Lanes: backend-motion/tool-adapter
- **Touch:** existing motion tool adapter, docs/api/MOTION_TOOLS.md.
- **Spec:** Expose v2 capabilities/pack, approved public fact query, claim draft, validate/import/preview/revise/status; reuse same role, limits and explicit export confirmation; MCP transport separately gated.
- **Acceptance:** Fake external client completes topic-to-draft with validated v2 script; cannot read private data from editorial context, approve its own claims, execute code, or render/publish autonomously; activation TV-548. Paste/file always usable independently.
- **Verify:** scripts/check.sh backend '*MotionTools*'; auth, capability mismatch, malformed input, idempotency and abuse fixtures; UI TV-529.

### TV-531 - Qualify owner prompt-to-vector-to-local-video creator workflow
**PLANNED** · High · M · P1 · Depends: TV-518, TV-549, TV-541 · Lanes: tests/motion-release
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** creator verification fixtures and device runbook.
- **Spec:** New topic authored externally from pack/public facts; import, review, live vector playback, Motion Doctor repair, confirmed desktop 4K/60 silent export. Initial mobile scope is vector playback; later personal Wrapped sharing TV-550–554 is independent. No provider, cloud worker, mobile encoder or optional browser/MCP dependency.
- **Accept:** 30/60s representative cases, 9:16/4:5, actual frame cadence and size, seven locales, seek, visibility, cancel, expiry, authorization, no raw history, no audio, export parity, preview on Android/iOS. Record measured results not unproven SLA.
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh backend '*Motion*'; device and desktop matrix

### TV-532 - Implement Motion Doctor deterministic preflight
**PLANNED** · High · M · Depends: TV-527, TV-536 · Lanes: shared-domain/motion/doctor, compose-ui/motion/doctor
- **Parallelization:** TV-536 owns static preflight; implement actual frame/layout checks here, covering versioned 60 fps profile where applicable.
- **Touch:** shared/.../domain/motion/doctor/, composeApp/.../motion/ layout/frame diagnostics, docs/api/MOTION_DOCTOR.md.
- **Spec:** Extend TV-536's versioned static rule registry with bounded full-frame preflight against TV-527's resolved frame/layout model. Test generic scene fixtures; TV-533 verifies the assembled component library and export gate. Check actual mandatory glyph/label visibility, safe areas, unintended occlusion, contrast where measurable, pacing, motion safety, capability and render complexity. Report stable codes, severity, field paths, scene/node IDs, frame ranges, coverage, measurements and safe repair suggestions; advisory heuristics never masquerade as proof.
- **Acceptance:** All mandatory output frames or proven equivalent interval checks, deterministic advisory sampling, cancellation and explicit incomplete coverage, cache keyed by manifest/profile/rules/assets/renderer versions. No OCR/encoding/LLM/network; no private text in exported diagnostics. Intentional overlap/entry clips legal, long locales and format variants, mid-animation collision, valid fixture false-positive checks, reduced motion and resource limits. Generate report schema/examples for authoring pack; no UI until TV-533.
- **Verify:** scripts/check.sh shared '*MotionDoctor*'; scripts/check.sh composeApp '*MotionDoctor*'; deterministic report/coverage and frame fixtures.

### TV-533 - Integrate Motion Doctor report and local export preflight
**PLANNED** · Med · M · P1 · Depends: TV-532, TV-529 · Lanes: compose-ui/motion/editor, shared-domain/motion/doctor
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** editorial Studio, local preflight and server manifest authority.
- **Spec:** Inline status, findings and seek, public-only copy/download report, external corrected script or typed patch with explicit apply/undo. Server validates facts/rights/auth; device checks exact output profile/revision via full local preflight. TV-549 wires actual desktop export. No server rendering or client PASS as server authority.
- **Accept:** Errors/incomplete mandatory coverage block export, acknowledge warnings for exact hash/profile; no stale results, no silent repair, private diagnostics protected; preview/repair independent of encoders.
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh backend '*Motion*'

## Legacy backlog disposition (TV-020..TV-109)

| Legacy IDs | Disposition | v2.0 Target / Note |
| :--- | :--- | :--- |
| `TV-020, 023..037, 039, 040, 043, 054..056, 066, 099..108` | Shipped on `main` | Archived (`V1..V38`). UK-airport gap (`TV-102`) fixed in `TV-203`; yearly non-flight country gap (`TV-103`) fixed in `TV-212`; `TV-040` extended in `TV-256`. |
| `TV-109` (Airport rarity v1) | Superseded (`FP-01, FP-02`) | Replaced by `TV-204, TV-220..222` (`150 km` hub cap + `+1` extremity + `VAULTED` historic + graduated states). |
| `TV-097, 098` (Offline manual flight & 40y IATA) | Extended | `TV-223` (dated IATA cutovers), `TV-250, 251` (`DATE_ONLY` & optional flight number), `TV-262` (conflict UI). |
| `TV-038, 041, 084` (CSV adapters & aviation depth) | Redesigned / Reframed | `TV-224, 225` (`AircraftRarity` fleet & connection risk; live FIDS/shower ops removed per `FP-05`), `TV-252, 253` (CSV/`.ics`). |
| `TV-044..048, 060, 082, 089, 095` (Places & Offline) | Redesigned | `TV-206, 207, TV-210..213, TV-230..236` (`#/explore` & World Sets), `TV-260..262` (zero-npm chunked offline store). |
| `TV-049..053, 083, 096` (Transport & naming) | Redesigned / Pruned | `TV-202` (soft-delete fix), `TV-254` (GPX & dwell stops); internal `road_trip_*` table rename (`TV-096`) dropped as zero-value churn. |
| `TV-057..059, 061..065, 067..081, 085..088, 090..094` | Redesigned (`E4..E7`) | `TV-240..245` (Trophies/Vault/Logbook), `TV-255..256` (Reveal/Inbox), `TV-263..264` (AI staging), `TV-270..276` (Wrapped/Privacy/Ops/Postponed Social). |

## Next Horizon collection, recall and export

### TV-373 - Open every Logbook memory and the places inside it
**PLANNED** · Med · S · P1 · Depends: TV-244, TV-235 · Lanes: compose-ui/logbook, file/app-route, file/life-logbook-panel, file/road-trip-detail
- **Source:** Lifecycle gap: revisiting memories · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** `timeline/LifeLogbookPanel` (`LogbookRow` is inert today), `FlightDetailSummary`, `RoadTripDetailPage`, existing App navigation callbacks (extract before editing `App.kt`), `LogbookEntryDto` only if a target ID is missing.
- **Spec:** Logbook rows open their record: FLIGHT → `AppRoute.FlightDetail(activityId)`, TRIP → `AppRoute.RoadTripDetail` (add `targetId` to `LogbookEntryDto` if the route needs the trip's own ID), VISIT → `AppRoute.EntityCard(geoEntityId)`. In flight detail the two airports, and in trip detail each stop city, open `AppRoute.EntityCard`. Back returns to the same Logbook item and year filter (stable lazy keys, saved scroll). Rows become buttons with a descriptive accessible label.
- **Accept:** Each kind opens the right record; deleted or foreign targets show the existing not-found state; back restores position after load-more; keyboard and screen reader operate rows; no extra request per row.
- **Verify:** `scripts/check.sh composeApp '*Logbook*'`, Trips smoke

### TV-376 - Open a shared link as a beautiful read-only card
**PLANNED** · Med · M · P1 · Depends: TV-271, TV-270 · Lanes: compose-ui/shared-link, file/app-route, file/collector-card-canvas
- **Source:** NH-19/24, OD-07 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** `AppRoute` (new `SharedSnapshot(token)` parsed from `#/s/<token>`), new `wrapped/SharedSnapshotPage.kt`, `wrapped/CollectorCardCanvas`, `settings/PrivacySettingsSection` and Wrapped share action (copy link), public `GET /api/v1/public/snapshots/{token}` (unchanged).
- **Spec:** Today a share link only yields JSON. Render `PublicRedactedSnapshotDto` (Wrapped or trophy summary) on web, without sign-in, as the same collector card the owner exported, plus "Collect your world" opening the normal start. Build the link as `<web origin>/#/s/<token>`: web uses the current origin; Android/iOS use a new `platformWebBaseUrl()` from existing build config and offer PNG share only when it is absent. Revoked, expired or invalid → one friendly unavailable state. The page never loads account data and sends no analytics; `sharePath` stays for API compatibility.
- **Accept:** Signed-out and signed-in (other account) viewers see only snapshot fields; revoke in Settings makes the page unavailable on reload; long locale strings, 200% text, narrow/wide, light/dark; the snapshot page needs no auth token.
- **Verify:** `scripts/check.sh composeApp '*Wrapped*'`, `scripts/check.sh backend '*Privacy*'`, share-link web smoke

### TV-333 - Animate one foreground collector moment
**PLANNED** · Med · S · P1 · Depends: TV-332 · Lanes: compose-ui/reveal-animation, file/world-reveal, file/collectible-emblems
- **Source:** NH-04, CS-D · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `imports/WorldRevealModal`, `CollectibleEmblems`, new expect/actual `ReducedMotion.kt`, `NEXT_HORIZON_COLLECTORS_MOMENT.md` timing table.
- **Spec:** Add the pinned reduced-motion reader. Decorate the already-visible TV-332 result with Compose transforms, up to five emblems and six stars, only for a fresh foreground result with discoveries. Static when reduced motion is on or unknown, stale, backgrounded or empty. Cancel on exit. No sound, loops, renderer dependency or award logic.
- **Accept:** Close and screen-reader summary available on frame one; ≤700 ms at any batch size; 1, 5, 100+ discoveries, rapid back/rotation/recomposition, reduced motion on each platform reader. Note Wasm frame observations in the status file; drop decoration if the budget is missed.
- **Verify:** `scripts/check.sh composeApp '*Reveal*'`, import smoke

### TV-334 - Explain a collected member from its source in Explore
**PLANNED** · High · M · P1 · Depends: TV-325, TV-327, TV-284 · Lanes: backend-footprint/evidence, compose-ui/explore, file/entity-card, file/user-footprint-repository
- **Source:** PI-08, NH-07, LW-17 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** `FootprintResult`, `CountryReasonsService`, `UserFootprintRepository.describeSources`, `CountryReasonLines`, `explore/{WorldSetCard,EntityDetailPage}`.
- **Spec:** Open an owner-scoped evidence sheet from a collected set member. Batch-resolve one sufficient reason per visible member with path/precision and a link to the existing flight, trip, visit or confirmed checklist. Completed sets show a paged receipt grouped by shared source; incomplete chains explicitly unavailable. Reuse this sheet downstream. No public receipt or exhaustive history fetch.
- **Accept:** Same visit in two sets opens same source, two independent visits retain alternate credit after delete, TV-238 confirmation opens parent checklist. Cross-account IDs fail closed. Verify duplicate/tied evidence and return to same item after editing. No per-member SQL/network calls.
- **Verify:** `scripts/check.sh backend '*Collection*'`, `scripts/check.sh composeApp '*Explore*'`, Explore smoke

### TV-335 - Find the last member of an almost-complete set
**PLANNED** · Med · S · P1 · Depends: TV-327 · Lanes: backend-places/set-read, compose-ui/explore, file/world-set-card
- **Source:** NH-07, LW-14, CS-B · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `CollectionService`, `CollectionController`, `explore/WorldSetCard`, `ExploreScreen`; TV-327 progress and member pages.
- **Spec:** In Explore show started, incomplete AVAILABLE system sets ordered by remaining count then collection ID, N−1 first. Group last missing members across those sets by canonical ID, ordered by number of sets it would finish then ID; return exact set count, up to three contributing set names and the entity link (`#/explore/<id>`). No watchlist storage, airport guesses or predicted reward.
- **Accept:** Two differently named sets missing the same member show one link with unchanged k/N. EMPTY, unstarted, complete, UNAVAILABLE and foreign private sets omitted. Newly confirmed and removed evidence moves the shelf; ties stable. One grouped query after projection; render only visible rows.
- **Verify:** `scripts/check.sh backend '*Collection*'`, `scripts/check.sh composeApp '*Explore*'`

### TV-336 - Browse uncollected members and overlapping sets on the entity card
**PLANNED** · Med · S · P1 · Depends: TV-327 · Lanes: backend-places/set-read, compose-ui/explore, file/entity-card
- **Source:** NH-12, LW-13/16/17 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `JdbcEntityDetailRepository`, `shared/api/EntityDetailModels.kt` (`EntitySetDto`), `explore/EntityDetailPage`, `WorldSetCard`.
- **Spec:** Add optional `collectionId` to entity set chips (joined from `collection.system_code`) and show k/N from one TV-327 progress call. A chip opens that set's member page with collected/missing filter: first 12 tiles plus remaining count, then paged list. Keep personal and system scopes distinct. No rarity filter (sight sets have no catalogued tiers) and no all-world percentage.
- **Accept:** One canonical member in two sets moves both and earns entity TP once; EMPTY set, stable paging, localized names, large-text tiles. Stale cache labelled; lists reload on return from a check-in.
- **Verify:** `scripts/check.sh backend '*EntityDetail*'`, `scripts/check.sh composeApp '*Explore*'`

### TV-337 - Evaluate a saved flight as a read-only conditional scenario
**PLANNED** · High · M · P1 · Depends: TV-330 · Lanes: backend-aviation/potential, file/flight-extras-controller, file/flight-api-models, file/user-footprint-repository
- **Source:** NH-08/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#forecast-boundary)
- **Touch:** new `aviation/application/FlightPotentialService.kt`, `FlightExtrasController`, `UserFootprintRepository`, shared `FootprintPolicy`, `CollectionProgressReader`, TV-330 inputs, `shared/api/FlightApiModels.kt`. UI TV-338.
- **Spec:** Add `GET /api/v1/flights/{id}/potential` for one own PLANNED segment using the pinned scenario function (accepting a list of plan IDs for TV-369). Response: plan ID/version, assumptions, signed country/airport ID transitions with state, affected set k/N, supported trophy tier changes. Unknown onward/stay yields separate TRANSIT and STAY variants; a recorded override yields one. Keep `FlightCountryImpactService.preview` unchanged; no create/rollback or staging row.
- **Accept:** TPE→ROR transit vs stay, airport already ground-only, independent country visit, actual diversion, mixed DATE_ONLY and timed onward, recorded override, onward that is another PLANNED leg, equal net count with different IDs, earlier landing lost. Non-PLANNED → 409, foreign ID → 404. Zero writes, bounded query count.
- **Verify:** `scripts/check.sh backend '*FlightPotential*'`, `scripts/check.sh shared '*Footprint*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-338 - Preview conditional unlocks in saved flight detail
**PLANNED** · Med · S · P1 · Depends: TV-337 · Lanes: compose-ui/flights, file/flight-detail, file/flight-api-client
- **Source:** NH-08/09, LW-29 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#forecast-boundary)
- **Touch:** `FlightDetailPage` (beside `FlightCountryStayCard`, replacing its PLANNED placeholder), new `FlightPotentialCard.kt`, `FlightApi`.
- **Spec:** On PLANNED detail show a nonblocking 'if flown' card: up to three rows (new country, airport upgrade, set progress, in that order) and a detail list; label TRANSIT/STAY variants, losses and set outlines. Hide on cancel; discard in-flight replies after edit/navigation; never optimistic. After completion the page reloads actual data (TV-339 adds the reveal). No clock-based completion.
- **Accept:** Saving succeeds when the preview fails; offline shows labelled stale or unavailable. Planned transit earns nothing. Keyboard and screen reader distinguish actual vs potential without color. No itinerary export.
- **Verify:** `scripts/check.sh composeApp '*Flight*'`, Flights smoke

### TV-375 - Wrap up any journey as its own Wrapped
**PLANNED** · Med · M · P1 · Depends: TV-285 · Lanes: shared-domain/wrapped, compose-ui/wrapped, file/wrapped-studio, file/wrapped-deck, file/life-logbook-panel
- **Source:** NH-17/24, LW-31 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** shared `wrapped/WrappedDeckBuilder` (period scope; keep < 48 KB), `wrapped/{WrappedInputLoader,WrappedStudioScreen}`, `timeline/LifeLogbookPanel`, `StepDateRangeField`.
- **Spec:** Generalize the deck's `year` scope to an inclusive local date range; year and lifetime decks stay byte-identical. Include a flight, trip or visit only when its whole recorded interval lies inside the range (dates contract); collectibles and sets without acquisition dates stay lifetime-only, as in year decks. Title "Your journey · <range>" / "Twoja podróż · <zakres>". Entry point: Logbook "Wrap up a journey" with `StepDateRangeField`; the Studio accepts a prefilled range (TV-339 links to it). Same Studio, redaction, PNG/ZIP export and share; no new deck kinds.
- **Accept:** A 3-flight weekend deck; a range splitting a MONTH-precision visit excludes it; empty range shows a factual empty state; ranges across New Year; one-day range; year deck unchanged for the same data; all locales.
- **Verify:** `scripts/check.sh shared '*Wrapped*'`, `scripts/check.sh composeApp '*Wrapped*'`, Wrapped smoke

### TV-339 - Reveal the actual result of explicitly completing a saved flight
**PLANNED** · Med · M · P1 · Depends: TV-332 · Lanes: backend-aviation/correction, compose-ui/flights, file/flight-detail, file/world-reveal, file/flight-correction-service
- **Source:** NH-03/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `FlightCorrectionService.correct`, `FlightCorrectionController` PATCH, `FlightDetailPage`, `WorldRevealModal`.
- **Spec:** With `?view=result`, the PATCH returns its current body plus the TV-331 result when it moves a PLANNED/UNCONFIRMED flight to COMPLETED, or to DIVERTED with an actual destination; expectedVersion and timeline validation unchanged. Corrections of already completed flights return attribution with zero discoveries. Detail shows TV-332's reveal and drops any preview. TV-397 adds the optional journey Wrapped action independently.
- **Accept:** Real ROR transit shows the airport only; different actual landing, intervening visit, stale version/retry, cancellation and remove/restore reconcile. Departure alone never adds a country. One announcement per transition.
- **Verify:** `scripts/check.sh backend '*Correction*'`, `scripts/check.sh composeApp '*Reveal*'`, Flights smoke

### TV-340 - Group airport contacts outside the personal country collection
**PLANNED** · High · M · P1 · Depends: TV-325 · Lanes: backend-footprint/airport-contact
- **Source:** PI-04, AW-01/02/04/10 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** `JdbcCountryFlightLandings`, `CountryCatalogService`, `CountryReasonsService`, countries controller, `shared/api` country models. UI TV-341.
- **Spec:** Add a paged Countries read of countries (under the user's saved counting options) with eligible endpoint contacts but not collected. Per country and airport count distinct (segment, role) contacts by role (DEPARTURE, TRANSIT landing, uncounted stay), earliest/latest local date and up to three flight links. Unresolved airport → separate unresolved group. Never infer a stop, visit, home or layover duration.
- **Accept:** Seed each `almost-world-fixtures.json` case as flight rows and assert the read. Four DOH transits count four; departure-only has zero landings; a diversion counts at its actual endpoint only; a counted stay or independent visit removes the country. Counting-option change, last-source delete, foreign IDs, 3k-history query budget.
- **Verify:** `scripts/check.sh backend '*Country*'`, `scripts/check.sh backend '*Footprint*'`

### TV-341 - Explain airport-only contact in the Countries shelf
**PLANNED** · Med · M · P1 · Depends: TV-340 · Lanes: compose-ui/explore, file/entity-card
- **Source:** AW-01/02/03/04/10, PI-04 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** `ExploreScreen`, `CountryReasonLines`, `map/CountryMapPicker`, existing flight detail navigation.
- **Spec:** Show factual airport-only tiles in Explore/Countries with counts and explanation on tap. Offer a session-only hatched map layer (off by default, not persisted) for exactly the loaded IDs, with legend and accessible paged list (label partial coverage). Actual fill untouched. Link to the flight's existing stay override; no new override path or second country counter.
- **Accept:** Departure-only, unresolved, mixed roles and territories too small to draw remain understandable in the list. Empty hides the shelf; stale header and errors never show zero. Toggling the layer changes no counts or preferences. Screen reader distinguishes airport vs country; back restores position.
- **Verify:** `scripts/check.sh composeApp '*Country*'`, Countries smoke

### TV-346 - Make the Record Book distinguish site metadata from personal records
**PLANNED** · High · M · P1 · Depends: TV-280, TV-238 · Lanes: compose-ui/cabinet, file/record-book
- **Source:** NH-20, LW-02/27 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** shared `records/PersonalRecordsCalculator` (`RecordSite`, `Extreme`, `RecordEntry`), `achievements/PersonalRecordsGrid.buildPersonalRecords`, `AttractionAchievementChecklist` data.
- **Spec:** Today `RecordSite.elevationMeters` (catalogue pin) feeds `Extreme.HIGHEST`. Label pin-based extremes as catalogue facts of a collected entity. Add a personal highest/new `LOWEST` only from active TV-238 `observedElevationMeters`. Add an optional source link to `RecordEntry`, and show tied winners with their count. Keep estimated great-circle vs GPS vs stop-distance methods. Never infer altitude from a check-in or overflight.
- **Accept:** Deterministic tie display; missing height/coordinate and partial cache never become zero. Mountain viewpoint vs recorded elevation, diverted flight actual endpoint, undo feat, independent source. Extend existing cards; no new rank.
- **Verify:** `scripts/check.sh shared '*PersonalRecords*'`, `scripts/check.sh composeApp '*PersonalRecords*'`

### TV-347 - Recognize recorded flights through a historic commercial airport
**PLANNED** · High · S · P1 · Depends: TV-325, TV-223 · Lanes: backend-airports/historic, compose-ui/airports
- **Source:** NH-15/16, PI-06 airport slice · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** airports controller/service, `catalogue/airport-historic-vault.tsv` (read only: `ident`, `closed_on`, `source`), `AirportExplorerPanel`.
- **Spec:** In Flights show a private Lost to Time shelf: eligible flown endpoints (stored geo IDs already resolved by date at import) whose airport is CLOSED with a vault row. A contact counts as pre-closure when its local date (departure for DEPARTURE, actual landing for ARRIVAL) is before `closed_on`; otherwise show only the existing vaulted status. Link each to its flight. No new tier, TP, museum/aircraft inference or denominator change.
- **Accept:** A 1997 HKG flight stored on Kai Tak shows; a modern HKG flight (Chek Lap Kok) and a ground-only visit do not. Closure day itself, last flight deleted/restored, missing `closed_on`. One bounded read.
- **Verify:** `scripts/check.sh backend '*Airport*'`, `scripts/check.sh composeApp`

### TV-348 - Validate the proposed country-seal edition without publishing it
**PLANNED** · High · M · P1 · Depends: TV-231 · Lanes: backend-places/seal-catalogue
- **Source:** NH-11, CS-A · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `docs/product/country-seals-proposal.json` (en/pl labels), `NEXT_HORIZON_COUNTRY_SEALS_VOICE.md` (other five locales, joined by slug), `catalogue/iso-territories.json`, `catalogue/sets/microstates.json`, `catalogue/achievements.json`; new test-only validator; output `docs/product/country-seals-resolution.tsv`.
- **Spec:** A deterministic backend test resolves all 45 slugs: ISO3 → canonical territorial unit, source, edition, seven labels, equality with shipped sets and overlap with achievement families. It writes the reviewed TSV (slug, member ISO3, canonical ID, status, exception) for the TV-349 owner decision. Proposal data never enters runtime.
- **Accept:** Fail on missing/ambiguous ISO mapping, duplicate slug, missing source or label. Report explicitly: the five world seals (shared-island states in Island Nations, VAT in Landlocked World, Factbook disagreements), VAT, `nordics` vs `scandinavia`, `europe_microstates` vs TV-231's 16 microstates, ASEAN `TLS` and Mercosur membership lacking dates. No system set, art, points or user rows change.
- **Verify:** `scripts/check.sh backend '*CountrySeal*'`

### TV-352 - Review existing discovery prompts in their travel context
**PLANNED** · Med · S · P1 · Depends: TV-279, TV-289 · Lanes: compose-ui/discovery, file/discovery-prompt
- **Source:** NH-23, AW-07/08/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** `DiscoveryPromptsSection`, `DiscoveryPromptLogic`, `RoadTripGpxImportPanel`, `FlightQualityInboxCard`.
- **Spec:** Link existing unresolved prompts from owning flight/trip and GPX candidate detail where an exact source ID exists. Reuse the producer’s reason and action. Keep date-only/borderline layover, GPX dwell and near-destination sight distinct. Prioritize actionable unresolved first, stable ID ties; honour dismiss/reopen and independent collected evidence. No new proximity scan, mandatory stop or inferred path.
- **Accept:** Counted 6–12h stay remains counted until explicit override. GPX suggestion cannot create a visit on render; show distance only when producer supplies it. Open-jaw uses TV-289, explicit side/date confirmation for sights, no bulk action; dismissed stale results do not reappear after reload.
- **Verify:** `scripts/check.sh composeApp '*DiscoveryPrompt*'`, `scripts/check.sh backend '*Discovery*'`

### TV-353 - Browse possible memories from one confirmed destination
**PLANNED** · Med · S · P1 · Depends: TV-336, TV-235 · Lanes: backend-places/set-read, compose-ui/explore, file/entity-card
- **Source:** PI-10, NH-23 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** entities controller, `JdbcEntityDetailRepository`, `EntityDetailPage`, existing entity-card check-in (`HumanCheckInSheet`).
- **Spec:** Add a user-invoked Memory Hunt on the card of a collected country or OD-11 city: page uncollected attractions that are active members of any system set and descend from it through indexed relationships (city: `WITHIN_CITY_BOUNDARY` only), ordered by best `sight_catalog_entry.rank` then ID; limit default 30, max 100. Tap opens the existing check-in with date and side chosen by the user; skip is session-only. No staging, likelihood, automatic date or airport-only context.
- **Accept:** Nearby, unvisited, same-label foreign and out-of-lens places never become visits; skip/reload inert; one confirmation updates sets once. Non-curated city is not offered. Per-user access.
- **Verify:** `scripts/check.sh backend '*EntityDetail*'`, `scripts/check.sh composeApp '*Explore*'`

### TV-358 - Show a selected airport’s frequent direct connections
**PLANNED** · Med · S · P1 · Depends: TV-325 · Lanes: backend-airports/connections, compose-ui/airports, file/flight-detail
- **Source:** LW-07/08 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** `AirportExplorerPanel`, `JdbcFlightTimelineRepository`, `FlightDetailPage`, existing endpoint/role contract TV-325.
- **Spec:** For one selected canonical airport, group eligible own actual segments by other endpoint and direction, rank by frequency then ID. Show five neighbors plus remaining distinct count, drill into paged matching flights. Resolve historical codes at travel date. Schematic list works offline from a complete scoped cached read. No tracker, routing or inferred home.
- **Accept:** Inbound and outbound counts separate, duplicate import/actual diversion/cancel/delete handled, rare unknown endpoint labelled or excluded. Assert one grouped query per selection, no airport catalogue scan, screen reader list matches visual ranks.
- **Verify:** `scripts/check.sh backend '*Airport*'`, `scripts/check.sh composeApp '*Airport*'`

### TV-361 - Count your countries by another list
**PLANNED** · Med · S · P1 · Depends: TV-212 · Lanes: compose-ui/country-lens, file/countries-shelf
- **Source:** PI-02 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `CountryDefinitionSection`, `CountryInfoCard`, `countries/CountryCategorySelection`, shared `CountryItemDto.counts`.
- **Spec:** Client-side over the already loaded country catalogue: apply `CountryItemDto.counts` for the saved and one alternative category selection; show both denominators, both visited counts and the IDs counted on only one side, grouped by category code and replacement. Read only: no preference, achievement or TP change and no extra request. No new sovereignty mapping.
- **Accept:** UK vs constituents, ISO-expanded replacements, integral overseas and Western Sahara follow the existing flags. Same count with different IDs still lists differences. An incomplete/offline catalogue shows unavailable. Zero preference writes.
- **Verify:** `scripts/check.sh composeApp '*Country*'`

### TV-362 - Stage a pasted airport route without AI
**PLANNED** · Med · S · P1 · Depends: TV-328 · Lanes: compose-ui/imports, file/flight-import-panel
- **Source:** FS-04, NH-01 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** new `imports/RouteChainPaste.kt`, `imports/FlightImportHubScreen`, `StepDateField`, existing CSV preview call; Tripventory CSV schema in `docs/api/CSV_FLIGHT_IMPORT.md`.
- **Spec:** Client-side: recognize only 3-letter IATA tokens separated by `-`, `–`, `→` or `>` into legs; show editable rows with one tap date picker per leg (DATE_ONLY). Serialize reviewed complete rows as Tripventory-schema CSV text and send it through the existing preview, so dated code resolution, duplicates, overlap and commit stay server-side. No retained free text, AI, inferred return/time/airline or identity bypass. Country-name paste deferred.
- **Accept:** KRK→WAW→TPE yields two rows each needing its own date. Unknown or reused codes surface the preview's unresolved row, never a nearest city. Prose offers manual capture; empty/duplicate/retry add no flights; existing row limits apply.
- **Verify:** `scripts/check.sh composeApp '*Import*'`

### TV-364 - Connect existing UNESCO trophies to actual World Heritage membership
**PLANNED** · High · S · P1 · Depends: TV-330 · Lanes: backend-achievements/scoring, file/achievement-evaluator, file/achievement-service
- **Source:** NH-05/07/11, remaining TV-292 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `AchievementConfiguration` (`SightAchievementMembership`), `catalogue/achievements.json` family `UNESCO_SITES`, collection `WORLD_UNESCO`.
- **Spec:** Resolve family `UNESCO_SITES` from active `WORLD_UNESCO` members exactly as `WORLD_ICONS_250` is resolved today, through TV-327 and TV-330 inputs; resolved only when the collection is AVAILABLE. Keep published count thresholds even though the manifest `total` (1,200) differs from the live member count; no new family, entity tier or name matching.
- **Accept:** Inactive, serial and cross-listed property IDs count once; TV-238 confirmation credit follows the parent. EMPTY vs UNAVAILABLE explicit. Cabinet, evidence and import result agree after undo. Bounded plan for ~1,300 members.
- **Verify:** `scripts/check.sh backend '*Achievement*'`, `scripts/check.sh backend '*Unesco*'`

### TV-344 - Show exact-date anniversaries and calendar echoes
**PLANNED** · Med · S · P1 · Depends: TV-325 · Lanes: backend-logbook, compose-ui/logbook, file/life-logbook-panel
- **Source:** NH-22, PI-03, LW-21 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** `timeline/application/LogbookService`, `LogbookController`, `shared/api/LogbookApiModels`, `timeline/{LogbookApi,LifeLogbookPanel}`.
- **Spec:** "On This Day" / "Tego dnia": a private read taking the device's local date returns up to three prior-year events on that month/day, newest year first, plus a paged list by (year, ID). Exact-day sources only: flight local departure day (actual else scheduled), visits with `EXACT_DAY` precision, trips with `starts_on`. Also return "echoes": an earlier independent visit to the same canonical place or flight through the same airport on the same month/day. Label "N years ago"; never elapsed days. Shown at the top of Logbook and consumed by TV-374. No airframe matching, spatial twin or push.
- **Accept:** Feb 29 only on Feb 29; near-midnight events use their local date; MONTH/YEAR visits and undated trips never match; deleted/duplicate events and same-label different places do not echo; empty hides the section. One indexed query, no pairwise scan.
- **Verify:** `scripts/check.sh backend '*Logbook*'`, `scripts/check.sh composeApp '*Logbook*'`

### TV-351 - Give every traveler a Worldmark that grows with each journey
**PLANNED** · Med · M · P1 · Depends: TV-285 · Lanes: shared-domain/wrapped, compose-ui/wrapped, file/wrapped-deck, file/wrapped-studio, file/dashboard-overview, file/collector-card-canvas
- **Source:** NH-19/24, LW-31/35 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** shared `wrapped/WrappedDeckBuilder` (keep < 48 KB), new `wrapped/AtlasRings.kt` (geometry), `wrapped/{WrappedLayout,CollectorCardCanvas,WrappedStudioScreen}`, `DashboardOverviewPanel` header, `PrivacySnapshotCodec`.
- **Spec:** The Worldmark ("Podróżniczy podpis") is a deterministic emblem of concentric rings in fixed order (countries, airports, places, sets completed, aircraft types). Each ring's filled arc is the collected share of that domain's existing denominator, capped at 100%, colored from `RarityStyle` by the user's rarest item in that domain; unknown denominators draw an outlined ring. Show it small on the Overview header (tap opens Studio) and add two static templates: Worldmark and Atlas Cover (three labelled totals and the lens). Same 4:5/9:16 PNG export, redaction before canvas or clipboard, optional display name in session only. Inputs never go to the public snapshot endpoint.
- **Accept:** Same counts give identical geometry; one new country visibly changes the countries ring; zero vs unknown distinct; no identity claim, dates, coordinates, IDs or registrations in template or filename; long locale/large text; preview matches export; light/dark.
- **Verify:** `scripts/check.sh shared '*Wrapped*'`, `scripts/check.sh composeApp '*Wrapped*'`, Wrapped smoke

### TV-377 - Make every destination's empty, loading, error and offline states consistent
**PLANNED** · Med · M · P1 · Depends: TV-328, TV-332, TV-400, TV-401, TV-402, TV-403, TV-404 · Lanes: tests/screen-states
- **Parallelization:** TV-391 owns primitives; TV-400–404 own the independent destination migrations. This ticket is the final cross-destination verification gate.
- **Source:** Product readiness · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** new `e2eTest/.../ScreenStatesWebE2ETest.kt`; shared regression fixtures. Screen migration belongs to TV-400–404.
- **Spec:** Cross-destination integration and accessibility gate for TV-391 primitives and TV-400–404 migrations. Check every destination after onboarding/reveal integration, correct only genuine integration defects in owning lanes through focused follow-up tickets. No new UI or data behavior.
- **Accept:** For an empty account and a failing API, each listed screen shows the right state with a working action; no screen shows zero while loading or after an error; keyboard focus lands on retry/action; all locales and 200% text.
- **Verify:** `scripts/check.sh composeApp`, `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-349 - Publish country seals in Explore and award their points
**PLANNED** · High · M · P1 · Depends: TV-330, TV-348 · Lanes: backend-places/seal-catalogue, backend-achievements/scoring, file/achievement-evaluator, file/world-set-card, compose-ui/explore, file/collectible-emblems
- **Source:** NH-11, CS-A/B/C/D · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses) · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** `WorldSetCatalogLoader`, system set sync, `catalogue/achievements.json` (new `country_seals` family), `AchievementEvaluator`, `WorldSetCard`, `CollectibleEmblems`, seven locales.
- **Spec:** Publish every TV-348 row with status OK as an immutable SYSTEM_SET edition with resource keys in seven locales. Withhold rows with an exception until a later reviewed edition. Each completed seal is a one-shot award (family `country_seals`, key = slug). Its tier follows the member count: ≤4 COMMON, 5–9 UNCOMMON, 10–19 RARE, 20–34 EPIC, ≥35 LEGENDARY. It pays that tier's OD-05 trophy bonus. Overlapping groups each award once; entity TP is unchanged. Reuse the existing set detail and compact adaptive grid. TV-405 owns confirmed-change transition integration; no fabricated reveal keys before that ticket. Withdrawal unpublishes and revokes, and never edits recorded facts. Stage data separately from UI if the emblem review is large.
- **Accept:** 4/5 stays partial on transit. Independent visits across years complete the edition, and personal lens toggles do not affect it. Nordic/Scandinavian both award, and replacement mapping is correct. Deleting the last member's evidence revokes the seal and its TP; restore is quiet. Every published slug, locale and emblem at 32dp/200% font; TP totals match the tier table.
- **Verify:** `scripts/check.sh backend '*WorldSet*'`, `scripts/check.sh backend '*Achievement*'`, `scripts/check.sh composeApp '*Explore*'`, Explore smoke

### TV-342 - Show airport contact on a missing country-set member
**PLANNED** · Med · S · P1 · Depends: TV-340, TV-349, TV-335 · Lanes: backend-places/set-read, compose-ui/explore, file/world-set-card
- **Source:** AW-05/11, LW-14 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** TV-327 member pages, TV-340 contact read, `WorldSetCard`, Explore member detail.
- **Spec:** Country members exist in system sets only from TV-349. Intersect the current page of missing TERRITORIAL_UNIT members with TV-340 contacts mapped through the set's fixed unit mapping, not personal display options. Annotate missing tiles (including the last one) and route to the TV-341 explanation.
- **Accept:** Fixture 4/5 + airport contact remains 4/5 with factual context, never complete. Unmapped units suppress the hint; an independently collected member leaves the missing list. No query per tile.
- **Verify:** `scripts/check.sh backend '*Collection*'`, `scripts/check.sh composeApp '*Explore*'`

### TV-363 - Open the Cabinet of Curiosities with flight and time feats
**PLANNED** · High · M · P1 · Depends: TV-332, TV-334, TV-390 · Lanes: shared-domain/curiosities, backend-achievements/scoring, file/achievement-evaluator, file/achievements-screen, compose-ui/cabinet
- **Parallelization:** TV-390 owns JourneyFacts models/loader; consume them, do not implement a second loader.
- **Source:** NH-05/06 · [Manifest](../product/curiosities.json) · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** move `docs/product/curiosities.json` to `catalogue/curiosities.json` and repoint every docs link to it, new shared `curiosities/{CuriosityKinds,CuriosityEvaluator}.kt`, `AchievementEvaluator`, `AchievementsScreen`, TV-331 award keys, seven locales (`curiosity.<id>.{name,hint}`).
- **Spec:** Consume TV-390's pinned `JourneyFacts` loader and build one evaluator that runs manifest entries by `kind`. Implement the kinds TRANSITION, FLIGHT, FLIGHT_SUM, FLIGHT_COUNT, ALPHABET and YEARS_AGO exactly as the manifest defines them, which activates the 40 entries whose `ticket` is TV-363; entries of other kinds stay hidden. A new "Cabinet of Curiosities" shelf groups entries by chapter in manifest order. Locked entries show a dark specimen tile with "?" and the hint. Unlocked entries show a lit tile with the name, tier colour (existing `RarityStyle`), rule summary, the date of the first qualifying evidence at its known precision, and 1–3 evidence links (TV-334). Awards are one-shot (family `curiosity`, key = id) and pay the OD-05 trophy bonus of the tier. Absent idents/types make an entry UNAVAILABLE (hidden).
- **Accept:** One fixture per entry on and either side of each boundary (23:00/04:59, 50/12,000/15,000 km, both date-line directions, New Year midnight in the departure zone, Friday 13th in local time, offset shift 10 h, the 100-hour sum, a missing letter, a code reused after closure, 365 days before closure/after opening). DATE_ONLY never satisfies a timed filter; planned, cancelled and deleted flights never unlock; deleting evidence revokes, restore is quiet; one reveal per operation. `JourneyFacts` stays within the query budget for 10,000 flights.
- **Verify:** `scripts/check.sh shared '*Curiosit*'`, `scripts/check.sh backend '*Achievement*'`, `scripts/check.sh backend '*QueryBudget*'`, `scripts/check.sh composeApp '*Achievement*'`

### TV-380 - Add Curiosities for continents, calendars, returns and elevation
**PLANNED** · High · M · P1 · Depends: TV-363, TV-395 · Lanes: shared-domain/curiosities, backend-places/continents
- **Parallelization:** TV-395 owns continent catalogue; this ticket adds CuriosityKinds and integration only.
- **Source:** NH-05/06 · [Manifest](../product/curiosities.json)
- **Touch:** `CuriosityKinds`, `JourneyFactsLoader` (dated country presence), seven locales.
- **Spec:** Consume TV-395's cited UN M49 continent/subregion catalogue. Implement the kinds PRESENCE_ON_CALENDAR, PRESENCE_ON_DATE, CONTINENTS, ALL_OF, REVISIT and ELEVATION, activating the 20 TV-380 entries. Country presence = TV-325 counted countries; same-date and same-year rules use only presence with a known local date (DATE_ONLY counts; month or year precision does not).
- **Accept:** Every ISO-249 code maps once. Transit-only countries never count. Fixtures: 2/3/6/7 continents, a year boundary, 29 February, 25 December at 23.4°S vs 23.5°S, a same-day crossing through a qualifying stay, 9- vs 10-year gap, Vatican and Rome on one date, −99/−100 m, a catalogue peak never counting, an attraction slug missing from the catalogue (entry hidden).
- **Verify:** `scripts/check.sh shared '*Curiosit*'`, `scripts/check.sh backend '*Achievement*'`

### TV-383 - Compute Marginalia: surprising facts from your flights
**PLANNED** · Med · M · P1 · Depends: TV-390 · Lanes: shared-domain/marginalia
- **Parallelization:** Pure Marginalia depends on shared facts, not the Cabinet UI or curiosity scoring.
- **Source:** NH-20/21, LW-01..36 · [Manifest](../product/marginalia.json) · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** move `docs/product/marginalia.json` to `catalogue/marginalia.json` (repoint docs links), new shared `marginalia/{MarginaliaEngine,MarginaliaFacts}.kt`, catalogue value readers for aircraft production and airport passengers, seven locales (`marginalia.<id>`).
- **Spec:** Implement the pinned `MarginaliaEngine` for the 23 facts whose `ticket` is TV-383, exactly as their `metric` and `showWhen` say. Each result carries the fact id, typed values for the template, a stable "surprise" rank (manifest order within the group, then larger ratio to its threshold first) and 1–3 evidence links. Formatting uses the user's locale and existing distance unit setting. No UI here beyond tests; consumers are TV-374, TV-385, TV-388 and TV-389.
- **Accept:** One fixture per fact at, below and above its threshold; timed-only facts ignore DATE_ONLY flights and say so in evidence; zero flights returns nothing; 10,000 flights in under 150 ms on the JVM test runner; every template renders in seven locales without missing placeholders.
- **Verify:** `scripts/check.sh shared '*Marginalia*'`

### TV-386 - Draw your Mappa Mundi: the world resized by your travels
**PLANNED** · High · M · P1 · Depends: TV-390, TV-393, TV-395 · Lanes: compose-ui/mappa-mundi, shared-domain/mappa-mundi, file/app-route, file/dashboard-overview
- **Parallelization:** Reuse TV-393 layout algorithm and TV-395 continent mapping; no curiosity award dependency.
- **Source:** NH-12/19, LW-05 · [Voice](../product/NEXT_HORIZON_VOICE.md#tripventory-lexicon)
- **Touch:** new route `#/mappa-mundi` (`AppRoute`, move any touched `App.kt` block out first), new `mappamundi/{MappaMundiScreen,MappaMundiCanvas}.kt`, `composeResources/files/map/world_territories.bin` (read only, for centroids), Overview atlas tile action "See your Mappa Mundi", seven locales.
- **Spec:** Like a medieval mappa mundi, the world is drawn by what mattered to you, not by geography. Each counted country is a circle at its projected centroid (Equal Earth, centroid of its largest polygon). Its area is proportional to the chosen measure: **Visits** (default; distinct dated presence episodes), **Days** (known presence days; offered only when at least 70% of episodes have a known length) or **Discoveries** (distinct airports, cities and places collected there). Use TV-393's deterministic circle relaxation. Fill by continent palette (TV-395, 3:1 contrast in both themes); ring by the country's rarity tier (`RarityStyle`). Names appear inside circles large enough for them, otherwise on tap. Unvisited countries are faint 2 dp dots at their true position, hidden with one toggle. On open, the true map morphs into the redrawn one in 900 ms; with reduced motion it appears directly. Tapping a circle opens its EntityCard with the measure value ("9 visits since 2004"). Caption: "The world, drawn by your travels."
- **Accept:** Same data gives identical geometry (golden test); 0, 1, 2, 60 and 249 countries; one dominant country does not push others off-canvas (layout scales to fit); Days hidden below 70% coverage; TalkBack/VoiceOver label "Italy, 9 visits, Rare"; 60 fps pan/zoom on the web smoke; no network beyond the existing footprint read.
- **Verify:** `scripts/check.sh shared '*MappaMundi*'`, `scripts/check.sh composeApp '*MappaMundi*'`, Overview smoke

### TV-360 - Reveal your traveller Traits and engrave the top two in your Worldmark
**PLANNED** · High · M · P1 · Depends: TV-351, TV-363 · Lanes: shared-domain/travel-dna, compose-ui/cabinet, file/wrapped-deck
- **Parallelization:** Use the shared facts from TV-390.
- **Source:** NH-13/14/19 · [Rules](../product/NEXT_HORIZON_TRAVEL_DNA.md) · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** move `docs/product/travel-dna-proposal.json` to `catalogue/travel-dna.json` (dna-v1.0), new shared `dna/TravelDnaEvaluator.kt`, `JourneyFacts`, `achievements/AchievementsScreen` (new "Traits" / "Cechy" section), `wrapped/AtlasRings.kt` (centre glyphs), seven locales.
- **Spec:** Implement the evaluator described in the rules document (bands, coverage, nested specialists, at most two headline axes) over `JourneyFacts` and existing airport/fleet statistics. Ship the labels whose `ticket` is TV-360; the others stay hidden until TV-382/379. Pure Kotlin integer counts; UNKNOWN is separate from not matched. Each Trait shows its icon, band (Supported or Strong), count, base and 1–3 evidence links (TV-334). The two headline Traits are engraved in the Worldmark centre as their icons with names beneath (TV-351 emblem); with none, the centre stays the plain globe. Private to the user, no TP; the Worldmark export shows Traits only when the user keeps the existing "Numbers only" toggle off.
- **Accept:** The 30 existing fixtures plus one supported/strong/unknown fixture per new label; 1/1 sparse vs substantial; 10 known of 100 flights; ties; overflow. A correction recomputes Traits and the Worldmark centre. No extra airport reads per label.
- **Verify:** `scripts/check.sh shared '*Dna*'`, `scripts/check.sh composeApp '*Achievement*'`, `scripts/check.sh composeApp '*Wrapped*'`

### TV-382 - Add Travel DNA labels for places, stays and years
**PLANNED** · Med · M · P1 · Depends: TV-360, TV-380 · Lanes: shared-domain/travel-dna, compose-ui/cabinet
- **Source:** NH-13/14 · [Rules](../product/NEXT_HORIZON_TRAVEL_DNA.md)
- **Touch:** `catalogue/travel-dna.json`, `TravelDnaEvaluator`, `JourneyFacts` (dated presence, stays, road trips), seven locales.
- **Spec:** Ship the labels whose `ticket` is TV-382 using existing sets (capitals, World Icons, microstates, high altitude, border crossings), country rarity, presence latitude, stay lengths and known years. Same evaluator, privacy and evidence as TV-360.
- **Accept:** One supported/strong/unknown fixture per label; sets with unknown membership stay UNKNOWN; stays without a known end are excluded from the base.
- **Verify:** `scripts/check.sh shared '*Dna*'`

### TV-384 - Add Marginalia about places, people and the centre of your world
**PLANNED** · Med · M · P1 · Depends: TV-383, TV-380 · Lanes: shared-domain/marginalia, backend-places/marginalia
- **Source:** NH-20/21 · [Manifest](../product/marginalia.json)
- **Touch:** `MarginaliaEngine`, readers for `country-population.properties` and `tourist-arrivals.properties`, new `geography/infrastructure/jdbc/NearestNamedPlaceQuery.kt` (one indexed KNN over capitals, Top Cities 250 and airports), seven locales.
- **Spec:** Implement the 13 TV-384 facts. Centre of your world: unit-vector mean of distinct presence points (each canonical entity once), shown only when the mean vector length is at least 0.05; name the nearest named place with distance and an 8-point compass direction. Population and visitor facts use only counted UN-193 countries with a known value.
- **Accept:** Antipodal pair (degenerate mean hidden), all points in one city, missing population values excluded from both numerator and world sum, a Christmas presence at 23.4°S vs 23.5°S; the KNN query uses its index (EXPLAIN in test) and runs once per evaluation.
- **Verify:** `scripts/check.sh shared '*Marginalia*'`, `scripts/check.sh backend '*NearestNamedPlace*'`

### TV-385 - Show Marginalia beside your records and share any of them
**PLANNED** · Low · S · P1 · Depends: TV-383, TV-270 · Lanes: compose-ui/records, file/record-book, file/wrapped-deck
- **Source:** NH-20/21/24 · [Manifest](../product/marginalia.json)
- **Touch:** records screen (`records.*`), new `records/MarginaliaShelf.kt`, `wrapped/WrappedLayout` (one new single-fact card), seven locales.
- **Spec:** Rename the screen "Records & Marginalia" / "Rekordy i Na marginesie". Below the existing records, list every shown fact as a margin note: large number or phrase first, sentence below, an evidence link. Each note has "Share" that renders one 4:5 or 9:16 card through the existing Wrapped renderer: the fact in large type, a small Worldmark-style corner mark, no dates or IDs unless the user keeps them (existing privacy toggles).
- **Accept:** Empty state when no fact qualifies; long German strings at 200% font; share preview equals export; no network call to share.
- **Verify:** `scripts/check.sh composeApp '*Marginalia*'`, `scripts/check.sh composeApp '*Wrapped*'`, Achievements smoke

### TV-374 - Leave one margin note on Overview each day
**PLANNED** · Med · M · P1 · Depends: TV-335, TV-337, TV-340, TV-344, TV-347, TV-383, TV-396 · Lanes: compose-ui/margin-note
- **Parallelization:** TV-396 owns the card, provider contract and bounded selector. Wire real providers here; missing optional TV-384/388/373 sources remain absent until implemented, not fabricated.
- **Source:** NH-07/09/15/20/22, AW-01, LW-25/26, FS-09 · [Marginalia](../product/marginalia.json) · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** real provider adapters under `overview/marginnote/`, existing feature APIs and MarginaliaEngine. Reuse TV-396 card and selector.
- **Spec:** One card "Margin note" / "Na marginesie" below the atlas: one sentence in large type, its evidence line and one action into the owning screen. Candidates in order: On This Day if it matches today (TV-344); the conditional scenario headline for the soonest own PLANNED flight within 60 days (TV-337); then a pool rotated by local day-of-year over every available flight Marginalia fact (TV-383) interleaved with Within Reach top set (TV-335), one airport-only country (TV-340), one pre-closure historic airport (TV-347); TV-406 adds the remaining producers (TV-384, TV-388, TV-373). Try at most three candidates per load, each one bounded read; the first nonempty wins and stays fixed for that account and local date. "Not today" hides it until tomorrow; a section switch turns it off. No feed, counter, streak, notification or score.
- **Accept:** Pure selector tests for order, rotation, all-empty (card hidden), date change and account switch. Each note shows only what its producer returned; offline shows nothing rather than stale notes; overview budget unchanged when the card is off; all locales.
- **Verify:** `scripts/check.sh composeApp '*MarginNote*'`, Overview smoke

### TV-387 - Redraw your Mappa Mundi for any year and share it
**PLANNED** · Med · M · P1 · Depends: TV-386, TV-270 · Lanes: compose-ui/mappa-mundi, compose-ui/wrapped, file/wrapped-deck
- **Source:** NH-17/19/24 · [Voice](../product/NEXT_HORIZON_VOICE.md#tripventory-lexicon)
- **Touch:** `MappaMundiLayout`, `MappaMundiScreen` (period chips), `wrapped/WrappedLayout` (Mappa Mundi card), seven locales.
- **Spec:** Add All time and each known year period chips; switching animates circles between layouts in 600 ms. Then & Now pairs two chosen years side by side. Share exports the current view as a 4:5 or 9:16 card through the existing renderer with the period title (2026, redrawn) and, unless Numbers only is on, the measure legend. TV-399 adds cross-feature reveal, journey and Almanac integration.
- **Accept:** A year with one country; a year whose countries were all known before; circles still sized by that year's measure; export equals preview; no coordinates, dates or IDs in the filename.
- **Verify:** `scripts/check.sh shared '*MappaMundi*'`, `scripts/check.sh composeApp '*MappaMundi*'`, `scripts/check.sh composeApp '*Reveal*'`, Mappa Mundi smoke

### TV-388 - Brief every planned flight before you board
**PLANNED** · Med · M · P1 · Depends: TV-338 · Lanes: backend-aviation/potential, compose-ui/flights, file/flight-detail
- **Source:** NH-08/09 · [Curiosities](../product/curiosities.json) · [Marginalia](../product/marginalia.json)
- **Touch:** `FlightPotentialService` (add briefing fields), `FlightPotentialCard` (rename Briefing / Odprawa), seven locales.
- **Spec:** Extend the planned-flight card into a Briefing with, in order: great-circle distance and its share of Earth's circumference; scheduled duration; clock change ("You land 7 hours ahead"); equator or date-line crossing; destination airport rarity, annual passengers when under 1,000,000, and its special approach if any; first time on this aircraft type or in this country/airport; TV-398 adds conditional Curiosities independently. Nothing is awarded before completion.
- **Accept:** A planned A380, Lukla, and equator-crossing fixtures; DATE_ONLY plan shows no clock change; scenario never writes; cancelled plans show no briefing; offline shows the last loaded briefing with a timestamp.
- **Verify:** `scripts/check.sh backend '*FlightPotential*'`, `scripts/check.sh composeApp '*FlightPotential*'`, Flights smoke

### TV-389 - Turn Wrapped into Almanac, Chapter and Chronicle with their own titles
**PLANNED** · Med · M · P1 · Depends: TV-375, TV-383, TV-363 · Lanes: compose-ui/wrapped, shared-domain/wrapped, file/wrapped-deck
- **Source:** NH-19/24, LW-25..30 · [Titles](../product/marginalia.json) · [Voice](../product/NEXT_HORIZON_VOICE.md#tripventory-lexicon)
- **Touch:** `wrapped.*` strings in seven locales, `WrappedDeckBuilder` (keep < 48 KB; put titles in new `wrapped/AlmanacTitles.kt`), `WrappedStudioScreen`.
- **Spec:** Rename the user-facing feature: a year deck is the "Almanac" ("Almanach"), a TV-375 journey deck is a "Chapter" ("Rozdział") and the lifetime deck is the "Chronicle" ("Kronika"). The cover shows a generated title chosen by `marginalia.json` `almanacTitles` (first match) over that period's facts. Add two cards after the existing ones: "Margin notes" (the top three Marginalia facts of the period) and "Curiosities" (curiosities first unlocked in the period, as lit specimen tiles; hidden when none). Route names and stored data keep their technical IDs.
- **Accept:** Title selector fixtures for every title and the default; a period with no facts omits the margin card; old share links and stored settings keep working; all locales fit at 200% font.
- **Verify:** `scripts/check.sh shared '*Wrapped*'`, `scripts/check.sh composeApp '*Wrapped*'`, Wrapped smoke

### TV-350 - Compare two known-year atlases on Overview
**PLANNED** · Med · S · P2 · Depends: TV-278, TV-325 · Lanes: backend-footprint/overview, compose-ui/overview, file/dashboard-overview, file/overview-stats-service, file/user-footprint-repository
- **Source:** NH-17, LW-01/19 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** `OverviewEraScrubber`, `OverviewStatsService` (`through`), `UserFootprintRepository`.
- **Spec:** "Then & Now" / "Kiedyś i dziś": keep the cumulative scrubber and offer a second year on demand (`compareThrough`). Evaluate both cutoffs under the same lens/edition from one fact load; a fact counts by a cutoff only when its whole interval ends by Dec 31 of that year, a range crossing it is indeterminate, undated is separate. Show signed gained/lost country IDs and each country's earliest recorded year. No historical rarity/TP from present-day tiers. Existing single-era callers and cache keys unchanged.
- **Accept:** Year-only fact counts at year end; crossing range indeterminate; equal counts with different IDs stay visible; correction/restore updates both; rapid selection changes never show a stale reply; existing era p95 holds.
- **Verify:** `scripts/check.sh backend '*Overview*'`, `scripts/check.sh composeApp '*Era*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-367 - Show what one road trip uniquely added to the atlas
**PLANNED** · Med · M · P2 · Depends: TV-325 · Lanes: backend-footprint/trip-contribution, compose-ui/trips, file/road-trip-detail, file/user-footprint-repository
- **Source:** PI-01, LW-23 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `JdbcUserFootprintRepository.stops` (carry `road_trip_id`), road-trips controller, new `roadtrip/TripUniqueContributionCard.kt` (keep `RoadTripPanel` < 48 KB), `RoadTripDetailPage`.
- **Spec:** On a COMPLETED own trip's detail show "Only this trip" / "Tylko ta podróż": the countries and cities whose sole credit is this trip's own non-transit stops. Compute by evaluating the footprint with and without those stops (pinned scenario); no flight or visit is linked to a trip, so they always stay. Show each item with its stop; hide the card when nothing is unique. Read only: never deletes or models Trash.
- **Accept:** Two trips in one country, equal net count with different IDs, independent visit and flight keep credit, trip with no eligible stop. One trip per request; private, bounded, never persisted.
- **Verify:** `scripts/check.sh backend '*Footprint*'`, `scripts/check.sh composeApp '*RoadTrip*'`

### TV-369 - Preview a small selection of compatible planned flights together
**PLANNED** · High · M · P2 · Depends: TV-338 · Lanes: backend-aviation/potential, file/flight-extras-controller, compose-ui/flights
- **Source:** NH-08c/09c · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#forecast-boundary)
- **Touch:** `FlightPotentialService`, `FlightExtrasController` (`POST /api/v1/flights/potential` {flightIds 1–8}), Flights list selection, `FlightPotentialCard`, `TimelineValidator`.
- **Spec:** Let the user select 1–8 own PLANNED legs in Flights and evaluate them once through TV-337's list form, returning the same DTO. Reject overlapping legs (`TimelineValidator` without a typed relation) or legs sharing a departure slot as alternatives; preserve unrelated actual evidence. No automatic grouping, itinerary builder or predicted score.
- **Accept:** Shared airport counts once; adding an onward leg can lose an earlier country; overlapping alternatives rejected. One leg equals TV-338's answer; duplicate IDs deduped; a stale or deleted leg invalidates the whole answer. No extra query per leg; zero writes.
- **Verify:** `scripts/check.sh backend '*FlightPotential*'`, `scripts/check.sh composeApp '*Flight*'`

### TV-381 - Add Curiosities for longitudes, antipodes and great journeys
**PLANNED** · High · M · P2 · Depends: TV-380 · Lanes: shared-domain/curiosities
- **Source:** NH-05/06 · [Manifest](../product/curiosities.json)
- **Touch:** `CuriosityKinds` (SPATIAL, SEQUENCE), `catalogue/curiosities.json`, seven locales.
- **Spec:** Implement SPATIAL and SEQUENCE over `JourneyFacts`, activating the five TV-381 entries. Antipodes: bucket presence points into 10° cells and compare only neighbouring antipodal cells with the haversine distance. Around the World: walk completed flights in UTC order inside any 365-day window that starts and ends in one country, summing signed shortest longitude deltas. Grand Tour: sliding 30-day window over dated counted-country presence. Overland Odyssey: distinct countries of one completed road trip's stops.
- **Accept:** 360° vs 359°, eastward and westward, a window broken by a soft-deleted flight; antipode at 499/501 km; 10 vs 9 countries in 30 days; 20,000 points under 200 ms on the JVM test runner; no geo graph loaded.
- **Verify:** `scripts/check.sh shared '*Curiosit*'`

### TV-379 - Add Travel DNA labels that need place classification
**PLANNED** · High · M · P2 · Depends: TV-382, TV-349 · Lanes: shared-domain/travel-dna, backend-places/dna-catalogue
- **Source:** NH-13/14 · [Rules](../product/NEXT_HORIZON_TRAVEL_DNA.md)
- **Touch:** new `catalogue/travel-dna-classifiers.tsv` (`place_detail.category_code` → nature/heritage/mountain/volcano/waterfall/park/island/remote/polar), `catalogue/travel-dna.json`, `TravelDnaEvaluator`, seven locales.
- **Spec:** Ship the labels whose `ticket` is TV-379 through a reviewed category-to-classifier table; WORLD_WEAVER and REGION_COLLECTOR use TV-395's M49 subregions and TV-349 seals. Mode labels (OVERLAND, RAIL, SEA, MULTIMODE) and WIDE_BODY stay UNKNOWN until transport-mode or aircraft body-class data exists; record that in the status file.
- **Accept:** Every category code maps or is explicitly unclassified; coverage below the manifest minimum yields UNKNOWN; multi-part places count once.
- **Verify:** `scripts/check.sh shared '*Dna*'`, `scripts/check.sh backend '*Catalog*'`

## Regional Voices and collection-local presence (TV-600–699)

Owner-approved evidence contract: [Regional Voices](../product/NEXT_HORIZON_REGIONAL_VOICES.md). Independent epic; no administrative-region entities or new scoring. The pure shared evaluator and policy tests are provided by TV-348; the following tickets deliver actual catalogue, integration and UI. TV-600 catalogue review and TV-601 projection implementation can proceed in parallel using the approved contract and fixtures. TV-602 integrates both; TV-603 can curate independently; TV-604 publishes only after the verified pilot.

### TV-600 - Review and resolve the Catalan Quartet pilot catalogue
**PLANNED** · High · M · P1 · Depends: TV-348, TV-234 · Lanes: backend-places/regional-catalogue
- **Parallelization:** Resolve catalogue and criteria independently of country-seal publication; TV-602 integrates Explore.
- **Source:** [Regional Voices A.1](../product/NEXT_HORIZON_REGIONAL_VOICES.md#a1-approved-evidence-adapter-and-first-vertical-slice-2026-12-12)
- **Touch:** reviewed catalogue JSON/TSV, canonical ID resolver, seven locale resources, source/version and rights evidence.
- **Spec:** Resolve four fixed criteria (Catalonia, Andorra, Valencian Community, Balearic Islands) into typed existing airport, visible city, attraction and independently evidenced ISO alternatives. Audit real airport coordinates/dated identity, administrative or explicit language-area boundary, existing place IDs and exact scope. Use static reviewed membership, no fake regions, unreviewed aliases or full catalogue scan per user. Reject ambiguous/missing IDs, unsupported target types, multi-region ambiguity, empty criteria, duplicate criteria/collections; never reduce the denominator silently. Withhold pilot until all four are verified.
- **Accept:** BCN/GRO inside Catalonia, LEU in Spain not Andorra, validated Valencian scope, Palma/IBZ only their island-region slot. No marketing-city inference. All seven labels, reviewed sources and stable IDs; exact aliases reused.
- **Verify:** `scripts/check.sh backend '*Regional*'`, catalogue sync integration fixture.

### TV-601 - Project regional presence from existing confirmed travel facts
**PLANNED** · High · M · P1 · Depends: TV-327, TV-371 · Lanes: backend-footprint/regional, backend-places/regional-read, file/user-footprint-repository
- **Parallelization:** Develop against TV-348 evaluator and synthetic fixed-criterion edition; TV-602 requires TV-600 reviewed catalogue before publication.
- **Touch:** shared `RegionalPresenceEvaluator`, `UserFootprintService` / existing repository, fixed ISO projection, bounded authenticated collection/member read model.
- **Spec:** Reuse the same eligible facts and FootprintPolicy result once per user/read. Feed STAY actual landing IDs and Because provenance, confirmed non-transit road-trip city stops, eligible visible city/attraction visits and independently resolved whole-territory evidence. Check actual landed/diverted destination and completed-only repository filters. No second classifier, no use of generic visitedEntityIds for airports, no parent-only evidence for subregions. Preserve existing city/country propagation and privacy. Group alternatives OR, criteria AND; return immutable edition, k/N, state, missing criterion and bounded evidence links. Do not write region visits or trophy grants. Unknown catalogue state is unavailable. Recompute on threshold, corrections, onward imports, deletion/restore. Reuse shared read/cache/mutation invalidation; index only touched targets.
- **Accept:** STAY BCN/GRO counts Catalonia but not city; same-day transit, takeoff-only, ground-only, planned/unconfirmed/cancelled/deleted flight or stop, Spain-only and Madrid do not. Override COUNT/TRANSIT and threshold change, actual diversion, road trip and attraction, multiple evidence dedup, alternative retained on correction, restored facts, independent Andorra slot, no cross-user evidence. Verify fixed denominator across lenses; no new GeoEntity/visit/TP. Test O(U + M) indexed projection, no full graph or query per criterion.
- **Verify:** `scripts/check.sh shared '*RegionalPresence*'`, `scripts/check.sh backend '*Regional*'`, PostGIS repository/authorization integration.

### TV-602 - Publish Regional Voices pilot in Explore
**PLANNED** · Med · M · P1 · Depends: TV-601, TV-336, TV-349, TV-600 · Lanes: compose-ui/explore, file/world-set-card, file/collectible-emblems
- **Parallelization:** Only publish the reviewed pilot after TV-600 and TV-601. Country seal UI integration remains required.
- **Touch:** existing Explore/WorldSet presentation, regional progress DTO, detail/evidence/missing pieces, seven locales, CollectibleEmblems.
- **Spec:** Show Catalan Quartet as a visual-only collection in Regional Voices, beside Language Worlds. Reuse adaptive grid and detail with four named criteria, collected/unvisited/unavailable state, existing place/flight/trip evidence links and exact scope. Explain airport STAY qualifies region criterion, not city visit. No new nav stack, region counter, TP, leaderboard or award key. Reuse read cache and update on existing fact corrections. Hide unpublished editions.
- **Accept:** historical import auto-populates, BCN stay shows correct flight evidence but Barcelona city remains unvisited, transit/unknown clearly distinguished, 0/partial/full/unavailable and correction/restore, seven locales/200% font, no extra mandatory user entry, privacy-respecting preview.
- **Verify:** `scripts/check.sh composeApp '*Regional*'`, Explore E2E smoke.

### TV-603 - Curate and expand regional language collections
**PLANNED** · High · M · P2 · Depends: TV-600 · ReleaseRequires: TV-602 · Lanes: backend-places/regional-catalogue
- **Parallelization:** Curate further editions independently of pilot UI. Do not publish expanded editions until pilot passes TV-602 and its regressions.
- **Touch:** reviewed regional catalogue, evidence mapping, seven locale labels, emblems.
- **Spec:** Review Celtic Six, Cantonese Arc, French Footsteps, Tamil Triangle and Caribbean language regions first, then remaining 26 candidate concepts in the Regional Voices spec. Resolve existing IDs and boundaries/rights, use STAY only when physical presence suffices, not landmark/summit criteria. Stage reviewed editions only, with no production publication. Split into bounded PRs and withhold ambiguous or unsafe criteria; TV-604 owns publication after the pilot. No duplicate awards, automatic new points, or regional entities.
- **Accept:** Toronto vs Québec, Rome vs South Tyrol, Hong Kong vs Guangdong, Saba vs Bonaire, New Delhi vs Tamil Nadu; explicit status distinctions and source dates; no silent denominator changes; all staged fixtures pass; TV-604 runs the pilot integration regressions.
- **Verify:** `scripts/check.sh backend '*Regional*'`, `scripts/check.sh composeApp '*Regional*'`.

## Parallel foundation slices (TV-390–395, TV-534–538)

These are extracted implementation slices, not new product scope. Their consumer tickets retain production integration and user-facing verification.

### TV-390 - Share bounded JourneyFacts before its consumers
**PLANNED** · High · M · P0 · Depends: TV-325 · Lanes: shared-domain/journey-facts, backend-footprint/journey-facts, file/user-footprint-repository
- **Touch:** new shared JourneyFacts models and backend achievements/application/JourneyFactsLoader; independent bounded repository queries.
- **Spec:** Implement the pinned JourneyFacts contract from ROADMAP_ARCHITECTURE, extracted from TV-363. Load only eligible actual flights, counted presence and completed road trips with stable IDs, precision, provenance and optional fields. No trophy evaluation, UI or scoring changes. Fixture builder for every consumer; TV-363, TV-383, TV-386 and TV-360 consume it.
- **Accept:** Parity with existing footprint, DATE_ONLY/unknown times, actual diversion, deletion, UTC/local date and cross-user isolation; O(U) query budget.
- **Verify:** scripts/check.sh shared '*JourneyFacts*' && scripts/check.sh backend '*JourneyFacts*'

### TV-391 - Build shared screen-state primitives independently
**PLANNED** · Med · S · P0 · Depends: none · Lanes: compose-ui/common-states
- **Touch:** new common/ScreenStates.kt and focused common tests.
- **Spec:** Extract TV-377 loading, empty, retry/error and stale/offline primitives with existing design tokens and accessible semantics. No screen rewiring. Reuse existing support-code and offline types, all seven locales; TV-377 integrates them.
- **Accept:** Fixtures for zero vs unknown, retry focus, stale date, 200% text and seven locales.
- **Verify:** scripts/check.sh composeApp '*ScreenStates*'

### TV-392 - Define confirmed-change DTO and pure discovery diff
**PLANNED** · High · S · P0 · Depends: TV-325, TV-327 · Lanes: shared-domain/reveal-contract, file/flight-api-models
- **Touch:** new shared/api/ConfirmedChangeDto.kt, shared pure discovery diff and fixtures.
- **Spec:** Extract TV-331 pinned wire contract and deterministic diff over already resolved before/after inputs, stable keys, bounds and unavailable attribution. No transaction, scoring changes or mutations. TV-331 wires actual reads; TV-332 uses synthetic fixtures.
- **Accept:** FIRST_ITEM, zero/retry, 100 cap, deterministic stable keys, unknown attribution and serialization compatibility.
- **Verify:** scripts/check.sh shared '*ConfirmedChange*'

### TV-393 - Build Mappa Mundi geometry with synthetic facts
**PLANNED** · High · S · P0 · Depends: none · Lanes: shared-domain/mappa-geometry
- **Touch:** new shared mappa-mundi geometry package and fixtures.
- **Spec:** Extract pure centroid input, deterministic circle relaxation, area scaling and stable ISO ordering from TV-386. Inputs supplied by caller; no geography fetching or presence changes. TV-386 integrates real facts and renders.
- **Accept:** Zero/one country, dense overlap, same seed/order and area proportionality, bounded 300 iterations.
- **Verify:** scripts/check.sh shared '*MappaMundi*'

### TV-394 - Build reusable first-name matching policy
**PLANNED** · Med · S · P0 · Depends: none · Lanes: shared-domain/name-matching
- **Touch:** new pure shared name-matching policy and tests.
- **Spec:** Extract the deterministic case/accent-insensitive whole-word name comparison from TV-354. Synthetic names only; return MATCH, OTHER_NAME or NO_NAME. No storage, logging, API or identity changes; TV-354 integrates after profile.
- **Accept:** Diacritics, missing name, whole word not substring, Unicode, multi-person booking and stable verdict.
- **Verify:** scripts/check.sh shared '*NameMatch*'

### TV-395 - Prepare reviewed continent and subregion catalogue
**PLANNED** · Med · S · P0 · Depends: none · Lanes: backend-places/continents-catalogue
- **Touch:** new cited UN M49 continent/subregion resource and strict parser tests.
- **Spec:** Extract the static mapping in TV-380, with Americas split at Panama–Colombia and overseas territories by own code. No new territory identities or score rules; TV-380 and TV-386 consume it.
- **Accept:** Coverage of canonical territory codes and explicit unknowns, no duplicates, cited source and reproducible validation.
- **Verify:** scripts/check.sh backend '*Continent*'

### TV-534 - Pin typed motion fact snapshot and fixture contracts
**PLANNED** · High · S · P0 · Depends: TV-502 · Lanes: shared-domain/motion/fact-contract
- **Touch:** new motion fact contract and synthetic fixtures.
- **Spec:** Extract TV-504 snapshot types, opaque stable fact IDs, scope/precision/provenance and redaction boundary. No live Wrapped loader; TV-504 adapts real facts. TV-505, TV-506 and TV-516 can build against public/synthetic data; private facts remain inaccessible until the real redaction adapter is verified.
- **Accept:** Canonical serialization, bounded facts, unknown versus zero, no private literal leakage, separate public fixture and private redacted shape.
- **Verify:** scripts/check.sh shared '*MotionFact*'

### TV-535 - Pin common motion frame and scene contribution contract
**PLANNED** · High · S · P0 · Depends: TV-503, TV-534 · Lanes: compose-ui/motion/frame-contract
- **Touch:** new frame interface, scene contribution contract and synthetic frame test harness.
- **Spec:** Extract the shared render/scene interface from TV-506; immutable random-access frame input, registry contribution and capability checks. No global mutable registry; no claim that unimplemented scenes are supported. TV-506 integrates core scenes; TV-507/508/509/527 implement leaf contributions.
- **Accept:** Deterministic seek, unsupported capability, bounded frame input, isolated fake registry and no network.
- **Verify:** scripts/check.sh composeApp '*MotionFrame*'

### TV-536 - Implement static Motion Doctor rules against the schema
**PLANNED** · Med · S · P0 · Depends: TV-526 · Lanes: shared-domain/motion/doctor-static
- **Touch:** new motion/doctor/static rule files and fixtures.
- **Spec:** Extract schema, capability, safe parameter and complexity diagnostics from TV-532. Stable code/severity/path, explicit incomplete coverage, no visual guarantees or LLM; TV-532 adds actual frame/layout checks.
- **Accept:** Malformed input, missing capability, budget violations, deterministic diagnostics, zero claim of actual glyph visibility.
- **Verify:** scripts/check.sh shared '*MotionDoctor*'

### TV-537 - Define silent caption timeline primitives
**PLANNED** · Med · S · P0 · Depends: TV-502 · Lanes: shared-domain/motion/caption-contract
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** shared timed text models and fixtures.
- **Spec:** Deterministic caption timing, bounds, locale text, optional SRT conversion and silent-only policy. No audio assets, music, beat markers or mix levels. TV-522 integrates output.
- **Accept:** Bounds, overlap policy, locale, rational 30/60 time conversion, reject audio fields; no encoder dependency.
- **Verify:** scripts/check.sh shared '*MotionCaption*'

### TV-538 - Build isolated local render-job state machine
**PLANNED** · High · S · P0 · Depends: TV-502 · Lanes: shared-domain/motion/job-state
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** shared local job state and synthetic fixtures.
- **Spec:** Pure immutable transitions, one active job per account/device, monotonic terminal states, cancellation, retry, expiry and revision identity. No server queue, lease, persistence or artifacts; TV-545 local storage, TV-515 controls.
- **Accept:** Legal/illegal transitions, cancel/complete race, duplicate requests, expiry and no stale revision reuse.
- **Verify:** scripts/check.sh shared '*MotionJob*'

### TV-396 - Build the daily Margin Note card and bounded selector
**PLANNED** · Med · S · P1 · Depends: none · Lanes: compose-ui/margin-note, file/dashboard-overview
- **Touch:** new overview/MarginNoteCard.kt, MarginNoteSelector.kt, DashboardOverviewPanel, OverviewSectionPrefs, seven locales.
- **Spec:** Extract TV-374's shared provider interface, deterministic priority/rotation, per-account/day stability, at most three bounded reads, dismissal and switch. Use fake providers and an empty production provider list; hide when none, never ship synthetic personal notes. TV-374 adds the real provider adapters.
- **Accept:** All-empty hidden, account/date change, rotation, offline, cancellation, disabled zero reads and 200% text.
- **Verify:** scripts/check.sh composeApp '*MarginNote*'

### TV-397 - Offer a journey Wrapped after an actual flight reveal
**PLANNED** · Low · XS · P1 · Depends: TV-339, TV-375 · Lanes: compose-ui/reveal, file/world-reveal, file/flight-detail
- **Touch:** WorldRevealModal and flight-detail journey action.
- **Spec:** Extract TV-339's optional Wrap up this journey action. Only after an explicitly confirmed actual flight, open TV-375 with the actual local-date span; keep ordinary reveal navigation and never treat PLANNED as actual.
- **Accept:** Actual diversion, retry no duplicate award, date span and back navigation.
- **Verify:** scripts/check.sh composeApp '*Reveal*'

### TV-398 - Add conditional Curiosities to the flight Briefing
**PLANNED** · Med · S · P1 · Depends: TV-388, TV-363 · Lanes: backend-aviation/potential, compose-ui/flights, file/flight-detail
- **Touch:** FlightPotentialService, FlightPotentialCard, CuriosityEvaluator.
- **Spec:** Extract TV-388's final Curiosities within reach group using the TV-337 scenario and actual eligible facts plus the one plan; show only hint for locked entries. No predicted award or write.
- **Accept:** Friday 13th, time-zone and transit variants, zero writes, no unsupported name, cancelled and stale cases.
- **Verify:** scripts/check.sh backend '*FlightPotential*' && scripts/check.sh composeApp '*FlightPotential*'

### TV-399 - Connect Mappa Mundi to reveal, journeys and Almanac
**PLANNED** · Med · S · P1 · Depends: TV-387, TV-333, TV-389 · Lanes: compose-ui/mappa-mundi, file/world-reveal, file/wrapped-deck
- **Touch:** WorldRevealModal, MappaMundiScreen, WrappedLayout.
- **Spec:** Extract the cross-feature integrations from TV-387: after actual confirmed change bloom new country circles one by one (scale 0→1 with ring, 150 ms fade under reduced motion, cap 12 then +N); journey period from TV-375 and Almanac card The year, redrawn from same export.
- **Accept:** First discovery, multi-country cap, reduced motion, journey period, export equals preview, no private filename metadata.
- **Verify:** scripts/check.sh composeApp '*MappaMundi*' && scripts/check.sh composeApp '*Reveal*'

### TV-400 - Apply shared screen states to Overview
**PLANNED** · Low · S · P1 · Depends: TV-391 · Lanes: compose-ui/overview, file/dashboard-overview
- **Touch:** DashboardOverviewPanel and Overview states.
- **Spec:** Migrate only Overview to TV-391 primitives. Preserve first-atlas entry, loaded-zero versus unknown, retry, offline and support codes. TV-377 verifies overall consistency after onboarding.
- **Accept:** Empty/loading/error/offline fixtures, keyboard retry and 200% text; no fabricated zero.
- **Verify:** scripts/check.sh composeApp '*Overview*'

### TV-401 - Apply shared screen states to Explore
**PLANNED** · Low · S · P1 · Depends: TV-391 · Lanes: compose-ui/explore, file/entity-card, file/world-set-card, file/countries-shelf
- **Touch:** Explore sets, countries and entity-card screens.
- **Spec:** Migrate only Explore to TV-391 primitives; keep existing capture/navigation and data logic.
- **Accept:** Empty/loading/error/offline and retry with collection/entity details.
- **Verify:** scripts/check.sh composeApp '*Explore*'

### TV-402 - Apply shared screen states to Flights and import
**PLANNED** · Med · S · P1 · Depends: TV-391 · Lanes: compose-ui/flights, compose-ui/imports, file/flight-detail, file/flight-import-panel
- **Touch:** Flight list, detail and import hub.
- **Spec:** Migrate only Flights and import hub to TV-391 primitives; preserve staged selection, pending, recovery and existing upload behavior.
- **Accept:** Empty/loading/error/offline, retry, stale and passenger-gate regression.
- **Verify:** scripts/check.sh composeApp '*Flight*'

### TV-403 - Apply shared screen states to Trips and Logbook
**PLANNED** · Low · S · P1 · Depends: TV-391 · Lanes: compose-ui/trips, compose-ui/logbook
- **Touch:** Trip list, detail and Logbook.
- **Spec:** Migrate only Trips/Logbook to TV-391 primitives, preserving date precision and existing actions.
- **Accept:** Empty/loading/error/offline, no zero while loading, retry and accessibility.
- **Verify:** scripts/check.sh composeApp '*RoadTrip*'

### TV-404 - Apply shared screen states to Achievements and Wrapped
**PLANNED** · Med · S · P1 · Depends: TV-391 · Lanes: compose-ui/cabinet, compose-ui/wrapped, file/record-book, file/achievements-screen, file/wrapped-studio
- **Touch:** Cabinet, Records and Wrapped screens.
- **Spec:** Migrate only Achievements and Wrapped to TV-391 primitives; preserve privacy, reduced motion and award/reveal state.
- **Accept:** Empty/loading/error/offline, retry, no false rewards and privacy regressions.
- **Verify:** scripts/check.sh composeApp '*Achievement*' && scripts/check.sh composeApp '*Wrapped*'

### TV-604 - Publish reviewed regional editions after pilot verification
**PLANNED** · Med · S · P1 · Depends: TV-602, TV-603 · Lanes: backend-places/regional-catalogue, compose-ui/explore, file/world-set-card
- **Touch:** regional catalogue publication gate, Explore fixtures, reviewed locale/emblem resources.
- **Spec:** Publish only reviewed TV-603 editions after TV-602 pilot passes. Verify canonical IDs, source versions, all seven labels, typed evidence, fixed denominators and no region entities/TP. Withhold unresolved criteria and keep pilot regression suite.
- **Accept:** All TV-603 acceptance fixtures, pilot regressions, authorization, no duplicate awards, explicit unavailable/withheld status.
- **Verify:** scripts/check.sh backend '*Regional*' && scripts/check.sh composeApp '*Regional*'

### TV-405 - Attribute newly completed country seals to confirmed travel
**PLANNED** · High · S · P1 · Depends: TV-349, TV-331 · Lanes: backend-achievements/scoring, backend-imports/confirmation, file/achievement-evaluator
- **Touch:** confirmed-change award keys, country-seal edition fixtures and attribution tests.
- **Spec:** Integrate TV-349 country_seals awards into TV-331 before/after discovery transition; use canonical stable keys and existing one-shot bonus, same edition, no materialized rewards or duplicate points. No fabricated first discovery; restore remains quiet.
- **Accept:** 4/5 to 5/5 actual eligible stay emits one key, transit does not, duplicate retry zero, correction/deletion revokes and restore quiet; shared country groups award independently without entity TP double-counting.
- **Verify:** scripts/check.sh backend '*Reveal*' && scripts/check.sh backend '*Achievement*'

### TV-406 - Complete the daily Margin Note provider collection
**PLANNED** · Med · S · P1 · Depends: TV-374, TV-384, TV-388, TV-373 · Lanes: compose-ui/margin-note
- **Touch:** individual provider adapters and selector fixtures, no Overview shell change.
- **Spec:** Add place Marginalia, actual planned-flight Briefing headline and seeded Logbook memory providers to TV-374. Keep the existing priority, three bounded reads, stable daily selection, offline hide and per-account privacy. Do not fetch hidden or unavailable providers.
- **Accept:** Every producer participates with the prescribed ordering and rotation; all-empty hidden, unknown excluded, no extra requests, switch/date/account behavior unchanged.
- **Verify:** scripts/check.sh composeApp '*MarginNote*'

## Owner-approved local Motion foundations and release slices

### TV-539 - Define versioned native 4K/60 export profiles
**PLANNED** · High · M · P0 · Depends: TV-502 · Lanes: shared-domain/motion/output-profile
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** shared profile/timebase models and tests.
- **Spec:** 4K 9:16 2160×3840 and 4:5 2160×2700, 60 fps, silent, max 60s/3600 frames. Preserve v1 canonical 30 fps schema; rational conversion, continuous interpolation and exact cuts for supported legacy scripts. TV-526 uses profile for native v2; TV-515 exposes capability.
- **Accept:** 30/60 timing, exact frame count, no rounding drift, unsupported legacy resampling explicit, no duplicated-frame claim, profile hash pinning and no silent downgrade.
- **Verify:** scripts/check.sh shared '*Motion*'

### TV-540 - Qualify local desktop FFmpeg at native 4K/60
**PLANNED** · High · M · P0 · Depends: TV-501, TV-539 · Lanes: compose-ui/motion/desktop-qualification
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** JVM test harness and documented Linux device benchmark.
- **Spec:** Benchmark streaming 4K/60 synthetic 30/60s 9:16 and 4:5; measure peak memory, disk, wall time, thermal limits where observable; isolate pinned FFmpeg/libx264 process, legal local test only. TV-514 implements adapter; TV-544 reviews rights.
- **Accept:** Probe exact dimensions/cadence/no audio, decoded colors/parity, cancellation, bounded memory, reproducible environment, no upload. No production or cross-OS claim.
- **Verify:** scripts/check.sh composeApp '*MotionRenderer*'

### TV-541 - Qualify initial mobile vector playback independently of video export
**PLANNED** · High · M · P1 · Depends: TV-511, TV-527 · Lanes: compose-ui/motion/mobile-playback
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** Android/iOS common vector player and platform lifecycle tests.
- **Spec:** Show live vector scenes in app, responsive layout, adaptive display cadence, play/pause/scrub/replay, reduced motion and semantic transcript; no encoding, native MP4 APIs, video download or mobile export button in this ticket. TV-550–554 cover later personal Wrapped sharing. Verify foreground/background and account switching.
- **Accept:** Android and iOS playback with representative v1/v2 scenes, no MP4 fetch, no codec dependency, correct seek/timing and memory/lifecycle; independent of desktop release.
- **Verify:** scripts/check.sh composeApp '*Motion*'; Android/iOS smoke

### TV-543 - Evaluate optional local browser encoding capability
**PLANNED** · High · S · P2 · Depends: TV-539 · Lanes: compose-ui/motion/web-qualification
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** browser synthetic capability probe and documentation.
- **Spec:** Evaluate WebCodecs support and local MP4 muxing within Kotlin/Wasm constraints, profile/permissions/device limits and distribution rights. No dependency adoption without approval, no remote fallback. TV-546 implements only if viable; browser preview remains usable.
- **Accept:** Browser-specific evidence, true 4K/60, memory/cancel/feature detection, no frame upload, no implied production support.
- **Verify:** scripts/check.sh composeApp '*Motion*'; browser fixture

### TV-544 - Prepare codec and distribution rights dossier
**PLANNED** · High · S · P0 · Depends: TV-501 · Lanes: docs/motion-licensing
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** precise build/codec/license and distribution evidence.
- **Spec:** Review GPL/libx264, FFmpeg notices/corresponding source, H.264 patents, local distribution and alternatives, target jurisdictions, any optional browser muxer. Record exact candidate, obligations and questions for qualified review; no legal clearance claim. TV-547 gate.
- **Accept:** Reproducible versions, usage/distribution distinction, review checklist and unresolved items. No production redistribution.
- **Verify:** Document review and source/version evidence.

### TV-545 - Implement local private render artifact lifecycle
**PLANNED** · High · M · P1 · Depends: TV-538 · Lanes: compose-ui/motion/local-artifacts
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** local file/store port and tests.
- **Spec:** Device-scoped temp/atomic output, one job, seven-day managed MP4/poster TTL, quotas, cancellation, explicit delete, logout/account cleanup, offline revocation on next contact. No remote files or server jobs; TV-515 surfaces availability.
- **Accept:** Fake clock/store, expiry/cancel race, cross-account denied, eviction/unsupported storage honest, exported OS copies explicitly outside app control.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-546 - Offer optional qualified browser-local export
**PLANNED** · High · M · P2 · Depends: TV-543, TV-515, TV-547 · Lanes: compose-ui/motion/web-encoder
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** local browser adapter and capability-aware UI.
- **Spec:** Only if TV-543 proves supported licensed path; true 4K/60 local silent output, bounded memory, local download. Default off if unsupported; no cloud fallback and no impact on desktop release.
- **Accept:** Actual profile probe, no audio/upload, cancellation and browser eviction, honest unavailable reason.
- **Verify:** scripts/check.sh composeApp '*Motion*'; browser qualification

### TV-547 - Clear exact codec licence and distribution obligations
**EXTERNAL CONFIG REQUIRED** · High · S · P0 · Depends: TV-544 · Lanes: docs/motion-licensing
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** signed-off legal and distribution evidence.
- **Spec:** Obtain actual clearance for exact production encoder/build, target distribution and H.264 usage; record compliance, notices, source and any fees. No purchase/redistribution until approval. TV-518 requires this, optional TV-546 requires applicable clearance.
- **Accept:** Specific reviewed build and obligations satisfied; unresolved means remain EXTERNAL CONFIG REQUIRED.
- **Verify:** Owner/legal approval evidence.

### TV-548 - Activate reviewed owner-only MCP configuration
**EXTERNAL CONFIG REQUIRED** · High · S · P2 · Depends: TV-530, TV-523 · Lanes: ops/motion-mcp
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed transport/auth configuration and runbook.
- **Spec:** Verify provider/client compatibility, delegated identity, least privilege and revocation, actual credentials and security sign-off; no auto render/post or private history. Keep paste path independent.
- **Accept:** Real approved connection, deny other users, revoke access, no secrets in logs; default off until ready.
- **Verify:** Security review and configured conformance.

### TV-549 - Connect owner creator and Doctor to exact local export
**PLANNED** · High · M · P1 · Depends: TV-533, TV-514, TV-515 · Lanes: compose-ui/motion/editor-export
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner Studio local render integration.
- **Spec:** Export exact approved v2 manifest after full local Doctor coverage and explicit device action; use TV-514 registry and TV-515 local artifacts. Fake/qualified development paths only pending TV-547. No mobile export or MCP/provider dependency.
- **Accept:** Profile/hash match, native 60fps, block stale/incomplete, cancel, silent file, local only, no public link. TV-531 verifies.
- **Verify:** scripts/check.sh composeApp '*Motion*'


## Owner-approved rank and collectible edition review

### TV-407 - Propose calibrated collector-style Explorer Rank names and bands
**PLANNED** · High · S · P0 · Depends: TV-290 · Lanes: docs/rank-proposal
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** rank design proposal and synthetic TP distributions.
- **Spec:** Propose distinctive names and inclusive TP thresholds using existing entity/trophy weights and representative synthetic travel profiles; compare progression and attainable milestones, zero TP unranked, no production scoring or flag change. TV-408 owner decision, TV-409 implementation.
- **Accept:** Multiple coherent alternatives, overlap-free bands, no leaderboard or invented user distribution, exact threshold table and seven-locale naming plan.
- **Verify:** Proposal and deterministic boundary examples.

### TV-408 - Approve exact Explorer Rank names and thresholds
**EXTERNAL CONFIG REQUIRED** · High · XS · P0 · Depends: TV-407 · Lanes: docs/rank-approval
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** OWNER_DECISIONS approval evidence.
- **Spec:** Owner selects exact names/bands and seven-locale policy; no implied approval of original OD-14. Keep flag false until TV-409.
- **Accept:** Explicit recorded choice and exact thresholds.
- **Verify:** Owner approval.

### TV-409 - Enable approved Explorer Rank progression
**PLANNED** · High · S · P1 · Depends: TV-408 · Lanes: shared-domain/rank, backend-achievements/rank
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** rank policy, configuration and UI localization.
- **Spec:** Implement only approved bands, read-time TP, zero unranked, no leaderboard; enable after regression and seven-locale checks.
- **Accept:** Boundaries, dynamic revocation, no scoring change, privacy and flag rollback.
- **Verify:** scripts/check.sh shared '*ExplorerRank*' && scripts/check.sh backend '*Achievement*'

### TV-605 - Curate next Atlas Series editions
**PLANNED** · High · M · P1 · Depends: none · Lanes: docs/collections-605
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** non-runtime reviewed physical collections including divided islands, archipelagos and enclaves proposal.
- **Spec:** Prepare exact candidate roster, canonical IDs, sources and rights, criteria, evidence precision, distinct awards/overlap, proposed tier and TP under OD-05; no runtime scoring or publication. Approval TV-608.
- **Accept:** Stable edition, unknown/ambiguous withheld, duplicate-award review, correction/restore, seven-locale labels; no fabricated facts.
- **Verify:** Reviewed manifest and rule fixtures.

### TV-608 - Approve exact physical collections including divided islands, archipelagos and enclaves scoring and editions
**EXTERNAL CONFIG REQUIRED** · High · XS · P1 · Depends: TV-605 · Lanes: docs/collection-approval-605
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner decision ledger.
- **Spec:** Owner approves exact reviewed edition, trophy key, tier/TP and revocation/overlap policy. No blanket approval or runtime change.
- **Accept:** Explicit approval of named editions and scoring; unresolved remains gated.
- **Verify:** Owner approval.

### TV-611 - Publish approved physical collections including divided islands, archipelagos and enclaves trophies
**PLANNED** · High · M · P2 · Depends: TV-608, TV-330 · Lanes: backend-achievements/scoring, backend-places/collection-605, compose-ui/explore, file/achievement-evaluator
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed catalogue, achievement integration and Explore UI.
- **Spec:** Implement only approved editions/rules; reuse canonical evidence, no double entity TP, no new region entities or synthetic visits; one-shot trophy with revocation and quiet restore.
- **Accept:** Exact denominator, duplicate/overlap, correction, restore, unknown, privacy, seven locales, no award for unsupported evidence.
- **Verify:** scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp '*Explore*'

### TV-606 - Propose Regional Voices completion trophy rules
**PLANNED** · High · M · P1 · Depends: none · Lanes: docs/collections-606
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** non-runtime reviewed regional fixed criterion completion proposal.
- **Spec:** Prepare exact candidate roster, canonical IDs, sources and rights, criteria, evidence precision, distinct awards/overlap, proposed tier and TP under OD-05; no runtime scoring or publication. Approval TV-609.
- **Accept:** Stable edition, unknown/ambiguous withheld, duplicate-award review, correction/restore, seven-locale labels; no fabricated facts.
- **Verify:** Reviewed manifest and rule fixtures.

### TV-609 - Approve exact regional fixed criterion completion scoring and editions
**EXTERNAL CONFIG REQUIRED** · High · XS · P1 · Depends: TV-606 · Lanes: docs/collection-approval-606
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner decision ledger.
- **Spec:** Owner approves exact reviewed edition, trophy key, tier/TP and revocation/overlap policy. No blanket approval or runtime change.
- **Accept:** Explicit approval of named editions and scoring; unresolved remains gated.
- **Verify:** Owner approval.

### TV-612 - Publish approved regional fixed criterion completion trophies
**PLANNED** · High · M · P2 · Depends: TV-609, TV-604 · Lanes: backend-achievements/scoring, backend-places/collection-606, compose-ui/explore, file/achievement-evaluator
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed catalogue, achievement integration and Explore UI.
- **Spec:** Implement only approved editions/rules; reuse canonical evidence, no double entity TP, no new region entities or synthetic visits; one-shot trophy with revocation and quiet restore.
- **Accept:** Exact denominator, duplicate/overlap, correction, restore, unknown, privacy, seven locales, no award for unsupported evidence.
- **Verify:** scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp '*Explore*'

### TV-607 - Curate sourced historical place and experience editions
**PLANNED** · High · M · P1 · Depends: none · Lanes: docs/collections-607
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** non-runtime reviewed historical intervals and separately confirmed experiences proposal.
- **Spec:** Prepare exact candidate roster, canonical IDs, sources and rights, criteria, evidence precision, distinct awards/overlap, proposed tier and TP under OD-05; no runtime scoring or publication. Approval TV-610.
- **Accept:** Stable edition, unknown/ambiguous withheld, duplicate-award review, correction/restore, seven-locale labels; no fabricated facts.
- **Verify:** Reviewed manifest and rule fixtures.

### TV-610 - Approve exact historical intervals and separately confirmed experiences scoring and editions
**EXTERNAL CONFIG REQUIRED** · High · XS · P1 · Depends: TV-607 · Lanes: docs/collection-approval-607
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner decision ledger.
- **Spec:** Owner approves exact reviewed edition, trophy key, tier/TP and revocation/overlap policy. No blanket approval or runtime change.
- **Accept:** Explicit approval of named editions and scoring; unresolved remains gated.
- **Verify:** Owner approval.

### TV-613 - Publish approved historical intervals and separately confirmed experiences trophies
**PLANNED** · High · M · P2 · Depends: TV-610, TV-330 · Lanes: backend-achievements/scoring, backend-places/collection-607, compose-ui/explore, file/achievement-evaluator
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed catalogue, achievement integration and Explore UI.
- **Spec:** Implement only approved editions/rules; reuse canonical evidence, no double entity TP, no new region entities or synthetic visits; one-shot trophy with revocation and quiet restore.
- **Accept:** Exact denominator, duplicate/overlap, correction, restore, unknown, privacy, seven locales, no award for unsupported evidence.
- **Verify:** scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp '*Explore*'


## Owner-approved import, privacy and operational expansion (TV-700–720)

### TV-700 - Stage bulk country history without invented dates
**PLANNED** · High · M · P0 · Depends: TV-263 · Lanes: backend-imports/country-history, shared-domain/country-history
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** canonical territory disambiguation and Tier C proposal fixtures.
- **Spec:** Accept bounded country list with optional supported visit precision/unknown, lens-aware disambiguation, no city/airport/flight/date fabrication, dedup and explicit confirm per selected proposal. Respect country manual marking opt-in. TV-701 UI.
- **Accept:** Ambiguous Congo/territories, unknown vs exact precision, duplicate, privacy, edit/dismiss, no writes before confirmation.
- **Verify:** scripts/check.sh backend '*Proposal*'

### TV-701 - Review and confirm bulk country memories in onboarding
**PLANNED** · Med · M · P1 · Depends: TV-700 · Lanes: compose-ui/imports/country-history
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing Discovery Inbox/Quick Capture and locales.
- **Spec:** Paste country list, show canonical matches/ambiguities and supported date precision via step picker, opt-in manual country marking, selected batch confirmation and honest reveal.
- **Accept:** Mixed valid/invalid/duplicate, no invented dates, explicit consent, accessibility and offline/error.
- **Verify:** scripts/check.sh composeApp '*Import*'

### TV-702 - Specify secure Gmail synchronization and retention boundaries
**PLANNED** · High · M · P0 · Depends: none · Lanes: docs/gmail-policy
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** OAuth scope and data flow threat model.
- **Spec:** Design opt-in ongoing sync plus one-off import, exact least privilege scopes (filters not permission narrowing), Google data use/verification, token revocation, minimal booking metadata retention, disconnect/erase, rebook/cancel identity. No provider AI transfer, live access or raw mailbox archive. TV-706 actual gate.
- **Accept:** Specific data inventory, scope justification, expiry/deletion, restricted-scope assessment questions, test plan.
- **Verify:** Security/privacy review dossier.

### TV-703 - Implement fake-backed Gmail sync cursor and dedup
**PLANNED** · High · M · P1 · Depends: TV-702, TV-263 · Lanes: backend-imports/gmail-sync
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** provider-neutral sync port, cursor and fixtures.
- **Spec:** Incremental cursor, bounded candidate retrieval, idempotency, cancellation/rebooking reconciliation, revocation and backoff. Fake messages only; stage proposals, no raw persistence or external AI transfer. TV-705 UI.
- **Accept:** Replay, expired cursor, revocation, account isolation, delete, no auto-completion, no unrelated mail.
- **Verify:** scripts/check.sh backend '*Mailbox*'

### TV-704 - Implement Gmail OAuth connector behind disabled flag
**PLANNED** · High · M · P1 · Depends: TV-702 · Lanes: backend-imports/gmail-auth
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** OAuth callback/token vault and fake provider tests.
- **Spec:** Read-only approved-design scope, CSRF/PKCE where applicable, encrypted token storage, disconnect/revoke, no logs/secrets; mock provider only until TV-706 actual approvals. TV-705 controls.
- **Accept:** Scope escalation denied, token expiry, revocation, no unrelated mail or live access in CI.
- **Verify:** scripts/check.sh backend '*Mailbox*'

### TV-705 - Review synchronized bookings and account connection controls
**PLANNED** · High · M · P1 · Depends: TV-703, TV-704 · Lanes: compose-ui/imports/gmail, compose-ui/settings/gmail
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** connection consent and staged review UI.
- **Spec:** Explain scope, data use, ongoing schedule/disable/disconnect, last sync/error and selected proposal review; no connection activation pending TV-706.
- **Accept:** Denied consent, disconnect/delete, duplicates, cancellation, no automatic flight completion, accessible seven locales.
- **Verify:** scripts/check.sh composeApp '*Import*'

### TV-706 - Clear Gmail provider verification and production access
**EXTERNAL CONFIG REQUIRED** · High · S · P1 · Depends: TV-702, TV-705 · Lanes: ops/gmail
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** Google verification/security assessment, approval and runbook.
- **Spec:** Obtain required Google verification and policy/legal/security approval, actual OAuth credentials and retention policy; owner activation separately documented. Default off; no purchase or mail access before clearance.
- **Accept:** Real approved scopes, revoke/erase drill, no unauthorized transfer or ongoing sync without opt-in.
- **Verify:** External approval evidence.

### TV-707 - Review BCBP and OCR standards rights and device permissions
**PLANNED** · High · S · P0 · Depends: none · Lanes: docs/boarding-pass
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** rights and permission dossier.
- **Spec:** Determine allowed BCBP decoder/spec use, OCR platform options, local processing, data minimization, source/rights and dependencies. No purchase or raw boarding pass storage. TV-711 production gate.
- **Accept:** Exact source/version/rights, malformed fixtures, no real PII, platform permission review.
- **Verify:** Reviewed dossier.

### TV-708 - Build strict local boarding-pass decoder
**PLANNED** · High · M · P1 · Depends: TV-707 · Lanes: shared-domain/bcbp
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** local decoder and synthetic fixtures.
- **Spec:** Parse licensed/approved standard subset with strict bounds, no raw retention, typed proposals, no invented dates/airports, no passenger-name persistence. No external dependency until approved; TV-710 review UI.
- **Accept:** Malformed/fuzz, multileg, date ambiguity, missing passenger, no auto-completion, no logging.
- **Verify:** scripts/check.sh shared '*BoardingPass*'

### TV-709 - Prepare local boarding-pass OCR adapter
**PLANNED** · High · M · P1 · Depends: TV-707 · Lanes: compose-ui/imports/ocr
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** platform adapter interface and synthetic image fixtures.
- **Spec:** Local OCR where feasible, explicit photo permission, bounded input, no remote transfer or stored image, editable extracted fields; fake adapters if dependency/rights pending. TV-710 staging UI.
- **Accept:** Permission denied, ambiguous text, cancellation, memory cap, no photo/PII logging.
- **Verify:** scripts/check.sh composeApp '*BoardingPass*'

### TV-710 - Review and confirm scanned boarding-pass proposals
**PLANNED** · Med · M · P1 · Depends: TV-708, TV-709, TV-263 · Lanes: compose-ui/imports/boarding-pass
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing proposal review and permission UI.
- **Spec:** Scan barcode/photo, show unresolved fields, editable canonical staging, existing passenger policy, explicit confirmation; ticket TV-711 gates release.
- **Accept:** No completed flight inferred solely from pass, unknown date, duplicate, deny permission, discard raw content, accessibility.
- **Verify:** scripts/check.sh composeApp '*Import*'

### TV-711 - Clear boarding-pass rights and production scanning
**EXTERNAL CONFIG REQUIRED** · High · S · P1 · Depends: TV-707, TV-710 · Lanes: ops/boarding-pass
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed standards/licence, platform permissions and release flags.
- **Spec:** Verify actual rights, dependencies, privacy and platform disclosures; enable only approved local paths. No remote OCR without separate approval.
- **Accept:** Actual rights review, permissions and privacy check, default off until cleared.
- **Verify:** External approval evidence.

### TV-712 - Implement private notes and future-self capsules lifecycle
**PLANNED** · High · M · P1 · Depends: TV-272 · Lanes: backend-private-memories, shared-domain/private-memories
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** new private note/capsule API, storage and archive/erasure.
- **Spec:** Owner-only private notes/list entries, optional supported date precision and future unlock date, no scoring, public sharing or automatic notifications. Explicit deletion, archive, synchronous server erasure, offline/account isolation. TV-713 UI.
- **Accept:** Cross-account, lock until date, timezone, archive, delete/erase, unknown date, no raw logs.
- **Verify:** scripts/check.sh backend '*Memor*' && scripts/check.sh backend '*Account*'

### TV-713 - Add private memory and capsule controls
**PLANNED** · Med · M · P1 · Depends: TV-712 · Lanes: compose-ui/logbook/memories
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing Logbook and private entry forms.
- **Spec:** Create/edit/delete private notes/lists/capsules, step-only dates, clear private labels, unlock date and no notification assumption, archive visibility.
- **Accept:** Empty/offline/error, date precision, deletion, account switch, accessible seven locales.
- **Verify:** scripts/check.sh composeApp '*Logbook*'

### TV-714 - Prepare cost-free GCP deployment infrastructure
**PLANNED** · High · M · P0 · Depends: TV-262, TV-272, TV-273 · Lanes: ops/gcp-iac
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** deploy/gcp, template variables and dry-run checks.
- **Spec:** Prepare Cloud Run + Cloud SQL PostGIS IaC, least-privilege IAM, secret references, backup and rollback, budgets as parameters, no actual provisioning or paid resources. No motion render worker. TV-275 cutover.
- **Accept:** Static validate/plan without cloud spend, no credentials committed, encrypted backup plan, reproducible config.
- **Verify:** IaC validate and local checks.

### TV-715 - Prepare release pipeline and production runbook
**PLANNED** · High · M · P0 · Depends: none · Lanes: ops/release-pipeline
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** release workflow and runbook.
- **Spec:** Dry-run build/signing placeholders, staging/prod separation, rollback, restore drill instructions, health checks, OAuth/CORS and monitoring. No deploy on merge or use of paid resources until approved TV-275.
- **Accept:** Safe defaults, explicit manual approval, absent secrets fail closed, no production provisioning.
- **Verify:** Workflow lint and dry-run checks.

### TV-716 - Specify privacy-safe anonymous product funnels
**PLANNED** · High · S · P0 · Depends: none · Lanes: docs/telemetry-policy
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** event taxonomy and privacy audit dossier.
- **Spec:** Propose aggregated onboarding/import/feature conversion counts without user/device identifiers, routes/history, source text or fingerprinting. Consent/legal basis, coarse aggregation, short retention and opt-out; no third-party SDK or tracking yet. TV-718 gate.
- **Accept:** Exact event allowlist and prohibited fields, linkage/low-count risk, retention and deletion review.
- **Verify:** Privacy/security review dossier.

### TV-717 - Implement allowlisted anonymous aggregate funnel metrics
**PLANNED** · High · M · P1 · Depends: TV-716 · Lanes: backend-telemetry, compose-ui/telemetry
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** first-party aggregation interface and fake tests.
- **Spec:** Default off; collect only approved-design coarse anonymous counts; no persistent ID, routes, history, share tracking or client SDK. No live telemetry before TV-718.
- **Accept:** Reject unknown fields, no correlation identifiers, opt-out, low-count protections, retention purge, zero PII logs.
- **Verify:** scripts/check.sh backend '*Metric*' && scripts/check.sh composeApp '*Telemetry*'

### TV-718 - Approve actual privacy audit and enable anonymous funnels
**EXTERNAL CONFIG REQUIRED** · High · XS · P1 · Depends: TV-717 · Lanes: ops/telemetry
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** privacy approval, production flag and retention evidence.
- **Spec:** Owner/security approve exact event schema, consent/legal basis and retention; actual production activation after audit. Existing PII-free backend technical metrics remain independent.
- **Accept:** Documented review, kill switch, production config and purge; default off.
- **Verify:** Privacy approval evidence.

### TV-719 - Prepare production commercial AeroDataBox adapter
**PLANNED** · High · M · P0 · Depends: none · Lanes: backend-aviation/aerodatabox
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing provider adapter, quota and resilient configuration.
- **Spec:** Commercial plan-ready config, quota/rate-limit, cache rights policy, timeout/backoff, disabled graceful fallback, fake tests and cost estimate. No purchase, live calls or credentials. TV-720 plan selection.
- **Accept:** 429/503 fallback, quota exhaustion, no secret logs, no assumptions about purchased tier or rights.
- **Verify:** scripts/check.sh backend '*AeroDataBox*'

### TV-720 - Approve commercial AeroDataBox plan and production credentials
**EXTERNAL CONFIG REQUIRED** · High · XS · P1 · Depends: TV-719 · Lanes: ops/aerodatabox
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** plan and license approval dossier.
- **Spec:** Select exact commercial tier, costs, permitted use/cache/distribution and credentials with owner approval. Do not purchase automatically. TV-275 deploy gate.
- **Accept:** Explicit plan/budget/rights approval, verified credentials and disabled fallback.
- **Verify:** External approval evidence.


### TV-721 - Add opt-in historical Gmail discovery and coverage controls
**PLANNED** · High · M · P2 · Depends: TV-703, TV-704, TV-705 · Lanes: backend-imports/gmail-history, compose-ui/imports/gmail-history
- **Contract:** [Gmail sync security](../architecture/GMAIL_SYNC_SECURITY.md#future-opt-in-historical-discovery-and-attachments-tv-721723).
- **Touch:** Existing fake-backed sync scheduler and Discovery Inbox, historical range selection and progress UI.
- **Spec:** Offer separately opted-in 12-month, five-year and all-available-history scans alongside the 90-day MVP; fixed receipt-time slices, newest-first proposals, bounded resumable scanning, cancel/pause, explicit coverage gaps and fair daily sync. Preserve origin, passenger confirmation, unknowns and Tier C staging. Seven locales, accessible controls; no new scopes, raw persistence, external AI or live expansion before TV-723.
- **Accept:** Dense and changing mailbox pages, old notices with future travel, expired cursors, cancel/erasure, replay, quota fairness, independent daily sync, no implied completed travel or full coverage.
- **Verify:** scripts/check.sh backend '*Mailbox*' && scripts/check.sh composeApp '*Import*'

### TV-722 - Qualify and implement bounded booking attachment extraction
**PLANNED** · High · M · P2 · Depends: TV-703, TV-705 · Lanes: backend-imports/gmail-attachments, compose-ui/imports/gmail-attachments
- **Contract:** [Gmail sync security](../architecture/GMAIL_SYNC_SECURITY.md#future-opt-in-historical-discovery-and-attachments-tv-721723).
- **Touch:** Approved PDF/ICS parser adapter, synthetic fixtures and existing manual/review UI.
- **Spec:** Qualify rights, security and dependency options first; use fake adapter until approved. Only supported booking attachments, deterministic isolated parsing with strict MIME, size, count, expansion and timeout limits; no active content, network, raw retention, external AI or arbitrary attachments. Explicitly disclose expanded data access; preserve manual fallback and existing passenger/confirmation flow. TV-723 gates live access.
- **Accept:** Malformed/oversized/encrypted documents, decompression abuse, links/scripts, unsupported MIME, multi-segment ambiguity, duplicates, cancellation/erase, no attachment reads in MVP, accessible seven locales.
- **Verify:** scripts/check.sh backend '*Mailbox*' && scripts/check.sh composeApp '*Import*'

### TV-723 - Approve expanded Gmail history and attachment access
**EXTERNAL CONFIG REQUIRED** · High · S · P2 · Depends: TV-706, TV-721, TV-722 · Lanes: ops/gmail-expansion
- **Contract:** [Gmail sync security](../architecture/GMAIL_SYNC_SECURITY.md#future-opt-in-historical-discovery-and-attachments-tv-721723).
- **Touch:** Updated Google verification, privacy/security/rights review and release runbook.
- **Spec:** Verify exact approved use, scope-of-use disclosure, separate opt-ins, processor and parser rights, quotas, retention, provenance and deletion impact. Obtain any required provider reassessment and separate owner activation for each expansion. Keep independent flags off until each is cleared; no automatic enablement, purchase or live mailbox access for qualification without approval.
- **Accept:** Evidence for each capability, quota/erasure drill, rollback and old-grant consent migration; blocked capabilities remain disabled without blocking the approved MVP.
- **Verify:** External approval evidence.


### TV-542 - Provide a runnable local desktop Motion Studio host
**PLANNED** · High · M · P0 · Depends: TV-539 · Lanes: compose-ui/motion/desktop-host, build/desktop
- **Contract:** [Local motion export](../architecture/MOTION_LOCAL_EXPORT.md).
- **Touch:** Existing composeApp JVM target and a small local desktop launcher, auth/manifest handoff, Gradle run configuration; no parallel product or UI stack.
- **Spec:** The current JVM target exists for tests, not a released desktop application. Provide a runnable Kotlin/JVM local exporter host that reuses common Studio/player/renderer, accepts an explicitly authorized immutable project revision from the signed-in existing Studio (or reviewed portable editorial script), verifies server authority and uses TV-514 adapter when present. Develop against a fake encoder and manifest fixtures independently. Start with compatible Linux; Windows/macOS support requires actual qualification and lawful packaging, not an assumed Docker install. Keep secrets out of argv, URLs, logs and exported manifests. No new paid service or dependency without approval.
- **Accept:** Run locally from documented Gradle command, explicit authorization and local save, no private data in handoff or cross-account access, offline/unavailable and stale manifest explicit, no cloud encode. Fake adapter renders only synthetic fixtures; actual 4K/60 and desktop release gated by TV-514/518/547. No Android/iOS encoder, no separate consumer destination.
- **Verify:** scripts/check.sh composeApp '*Motion*'; documented local JVM launcher smoke.

## Later personal Wrapped mobile video sharing (P2, not a release prerequisite)

### TV-550 - Qualify and implement Android local Wrapped encoder
**PLANNED** · High · M · P2 · Depends: TV-539, TV-535 · Lanes: compose-ui/motion/android-encoder
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** Android-specific local encoder adapter and synthetic tests.
- **Spec:** Evaluate existing native MediaCodec/MediaMuxer capabilities and rights; implement bounded device-local silent H.264 encoding from common frames, no dependency change without approval. Target 4K/60 on capable devices; explicitly propose any lower profiles for separate approval. Use fixture frames; TV-552 UI and TV-553 release verification. No cloud fallback, arbitrary editorial authoring or screen recording.
- **Accept:** Probe actual dimensions/cadence/no audio, decoded frame parity, backpressure, memory/thermal/disk, lifecycle/cancel, capability detection and cleanup; unsupported devices remain preview-only.
- **Verify:** scripts/check.sh composeApp '*Motion*'; Android device qualification

### TV-551 - Qualify and implement iOS local Wrapped encoder
**PLANNED** · High · M · P2 · Depends: TV-539, TV-535 · Lanes: compose-ui/motion/ios-encoder
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** iOS-specific local encoder adapter and synthetic tests.
- **Spec:** Evaluate native AVFoundation capabilities and rights; implement bounded device-local silent H.264 encoding from common frames, no dependency change without approval. Target 4K/60 on capable devices; explicitly propose any lower profiles for separate approval. Use fixture frames; TV-552 UI and TV-554 release verification. No cloud fallback, arbitrary editorial authoring or screen recording.
- **Accept:** Probe actual dimensions/cadence/no audio, decoded frame parity, backpressure, memory/thermal/disk, lifecycle/cancel, capability detection and cleanup; unsupported devices remain preview-only.
- **Verify:** scripts/check.sh composeApp '*Motion*'; iOS device qualification

### TV-552 - Add mobile Wrapped save and share controls for Instagram
**PLANNED** · Med · M · P2 · Depends: TV-541, TV-513, TV-545 · Lanes: compose-ui/motion/mobile-share, file/wrapped-studio, file/platform-bridge
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** existing Wrapped Studio, common encoder port and platform share bridge.
- **Spec:** Personal deterministic Wrapped only. Build capability-aware local Save video / Share video controls with fake encoders, exact redacted revision/profile, explicit confirmation, cancel/retry/progress, seven-day managed artifact lifecycle, save fallback, system share sheet (Instagram when installed). Preserve existing PNG/ZIP. No direct Instagram SDK, login, automated post, network rendering or new navigation. Per-platform activation flags stay off until TV-553/554.
- **Accept:** Fake unsupported/qualified encoder, stale privacy/revision, identity switch, cancellation, evicted file, no Instagram available, 7 locales and accessibility. No silent downgrade, no MP4 required to play vectors.
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh composeApp '*Wrapped*'

### TV-553 - Release qualified Android personal Wrapped video sharing
**PLANNED** · High · S · P2 · Depends: TV-550, TV-552 · Lanes: tests/motion-android-export, ops/motion-android-export
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** Android qualification matrix and per-platform flag/runbook.
- **Spec:** Verify actual device/profile performance, rights and platform disclosures before enabling Android only. Validate OS share and save on supported devices including Instagram handoff where available. If legal or platform approval missing, mark EXTERNAL CONFIG REQUIRED. No dependency on iOS, desktop export, optional browser or MCP.
- **Accept:** Actual silent video cadence/profile, privacy, lifecycle/cancel, seven-day TTL, share failure fallback, existing PNG/ZIP and vector player regression, feature rollback; no unapproved lower profile.
- **Verify:** Android device matrix and documented rights/approval evidence

### TV-554 - Release qualified iOS personal Wrapped video sharing
**PLANNED** · High · S · P2 · Depends: TV-551, TV-552 · Lanes: tests/motion-ios-export, ops/motion-ios-export
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** iOS qualification matrix and per-platform flag/runbook.
- **Spec:** Verify actual device/profile performance, rights and platform disclosures before enabling iOS only. Validate OS share and save on supported devices including Instagram handoff where available. If legal or platform approval missing, mark EXTERNAL CONFIG REQUIRED. No dependency on Android, desktop export, optional browser or MCP.
- **Accept:** Actual silent video cadence/profile, privacy, lifecycle/cancel, seven-day TTL, share failure fallback, existing PNG/ZIP and vector player regression, feature rollback; no unapproved lower profile.
- **Verify:** iOS device matrix and documented rights/approval evidence

## E10 - Explore: The Living Atlas (high product priority)

Owner-directed 2026-12-12 expansion; [product and technical contract](../product/EXPLORE_LIVING_ATLAS.md), OD-37. P0 = core map, individual art and automatic GPS discovery; P1 = high-priority enhancements, not a speculative horizon. Keep existing TV-207/230–236/283/284/293/294, TV-335/336/353, offline and motion tasks as dependencies, not replacements. New map release TV-836 and GPS release TV-825 are independent gates.

### TV-800 - Qualify the cross-platform OSM map stack
**PLANNED** · High · S · P0 · Depends: none · Lanes: docs/explore-map-stack
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Evaluate MapLibre Native Android/iOS and MapLibre GL JS Web/Wasm through thin approved adapters; benchmark gesture, camera, symbols, lifecycle and accessibility. Compare no-npm integration, licensing, tile provider, attribution, cache/offline terms, cost, data processing and terrain coverage. No purchase or dependency changes before recorded OD-35 approval.
- **Accept:** Decision record plus three-platform spike evidence, failure/fallback matrix, pinned versions, tile attribution and cost/privacy gates; TV-801/802/803 consume it.
- **Verify:** Documented platform smoke spike and license review

### TV-801 - Implement shared Explore map camera and Android renderer
**PLANNED** · High · M · P0 · Depends: TV-800 · Lanes: compose-ui/explore-map/android, shared-domain/explore-map
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Shared camera/filter/selection contract and Android adapter using approved stack; pinch, pan, rotate reset, zoom, fit bounds, location control, markers, clusters, click hit-testing; no new native product logic. Keep existing static atlas.
- **Accept:** Fake adapter common tests; real Android gestures, rotation, lifecycle, antimeridian and attribution; TV-808 integrates.
- **Verify:** scripts/check.sh shared '*Explore*' && scripts/check.sh composeApp '*Explore*'

### TV-802 - Implement iOS Explore map adapter
**PLANNED** · High · M · P0 · Depends: TV-801 · Lanes: compose-ui/explore-map/ios
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Implement shared map port on iOS, thin interop, native gestures and accessibility; no independent screen or domain rules.
- **Accept:** Device/simulator camera and selection parity, map lifecycle, safe-area, permission denied and tile failure; TV-808 integrates.
- **Verify:** iOS device/simulator map smoke and shared contract tests

### TV-803 - Implement Web/Wasm Explore map adapter
**PLANNED** · High · M · P0 · Depends: TV-801 · Lanes: compose-ui/explore-map/web
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Use approved map bridge without a new npm workflow unless approved; keyboard/pointer/touch, wheel zoom, canvas focus, resize and disposal; list fallback if WebGL unavailable.
- **Accept:** Chromium/Firefox/WebKit map/list parity, no console errors, keyboard navigation; TV-808 integrates.
- **Verify:** TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh

### TV-804 - Query a bounded canonical attraction viewport
**PLANNED** · High · M · P0 · Depends: TV-293, TV-294, TV-327 · Lanes: backend-places/explore-spatial, shared-api/explore
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Indexed PostGIS viewport query over active canonical ATTRACTION union of curated sights and UNESCO; dedupe by ID, component geometry and country membership, public category/rarity/system-set filters only; stable cursor and catalogue edition. Exact distinct count across wrapped bbox, no full graph; optional curated cities and airports through separate filters. Catalogue response contains no user state, cacheable by edition/filter, behind existing signed-in access (OD-31). TV-805 owns authenticated personal query; TV-808 UI.
- **Accept:** World/empty/tiny/antimeridian, serial/transboundary, overlap, retired, reject personal status/set/sort in catalogue query, cursor invalidation, 1,500+ fixture and query budget; TV-291/273 methodology. No cache key or payload containing user history.
- **Verify:** scripts/check.sh backend '*ExploreViewport*'

### TV-805 - Return zoom-dependent clusters and synchronized counts
**PLANNED** · High · M · P0 · Depends: TV-804, TV-806 · Lanes: backend-places/explore-clusters, shared-domain/explore-clusters
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Reuse TV-804 spatial predicate; add indexed bounded clustering and stable tile/grid IDs, plus authenticated owner-only viewport projection for Been/Want/Revisit, private collections, personal sorts and exact distinct counts. Apply private filters before count, clustering and pagination, not to an already paged public result. Use existing footprint and TV-806 Want, one coherent catalogue/personal revision per response; private results never shared-cacheable. Public clustering stays user-free. TV-808 UI.
- **Accept:** Cluster totals equal filtered list IDs even at world zoom and dateline; Been/Want overlap, personal filter beyond first public page, private set authorization, account switch/cache isolation, stable paging, mutation/stale-revision recovery and serial dedup. Deterministic expansion and bounded response.
- **Verify:** scripts/check.sh backend '*ExploreCluster*' && scripts/check.sh shared '*Explore*'

### TV-806 - Persist private canonical Want state
**PLANNED** · High · S · P0 · Depends: TV-213, TV-272 · Lanes: backend-places/want, shared-api/want
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Owner-scoped entity-ID preference with idempotent explicit set/unset and version/conflict handling; separate from Been and private notes/capsules TV-712. Add archive round-trip, erasure and retired-ID migration; no TP or visit writes. TV-809 UI.
- **Accept:** Cross-account, retries, concurrent toggles, canonical merge, archive/delete, no footprint changes; exact revisit combination.
- **Verify:** scripts/check.sh backend '*Want*' && scripts/check.sh backend '*Account*'

### TV-807 - Sync Want offline and reconcile map status
**PLANNED** · High · S · P0 · Depends: TV-806, TV-262 · Lanes: shared-domain/offline-want, backend-places/want-sync
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Extend existing account-partitioned causal outbox with explicit desired state and optimistic overlays; preserve Been from existing footprint; reconcile acknowledgements, failures and account switches. TV-809 UI.
- **Accept:** Offline reload/retry, duplicate requests, stale state, sign-out, archive import and deletion; no cross-user leak.
- **Verify:** scripts/check.sh shared '*Offline*' && scripts/check.sh backend '*Want*'

### TV-808 - Make the existing Explore destination map-first
**PLANNED** · High · M · P0 · Depends: TV-801, TV-802, TV-803, TV-805, TV-401 · Lanes: compose-ui/explore/map-shell, file/explore-screen, file/app-route
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Map default, adaptive draggable list on mobile and split pane on wide screens; retain existing collections/countries hub and legacy deep links. Shared camera/selection, viewport updates on settle, map/list focus and full list mode; retain state across details, no extra primary nav. Consume TV-805 authenticated projection for personal state, exact counters and paging; offline partial data explicitly labelled, never claim complete counts from a cached page.
- **Accept:** All three platforms, list-only fallback, exact filtered count, map pin/list selection and legacy routes; seven locales/48dp/200% text.
- **Verify:** scripts/check.sh composeApp '*Explore*' && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh

### TV-809 - Add Been and Want actions to Explore map and list
**PLANNED** · Med · M · P0 · Depends: TV-808, TV-807, TV-235 · Lanes: compose-ui/explore/map-actions, file/entity-card
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Use existing HumanCheckInSheet for Been, evidence and edit/delete; direct Want toggle, independent four states, explicit remove/keep Want after manual visit with undo, automatic visits preserve Want pending review; compact rows and bulk explicit Want actions only.
- **Accept:** No direct Been boolean; manual and derived credit parity, review revisit, offline, accessible state without color, seven locales.
- **Verify:** scripts/check.sh composeApp '*Explore*'

### TV-810 - Connect Omni-Search, filters, layers and sort to map
**PLANNED** · High · M · P0 · Depends: TV-808, TV-809 · Lanes: compose-ui/explore/map-filters
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Reuse existing search/rarity/category contracts; center result; status, UNESCO type, nature/culture, curated cities and airports, collection membership, visited-country and recorded-travel overlays. Sort by center/location distance, rarity, TP, name, catalogue/visit/Want date only if known; stable ties. No uncurated city progress.
- **Accept:** Shared filter parity, no results, permission denied, unavailable dates, no private overlays in shared URL; existing search behavior retained.
- **Verify:** scripts/check.sh composeApp '*Explore*'

### TV-811 - Show serial UNESCO geometry and a compact place preview
**PLANNED** · Med · S · P0 · Depends: TV-808, TV-809, TV-284, TV-294 · Lanes: compose-ui/explore/map-preview
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** One row per canonical property, expand components at local zoom, highlight verified points/polygons; compact card links existing entity profile, collection memberships and manual feats TV-238. No auto-credit from marker proximity or inferred summit.
- **Accept:** Serial/transboundary, overlapping marker, missing geometry, reviewed alias and detail return; no duplicate TP or UI check-ins.
- **Verify:** scripts/check.sh composeApp '*Explore*'

### TV-812 - Define a complete individual attraction vector art registry
**PLANNED** · High · M · P0 · Depends: TV-294, TV-207 · Lanes: catalogue-art/registry, docs/explore-art
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Freeze a reproducible manifest of every active curated ATTRACTION + UNESCO canonical ID (actual count, never hardcode 1500); stable icon asset key, subject brief, source/rights, visual motif, review status, shard and catalogue edition. Resolve aliases; no generic category icon counts as coverage. Define consistent art grammar, map-size silhouette and detailed view; TV-817/818 integrate.
- **Accept:** Exact manifest/catalogue bijection, no missing/duplicate IDs, inactive handling, source/rights checks, deterministic balanced shard plan, CI coverage and visual review criteria.
- **Verify:** ./gradlew -q verifyStaticDataPolicy && catalogue-art manifest validation

### TV-813 - Build safe reusable vector asset pipeline and renderer
**PLANNED** · High · M · P0 · Depends: TV-812 · Lanes: compose-ui/explore-art/renderer, catalogue-art/tooling
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Ship a per-shard validator CLI (`catalogue-art validate --shard <group>/NN`: rights, hash, sanitization, near-duplicate, manifest bijection; authoring mode allows incomplete other shards, final mode requires full approved edition) used by TV-837–868 and reused by TV-817. Approved original SVG/vector resources, offline indexed loading, sanitization (no scripts/external refs/fonts), bounded complexity/size, deterministic sprite or atlas, theme/state overlays separate from art; reusable Compose/map/Studio adapter. TV-818 UI.
- **Accept:** Malformed vector rejection, cache eviction and low-memory, Android/iOS/web render parity, 24/32/64/128dp visual QA and coverage report; fallback category icon only for unreleased/failed loads.
- **Verify:** ./gradlew -q verifyStaticDataPolicy && scripts/check.sh composeApp '*PlaceArt*'

### TV-814 - Produce individual icons for curated non-UNESCO attractions
**PLANNED** · Med · M · P0 · Depends: TV-837, TV-838, TV-839, TV-840, TV-841, TV-842, TV-843, TV-844 · Lanes: catalogue-art/non-unesco
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Review and reconcile every curated non-UNESCO art shard TV-837–TV-844 against the pinned registry; resolve any cross-shard near-duplicates and missing or retired IDs; no parallel duplicate authoring.
- **Accept:** Exact 100% approved group coverage and consistent art direction, asset rights and contact sheets. No generic symbols counted.
- **Verify:** Catalogue art validator and group contact-sheet review

### TV-815 - Produce individual icons for UNESCO cultural and mixed properties
**PLANNED** · Med · M · P0 · Depends: TV-845, TV-846, TV-847, TV-848, TV-849, TV-850, TV-851, TV-852, TV-853, TV-854, TV-855, TV-856, TV-857, TV-858, TV-859, TV-860, TV-861, TV-862 · Lanes: catalogue-art/unesco-cultural
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Review and reconcile every UNESCO cultural/mixed art shard TV-845–TV-862 against the pinned registry; resolve any cross-shard near-duplicates and missing or retired IDs; no parallel duplicate authoring.
- **Accept:** Exact 100% approved group coverage and consistent art direction, asset rights and contact sheets. No generic symbols counted.
- **Verify:** Catalogue art validator and group contact-sheet review

### TV-816 - Produce individual icons for UNESCO natural properties
**PLANNED** · Med · M · P0 · Depends: TV-863, TV-864, TV-865, TV-866, TV-867, TV-868 · Lanes: catalogue-art/unesco-natural
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Review and reconcile every UNESCO natural art shard TV-863–TV-868 against the pinned registry; resolve any cross-shard near-duplicates and missing or retired IDs; no parallel duplicate authoring.
- **Accept:** Exact 100% approved group coverage and consistent art direction, asset rights and contact sheets. No generic symbols counted.
- **Verify:** Catalogue art validator and group contact-sheet review

### TV-817 - Gate catalogue publication on individual vector coverage
**PLANNED** · High · S · P0 · Depends: TV-814, TV-815, TV-816 · Lanes: catalogue-art/coverage, tests/catalogue-art
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Validate every active attraction has approved original icon and exact canonical mapping; check asset hashes, duplicate near-silhouettes via flagged review, valid bounded vectors, credits and removal/merge handling. No silent fallback satisfies coverage. Future catalogue additions require art before release.
- **Accept:** Full real edition report including total and 100% approval, fail on missing/broken/duplicate unapproved art; golden visual audit all shards.
- **Verify:** ./gradlew -q verifyStaticDataPolicy && full catalogue art validation

### TV-818 - Render distinctive place icons throughout the collector experience
**PLANNED** · High · M · P0 · Depends: TV-813, TV-811, TV-869 · ReleaseRequires: TV-817 · Lanes: compose-ui/explore-art/consumers, file/collectible-emblems
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Use individual art on map pins, compact list, entity detail, sets and Want; retain TV-207 category emblems as filter/cluster symbols. Status/rareness separately legible, declutter and lazy-load; add reusable art hooks for Studio/reveal without duplicating render engines. ReleaseRequires TV-817.
- **Accept:** Selected/been/want/revisit, 1,500+ symbols under clustering, theme/contrast and screen reader, no wrong icon or image networking; actual coverage enforced before release.
- **Verify:** scripts/check.sh composeApp '*PlaceArt*' && scripts/check.sh composeApp '*Explore*'

### TV-819 - Curate safe GPS visit evidence profiles
**PLANNED** · High · M · P0 · Depends: TV-294 · Lanes: catalogue-data/gps-visit-profiles, shared-domain/gps-visit-policy
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** For each candidate record reviewed visitable point/area semantics, safe accuracy-aware radius or polygon, exclusions, dwell and motion criteria, transboundary sides and ambiguity (all transboundary properties review-only under OD-01/15); separate summit/feat, inaccessible/large/representative-only sites. Default unsupported to review only. No mass automatic radius from map pin.
- **Accept:** Versioned profiles with source and rights, no summit inference; false-positive fixture suite for flyover, motorway, train, hotel next door, tunnel, serial and border sites. TV-820/821 consume.
- **Verify:** scripts/check.sh shared '*GpsVisit*' && catalogue profile audit

### TV-820 - Implement deterministic conservative GPS visit detector
**PLANNED** · High · M · P0 · Depends: TV-819 · Lanes: shared-domain/gps-visit-detector
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Pure bounded state machine over explicit opt-in live session samples, monotonic dwell with gap reset, uncertainty containment, accuracy/speed/altitude sanity and independent fixes, overlapping-site ambiguity, evidence version and stable candidate ID. High confidence auto-eligible; ambiguous review only; low confidence discard. TV-823/824 UI.
- **Accept:** Replay false-positive fixtures, jitter, stale/spoofed/impossible fixes, location denial, drive-through, airplane, dateline, restart and policy change; never infer summit or country from proximity alone.
- **Verify:** scripts/check.sh shared '*GpsVisit*'

### TV-821 - Commit GPS-confirmed visits through existing visit service
**PLANNED** · High · M · P0 · Depends: TV-820, TV-325, TV-272 · Lanes: backend-places/gps-visit, file/visit-episode-service
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Add validated GPS_AUTOMATIC provenance as direct evidence under OD-37, not synthetic propagation. Server validates signed-in session consent/epoch, profile version, idempotency, actual time, timeline rules and existing matching visit. Client sends bounded evidence summary (fix counts, dwell, max accuracy, geometry/profile ID) plus minimal time-stamped location/accuracy witnesses sufficient for server containment and motion checks; no full track upload. Revalidate profile, plausibility and overlapping ambiguity server-side; reject missing/invalid witnesses or route to Tier C. No client assertion alone constitutes validation, and even valid witnesses are not tamper-proof; release requires documented threat-model/retention approval TV-825. Transboundary stays manual. Persist only approved minimal provenance; corrections/rejection win. TV-824 UI.
- **Accept:** Replay/multi-device dedup, forged/inconsistent summary or witnesses, profile mismatch, existing manual visit, side ambiguity, timeline conflict, revocation, source deletion/undo/restore, archive/erase; same footprint and evaluator as manual.
- **Verify:** scripts/check.sh backend '*GpsVisit*' && scripts/check.sh backend '*Account*'

### TV-822 - Add explicit opt-in GPS discovery session on Android and iOS
**PLANNED** · High · M · P0 · Depends: TV-820, TV-261 · Lanes: compose-ui/gps-discovery/session, platform/location
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Reuse existing platform location ports/recording and offline catalogue; standalone discovery session without mandatory Trip. Default off, foreground start/stop, optional OS-permitted background for explicit active session only, persistent system indicator, pause/stop, consent per account, battery-aware sampling; no browser background tracking. TV-824 settings/review.
- **Accept:** Denied/approximate/revoked permissions, OS kill, reboot, account switch, low battery/offline, stop cancels processing, no location without consent; device tests.
- **Verify:** Android/iOS location session device qualification and common tests

### TV-823 - Queue offline GPS visits and ambiguous candidates safely
**PLANNED** · High · M · P0 · Depends: TV-821, TV-822, TV-262 · Lanes: shared-domain/offline-gps-discovery, backend-places/gps-sync
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Reuse existing outbox and Discovery Inbox for ambiguous evidence; only qualified evidence with valid consent may auto-commit on reconnect; never convert imported GPX to auto visits. Bound encrypted/account-scoped transient samples and proof retention; respect stop/revoke, rejection tombstones, stale policy and conflicts. TV-824 UI.
- **Accept:** Offline restart, revoked permission, retry/reorder, policy version change, rejected suggestion, duplicate manual check-in, no silent visit loss or cross-account data.
- **Verify:** scripts/check.sh shared '*Offline*' && scripts/check.sh backend '*GpsVisit*'

### TV-824 - Expose automatic discoveries with control and undo
**PLANNED** · High · M · P0 · Depends: TV-821, TV-822, TV-823, TV-809 · Lanes: compose-ui/explore/gps-discovery, compose-ui/settings/gps-discovery
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Explore start/stop, settings explanation and opt-in, current session state, visit detected receipt with why/accuracy/dwell, undo/edit, ambiguous review reusing existing check-in, suppression after rejection, sync states; optional local notification only with explicit OS permission. No prompt every pass, no location public share.
- **Accept:** Actual auto-visit without per-visit tap, uncertain stays require explicit confirmation; deny/offline/stop/undo, TP recalculates, 7 locales and accessibility.
- **Verify:** scripts/check.sh composeApp '*GpsVisit*'

### TV-825 - Qualify and release GPS auto-visit separately by platform
**PLANNED** · High · M · P0 · Depends: TV-824 · Lanes: tests/gps-discovery, ops/gps-discovery
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Privacy threat model, platform/store permission and disclosure review, field and synthetic labelled fixtures, battery budgets, per-profile precision audit, feature flags default disabled until qualification. Calibrate conservative thresholds and document false positives/negatives; no new analytics with user coordinates. Support kill switch and rollout.
- **Accept:** No false awards in mandatory adversarial fixtures, real Android/iOS evidence and documented accuracy/energy metrics, archive/delete and revocation tests; production only when rights/privacy approval recorded.
- **Verify:** Device field qualification + scripts/check.sh backend '*GpsVisit*'

### TV-826 - Add Dream Map and wishlist browsing
**PLANNED** · Med · S · P1 · Depends: TV-809, TV-810 · Lanes: compose-ui/explore/dream-map
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Want mode and dedicated compact list within Explore, group by country/category/collection, revisit filter, count and bulk remove with undo; map fit and stable sorting. Reuse Want relation, not another list or favorites.
- **Accept:** Empty/large lists, offline, visited+want, multi-country dedup and deletion; no points from Want.
- **Verify:** scripts/check.sh composeApp '*Explore*'

### TV-827 - Add Around Me and local discovery presets
**PLANNED** · High · S · P1 · Depends: TV-810, TV-804 · Lanes: compose-ui/explore/nearby, backend-places/explore-radius
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Explicit one-shot location or map center; radius 10/25/50/100/250 km, distance-labelled straight line, nearest/unvisited/Want presets and Rare+ Hidden Gems with factual rarity labels. Never start discovery session implicitly.
- **Accept:** Denied location/manual center, no location persistence, geodesic/dateline, invalid radius, exact results and no GPS auto-marking by browse.
- **Verify:** scripts/check.sh backend '*ExploreRadius*' && scripts/check.sh composeApp '*Explore*'

### TV-828 - Add country and region catalogue passports
**PLANNED** · High · M · P1 · Depends: TV-810, TV-327, TV-395 · Lanes: compose-ui/explore/passport, backend-places/explore-passport
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Explicit selected territory/continent or existing reviewed region/set, canonical distinct progress by categories, want/missing and drilldown; disclose catalogue edition/denominator and overlapping categories; no global completion claim or new region entity.
- **Accept:** Transboundary side evidence, overlapping sets, zero denominator/unknown, personal lenses and retired items; no points or new achievement logic.
- **Verify:** scripts/check.sh backend '*ExplorePassport*' && scripts/check.sh composeApp '*Explore*'

### TV-829 - Project existing collection hunts onto the map
**PLANNED** · Low · S · P1 · Depends: TV-810, TV-335, TV-336, TV-353 · Lanes: compose-ui/explore/collection-map
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Wire existing Almost There, missing-member sets and Memory Hunt UI to the existing TV-810 map filter/navigation contract using already authorized IDs/reasons; Unfinished Business is only a preset of existing eligible candidates. No new query, selection, permission or evaluator logic. If the existing contract cannot express it, escalate before claiming; no guessed fallback.
- **Accept:** Same candidates and counts as original surfaces, private set permission, no duplicated tasks or inferred dates; restore filters on back.
- **Verify:** scripts/check.sh composeApp '*Explore*'

### TV-830 - Open Explore from destination and existing journey context
**PLANNED** · High · M · P1 · Depends: TV-810, TV-827, TV-373 · Lanes: compose-ui/explore/context-links, backend-places/explore-corridor
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Open destination airport/city or confirmed journey stop/recorded track map with optional unvisited/Want filters; near arrival and existing-track corridor via bounded indexed distance, distinguish straight-line stop proximity from actual trace. No route planning, auto visit or implicit sharing.
- **Accept:** Planned/actual separation, no trace means stop-radius only, no route inference, account isolation and date/selection preservation.
- **Verify:** scripts/check.sh backend '*ExploreCorridor*' && scripts/check.sh composeApp '*Explore*'

### TV-831 - Add safe Surprise Me and density discovery modes
**PLANNED** · Med · S · P1 · Depends: TV-810, TV-805 · Lanes: compose-ui/explore/discovery-presets
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Random eligible unvisited canonical attraction in current filters using bounded deterministic seeded selection and avoid recent repeats; heatmap uses exact distinct aggregated unvisited or Want counts, label density/count method. No new AI or rarity logic.
- **Accept:** Empty filters, repeat handling, reproducible seed tests, zoom normalization, privacy and no hidden counts.
- **Verify:** scripts/check.sh shared '*Explore*' && scripts/check.sh composeApp '*Explore*'

### TV-832 - Show conditional collector impact on the map
**PLANNED** · High · M · P1 · Depends: TV-829, TV-330 · Lanes: backend-places/explore-impact, compose-ui/explore/impact
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Reuse pinned cabinet inputs/evaluator for bounded selected canonical attractions, exact distinct potential entity TP, affected set progress and supported trophy deltas; label hypothetical, no persistent awards, union not sum of individual deltas. Unknown side/eligibility remains conditional.
- **Accept:** Overlap, previously visited, removed evidence, unknown trophy family and partial membership; score parity with actual evaluator, no writes.
- **Verify:** scripts/check.sh backend '*ExploreImpact*' && scripts/check.sh composeApp '*Explore*'

### TV-833 - Export and deep-link Explore safely
**PLANNED** · High · M · P1 · Depends: TV-826, TV-810, TV-271 · Lanes: compose-ui/explore/share, shared-domain/explore-export
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Public area link only camera and nonprivate filters; private Want/Been export by explicit local GPX/KML/GeoJSON action with preview; handoff target coordinates to installed external navigation. Reuse archive/OS sharing, no hosted private lists or coordinates in public snapshots.
- **Accept:** Round-trip URI, injection and unsafe links, redaction, transboundary components, cancelled share and no account data exposure.
- **Verify:** scripts/check.sh shared '*ExploreExport*' && scripts/check.sh composeApp '*Explore*'

### TV-834 - Qualify terrain styles and offline regional map packs
**PLANNED** · High · M · P1 · Depends: TV-800, TV-808, TV-261 · Lanes: compose-ui/explore-map/offline, ops/explore-tiles
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Approved terrain and light/dark styles, license-permitted bounded regional offline packs with download size, attribution, version/checksum, quota, cancellation, eviction, stale/partial state. Do not fetch offline from public OSM tile servers; provider/cost/rights approval required.
- **Accept:** Airplane-mode map and cached catalogue, interrupted download and corrupt pack, no unbounded cache; actual device and provider qualification.
- **Verify:** Platform offline map smoke, license and storage audit

### TV-835 - Integrate Explore insights with Overview, Wrapped and Studio
**PLANNED** · High · M · P1 · Depends: TV-826, TV-828, TV-829, TV-270, TV-503 · Lanes: compose-ui/explore/insights, compose-ui/studio/explore
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Reuse bounded existing aggregates for discoveries/year, wishlist countries, revisit count, completion-nearby, catalogue progress; add local redacted Been/Dream Map Studio template and shareable aggregate only. Motion integration through existing scene/fact ports when available, no second renderer.
- **Accept:** Actual vs Want labels, no duplicate stats or points, privacy redaction, stale/unknown data, no raw coordinates in public snapshots.
- **Verify:** scripts/check.sh composeApp '*Wrapped*' && scripts/check.sh composeApp '*Explore*'

### TV-836 - Release the complete Living Atlas with cross-platform QA
**PLANNED** · High · M · P0 · Depends: TV-810, TV-811, TV-817, TV-818, TV-274 · Lanes: tests/explore-release, ops/explore-release
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Full catalogue, seven locales, list/marker parity, gestures, low-memory, offline/error fallbacks, accessibility, provider attribution/privacy, benchmarks on reference devices and PostGIS. Gate core map release on individual vector coverage; GPS release independently gated by TV-825; P1 extensions separately flagged until ready.
- **Accept:** Documented p95 budgets with real dataset, 1,500+ and larger stress fixtures, 100% icons, Android/iOS/Web smoke, account isolation and no broken old routes. No release without qualified tiles and all required approvals.
- **Verify:** scripts/check-changed.sh && TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh

### Individual place vector production shards

TV-837–868 are disjoint, high-priority authoring batches. TV-869 freezes the reviewed visual style before mass production. TV-812 assigns every active canonical ID exactly once to the relevant category partition, sorts stable IDs and divides each group into the stated number of contiguous balanced shards (pin the edition; never rebalance claimed work). New additions before publication are allocated explicitly and checked by TV-817. Group gates TV-814–816 depend on all their shards; TV-817/836 gate full release.

### TV-837 - Author curated non-UNESCO vectors, shard 01/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-01
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 01/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/01 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-838 - Author curated non-UNESCO vectors, shard 02/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-02
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 02/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/02 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-839 - Author curated non-UNESCO vectors, shard 03/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-03
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 03/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/03 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-840 - Author curated non-UNESCO vectors, shard 04/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-04
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 04/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/04 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-841 - Author curated non-UNESCO vectors, shard 05/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-05
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 05/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/05 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-842 - Author curated non-UNESCO vectors, shard 06/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-06
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 06/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/06 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-843 - Author curated non-UNESCO vectors, shard 07/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-07
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 07/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/07 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-844 - Author curated non-UNESCO vectors, shard 08/8
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/non-unesco/shard-08
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 08/8 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard non-unesco/08 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-845 - Author UNESCO cultural/mixed vectors, shard 01/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-01
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 01/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/01 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-846 - Author UNESCO cultural/mixed vectors, shard 02/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-02
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 02/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/02 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-847 - Author UNESCO cultural/mixed vectors, shard 03/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-03
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 03/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/03 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-848 - Author UNESCO cultural/mixed vectors, shard 04/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-04
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 04/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/04 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-849 - Author UNESCO cultural/mixed vectors, shard 05/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-05
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 05/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/05 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-850 - Author UNESCO cultural/mixed vectors, shard 06/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-06
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 06/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/06 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-851 - Author UNESCO cultural/mixed vectors, shard 07/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-07
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 07/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/07 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-852 - Author UNESCO cultural/mixed vectors, shard 08/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-08
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 08/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/08 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-853 - Author UNESCO cultural/mixed vectors, shard 09/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-09
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 09/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/09 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-854 - Author UNESCO cultural/mixed vectors, shard 10/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-10
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 10/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/10 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-855 - Author UNESCO cultural/mixed vectors, shard 11/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-11
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 11/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/11 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-856 - Author UNESCO cultural/mixed vectors, shard 12/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-12
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 12/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/12 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-857 - Author UNESCO cultural/mixed vectors, shard 13/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-13
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 13/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/13 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-858 - Author UNESCO cultural/mixed vectors, shard 14/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-14
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 14/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/14 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-859 - Author UNESCO cultural/mixed vectors, shard 15/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-15
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 15/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/15 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-860 - Author UNESCO cultural/mixed vectors, shard 16/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-16
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 16/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/16 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-861 - Author UNESCO cultural/mixed vectors, shard 17/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-17
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 17/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/17 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-862 - Author UNESCO cultural/mixed vectors, shard 18/18
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-cultural/shard-18
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 18/18 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-cultural/18 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-863 - Author UNESCO natural vectors, shard 01/6
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-natural/shard-01
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 01/6 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-natural/01 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-864 - Author UNESCO natural vectors, shard 02/6
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-natural/shard-02
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 02/6 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-natural/02 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-865 - Author UNESCO natural vectors, shard 03/6
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-natural/shard-03
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 03/6 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-natural/03 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-866 - Author UNESCO natural vectors, shard 04/6
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-natural/shard-04
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 04/6 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-natural/04 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-867 - Author UNESCO natural vectors, shard 05/6
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-natural/shard-05
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 05/6 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-natural/05 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-868 - Author UNESCO natural vectors, shard 06/6
**PLANNED** · Med · M · P0 · Depends: TV-869 · Lanes: catalogue-art/unesco-natural/shard-06
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Author and commit original site-specific vectors for exactly the canonical IDs assigned to shard 06/6 in the pinned art registry. Use real reference features, record source/rights, keep assets distinct, small and offline-ready. Follow the approved TV-869 reference art/style and bounded batch rules; reuse pilot assets assigned to this shard without reauthoring. No other shard edits, generic recolors or runtime image generation.
- **Accept:** 100% assigned IDs with reviewed art and per-shard contact sheet; render 24/32/64/128dp, validate rights and asset hashes, flag near-duplicates. Empty shard explicitly verified; never skip assigned entries.
- **Verify:** catalogue-art validate --shard unesco-natural/06 (CLI from TV-813; final shard mode) and independent visual contact-sheet review

### TV-869 - Establish a reviewed signature icon art pilot
**PLANNED** · High · M · P0 · Depends: TV-812, TV-813 · Lanes: catalogue-art/pilot, docs/explore-art
- **Contract:** [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md).
- **Spec:** Before mass authoring, create 12–18 original reference icons across landmarks, nature, serial/abstract UNESCO, visually similar sites and mixed properties using pinned canonical IDs. Review together at 24/32/64/128dp in light/dark and map/list/Studio contexts; freeze reusable design tokens, optical rules, complexity/size budgets, provenance and an independent reviewer rubric. Use actual assets in their assigned shard paths and coordinate exclusive claim before writing. Remaining shards use the accepted style; no generic template recolors or new paid tooling.
- **Accept:** Representative difficult cases pass factual, visual, rights and performance review; pilot rejection triggers refinement, no mass production until reviewed. Pin reference contact sheet and golden renders; all pilot IDs count exactly once toward their assigned shard and final coverage. Demonstrate feasible PR batch size; split any oversized shard into explicit disjoint claimable subtasks before authoring, preserving umbrella gates.
- **Verify:** TV-813 validator, reference contact-sheet review and cross-platform golden renders.

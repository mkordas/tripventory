# Agent context digest (Codebase jump map)

`AGENTS.md` is already in your prompt—do **not** re-read full docs unless a ticket is ambiguous (`docs/architecture/OWNER_DECISIONS.md`, `docs/architecture/ROADMAP_ARCHITECTURE.md`, `docs/product/PRODUCT_VISION.md`, `docs/architecture/PRODUCT_PRINCIPLES.md`). CI runs `scripts/check-digest.sh`.

## 1. Fast dispatch & verification commands
- Run the [shared next workflow](../../.agents/skills/next/SKILL.md) with `standard` (default) or `advanced`. To inspect a ready ticket without claiming it, run `scripts/backlog-item.sh --next <standard|advanced>`.
- Inspect parallel disjoint-lane wave / open items: `scripts/backlog-item.sh --wave` · `scripts/backlog-item.sh --ready` · `scripts/backlog-item.sh TV-2xx`
- Focused test: `scripts/check.sh <shared|composeApp|backend> ['*Filter*']`
- Pre-push gate: `scripts/check-changed.sh` (+ `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh` if UI changed)
- CI failure reader: `scripts/ci-failures.sh <pr|run-id>`

## 2. Module & file jump map (jump directly—avoid repo scans)
- **`:shared` (`shared/src/commonMain/kotlin/io/tripventory/shared/`):**
  - `domain/`: `RarityTier.kt` (`COMMON..MYTHIC` + `entityTp`/`trophyBonusTp`), `CountryRarity.kt`, `TravelContracts.kt` (`TimelineValidator`, `ActivityRelation`), `AppRoute.kt`, `FlightQualityInbox.kt`, `FlightDistanceCalculator` (`FlightStatistics.kt`).
  - `api/`: `FlightApiModels.kt`, `AirportIntelligenceModels.kt`, `AuthSessionModels.kt`.
  - `flight/`: `ManualFlightPlanner.kt`, `FlightRouteGeometry.kt`, `FlightYear.kt`.
  - `offline/`: `OfflineOutbox.kt`, `OfflineReadCache.kt`, `airports/` (`AirportRarity.kt`, `AirportSnapshotCodec.kt`, `AirportLocalStore.kt`, `VisitedAirports.kt`).
  - `resources/`: `Utf8Properties.kt` (`parseStrict`).
- **`:composeApp` (`composeApp/src/commonMain/`):**
  - `kotlin/io/tripventory/compose/`: `App.kt`, `AppChrome.kt`, `AppSessionController.kt`, `OverviewTravelCard.kt`, `OverviewStatTiles.kt`, `FlagCollection.kt`, `RarityStyle.kt`, `FlightDetailPage.kt`, `FlightQualityInboxCard.kt`, `OfflineAirportCapturePanel.kt`, `RoadTripPanel.kt`, `RoadTripDetailPage.kt`, `TravelDataPanel.kt`, `WorldCountriesCard.kt`, `AirportExplorerPanel.kt`, `UiText.kt` / `UiTextAviation.kt` / `UiTextWorld.kt`, `countries/CountryCategorySelection.kt`, `map/` (`CountryMapPicker.kt`, `FlightRouteLayer.kt`, `RoadTripMap.kt`).
  - `composeResources/files/`: `i18n/{en,pl,de,es,fr,it,pt}.properties`, `territories/*.properties`, `map/world_territories.bin`.
- **`:backend` (`backend/src/main/`):**
  - Packages (`kotlin/io/tripventory/`): `aviation` (`FlightController`, `ManualFlightService`, `FlightCountryImpactService`, `FlightQualityInboxService`), `countries` (`CountryCatalogService`, `JdbcCountryCatalogRepository`, `ConstituentAirportLinker`), `dashboard` (`OverviewStatsService`, `DashboardSummaryService`), `geography` (`AirportSnapshotService`, `AirportIntelligenceService`, `AirportFacetReconciler`, `OurAirportsImportService`, `JdbcPlaceSearchRepository`), `collections` (`CollectionService`), `sights`, `visits` (`VisitEpisodeService`, `VisitTimelineService`), `roadtrips` (`RoadTripService`, `JdbcRoadTripRepository`), `imports` (`FlightCsvImportService`), `sync` (`SyncMutationService`), `identity`, `common` (`UserTimelineLock`, `ApiExceptionHandler`).
  - Static data & DDL (`resources/`): `catalogue/` (`.tsv`/`.json`/`.properties < 512 KB`), `db/migration/V*__*.sql` (use `V<ticket>__<slug>.sql` for new tickets; `out-of-order: true`).
- **`:e2eTest`:** `WebE2ESupport.kt`, `OverviewWebE2ETest.kt`, `FlightsWebE2ETest.kt`, `CountriesWebE2ETest.kt`, `RoadTripsWebE2ETest.kt`.

## 3. Epic index (`TV-201`..`TV-323`, all owner decisions `OD-01..11`, `FP-01..06`, `RV-01..03` locked)
- `E0` (`TV-201..207`): Foundation, search scale & reusable rarity/emblem leaf UI · `E1` (`TV-210..215`): `O(U)` `UserFootprintEngine` & `WorldSet` schema · `E2` (`TV-220..225`): Airport Collector 2.0 & `AircraftRarity` fleet · `E3` (`TV-230..236`): `#/explore` Omni-Search, UNESCO/Nature sets & 1-tap check-in · `E4` (`TV-240..245`): 6-tier Trophies, `TP`, Rarity Vault & Life Logbook · `E5` (`TV-250..256`): `DATE_ONLY` flights, multi-CSV/`.ics`/GPX, World Reveal & Discovery Inbox · `E6` (`TV-260..264`): Zero-npm chunked offline store & AI staging · `E7` (`TV-270..275`): 9:16 Wrapped, `ONLY_ME` sharing, GDPR archive & GCP launch · Follow-up (`TV-277`): date-only flights in list/detail · (`TV-278`): Overview Era scrubber · (`TV-279`): GPX file picker + Landmark candidates · (`TV-280`): place/country/trip feeds for Personal Records · (`TV-290`): Achievement data sources & Explorer Rank · (`TV-292`): remaining Achievement sets · (`TV-284`): entity card map, rarity and in-card visit edit · (`TV-291`): Overview and Sets 50 ms query budgets · (`TV-293`): UNESCO manifest importer into `geo_entity` · (`TV-294`): UNESCO World Heritage set in Sets and Explore · (`TV-295`): offline-aware Footprint/TP display + Edit Times · (`TV-296`): add past road trips offline · Postponed (`TV-276`): Opt-in profiles/rankings.
- `E8` (`TV-299..323`): [Motion Engine](../architecture/MOTION_ENGINE.md) / [Motion Studio](../product/MOTION_ENGINE.md). Kotlin frame/scene contract, Standard scene leaves (`TV-321`–`TV-323`), deterministic story planner (`TV-312` before preview `TV-306`), authoritative server facts (`TV-320` before render jobs), private MP4 (`TV-309`), editorial (`TV-311`), optional AI/audio/tools. Export requires approved renderer ADR (`TV-300`); core release `TV-318`, advanced release `TV-319`. No separate JS workflow or public raw-history sharing.

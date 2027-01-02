# Tripventory v2.0 execution backlog

Prioritized implementation roadmap (`2026-12-09` reset). Query one ticket at a time via `scripts/backlog-item.sh TV-2xx` or list open work via `scripts/backlog-item.sh --open`; do not read this entire file during routine single-ticket sessions.

## Active sprint — Explore first (OD-58) + owner-directed collector lane

<!-- active-sprint-next: TV-888, TV-802, TV-803, TV-890, TV-817, TV-818, TV-881, TV-836, TV-897, TV-899, TV-902, TV-826, TV-827, TV-829, TV-887 -->
<!-- active-sprint-next: TV-349, TV-405, TV-329, TV-334, TV-363, TV-380, TV-381, TV-338, TV-388, TV-398 -->

Automatic `--next` prioritizes eligible sprint tickets before other eligible PLANNED work; `--wave` prioritizes sprint capacity and fills free lanes with other eligible work. Sprint membership is not a claim gate. Hard prerequisites, tier, capability, model, lane and owner-decision checks still apply. `--ready` remains a full inventory; direct claims retain existing rules. Replace this sprint list only with the next owner priority.

TV-888 qualified CARTO and #466 shipped the shared layer. Resume TV-802 for synthetic Android and iOS evidence before TV-836 qualifies protected owner-only Web. The fixed golden edition and its release validator can proceed in parallel. The private 48-place calibration (TV-899, [#424](https://github.com/mkordas/tripventory/pull/424)) and repository-backed editorial ratings (TV-902, [#344](https://github.com/mkordas/tripventory/pull/344)) are already on `main`; neither is new work or deployment evidence. The editorial ratings are available by default to signed-in accounts without a manual import. Full-catalogue art expansion does not gate the first Explore handoff. A claim, docs PR, or preflight is not completion.

Owner-directed collector lane (2026-12-23, PR #866): reactivate Cabinet of Curiosities and Country Seals publication/reveal after their prerequisites. Active dispatch includes the requested dependency chain; other optional work remains PLANNED at P2 outside the sprint, with lane locks and required evidence unchanged. Sequence TV-348 → TV-349 → TV-405 and TV-363 → TV-380 → TV-381, with TV-398 conditional briefing after its own prerequisites.

## Shared execution contract (applies to every ticket)
- **Small sets first:** Translate around 20 simple source strings directly into all seven locales in the same PR. This includes short catalogue labels and captions. No Google setup, credentials or separate translation ticket. Use judgment around 20. This rule takes precedence over bulk-copy guidance throughout the backlog.
- **Bulk descriptions:** For hundreds of attraction descriptions, public explanations and similar repeated records, write EN plus optional editorial languages such as PL. Use the [Google cache](../i18n/CATALOGUE_TRANSLATION.md) for remaining languages. Never mass-translate with an LLM. A small shard of a large catalogue is still bulk. In a mixed feature, finish its labels now and batch only the descriptions. Preserve verified names, reviewed overrides, privacy and publication checks.
- **Bulk workflow:** Seven locales are the output requirement. Use `scripts/i18n/google_catalogue.py plan` for approved public prefixes, publisher-only `fetch` for misses and offline `apply` after attribution review (TV-1163). The older `catalogue_i18n.py --plan/--apply` handles editorial pairs only. This supersedes instructions to fill six locales manually, including TV-1036. Run `--check`, sample the result and report unresolved keys. Never fill gaps by copying EN or asking an LLM for the other languages.
- **Experience Intelligence (including TV-1038):** use existing codes for visit conditions, seasons, accessibility, interests and alternative reasons. Only exceptional public notes, variant descriptions and alternative explanations enter the Google cache. Reuse one key across previews, detail, offline and planning. Never send itineraries, recommendations personalized for a traveller or source evidence.
- **Decision vs evidence gates (2026-12-13):** Follow the [round 2 owner decisions](../architecture/OWNER_DECISIONS.md#owner-decisions--unblock-roadmap-round-2-2026-12-13). Do not re-ask delegated zero-cost compliant technical choices; keep real licence/rights, privacy/security, device, provider, configuration and release evidence gates. Unanswered or rejected scope is not approval; exact rank and collection tables and art pilot still require owner selection. `EXTERNAL CONFIG REQUIRED` does not stop unrelated work.
- **1-call dispatch:** Run `scripts/backlog-item.sh --next <low|med|high>` (or `--ready` / `--wave`). Low = work whose files, contracts, edge cases and acceptance are pinned, so the cheapest capable model can finish it without a design decision: data corrections, deterministic UI fixes, loaders and endpoints inside a written contract, refactors, imports, localization, CI and tests. Med = ordinary features within established contracts that still need local judgement. High = cross-module contracts, difficult algorithms, data correctness, security/privacy, migrations with semantic risk, or architectural decisions. Tier is reasoning/risk, not ticket size, priority, or model. Each actionable ticket names its model, effort and hard prerequisites with `- **Run:** <profile> · Needs: … · Why: …`, expanded from the [model guide](../agent/MODEL_GUIDE.md); automatic dispatch skips tickets without one, and `TRIPVENTORY_CAPS` hides tickets an agent cannot complete. Keep the same acceptance and CI gates at all tiers. Default `/next` is Med; an explicit tier never falls back to another. Escalate a misclassified ticket explicitly before coding rather than guessing; keep approval gates intact. For the full workflow, see the [shared next skill](../../.agents/skills/next/SKILL.md). Open [OWNER_DECISIONS.md](../architecture/OWNER_DECISIONS.md), [ROADMAP_ARCHITECTURE.md](../architecture/ROADMAP_ARCHITECTURE.md), [PRODUCT_VISION.md](../product/PRODUCT_VISION.md), or [PRODUCT_PRINCIPLES.md](../architecture/PRODUCT_PRINCIPLES.md) only on domain ambiguity.
- **Cost-aware planning (backlog authors):** Minimize implementation + context + review + rework cost. Merge compatible work or pin decisions, interfaces and fixtures to lower tiers; reserve stronger reasoning for unresolved design, creativity and risk. Reference existing contracts. Never weaken quality or gates.
- **Implementation vs visual review:** Use `mech`/`code` for pinned copy, state, DTO, existing-component wiring and deterministic layout or E2E work, even when it touches Compose. `Needs: vision` is for work where the implementing model must judge images/design to make decisions (new visual direction, artwork, layout/hierarchy exploration, actual visual qualification). Standard CI captures and an independent vision-capable reviewer are sufficient for pinned implementation; require the same registered views, interactions, applicable sizes and design verdict on the exact tested revision. The implementer records visual evidence as PENDING and leaves the PR draft if it cannot inspect it; no merge or readiness until applicable review passes. `render` stays a separate requirement only when the implementation itself needs a render path (including CI). Never infer either capability.
- **Execution reuse:** Batch independently ready work/reviews; reuse evidence only for matching scope, version and valid conditions. Preserve separate claims, verification, approvals, release gates and lanes. Never block on optional peers or self-certify a required independent review; leave the PR unmerged if review is unavailable. Keep ticket-specific guidance in tickets; apply the UI quality gate in AGENTS.md.
- **Zero-conflict parallel PRs (no artificial size cap; see AGENTS.md):** Branch kebab-case (never push to `main`); commit & PR title `<type>(<scope>): <imperative summary> (TV-2xx)` (`<= 72` chars). Record completion & test notes **only** in `docs/implementation/status/TV-2xx.md` (and any dedicated `docs/api/*.md`); **do not edit** `NEXT_BACKLOG.md`, `IMPLEMENTATION_STATUS.md`, `TEST_STRATEGY.md`, or `CONTEXT_DIGEST.md` in routine feature PRs. Name new Flyway migrations `V<ticket>__<slug>.sql` (e.g., `V211__...`; `out-of-order` is enabled so parallel branches never collide).
- **File & static-data guardrails:** Keep every product `.kt` file **`< 48 KB`** (`./gradlew -q verifyStaticDataPolicy` warns `> 52 KB`, fails `> 64 KB`); split into new feature `.kt` files rather than growing hot files. Zero datasets/i18n/polygons in `.kt` or Flyway `V*__.sql` ([STATIC_DATA_STORAGE.md](../architecture/STATIC_DATA_STORAGE.md)): use `Utf8Properties.parseStrict` for `.properties` (update all 7 UI locales `en,pl,de,es,fr,it,pt` atomically under logical section anchors, not all at EOF; never branch on `language == "pl"`), `.tsv`/`.json` (`< 512 KB`) in `backend/src/main/resources/catalogue/`, binary/vectors in `composeResources`, and reproducible scripts for large open datasets. Modify [libs.versions.toml](../../gradle/libs.versions.toml) only for the exact dependencies qualified under OD-38/47/49/51 with recorded rights, privacy, compatibility and zero-cost evidence; other changes and new npm/JS toolchains require explicit owner approval. Preserve pinned stack versions and AGENTS.md restrictions.
- **Epistemic & `O(U)` footprint laws:** Separate primary facts (`A`), read-time derived projections (`B`, never materialized as synthetic `visit_episode` rows, `RV-01`), zero-authority staging/inbox proposals (`C`), user confirmations/overrides (`D`), and honest unknowns (`E`, never fabricate `12:00` times, `"XX000"` flight numbers, or unvetted visitor counts). Never load full `geo_entity` / `geo_entity_relationship` graphs into memory—query only the user's `U` touched `geo_entity_id`s + 1–2 hop ancestors in indexed SQL (`infrastructure/jdbc`), then apply pure `:shared` policy. Keep `geo_entity.entity_type` fixed at `('TERRITORIAL_UNIT','CITY','ATTRACTION','AIRPORT','TRANSPORT_HUB')`.
- **Reversible soft-delete & verification:** Deletions set `activity.status = 'SOFT_DELETED', deleted_at = now()` (never hard-delete child trip/stop/GPS rows except on `DELETE /api/v1/account`); every active query filters `a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'`. Lock timed intervals via `UserTimelineLock` + `TimelineValidator`. Test migrations/SQL/CORS preflight on Testcontainers PostGIS; before pushing run `scripts/check-changed.sh` (plus `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh` for UI changes).
- **Visible-or-ticketed rule (mandatory review gate):** every ticket that adds backend/shared behaviour must either ship the Compose UI to exercise it or name an existing open ticket that does; if none exists, the author adds follow-up UI tickets (with priority/`Depends:`) in the same PR. A PR whose `## What you can try` says "not visible yet" without a real TV-xxx is a bug and must not be merged.

## Parallel execution contract

When adding an authorized ticket, insert its block into the owning product or maintenance section rather than appending to the end of the file. If parallel tickets nevertheless conflict, preserve both complete blocks and distinct IDs, keep each context-index reference correct, and rerun Backlog Doctor. Never resolve an additive conflict by choosing one branch's whole backlog.

`Depends:` is a hard implementation prerequisite. `IntegratesWith:` is informational; `ReleaseRequires:` is a mandatory publication/release gate, not permission to ship unfinished functionality. Use `--release-ready TV-xxx` before publication; staged-only tickets must have a separate hard-dependent publication ticket. A consumer may use fixtures only where its spec explicitly permits this. Keep integration tickets and their verification intact. Use explicit narrow `Lanes:` for every new ticket, including cross-cutting hot-file reservations (`file/<name>`); parent lanes reserve all children. Read-only use of a module does not reserve it. Run `scripts/backlog-item.sh --doctor` for graph integrity, readiness, lane pressure, stale branch reservations and critical paths; `--wave [low|med|high]` selects a deterministic high-cardinality batch, not a proof of maximum concurrency. Do not delete external approval gates to increase counts.

## Consolidated ticket IDs

TV-709 → TV-708 (boarding-pass contracts); TV-811 → TV-809 (Been/Want actions) + TV-897 (marker preview and serial components). Only the canonical IDs are dispatchable; use them for claims, status, dependencies and verification. Historical references to the retired IDs refer to that full canonical scope.

## R0 production-readiness sprint (TV-1000, 2026-12-19)

<!-- active-sprint-next: TV-1002, TV-1003, TV-1004, TV-1005, TV-1006, TV-1007, TV-1008, TV-1009, TV-1010, TV-1011, TV-1012, TV-1013, TV-1014, TV-1015, TV-1016, TV-1017, TV-1018, TV-1019, TV-1020, TV-1021, TV-1022, TV-1023, TV-1024, TV-1025, TV-1079, TV-1092, TV-377, TV-1135, TV-1141, TV-1136, TV-1137, TV-1138, TV-1139, TV-1140, TV-1026, TV-1001, TV-1034, TV-1048, TV-1101, TV-1102, TV-1103, TV-1104, TV-1060, TV-1061, TV-1062, TV-1063, TV-1071, TV-1072, TV-1073, TV-1074, TV-1077, TV-1030, TV-1031, TV-1032, TV-1033, TV-1035, TV-1036, TV-1038, TV-1040, TV-1041, TV-1043, TV-1050, TV-1051, TV-1052, TV-1053, TV-1054, TV-1055, TV-1070, TV-714, TV-332, TV-354, TV-355, TV-356, TV-357, TV-370, TV-820, TV-821, TV-822, TV-823, TV-824, TV-825, TV-894, TV-410 -->

This marker extends the Explore sprint above (markers form one union). Goal: a production release meeting [PRODUCTION_READINESS.md](../product/PRODUCTION_READINESS.md); the R0 tickets are at the end of this file. Waves follow from `Depends:` and lanes, not from this list's order:

- **Wave 1 (ready now, about 25 parallel agents):** abuse limits TV-1006, dependency triage TV-1005, logs TV-1007, legal TV-1008/TV-1009, store evidence TV-1010, screenshot views TV-1002, copy fixes TV-1003, CI forks TV-1004, data shards TV-1011–TV-1020, knowledge stores TV-1035/TV-1040, live policy TV-1050, honest statistics TV-1024, plus ready P0 work TV-714, TV-356, TV-354 and TV-820/TV-821.
- **Wave 2 (after PR #344 merges; unblock by status file):** App.kt split TV-1001, Explore chrome TV-1022, seed re-scoring TV-1030–TV-1032, airport scores TV-1033; then Settings TV-1021, Overview TV-1023 and TV-894.
- **Wave 3:** research and UI on the new stores (TV-1036, TV-1038, TV-1041, TV-1043), circles and links (TV-1051, TV-1052, TV-1055).
- **Wave 4:** Live Odyssey TV-1053, live settings TV-1054, release qualification TV-1070.
- **Unblocking existing R0 work:** TV-1079 (catalogue localization tool), TV-1092 (repository score publication), TV-1025 (polish), and TV-377 (screen-state gate) are in the active set because existing R0 tickets depend on them; normal dependency and lane checks apply.
- **Independent High work:** TV-410 calibration proposal (TV-407 implemented); optional for R0, no rank enablement or approval implied. TV-408 remains the owner gate.

Optional work is PLANNED at P2 outside the active sprint: dispatch it when higher-priority eligible work is exhausted. It does not block R0 unless explicitly in TV-1070’s dependency closure. Scheduling priority is not permission to bypass Depends, ReleaseRequires, capability, owner, security, rights or external activation gates.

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
- **Catalogue copy:** Use cached Google translations for optional achievement descriptions only. Review titles, qualifying criteria and access restrictions in all locales. Keep observations private.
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
- **Catalogue copy:** Reuse verified UNESCO names. Only rights-cleared public descriptions qualify for the Google cache. Keep counts and country labels structured.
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
- **Spec:** Audit `>= 48.dp` targets, dark UI contrast across all 6 rarity palettes, screen-reader labels on maps/charts/collector cards, keyboard focus order, and string-expansion layout across all 7 locales.
- **Verify:** `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-275 - GCP Cloud Run + Cloud SQL PostGIS deployment, mobile signing and cutover
**EXTERNAL CONFIG REQUIRED** · High · M · Depends: TV-262, TV-272, TV-273, TV-714, TV-715, TV-720
- **Touch:** `deploy/gcp/`, `.github/workflows/release.yml`, `docs/ops/PRODUCTION_RUNBOOK.md`.
- **Spec:** OP-06: EUR 0 current budget; prepare full cost estimate (Cloud Run, Cloud SQL, storage, network, backups, logs, signing and provider costs) before any provisioning. Deploy TV-714 IaC only after explicit budget/project approval, PII-free Micrometer metrics, encrypted restore drill, mobile signing/location disclosure, production OAuth/CORS, licensed AeroDataBox cutover after TV-720 and full browser release gate. No production spend or deployment now.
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
- **Run:** ui · Why: existing import hub UX, pinned API contract and actual interaction/visual evidence.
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
- **Run:** ui · Needs: vision, render · Why: reveal moment judged on captures.
- **Parallelization:** Use TV-392 contract; production reveal still requires the live writer and import flow.
- **Source:** NH-02/03/04, FS-09, LW-29 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** `imports/WorldRevealModal` (both hosts: `CsvFlightImportCard`, `FlightImportHubScreen`), `achievements/AchievementsScreen`, App navigation (extract before editing `App.kt`).
- **Spec:** Render the commit's `ConfirmedChangeDto` in `WorldRevealModal` so both hosts share one branch; final counts and close on frame one. FIRST_ITEM shows First Stamp; attribution UNAVAILABLE or zero discoveries shows a factual summary. One next action: pending confirmations if any, else discoveries or atlas. Pass the discovery keys as an optional highlight parameter to the existing Achievements screen, held in app memory for the session only; revalidate against the current cabinet, show each key once, preserve back scroll. More than 100 keys or after session loss opens the ordinary cabinet labelled as current. Each discovery's 'Why' opens the existing trophy evidence or set detail. No unread counter or forced tour.
- **TP experience:** Use one immediately dismissible result per committed batch. Lead with confirmed counts and at most one final rank when approved and available. Collapse the TP breakdown by default. Show one net TP change only from an authoritative delta for that operation. `ConfirmedChangeDto` counts and keys do not supply amounts. Never subtract cached totals or infer gains from the current batch GET. Expand in place to explain verified sources, amounts where attributable, and known travel dates separately from import time. Without attribution, retain counts and access to current totals. Coordinate the account-scoped seen baseline with `AchievementsLogic.newHighUnlocks` so the cabinet never queues the same batch again. Keep unrelated unlocks eligible, including when highlights overflow.
- **Accept:** 100 accepted yielding 12 trophy tiers + 8 completed sets → 20 discoveries. Zero/retry/resume/restore never replay; no fabricated completion date. Account switch clears keys; withdrawn award, stale detail, error/back, keyboard, reduced motion, wrapped text, all locales incl. plurals and the unavailable state.
- **TP regression:** Both hosts: commit 5,000 rows with >100 discoveries and several promotions. Assert one summary, one accessible announcement, no per-row dialogs, no intermediate titles, no second toast queue after close → cabinet → rotate → retry → restore. Verify overflow, partial confirmation, unavailable TP, unrelated concurrent unlocks, account isolation and 200% text.
- **Verify:** `scripts/check.sh composeApp '*Reveal*'`, `scripts/check.sh composeApp '*Achievement*'`, import→cabinet smoke

### TV-356 - Confirm imported flights as actually flown, one by one or all past at once
**PLANNED** · Med · M · P0 · Depends: TV-331 · Lanes: backend-imports/confirmation, file/import-writers, file/flight-api-models, file/flight-correction-service
- **Run:** code · Why: confirmation semantics pinned in Spec.
- **Tier:** Med, because the Spec pins both request shapes, the lock order, eligibility, every 409 case and the TV-331 result; nothing is left to decide.
- **Source:** FS-02, NH-02/03 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal) · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** `FlightCorrectionService.correct` (extract a typed internal apply step that assumes the caller holds the timeline lock), new `imports/application/ImportedFlightConfirmation.kt`, CSV/ICS controllers `POST .../{batchId}/confirm-flown`. UI TV-357.
- **Spec:** Two request shapes for one own batch. (a) Up to 100 selected rows, each with `activityId`, `rowVersion` (TV-326) and actual departure/arrival entered by the user. (b) `affirmFileTimes: ALL_PAST` with the batch's expected eligible count from TV-326: every timed UNCONFIRMED row whose file arrival instant is before now records its file departure/arrival as actual, with provenance `USER_AFFIRMED_FILE_TIMES` (Tier D). DATE_ONLY rows are already completed. Lock the user timeline, then the batch (CSV commit order); revalidate; apply all or none through the shared apply step with the existing validators and history; return one TV-331 result. The old commit/status mapping is unchanged.
- **Accept:** Reject foreign or mixed batch IDs, duplicate selections, DATE_ONLY, cancelled/diverted, soft-deleted or incomplete rows. (b) skips future-arrival rows, returns 409 when the eligible count changed, and never overwrites a later manual correction. A version or overlap conflict rolls back the whole request (409) and leaves rows reviewable. A retry after success transitions nothing and never double-awards. Two simultaneous requests; a 5,000-row batch in one request within the existing commit time budget; no per-row re-projection.
- **Verify:** `scripts/check.sh backend '*FlightCsvImport*'`, `scripts/check.sh backend '*Correction*'`, `scripts/check.sh backend '*Reveal*'`

### TV-357 - Confirm all past imported flights with one tick
**PLANNED** · Med · S · P0 · Depends: TV-332, TV-356 · Lanes: compose-ui/imports, file/flight-import-panel, file/world-reveal, file/flight-api-client
- **Run:** code · Why: pinned checkbox, count, eligibility and existing correction/reveal components; interaction and capture review remain required.
- **Source:** FS-02, NH-25 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** `imports/ImportRowPager.kt`, `imports/FlightImportHubScreen`, `CsvImportReviewLogic`, `FlightApi`, `WorldRevealModal`, seven locales.
- **Spec:** After commit, when the batch has past timed flights awaiting confirmation, show one checkbox "These past flights happened at these times" and a button "Confirm N past flights" (N from the server). The button sends TV-356 (b). Below, the paged list keeps a checkbox and inline actual departure/arrival per row (max 100 selected, message at the cap), reusing the flight detail correction fields, for flights whose times differ. Ineligible rows link to individual flight correction. On success show TV-332's reveal; on 409 refresh and explain, without silent retry.
- **Accept:** 92 awaiting/5 duplicates/3 unresolved (TV-326 row states) are visibly different; future flights are excluded from N and say so. The button stays disabled until the tick. An unconfirmed passenger disables both actions. Duplicate submit, offline, cancellation and stale counts leave truthful numbers. 5,000 rows stay paged.
- **Verify:** `scripts/check.sh composeApp '*Import*'`, Flights smoke

### TV-370 - Show the first confirmed stamp after a single manual memory
**PLANNED** · Med · M · P0 · Depends: TV-332 · Lanes: backend-footprint/visit-write, backend-aviation/manual-flight, compose-ui/capture, file/world-reveal, file/quick-capture, file/visit-episode-service
- **Run:** code · Why: existing writers and existing reveal; replay, attribution and offline behavior are the implementation work.
- **Tier:** Med, because the result reuses the implemented TV-331 diff and the existing `clientMutationId` replay rule, and the reveal UI exists.
- **Source:** NH-01/02/03, FS-03/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `VisitEpisodeService.create`, `ManualFlightService`, `overview/FirstAtlasEntry.kt`, `QuickCaptureSheet`, `WorldRevealModal`.
- **Spec:** With `?view=result`, visit create and completed manual-flight create return the TV-331 result for this one fact. Flights use `clientMutationId`/`ManualFlightResult.created`: a replay returns zero discoveries. A visit merged into an existing stay (return a merged flag) or a PLANNED flight returns zero discoveries. Offline/outbox items show saved/pending only. Returning users can skip straight to the atlas.
- **Accept:** Unknown-date first place or reviewed DATE_ONLY flight updates sets and atlas once; one feat creates no city/country credit outside policy. Double tap, rejected side, auth cancel, invalid flight, replay, logout, silent sync and a pre-existing independent fact never duplicate a stamp. After offline sync the atlas reflects actual facts.
- **Verify:** `scripts/check.sh backend '*Visit*'`, `scripts/check.sh backend '*ManualFlight*'`, `scripts/check.sh composeApp`

### TV-355 - Exercise first-session discovery and accessible recovery
**PLANNED** · Med · M · P0 · Depends: TV-370 · Lanes: tests/first-session
- **Run:** code · Needs: render · Why: deterministic E2E and recorded observations; independent vision reviewer inspects compact and wide recovery screens.
- **Source:** NH-25, FS-01/02/03/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** new `e2eTest/.../FirstSessionWebE2ETest.kt`, `WebE2ESupport`, seeding via `LocalE2eSupportController`; moderated-task script and observations in `status/TV-355.md`.
- **Spec:** Exercise empty authenticated user → DATE_ONLY file review or one manual memory → verified first discovery → normal atlas; returning, planned-only and parser-unavailable users bypass the personal reward. Write EN/PL moderated task instructions in the status file; record local timings to first confirmed fact and first personal discovery separately, labelling observations vs untested hypotheses. Tests stay deterministic, with no timing assertions about the user.
- **Accept:** Keyboard/200% fonts, narrow/wide, reduced motion, focus after error, offline/cancel/duplicate-only and retry after reload. Demo/sample seed never counts or triggers a reward. No telemetry SDK, stopwatch UI or 90-second SLA; no invented usability results.
- **Execution:** Use `WebE2ESupport`/`LocalE2eSupportController`; table-drive the two successful first-session paths and each bypass/recovery state against the First 90 Seconds and Collector's Moment contracts. Assert confirmed fact and personal discovery separately, no repeat celebration, primary action and focus/back recovery; log only observed local timings. Review actual compact/wide success and recovery screens; defects stay in owning lanes. MED+ independent coverage review, HIGH for unresolved visual defects.
- **Verify:** `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`, `scripts/check.sh composeApp`

### TV-378 - Keep your first name in your profile
**PLANNED** · High · S · P0 · Depends: none · Lanes: backend-identity, compose-ui/settings
- **Source:** OD-09 · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** new `V378__app_user_first_name.sql`, `GoogleIdTokenVerifier` (read `given_name`), `FirstPartySessionService` exchange, new `identity/application/UserProfileService.kt`, new `GET/PUT /api/v1/account/profile`, `settings/AccountDataSection`, seven locales.
- **Spec:** Add `app_user.first_name VARCHAR(100) NULL` and `first_name_source` (`GOOGLE`/`USER`). On each Google sign-in or exchange, store the trimmed `given_name` claim, or else the first word of `name`. Overwrite only while the source is not `USER`. Settings → Account shows "Your first name" with edit and clear actions; a user edit sets `USER` and always wins. In the local profile the name starts empty. The name is used only for booking matching (TV-354). It never appears in logs, share snapshots or public pages, and account deletion removes it with the user row.
- **Accept:** Google with `given_name`, with only `name`, and with neither (stays empty); a user edit survives the next sign-in; clear then sign-in refills from Google; names with diacritics and surrogate pairs round-trip; over-long input is rejected with a message. Another user's profile is unreachable.
- **Verify:** `scripts/check.sh backend '*Profile*'`, `scripts/check.sh backend '*Google*'`, `scripts/check.sh composeApp '*Settings*'`

### TV-354 - Match pasted bookings to your first name before confirming
**PLANNED** · Med · S · P0 · Depends: TV-264, TV-378, TV-394 · Lanes: backend-imports/ai, compose-ui/proposals
- **Run:** secure · Why: personal names in pasted bookings.
- **Tier:** Med, because the verdict enum, the TV-394 matching policy and the verdict-only storage rule are pinned.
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
- **Ranked-route reel requirement:** One shared geographic composition supports fixed or keyframed camera, stable country outlines/emphasis, canonical airport anchors and collision-safe city labels/flags, dim inactive routes, independently timed concurrent great-circle traces, a portable bounded halo/stroke treatment and a directional aircraft marker sampled at the same arc-length progress as each trace. Route progress, marker position/heading and endpoint state are deterministic at arbitrary frame seeks (including dateline, reverse direction, zero-length/missing route and overlapping paths); no hardcoded Polish geography or per-topic assets. Show a clearly labelled illustrative great-circle distance, never infer flight time from animation speed.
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
- **Ranking contract:** Keep the existing eight-row visible cap for Wrapped cards; editorial top-N may span scenes (including ten ranks) with stable rank labels, explicit tie policy and no dropped/duplicated entries. Reuse typed values and locale formatting; never derive rank from the rounded display unless the declared ranking method explicitly uses that precision.
- **Verify:** scripts/check.sh composeApp '*Motion*'; scripts/check.sh composeApp '*Wrapped*'; UI TV-511.

### TV-508 - Render flags and public visual comparisons
**PLANNED** · Med · S · Depends: TV-535 · Lanes: compose-ui/motion/scenes/flags
- **Parallelization:** Implement a leaf contribution using the pinned fixture interface; TV-511 assembles it with the core registry.
- **Touch:** new composeApp/.../motion/scenes/{FlagGridScene,ComparisonScene}.kt and matching commonTest leaf files.
- **Spec:** Reuse canonical flag resources and localized values from allowed facts, two-card comparison and bounded staggered flag grid; scene contributions independent of other files. Do not fetch flags or compare unrelated units/definitions; no private data beyond approved facts.
- **Acceptance:** Grid handles 1–12 entries, wrapping and small territories, falls back to localized name when flag absent; comparison labels units/method and does not infer a winner from missing/incomparable data. Preserve source/credit slot, safe-zone and reduced motion. Verify 7 locales with long names, both formats and redacted geometry/name fallback.
- **Concurrent comparisons:** Support two independent numeric route counters on a shared timeline, independent units/precision and deterministic integer display tied to route progress; final values match approved facts. Equality/tie labels follow the approved comparison method and appear only when comparable; unknown is not zero. Test simultaneous and staggered starts, unequal durations, final holds, random seek and reduced motion.
- **Execution:** Use TV-535 immutable random-access frame input; drive each numeric counter from its own route's progress/timing, existing formatter/precision and exact approved final value. Never accumulate per frame or synchronize by shared duration. Preserve comparison-method eligibility, missing and tie semantics. Reuse TV-507/509 synthetic frame fixtures when available; HIGH visual/frame parity review.
- **UI reference:** Reuse Motion Engine brand tokens and comparison/flag components. Balanced two-column comparison with equally prominent values, units/method below, tie only when supported; reflow to stacked when narrow, no arbitrary winner highlight. Flag grid 1–12, consistent optical size and local-name fallback. Check both aspect ratios, long names, start/mid/end, stagger/overlap, tie/unknown and reduced-motion frames; captions/credits remain legible.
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
**PLANNED** · Med · M · P1 · Depends: TV-512 · Lanes: backend-motion/projects, shared-domain/motion/project-api
- **Run:** secure-pinned · Why: apply the existing identity, revision and denial matrix with adversarial tests.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** MotionApiModels, backend motion project API/persistence, `V513__motion_projects.sql` (versions follow the ticket number).
- **Spec:** Persist redacted project and immutable revisions indefinitely until explicit deletion or account erasure. Server verifies identity, scope, fact/asset/rights references and hash; optimistic revision and archive integration. No render jobs, worker, MP4, leases or server artifact storage. TV-538/545 handle local jobs and artifacts; TV-515 uses exact authorized manifest.
- **Accept:** Cross-account 404, stale revision 409, archive round-trip, delete/erase and privacy invalidation, no raw prompt or raw history, no arbitrary paths/public links. TV-517/515 expose workflow.
- **Verify:** scripts/check.sh backend '*Motion*' && scripts/check.sh backend '*Account*'

### TV-514 - Encode local desktop video with the isolated qualified adapter
**PLANNED** · Med · M · P1 · Depends: TV-540, TV-545, TV-505, TV-506, TV-507, TV-508, TV-509 · Lanes: compose-ui/motion/desktop-encoder
- **Run:** code · Why: implement the pinned local renderer contract and deterministic failure paths.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** JVM local frame adapter, restricted process launcher and desktop artifact adapter.
- **Spec:** Use TV-540 qualification and common TV-539/538 contracts. Render on device, bounded streaming frames to isolated pinned Debian FFmpeg/libx264 on compatible desktop/Linux, fixed args, no network, atomic local output, checksum, cancellation, no audio. Synthetic development tests only where lawful. Never call cloud encoder; production distribution behind TV-547.
- **Accept:** True 4K/60 supported profile, 9:16/4:5, decoded cadence/colors/dimensions, no audio, capped scratch/memory/CPU, clean failure/cancel, explicit unsupported platform; no hidden downgrade. TV-515 integrates UI.
- **Verify:** scripts/check.sh composeApp '*MotionRenderer*'

### TV-515 - Export from Wrapped with local desktop capability and controls
**PLANNED** · Med · M · P1 · Depends: TV-511, TV-513, TV-545, TV-539 · Lanes: compose-ui/motion/export, compose-ui/wrapped, file/wrapped-studio, file/platform-bridge
- **Run:** ui · Why: verify Studio controls and frame composition against the existing Motion reference.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** Wrapped Studio, shared local encoder port, PlatformBridge and 7 locales.
- **Spec:** Only for a server-authorized owner on desktop, show local desktop capability, 4K/60 profile, expected device resource use, explicit render/cancel/retry and progress. Use exact authorized revision and local state/artifact store, OS share/download; fake adapter for UI tests. Production export visible only on qualified target with TV-547 clearance; TV-514 supplies desktop adapter. Android/iOS vector playback initially; later personal Wrapped MP4 sharing TV-550–554. Web preview unless optional TV-546 qualifies. No remote encode or cloud artifact.
- **Accept:** Honest unsupported/offline/evicted state, no cloud fallback, preserve PNG/ZIP, identity switch and deletion, no audio, no auto downgrade, 7-day managed local artifact retention and disclosure for exported copies.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-516 - Compose stories from verified catalogue facts
**PLANNED** · Med · S · Depends: TV-534 · Lanes: backend-motion/public-facts, shared-domain/motion/facts
- **Parallelization:** Public fact resolution is independent of renderer and scene UI; TV-517 verifies end-to-end rendering.
- **Touch:** backend/.../motion/application/catalogue/, shared/.../domain/motion/.
- **Catalogue copy:** Use cached translations of approved public fact prose by source key. Keep scripts, prompts and exports out of Google. Use authored text when the output cannot carry attribution.
- **Spec:** Typed public fact resolver for entities, curated world sets, geometry and sourced attributes; enforce license/attribution, dates, methods and honest unknowns. No personal data in editorial mode. Stable IDs, bounded lookups, deterministic editorial templates.
- **Acceptance:** Public-only typed snapshot, canonical entities/sets and independently verified attributes, unit, scope, source/as-of, licence, credit, bounded assets; reuse Explore and airport taxonomy. OD-12/13/46: delegated AI research and audit, independent documented sign-off before publication; fixtures stay pending until reviewed. Unknown claims or unlicensed assets excluded; no personal data. Benelux and two sourced airport elevation facts remain mandatory deterministic fixtures for TV-517, with precise provenance, point/elevation role, rights and independent sign-off (including editorial approval for time-sensitive claims); pending facts must not resolve.
- **Ranked-route editorial facts:** Resolve canonical airport endpoints, independently review distance definition, rank universe, source/as-of and tie/rounding rule; distinguish straight-line airport distance from actual flown distance. Airline, scheduled duration and operating frequency are optional reviewed public claims with explicit source/date/rights, not implied by geometry; unknown or unapproved data omitted. A synthetic fixture is not published as a real ranking.
- **Verify:** scripts/check.sh backend '*MotionCatalogue*'; source/rights/staleness, public-vs-private scope, unsupported claims and canonical entity tests; UI TV-517.

### TV-1267 - Authorize editorial reel projects on the server
**PLANNED** · Med · S · P1 · Depends: TV-516, TV-513 · Lanes: backend-motion/editor
- **Run:** secure-pinned · Why: owner identity and default denial are fixed; adversarial tests prove them.
- **Delivery:** [Film](../architecture/EARTH_PREVIEW.md#film) · P1 owner desktop only. Split from TV-517, which keeps the Studio screens.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** `backend/.../motion/` editorial routes and authorization, server-managed owner identity configuration.
- **Spec:** Only the configured stable product-owner identity may create, read, edit, approve or list editorial projects. Check it on every operation and deny by default when the configuration is missing. Accept TV-516 public facts only and reject personal or raw history references. Give no role through a client field, header or profile edit. Reuse TV-513 revisions and approval records.
- **Accept:** For every route test: anonymous, ordinary user, ordinary user with a forged role field, missing owner configuration, and the owner. A denied read does not reveal that a project exists. Editing an approved revision needs new approval. No denied attempt writes anything, and logs contain no script text.
- **Verify:** scripts/check.sh backend '*Motion*'

### TV-517 - Add product-owner-only editorial reel Studio
**PLANNED** · Med · M · P1 · Depends: TV-1267, TV-511 · Lanes: compose-ui/motion/editor
- **Run:** ui · Why: owner Studio controls and preview states are judged in captures.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing Studio editorial controls, seven locale files.
- **Catalogue copy:** Use cached translations of approved public fact prose by source key. Keep scripts, prompts and exports out of Google. Use authored text when the output cannot carry attribution.
- **Spec:** In the desktop Studio, let the configured owner create and edit arbitrary-topic editorial projects, select approved public subjects, preview, adjust and approve source and rights. Every operation uses the TV-1267 routes; the client only hides controls and decides nothing about access. No private history in editorial mode, no provider or publish. Use local export integration TV-515/529 later.
- **Accept:** An ordinary user sees no editorial controls, and a denied response shows no project data. Both sourced public fixtures, 7 locales, provenance approval, local vector playback independent of codec.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-518 - Qualify local desktop 4K/60 motion export for owner release
**PLANNED** · Med · M · P1 · Depends: TV-514, TV-515, TV-517, TV-547, TV-274, TV-542 · Lanes: tests/motion-release, ops/motion
- **Run:** ops · Why: run the existing desktop qualification matrix and preserve release gates.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** desktop devices, local adapter, release checks and runbook.
- **Spec:** Verify desktop exact native 4K/60 profiles and device measurements. No server render infra. Android/iOS initial playback is independently qualified by TV-541; later optional personal Wrapped sharing TV-550–554 does not block this release. Browser export is optional TV-546; neither is an encoder prerequisite. Ensure licences, signing, local artifact cleanup and privacy.
- **Accept:** 30/60s both formats, actual cadence, memory, thermals/battery/disk, cancel/background, 7-day lifecycle, offline/auth, no audio or upload, 7 locales/200% UI, preview parity; no silent downgrade or public video URL. Release flag off until real approvals.
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh backend '*Motion*'; desktop qualification

### TV-519 - Offer Trip Recap and achievement share videos
**PLANNED** · Med · M · P2 · Depends: TV-515, TV-375, TV-238, TV-278, TV-280 · Lanes: compose-ui/motion/recap, shared-domain/motion/story
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Touch:** composeApp/.../wrapped/, achievements/, explore/, timeline/, imports/, Overview context adapters, motion/, backend/.../motion/application/facts/, 7 locale packs.
- **Spec:** Add selected period/activities recap (reuse TV-375's period scope) (no mandatory parent Trip), milestone/collection quick share and bounded import highlight montage. Explicit user initiation; batch reveal single summary and optional browse, no autoplay sound or queued modals.
- **Acceptance:** Context entry points in existing Overview (same selected lens/scope, not cumulative era as annual), EntityDetailPage and sets, TrophyCard/records, completed Flights/Road Trips/LifeLogbook selection, WorldRevealModal; TV-238 confirmed AttractionAchievementChecklist experience (separate from visit, no summit inference; undo removes eligibility). Add server-resolved StoryContext adapters to TV-512 fact contract as needed (authorization, provenance, redaction, exact revision), use one Studio and preserve origin selection/back; date ranges via existing StepDateRangeField (OD-15). Split surface adapters into claim-safe PRs; no future NH features promoted automatically. Reuse shared templates; explicit share never automatically starts local render. Align merged NEXT_HORIZON_COLLECTORS_MOMENT proposal: one nonblocking foreground batch only, static on background/correction/restore/reduced motion; only attributable delta, no grant table, no duplicate replay, max 700 ms and five preview emblems, all results accessible immediately. No future/planned achievement. Separate any unapproved next-horizon feature.
- **Verify:** scripts/check.sh composeApp '*Motion*'; scripts/check.sh composeApp '*Wrapped*'; smoke E2E with 100→20 import, no delta, duplicate, background and accessibility.

### TV-520 - Implement bounded external-authoring domain operations without AI provider
**PLANNED** · Med · M · P1 · Depends: TV-516 · Lanes: backend-motion/authoring, shared-domain/motion/authoring-contract
- **Run:** secure-pinned · Why: apply the existing identity, revision and denial matrix with adversarial tests.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** public-only capability/fact/draft validation service and fixtures.
- **Spec:** Replace embedded AI director with deterministic, provider-free operations for product owner: capabilities, approved fact query, bounded draft and validation, safe typed revisions, no LLM key or inference. TV-523 exposes authenticated MCP adapter, TV-529 file/paste stays independent.
- **Accept:** No personal data in editorial tools, no arbitrary code/network, injected source text inert, invalid facts and unapproved claims fail closed, no render or publish action, fake client only.
- **Verify:** scripts/check.sh backend '*Motion*'

### TV-521 - Add manual owner storyboard revision controls
**PLANNED** · Med · M · P1 · Depends: TV-517 · Lanes: compose-ui/motion/editor
- **Run:** ui · Why: verify Studio controls and frame composition against the existing Motion reference.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing editorial Studio and 7 locales.
- **Spec:** Compact reorder/remove/replace/edit approved components, bounded copy edits, localize, undo as new revision, strict field feedback and template fallback. No embedded prompt, paid AI, consent for nonexistent provider or generic chatbot. Owner-only editing; personal deterministic templates unchanged.
- **Accept:** Revision conflicts, stale approval, accessible keyboard and mobile layouts, no automatic export/publish, preview exact revision; external file/paste integration TV-529.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-522 - Add silent captions cover and share packaging
**PLANNED** · Med · S · P1 · Depends: TV-537, TV-515 · Lanes: compose-ui/motion/captions, shared-domain/motion/captions
- **Run:** ui · Why: caption, cover and credit packaging is judged in rendered frames.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** caption/SRT, cover PNG, post caption and credit packaging.
- **Spec:** Silent MP4 only, no music/SFX/AAC/audio library/beat sync/voice. Use TV-537 text timing and existing renderer for accessible burned-in captions, optional SRT, cover, localized post caption/credits. Users add music in Instagram.
- **Accept:** No audio stream in validated output, locale timing bounds, caption legibility and safe areas, exact cover and credit attribution; never auto post.
- **Execution:** Reuse implemented `MotionCaptionTimeline` validation/rescale/SRT (reject inexact conversions, never round); derive captions, selected cover and post/credits from same redacted revision. Check real qualified output with ffprobe (zero audio streams and no hidden private metadata), SRT cue bounds, cover/frame parity and no unauthorized facts. HIGH actual-output/redaction review; no encoder or publish path.
- **UI reference:** Use existing Studio controls and caption safe-zone presets. Clear contrast/legible typography, stable line wrapping and no collision with scene title, counters, credits or CTA; reflow rather than crop. Cover is the actual selected frame, not a second design. Review rendered 9:16/4:5 exports and representative long-caption/transition frames.
- **Verify:** scripts/check.sh composeApp '*Motion*'

### TV-523 - Implement authenticated owner-only MCP adapter for external authoring
**PLANNED** · High · M · P1 · Depends: TV-520, TV-517 · Lanes: backend-motion/tool-adapter
- **Run:** secure · Why: resolve delegated owner identity, replay and revocation across the transport boundary.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** versioned MCP transport/API, docs/api/MOTION_TOOLS.md.
- **Spec:** Approved direction: external ChatGPT via least-privilege delegated owner identity, public-only capabilities/facts/draft/validate/revise/status. No embedded provider or arbitrary private data. No autonomous render/publish; explicit device action. Fake client and transport security tests; production activation TV-548.
- **Accept:** Deny ordinary users, scopes/revocation/replay/CSRF/confused deputy, no secrets exposed, no claim auto-approval, no arbitrary URL/code, fail closed. File/paste always works without MCP.
- **Verify:** scripts/check.sh backend '*MotionTools*'

### TV-524 - Release contextual motion and external creation capabilities
**PLANNED** · Med · M · P2 · Depends: TV-519, TV-522, TV-531 · Lanes: tests/motion-release, ops/motion
- **Run:** secure · Why: verify existing local export, redaction and owner gates with independent rollback.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** release flags and runbook.
- **Spec:** Release contextual personal videos and owner-only external file creator after local export qualification. MCP independently gated by TV-548; no paid AI or audio. Do not hold deterministic Wrapped on external connection.
- **Accept:** Exact redaction/revision, silent output, local-only artifact lifecycle, owner gating, no hosted video or autonomous publish; independent rollback and 7 locale/device verification.
- **Execution:** Reuse TV-531/522 qualification evidence only for matching build, profile, revision, device/OS, configuration and still-valid rights; repeat affected checks when any changes. Verify actual enabled paths, owner gating and independent rollback in this release; retain fail-closed and independent MCP/Wrapped behavior. No release on borrowed or missing evidence.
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
**PLANNED** · Med · M · Depends: TV-527, TV-505, TV-507, TV-508, TV-509 · Lanes: compose-ui/motion/components
- **Touch:** composeApp/.../motion/components/, shared typed component contracts and pack examples.
- **Spec:** Add composable boarding pass, airline/airport card, phone/message bubbles, fictional payment-card silhouette, warnings/stamps, highlights, timeline, icon row, travel/collector/map/chart adapters and CTA; split into disjoint claim-safe leaf PRs if needed. Use approved local assets, semantic design tokens and source-backed facts.
- **Acceptance:** Build synthetic airline-awareness and geographic stories using JSON only, no fixture-specific Kotlin; timed row reveals, highlight spans, phone notifications, stamp overlay and shared background. Seven locales, format reflow, reduced motion and unknown asset fallback; fictional identities, no live contact URLs or real private fields. Registry/pack examples match runtime.
- **Creator release requirement:** Expose the reusable geographic/route, counter/comparison, rank badge, stat card, flag/label and shared map-background components in the v2 schema, compiler, runtime registry and generated authoring pack. Reuse TV-505/507/508 leaves or their fact/geometry logic without a duplicate renderer. Enable persistent visual continuity across adjacent scenes (same projection, framing and label placement), independently keyframed traces/aircraft and synchronized counters, an animated headline/number reveal, controlled route glow, dimming and intentional end holds. Use Tripventory collector typography, palette, symbols and original layout, not reference-app branding or assets. Supply a JSON-only synthetic ten-route ranking example with one tied pair and multiple simultaneous traces. Verify cumulative scene/node/claim/geometry/asset budgets at 60 fps; if a measured cap prevents the example, adjust only via versioned bounded schema/decoder/renderer limits with regression and resource tests. See [creator contract](../architecture/MOTION_CREATOR_CONTRACT.md#ranked-route-reel-release-fixture).
- **Verify:** scripts/check.sh composeApp '*Motion*'; schema fixture validation and frame goldens; UI TV-529.

### TV-529 - Import external MotionScript and preview live vectors
**PLANNED** · Med · M · P1 · Depends: TV-528, TV-521 · Lanes: compose-ui/motion/editor, backend-motion/editor
- **Run:** ui · Why: verify Studio controls and frame composition against the existing Motion reference.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner Studio, project validation/catalogue and authoring pack.
- **Spec:** Download supported pack, paste/import strict bounded .motion.json, dry-run, resolve approved public facts and reviewed drafts, play vector preview, revise and re-export script. Keep provider-free and independent of encoding; TV-549 connects local export after validation.
- **Accept:** New topic script from external ChatGPT with no code changes; owner-only, no arbitrary code/URLs/private data; immutable authorized revision, source approval, v1 compatibility, live playback on mobile and web; no paid provider or codec dependency.
- **Verify:** scripts/check.sh backend '*Motion*' && scripts/check.sh composeApp '*Motion*'

### TV-530 - Enable external tool-directed compositional creation
**PLANNED** · Med · S · P1 · Depends: TV-529, TV-523 · Lanes: backend-motion/tool-adapter
- **Run:** secure-pinned · Why: apply the existing identity, revision and denial matrix with adversarial tests.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Touch:** existing motion tool adapter, docs/api/MOTION_TOOLS.md.
- **Spec:** Expose v2 capabilities/pack, approved public fact query, claim draft, validate/import/preview/revise/status; reuse same role, limits and explicit export confirmation; MCP transport separately gated.
- **Acceptance:** Fake external client completes topic-to-draft with validated v2 script; cannot read private data from editorial context, approve its own claims, execute code, or render/publish autonomously; activation TV-548. Paste/file always usable independently.
- **Verify:** scripts/check.sh backend '*MotionTools*'; auth, capability mismatch, malformed input, idempotency and abuse fixtures; UI TV-529.

### TV-531 - Qualify owner prompt-to-vector-to-local-video creator workflow
**PLANNED** · Med · M · P1 · Depends: TV-518, TV-549, TV-541 · ReleaseRequires: TV-1189 · Lanes: tests/motion-release
- **Run:** ui · Why: the finished reel is compared with its preview by eye in both formats.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** creator verification fixtures and device runbook.
- **Spec:** New topic authored externally from pack/public facts; import, review, live vector playback, Motion Doctor repair, confirmed desktop 4K/60 silent export. Initial mobile scope is vector playback; later personal Wrapped sharing TV-550–554 is independent. No provider, cloud worker, mobile encoder or optional browser/MCP dependency.
- **Accept:** 30/60s representative cases, 9:16/4:5, actual frame cadence and size, seven locales, seek, visibility, cancel, expiry, authorization, no raw history, no audio, export parity, preview on Android/iOS. Record measured results not unproven SLA.
- **Mandatory ranked-route reel:** From current generated pack and approved synthetic facts alone, import a new 45–60 s ten-route countdown with a curiosity hook, stable map, country emphasis, two concurrent animated routes and independently synchronized counters, an explicit tie, rank/title reveals, stat cards and Tripventory outro. No application changes, screen capture, network map fetch or copied reference assets; exercise both 9:16 and 4:5 at native 60 fps, seven locales, random seek, reduced motion and Motion Doctor. Verify actual preview/raster parity and exact silent 4K/60 desktop MP4 with qualified encoder; test representative start/mid/end frames, overlap/transition boundaries, all rank entries, final numeric values, marker/trace alignment, route/label clipping and no unapproved claims. Record measured export and preflight outcomes; do not mark creator released until the fixture passes. See [creator contract](../architecture/MOTION_CREATOR_CONTRACT.md#ranked-route-reel-release-fixture).
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh backend '*Motion*'; device and desktop matrix

### TV-532 - Implement Motion Doctor deterministic preflight
**PLANNED** · Med · M · P1 · Depends: TV-527, TV-536 · Lanes: shared-domain/motion/doctor, compose-ui/motion/doctor
- **Run:** code · Why: pinned rule registry and coverage report; deterministic fixtures, no visual judgement.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
- **Parallelization:** TV-536 owns static preflight; implement actual frame/layout checks here, covering versioned 60 fps profile where applicable.
- **Touch:** shared/.../domain/motion/doctor/, composeApp/.../motion/ layout/frame diagnostics, docs/api/MOTION_DOCTOR.md.
- **Spec:** Extend TV-536's versioned static rule registry with bounded full-frame preflight against TV-527's resolved frame/layout model. Test generic scene fixtures; TV-533 verifies the assembled component library and export gate. Check actual mandatory glyph/label visibility, safe areas, unintended occlusion, contrast where measurable, pacing, motion safety, capability and render complexity. Report stable codes, severity, field paths, scene/node IDs, frame ranges, coverage, measurements and safe repair suggestions; advisory heuristics never masquerade as proof.
- **Acceptance:** All mandatory output frames or proven equivalent interval checks, deterministic advisory sampling, cancellation and explicit incomplete coverage, cache keyed by manifest/profile/rules/assets/renderer versions. No OCR/encoding/LLM/network; no private text in exported diagnostics. Intentional overlap/entry clips legal, long locales and format variants, mid-animation collision, valid fixture false-positive checks, reduced motion and resource limits. Generate report schema/examples for authoring pack; no UI until TV-533.
- **Verify:** scripts/check.sh shared '*MotionDoctor*'; scripts/check.sh composeApp '*MotionDoctor*'; deterministic report/coverage and frame fixtures.

### TV-533 - Integrate Motion Doctor report and local export preflight
**PLANNED** · Med · M · P1 · Depends: TV-532, TV-529 · Lanes: compose-ui/motion/editor, shared-domain/motion/doctor
- **Run:** ui · Why: verify Studio controls and frame composition against the existing Motion reference.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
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
**PLANNED** · Med · M · P1 · Depends: TV-244, TV-235 · Lanes: backend-logbook, compose-ui/logbook, file/logbook-api-models, file/app-route, file/life-logbook-panel, file/road-trip-detail, file/flight-detail
- **Source:** Lifecycle gap: revisiting memories · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** `LogbookService`, `LogbookModels`, shared `LogbookApiModels`, `timeline/LifeLogbookPanel`, `FlightDetailSummary`/`FlightDetailPage`, `RoadTripDetailPage`, existing App navigation callbacks (extract before editing `App.kt`).
- **Spec:** Logbook rows open their record: FLIGHT → `AppRoute.FlightDetail(activityId)`, TRIP → `AppRoute.RoadTripDetail(targetId)` (add the actual trip ID to the existing logbook read), VISIT → `AppRoute.EntityCard(geoEntityId)`. In flight detail the two airports, and in trip detail each stop city, open `AppRoute.EntityCard`. Back returns to the same Logbook item and year filter (stable lazy keys, saved scroll). Rows become buttons with a descriptive accessible label.
- **Accept:** Each kind opens the right record; deleted or foreign targets show the existing not-found state; back restores position after load-more; keyboard and screen reader operate rows; no extra request per row.
- **Execution:** TRIP IDs differ from activity IDs: `LogbookService.ITEMS_CTE` selects `a.id`; RoadTripDetail requires `road_trip_entry.id`. Add nullable `targetId` (default null) to backend/shared LogbookEntry; project t.id in the existing UNION for TRIP and null otherwise, keep a.id for cursor/relations/keys. FLIGHT uses activityId; VISIT geoEntityId. Verify actual airport/stop canonical IDs already carried by detail DTOs; add only missing typed IDs to existing authenticated detail read, never match names/IATA or query per row. Test distinct IDs, old JSON, cross-account/deleted targets and pagination/back.
- **UI reference:** Retain existing Logbook date/route typography; make the whole row an accessible button with one trailing affordance, not nested click targets. Use existing place chips for actual flight endpoints and trip stops, no new screen or secondary navigation. Missing targets stay readable with an accessible unavailable explanation; return to same loaded page/year/scroll. MED+ review real interaction and compact/wide states.
- **Verify:** `scripts/check.sh backend '*Logbook*'`, `scripts/check.sh composeApp '*Logbook*'`, Trips smoke

### TV-737 - Copy a shared link from the Wrapped studio and add PNG-only native share
**PLANNED** · Med · S · P2 · Depends: TV-376 · Lanes: compose-ui/wrapped-share, file/wrapped-studio
- **Source:** TV-376 follow-up · OD-07
- **Touch:** `WrappedStudioScreen` share action, `PrivacySettingsSection`, `platformWebBaseUrl()` actuals (Android/iOS from build config).
- **Spec:** TV-376 shows the `#/s/<token>` link only in Settings. From the Wrapped studio, offer *Copy link* (creates or reuses a Wrapped snapshot link only when its scope is `SHARE_LINK_SNAPSHOT`; otherwise explains it is `ONLY_ME`). Android/iOS return a web base URL from existing build config; when it is absent the studio keeps PNG share only.
- **Accept:** `ONLY_ME` never creates a link; copied link opens the TV-376 page; no base URL → no link button.
- **Verify:** `scripts/check.sh composeApp '*Wrapped*'`, share-link web smoke

### TV-376 - Open a shared link as a beautiful read-only card
**PLANNED** · Med · M · P1 · Depends: TV-271, TV-270 · Lanes: compose-ui/shared-link, file/app-route, file/collector-card-canvas
- **Source:** NH-19/24, OD-07 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** `AppRoute` (new `SharedSnapshot(token)` parsed from `#/s/<token>`), new `wrapped/SharedSnapshotPage.kt`, `wrapped/CollectorCardCanvas`, `settings/PrivacySettingsSection` and Wrapped share action (copy link), public `GET /api/v1/public/snapshots/{token}` (unchanged).
- **Spec:** Today a share link only yields JSON. Render `PublicRedactedSnapshotDto` (Wrapped or trophy summary) on web, without sign-in, as the same collector card the owner exported, plus "Collect your world" opening the normal start. Build the link as `<web origin>/#/s/<token>`: web uses the current origin; Android/iOS use a new `platformWebBaseUrl()` from existing build config and offer PNG share only when it is absent. Revoked, expired or invalid → one friendly unavailable state. The page never loads account data and sends no analytics; `sharePath` stays for API compatibility.
- **Accept:** Signed-out and signed-in (other account) viewers see only snapshot fields; revoke in Settings makes the page unavailable on reload; long locale strings, 200% text, narrow/wide, dark app UI; the snapshot page needs no auth token.
- **Verify:** `scripts/check.sh composeApp '*Wrapped*'`, `scripts/check.sh backend '*Privacy*'`, share-link web smoke

### TV-333 - Animate one foreground collector moment
**PLANNED** · Med · S · P1 · Depends: TV-332 · Lanes: compose-ui/reveal-animation, file/world-reveal, file/collectible-emblems
- **Run:** ui · Needs: vision, render · Why: motion moment judged on captures.
- **Source:** NH-04, CS-D · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `imports/WorldRevealModal`, `CollectibleEmblems`, new expect/actual `ReducedMotion.kt`, `NEXT_HORIZON_COLLECTORS_MOMENT.md` timing table.
- **Spec:** Add the pinned reduced-motion reader. Decorate the already-visible TV-332 result with Compose transforms, up to five emblems and six stars, only for a fresh foreground result with discoveries. Static when reduced motion is on or unknown, stale, backgrounded or empty. Cancel on exit. No sound, loops, renderer dependency or award logic.
- **TP experience:** Use the existing result as the only animation surface. First Steps is a quiet introduction. Emphasize one verified discovery or the final approved promotion, never both in sequence. Never animate through skipped ranks, count up per row or stack a second toast. Render final TP, title and close immediately even during decoration. No automatic navigation or countdown.
- **Accept:** Close and screen-reader summary available on frame one; ≤700 ms at any batch size; 1, 5, 100+ discoveries, rapid back/rotation/recomposition, reduced motion on each platform reader. Note Wasm frame observations in the status file; drop decoration if the budget is missed.
- **TP regression:** Test 5,000 rows crossing multiple bands, rapid dismissal, reopening the cabinet and retry. Assert at most one bounded animation and one announcement from TV-332, no replay and no layout shift. A repeated route, correction, missing attribution or no discoveries stays static. Verify 200% text and keyboard dismissal.
- **Verify:** `scripts/check.sh composeApp '*Reveal*'`, import smoke

### TV-334 - Explain a collected member from its source in Explore
**PLANNED** · Med · M · P1 · Depends: TV-325, TV-327, TV-284 · Lanes: backend-footprint/evidence, compose-ui/explore, file/entity-card, file/user-footprint-repository
- **Run:** secure-pinned · Needs: vision, render · Why: pinned owner-scoped batch evidence, private-source identity and denial tests; the new evidence sheet and receipt require actual visual and interaction review.
- **Tier:** Med, because one sufficient reason per member, batch resolution and owner scoping are pinned.
- **Source:** PI-08, NH-07, LW-17 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#actual-evidence)
- **Touch:** `FootprintResult`, `CountryReasonsService`, `UserFootprintRepository.describeSources`, `CountryReasonLines`, `explore/{WorldSetCard,EntityDetailPage}`.
- **Spec:** Open an owner-scoped evidence sheet from a collected set member. Batch-resolve one sufficient reason per visible member with path/precision and a link to the existing flight, trip, visit or confirmed checklist. Completed sets show a paged receipt grouped by shared source; incomplete chains explicitly unavailable. Reuse this sheet downstream. No public receipt or exhaustive history fetch.
- **Accept:** Same visit in two sets opens same source, two independent visits retain alternate credit after delete, TV-238 confirmation opens parent checklist. Cross-account IDs fail closed. Verify duplicate/tied evidence and return to same item after editing. No per-member SQL/network calls.
- **Verify:** `scripts/check.sh backend '*Collection*'`, `scripts/check.sh composeApp '*Explore*'`, Explore smoke; independent exact-head privacy/authorization review and actual compact/wide evidence-sheet, receipt, incomplete-evidence and return-after-edit captures using synthetic fixtures only (never real travel source IDs or personal data in public evidence).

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

<!-- active-sprint-next: TV-337 -->

### TV-337 - Evaluate a saved flight as a read-only conditional scenario
**PLANNED** · Med · M · P1 · Depends: TV-330 · Lanes: backend-aviation/potential, file/flight-extras-controller, file/flight-api-models, file/user-footprint-repository
- **Run:** code · Why: a private read-only backend endpoint over pinned first-party flight facts and existing footprint and achievement evaluators; no visual acceptance, web research or external provider.
- **Tier:** Med, because the endpoint, response shape and zero-write rule are pinned. TV-330 already supplies `AchievementInputs` and the input-based evaluator; build only the saved-plan scenario adapter.
- **Source:** NH-08/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#forecast-boundary)
- **Touch:** new `aviation/application/FlightPotentialService.kt`, `FlightExtrasController`, owner-scoped flight and `UserFootprintRepository` reads, existing shared `FootprintPolicy`, `CollectionProgressReader`, and additive DTOs in `shared/api/FlightApiModels.kt`. UI is TV-338; no migration or schema change.
- **Spec:** Add `GET /api/v1/flights/{flightId}/potential`. Resolve the caller with `CurrentUserProvider.requireUserId()` and fetch by both owner and ID before checking status: unauthenticated uses existing 401, missing/foreign IDs are indistinguishable 404, own non-`PLANNED` is 409. No caller-supplied user ID. Treat this response as private and non-cacheable. One consistent snapshot; evaluate actual facts once, replace only the selected planned occurrence with an ephemeral flown fact, and keep other plans context-only. Use recorded override where available (one variant); if onward/stay is unknown, return separate TRANSIT and STAY variants with assumptions. No multi-plan API here; keep any reusable input function available for TV-369.
- **Response:** Plan ID and version; each variant carries assumptions, signed canonical country/airport IDs and before/after states, affected set progress k/N and supported trophy-tier changes. Handle ground-to-flown upgrades, adjacent landing losses and equal net counts with different IDs. Do not return forecast TP/rank, unsupported city/landmark claims, private notes or raw imports. Keep `FlightCountryImpactService.preview` unchanged; no fake create/rollback, staging, persistent prediction, visit grant or outbox write.
- **Accept:** Owner scoped success and unauthenticated/missing/foreign/non-PLANNED responses; TPE→ROR transit vs stay, airport already ground-only, independent country visit, actual diversion, mixed DATE_ONLY and timed onward, recorded override, planned onward adds no fact, equal net count with different IDs, and earlier landing lost. Assert actual footprint, awards and stored flight/version unchanged across success and rejection; repeat requests are deterministic under unchanged inputs. Bound output and assert query count does not grow per flight or set; use existing batch reads.
- **Verify:** `scripts/check.sh backend '*FlightPotential*'`, `scripts/check.sh shared '*Footprint*'`, `scripts/check.sh backend '*QueryBudget*'` or their hosted equivalents in CI-only mode.

### TV-338 - Preview conditional unlocks in saved flight detail
**PLANNED** · Med · S · P1 · Depends: TV-337 · Lanes: compose-ui/flights, file/flight-detail, file/flight-api-client
- **Run:** code · Why: pinned rows and states in existing flight detail; tests distinguish actual from potential and review checks presentation.
- **Source:** NH-08/09, LW-29 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#forecast-boundary)
- **Touch:** `FlightDetailPage` (beside `FlightCountryStayCard`, replacing its PLANNED placeholder), new `FlightPotentialCard.kt`, `FlightApi`.
- **Spec:** On PLANNED detail show a nonblocking 'if flown' card: up to three rows (new country, airport upgrade, set progress, in that order) and a detail list; label TRANSIT/STAY variants, losses and set outlines. Hide on cancel; discard in-flight replies after edit/navigation; never optimistic. After completion the page reloads actual data (TV-339 adds the reveal). No clock-based completion.
- **Accept:** Saving succeeds when the preview fails; offline shows labelled stale or unavailable. Planned transit earns nothing. Keyboard and screen reader distinguish actual vs potential without color. No itinerary export.
- **Verify:** `scripts/check.sh composeApp '*Flight*'`, Flights smoke

### TV-375 - Wrap up any journey as its own Wrapped
**PLANNED** · Med · M · P1 · Depends: TV-285 · Lanes: shared-domain/wrapped, compose-ui/wrapped, file/wrapped-studio, file/wrapped-deck, file/life-logbook-panel, file/period-eligibility
- **Source:** NH-17/24, LW-31 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** shared `wrapped/WrappedDeckBuilder` (period scope; keep < 48 KB), `wrapped/{WrappedInputLoader,WrappedStudioScreen}`, `timeline/LifeLogbookPanel`, `StepDateRangeField`.
- **Spec:** Generalize the deck's `year` scope to an inclusive local date range; year and lifetime decks stay byte-identical. Include a flight, trip or visit only when its whole recorded interval lies inside the range (dates contract); collectibles and sets without acquisition dates stay lifetime-only, as in year decks. Title "Your journey · <range>" / "Twoja podróż · <zakres>". Entry point: Logbook "Wrap up a journey" with `StepDateRangeField`; the Studio accepts a prefilled range (TV-339 links to it). Same Studio, redaction, PNG/ZIP export and share; no new deck kinds.
- **Accept:** A 3-flight weekend deck; a range splitting a MONTH-precision visit excludes it; empty range shows a factual empty state; ranges across New Year; one-day range; year deck unchanged for the same data; all locales.
- **Scope reuse:** Use the same inclusive whole-recorded-interval policy as TV-411; if shared helper exists reuse it, otherwise extract it in the existing shared-domain/wrapped lane; preserve lifetime/annual regression and do not infer bounds from an occurrence date.
- **Verify:** `scripts/check.sh shared '*Wrapped*'`, `scripts/check.sh composeApp '*Wrapped*'`, Wrapped smoke

### TV-339 - Reveal the actual result of explicitly completing a saved flight
**PLANNED** · Med · M · P1 · Depends: TV-332 · Lanes: backend-aviation/correction, compose-ui/flights, file/flight-detail, file/world-reveal, file/flight-correction-service
- **Run:** code · Why: transactional completion result and reuse of the existing reveal; no new visual direction.
- **Source:** NH-03/09 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `FlightCorrectionService.correct`, `FlightCorrectionController` PATCH, `FlightDetailPage`, `WorldRevealModal`.
- **Spec:** With `?view=result`, the PATCH returns its current body plus the TV-331 result when it moves a PLANNED/UNCONFIRMED flight to COMPLETED, or to DIVERTED with an actual destination; expectedVersion and timeline validation unchanged. Corrections of already completed flights return attribution with zero discoveries. Detail shows TV-332's reveal and drops any preview. TV-397 adds the optional journey Wrapped action independently.
- **TP experience:** Lead with the actual route and the most meaningful verified discovery. Show one signed net TP change only if supplied for this confirmed operation. Expand Why in place for unique sources (airport, aircraft type, confirmed visit or trophy), attributable amounts and known travel dates separately from confirmation time. Keep unknown dates and aircraft unknown. TV-331 keys alone cannot prove points. With no trustworthy delta, show the saved route and facts only. A return with no new credit still confirms the journey, without a +0 TP alert, duplicate trophy or promotion. Do not equate landing with a visit.
- **Accept:** Real ROR transit shows the airport only; different actual landing, intervening visit, stale version/retry, cancellation and remove/restore reconcile. Departure alone never adds a country. One announcement per transition.
- **TP regression:** Cover first KRK → FCO with unknown aircraft, FCO → KRK with both airports already collected, a newly confirmed type, overlapping evidence, missing TP, rollback and replay. Verify one result, no preview values or repeated credit, accessible details, localized plurals and 200% text.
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
**PLANNED** · Med · M · P1 · Depends: TV-280, TV-238 · Lanes: compose-ui/cabinet, file/record-book, file/App.kt
- **Source:** NH-20, LW-02/27 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** `PersonalRecordsCalculator.kt`, `PersonalRecordsGrid.kt` (`buildPersonalRecords`), `AttractionAchievementService.kt`, `AttractionAchievementModels.kt`, and the Flights record-source routing in `App.kt`.
- **Spec:** Today `RecordSite.elevationMeters` (catalogue pin) feeds `Extreme.HIGHEST`. Label pin-based extremes as catalogue facts of a collected entity. Add a personal highest/new `LOWEST` only from active TV-238 `observedElevationMeters`. Add an optional source link to `RecordEntry`, and show tied winners with their count. Keep estimated great-circle vs GPS vs stop-distance methods. Never infer altitude from a check-in or overflight.
- **Accept:** Deterministic tie display; missing height/coordinate and partial cache never become zero. Mountain viewpoint vs recorded elevation, diverted flight actual endpoint, undo feat, independent source. Extend existing cards; no new rank.
- **Implementation order:** 1. Start in `shared/.../domain/records/PersonalRecordsCalculator.kt` and `compose/.../achievements/PersonalRecordsGrid.kt` (`buildPersonalRecords`) to trace the existing catalogue path; leave it intact and label it. 2. Open `docs/api/SIGHTS_CATALOGUE.md` and search `observedElevationMeters` in `AttractionAchievementService` and the shared achievement DTO; implement the single private aggregate at that evidence boundary before wiring the client/cache. Keep its failure distinct from empty, and invalidate on update/undo. 3. Add record cards/locales and run the calculator, private read and UI fixtures below. The per-parent checklist contract stays unchanged.
- **Execution:** Reuse `PersonalRecordsCalculator`, `buildPersonalRecords` and the existing Record Book cards. Carry catalogue site elevation and confirmed observation elevation as separate inputs. Keep the existing catalogue-highest card explicitly labelled as a site fact; compute personal max/min only from non-null observed metres on active TV-238 confirmations. Negative and explicitly observed zero are valid; no observation means no personal elevation card. Compare unrounded source values; deduplicate by canonical site for displayed ties, order ties by localized name with stable canonical ID as the final tiebreaker, and link only to available existing source evidence. Preserve current distance bases, flight actual-endpoint logic and unknown/partial handling; no new ranking or score. The current TV-238 checklist only lists one parent at a time: use one bounded, owner-only extrema read from the existing confirmation data (an additive private read is in scope if no suitable projection exists). Apply user, non-revoked evidence and non-null observation filters before computing exact min/max and distinct tied-site totals; return only extrema, bounded stable tie evidence and counts. Keep source IDs account-scoped, distinguish unavailable from known-empty, and invalidate cached results after observation update or undo. Never fan out checklist calls or load a personal archive export for the Record Book.
- **Regression fixtures:** Add fixture cases: site pin 2,500 m vs observation 1,900 m; observed −430 m and 0 m; duplicate evidence for one site vs a tie across two sites; undo removes only that observation; no observation with partial cache must not display 0 m. Cover existing distance labels, source link/fallback and seven locales; verify account isolation, bounded results with exact tie totals and read count independent of the number of visited sites. Use the existing record-grid layout and current desktop/mobile evidence for catalogue vs observed records, including long labels.
- **Verify:** `scripts/check.sh shared '*PersonalRecords*'`, `scripts/check.sh composeApp '*PersonalRecords*'`

### TV-347 - Recognize recorded flights through a historic commercial airport
**PLANNED** · Med · S · P1 · Depends: TV-325, TV-223 · Lanes: backend-airports/historic, compose-ui/airports, file/App.kt
- **Source:** NH-15/16, PI-06 airport slice · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** `JdbcUserFootprintRepository.kt`, `AirportFacetCatalogs.kt`, `catalogue/airport-historic-vault.tsv` (read only), `AirportExplorerPanel.kt`, and the Flights shelf wiring in `App.kt`.
- **Spec:** In Flights show a private Lost to Time shelf: eligible flown endpoints (stored geo IDs already resolved by date at import) whose airport is CLOSED with a vault row. A contact counts as pre-closure when its local date (departure for DEPARTURE, actual landing for ARRIVAL) is before `closed_on`; otherwise show only the existing vaulted status. Link each to its flight. No new tier, TP, museum/aircraft inference or denominator change.
- **Accept:** A 1997 HKG flight stored on Kai Tak shows; a modern HKG flight (Chek Lap Kok) and a ground-only visit do not. Closure day itself, last flight deleted/restored, missing `closed_on`. One bounded read.
- **Implementation order:** 1. Read `docs/implementation/status/TV-325.md`; trace `FlightSegmentFact.contextOnly` and actual-destination selection in `JdbcUserFootprintRepository` / `JdbcCountryFlightLandings`. Reuse eligibility, not the footprint summary (it has no per-flight link). 2. Find closure lookup in `AirportFacetCatalogs` and join the existing vault row to the stored canonical airport. Add one signed-in bounded projection for the shelf if no existing read returns that evidence. 3. Render in `compose/.../AirportExplorerPanel.kt` via existing Flights navigation. Verify account/privacy and cutoff fixtures before capturing the shelf; do not reinterpret historical codes.
- **Execution:** Reuse the user-scoped TV-325 flown-endpoint evidence and the existing canonical airport vault lookup before rendering the existing Flights/Airport Explorer surface. Join by stored airport GeoEntity ID, not current IATA or fuzzy names. Only eligible completed/diverted flights count; use actual landing airport and recorded endpoint-local day, with the whole known interval strictly before `closed_on`. Missing or straddling date, missing cutoff, non-CLOSED airport or non-flight evidence never creates a pre-closure contact. Return only the signed-in user's bounded, deterministically ordered airport/flight evidence with closure date/source when known. Deduplicate repeated contacts for the same airport and flight without losing departure/arrival provenance. Link via existing flight navigation. Use a single bounded indexed read or existing batched projection, never one query per row; do not write visits, points or new catalogue entities.
- **Regression fixtures:** Add fixtures for Kai Tak vs Chek Lap Kok, actual diversion vs scheduled airport, cutoff minus one local day vs cutoff day, a date span that crosses cutoff, ground/plan/unconfirmed, another account, and deleting/restoring the last event. Verify the existing vault-only state remains distinct; capture desktop/mobile shelf and its flight link with fixture data.
- **Verify:** `scripts/check.sh backend '*Airport*'`, `scripts/check.sh composeApp '*Airport*'` and the targeted Flights/Airport Explorer smoke and visual review.

### TV-348 - Validate the proposed country-seal edition without publishing it
**PLANNED** · High · M · P1 · Depends: TV-231 · Lanes: backend-places/seal-catalogue
- **Source:** NH-11, CS-A · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `docs/product/country-seals-proposal.json` (en/pl labels), `NEXT_HORIZON_COUNTRY_SEALS_VOICE.md` (other five locales, joined by slug), `catalogue/iso-territories.json`, `catalogue/sets/microstates.json`, `catalogue/achievements.json`; new test-only validator; output `docs/product/country-seals-resolution.tsv`.
- **Spec:** A deterministic backend test resolves all 81 slugs: ISO3 → canonical territorial unit, source, edition, seven labels, equality with shipped sets and overlap with achievement families. It writes the reviewed TSV (slug, member ISO3, canonical ID, status, exception) for the TV-349 owner decision. Proposal data never enters runtime.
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
**PLANNED** · Low · S · P1 · Depends: TV-212 · Lanes: compose-ui/country-lens, file/countries-shelf
- **Source:** PI-02 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `CountryDefinitionSection`, `CountryInfoCard`, `countries/CountryCategorySelection`, shared `CountryItemDto.counts`.
- **Spec:** Client-side over the already loaded country catalogue: apply `CountryItemDto.counts` for the saved and one alternative category selection; show both denominators, both visited counts and the IDs counted on only one side, grouped by category code and replacement. Read only: no preference, achievement or TP change and no extra request. No new sovereignty mapping.
- **Accept:** UK vs constituents, ISO-expanded replacements, integral overseas and Western Sahara follow the existing flags. Same count with different IDs still lists differences. An incomplete/offline catalogue shows unavailable. Zero preference writes.
- **Execution:** For two loaded category selections, filter the same complete catalogue with `CountryItemDto.counts`, dedupe by `geoEntityId`; denominators are set sizes, visited counts use each member's authoritative `visited` flag. Keep saved stay/Western Sahara/overseas options fixed; distinguish unloaded preferences from a valid empty selection. Saved visited count must agree with server progress. Test equal-size unequal sets, alternative-only visited members, unknown and zero. Read-only.
- **UI reference:** Within CountryDefinitionSection, reuse existing card/chips: Saved vs Compare, aligned visited/total with labelled differences, one alternative selection, grouped added/excluded names and visited state. Stack on narrow screens; never change saved settings or imply a missing visit. Review both widths and 200% text; MED+ actual-output review.
- **Verify:** `scripts/check.sh composeApp '*Country*'`

### TV-362 - Stage a pasted airport route without AI
**PLANNED** · Low · S · P1 · Depends: TV-328 · Lanes: compose-ui/imports, file/flight-import-panel
- **Source:** FS-04, NH-01 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#commit-and-reveal)
- **Touch:** new `imports/RouteChainPaste.kt`, `imports/FlightImportHubScreen`, `StepDateField`, existing CSV preview call; Tripventory CSV schema in `docs/api/CSV_FLIGHT_IMPORT.md`.
- **Spec:** Client-side: recognize only 3-letter IATA tokens separated by `-`, `–`, `→` or `>` into legs; show editable rows with one tap date picker per leg (DATE_ONLY). Serialize reviewed complete rows using the existing DATE_ONLY-capable CSV layout and send them through the existing preview, so dated code resolution, duplicates, overlap and commit stay server-side. No retained free text, AI, inferred return/time/airline or identity bypass. Country-name paste deferred.
- **Accept:** KRK→WAW→TPE yields two rows each needing its own date. Unknown or reused codes surface the preview's unresolved row, never a nearest city. Prose offers manual capture; empty/duplicate/retry add no flights; existing row limits apply.
- **Execution:** Grammar (full match after trimming): `[A-Za-z]{3}(?:[ \t]*[-–→>][ \t]*[A-Za-z]{3})+`. Linear bounded tokenizer; enforce 5 MB/5,000-row limits before growing output; uppercase locale-independently, adjacent tokens form legs. Use `OpenFlightsCsvAdapter` header `Date,From,To,Flight_Number` and one `YYYY-MM-DD,AAA,BBB,` row per reviewed leg. No flight number/time inference. Test mixed separators, whitespace, invalid/trailing/empty tokens, repeated/unknown/reused codes, cap±1 and DATE_ONLY preview round trip.
- **UI reference:** Reuse the import hub inline capture/preview pattern: short example, parsed route summary, lazy editable leg list with existing StepDateField (dates unset), clear per-row errors/count and one Review action disabled until complete; offer manual capture on prose. Preserve edits on validation/retry, clear focus before replacing tapped nodes, no giant composed list. MED+ review real compact/wide, invalid/long-list and preview states.
- **Verify:** `scripts/check.sh composeApp '*Import*'`

### TV-364 - Connect existing UNESCO trophies to actual World Heritage membership
**IMPLEMENTED** · High · S · P1 · Depends: TV-330 · Lanes: backend-achievements/scoring, file/achievement-evaluator, file/achievement-service
- **Source:** NH-05/07/11, remaining TV-292 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** `AchievementConfiguration` (`SightAchievementMembership`), `catalogue/achievements.json` family `UNESCO_SITES`, collection `WORLD_UNESCO`.
- **Spec:** Shipped with TV-804: resolve the original `UNESCO_SITES` ladder and six owner-approved one-shot milestones from the exact complete active official edition (canonical reference plus external ID and reviewed alias integrity). Preserve published ladder thresholds; add only the approved category milestones. No new entity TP or name matching. See [TV-364 status](status/TV-364.md).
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
- **Accept:** Same counts give identical geometry; one new country visibly changes the countries ring; zero vs unknown distinct; no identity claim, dates, coordinates, IDs or registrations in template or filename; long locale/large text; preview matches export; dark UI and supported export palettes.
- **Verify:** `scripts/check.sh shared '*Wrapped*'`, `scripts/check.sh composeApp '*Wrapped*'`, Wrapped smoke

### TV-377 - Make every destination's empty, loading, error and offline states consistent
**PLANNED** · Low · M · P1 · Depends: TV-328, TV-332, TV-400, TV-401, TV-402, TV-403, TV-404 · Lanes: tests/screen-states
- **Run:** mech · Needs: render · Why: cross-destination verification gate; fixes go to owning lanes.
- **Parallelization:** TV-391 owns primitives; TV-400–404 own the independent destination migrations. This ticket is the final cross-destination verification gate.
- **Source:** Product readiness · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** new `e2eTest/.../ScreenStatesWebE2ETest.kt`; shared regression fixtures. Screen migration belongs to TV-400–404.
- **Spec:** Cross-destination integration and accessibility gate for TV-391 primitives and TV-400–404 migrations. Check every destination after onboarding/reveal integration, correct only genuine integration defects in owning lanes through focused follow-up tickets. No new UI or data behavior.
- **Accept:** For an empty account and a failing API, each listed screen shows the right state with a working action; no screen shows zero while loading or after an error; keyboard focus lands on retry/action; all locales and 200% text.
- **Execution:** Use TV-391 and TV-400–404 coverage map: every destination and applicable detail/import/reveal variant, loading/empty/error/offline/stale, retry, keyboard and 200% text. Record explicit screen×state applicability and evidence; shared primitive/locale fixtures plus focused consumer E2E may replace duplicate combinations only when equivalence is demonstrated. Preserve seven-locale acceptance and actual focus/actions, distinguish unknown from zero. MED+ independent coverage review; visual defects are blockers/focused owning-lane fixes, not scope for a Low model.
- **Verify:** `scripts/check.sh composeApp`, `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-349 - Publish country seals in Explore and award their points
**PLANNED** · Med · M · P1 · Depends: TV-330, TV-348 · Lanes: backend-places/seal-catalogue, backend-achievements/scoring, file/achievement-evaluator, file/world-set-card, compose-ui/explore, file/collectible-emblems
- **Run:** ui · Why: publish OK rows; the emblem grid is judged on captures.
- **Tier:** Med, because the tier table, award family, withdrawal rule and grid reuse are pinned.
- **Source:** NH-11, CS-A/B/C/D · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses) · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** `WorldSetCatalogLoader`, system set sync, `catalogue/achievements.json` (new `country_seals` family), `AchievementEvaluator`, `WorldSetCard`, `CollectibleEmblems`, seven locales.
- **Catalogue copy:** Use the Google cache for public seal descriptions. Keep collection names and qualification rules editorial, and derive progress locally.
- **Spec:** Publish every TV-348 row with status OK (81 proposed groups, including the four TV-1188 additions) as an immutable SYSTEM_SET edition with resource keys in seven locales. Withhold rows with an exception until a later reviewed edition. Each completed seal is a one-shot award (family `country_seals`, key = slug). Its tier follows the member count: ≤4 COMMON, 5–9 UNCOMMON, 10–19 RARE, 20–34 EPIC, ≥35 LEGENDARY. It pays that tier's OD-05 trophy bonus. Overlapping groups each award once; entity TP is unchanged. Reuse the existing set detail and compact adaptive grid. TV-405 owns confirmed-change transition integration; no fabricated reveal keys before that ticket. Withdrawal unpublishes and revokes, and never edits recorded facts. Stage data separately from UI if the emblem review is large.
- **Accept:** 4/5 stays partial on transit. Independent visits across years complete the edition, and personal lens toggles do not affect it. Nordic/Scandinavian both award, and replacement mapping is correct. Deleting the last member's evidence revokes the seal and its TP; restore is quiet. Every published slug, locale and emblem at 32dp/200% font; TP totals match the tier table.
- **Verify:** `scripts/check.sh backend '*WorldSet*'`, `scripts/check.sh backend '*Achievement*'`, `scripts/check.sh composeApp '*Explore*'`, Explore smoke

### TV-342 - Show airport contact on a missing country-set member
**PLANNED** · Med · S · P1 · Depends: TV-340, TV-349, TV-335 · Lanes: backend-places/set-read, compose-ui/explore, file/world-set-card
- **Run:** code · Why: one contact row over existing airport data.
- **Source:** AW-05/11, LW-14 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#sets-and-lenses)
- **Touch:** TV-327 member pages, TV-340 contact read, `WorldSetCard`, Explore member detail.
- **Spec:** Country members exist in system sets only from TV-349. Intersect the current page of missing TERRITORIAL_UNIT members with TV-340 contacts mapped through the set's fixed unit mapping, not personal display options. Annotate missing tiles (including the last one) and route to the TV-341 explanation.
- **Accept:** Fixture 4/5 + airport contact remains 4/5 with factual context, never complete. Unmapped units suppress the hint; an independently collected member leaves the missing list. No query per tile.
- **Verify:** `scripts/check.sh backend '*Collection*'`, `scripts/check.sh composeApp '*Explore*'`

### TV-363 - Open the Cabinet of Curiosities with flight and time feats
**PLANNED** · Med · M · P1 · Depends: TV-332, TV-334, TV-390 · Lanes: shared-domain/curiosities, backend-achievements/scoring, file/achievement-evaluator, file/achievements-screen, compose-ui/cabinet
- **Run:** ui · Needs: vision, render · Why: implement manifest kinds and the specified chapter shelf, tile states and scoring against compact and wide captures.
- **Owner priority:** Reactivated 2026-12-23 with TV-1188; all existing evidence and dependency gates remain.
- **Parallelization:** TV-390 owns JourneyFacts models/loader; consume them, do not implement a second loader.
- **Source:** NH-05/06 · [Manifest](../product/curiosities.json) · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** move `docs/product/curiosities.json` to `catalogue/curiosities.json` and repoint every docs link to it, new shared `curiosities/{CuriosityKinds,CuriosityEvaluator}.kt`, `AchievementEvaluator`, `AchievementsScreen`, TV-331 award keys, seven locales (`curiosity.<id>.{name,hint}`).
- **Catalogue copy:** Reuse Google-cached public explanations by curiosity ID. Localize parameterized hints and evidence with reviewed templates. Never submit journey facts.
- **Spec:** Consume TV-390's pinned `JourneyFacts` loader and build one evaluator that runs manifest entries by `kind`. Implement the kinds TRANSITION, FLIGHT, FLIGHT_SUM, FLIGHT_COUNT, ALPHABET and YEARS_AGO exactly as the manifest defines them, which activates the 40 entries whose `ticket` is TV-363; entries of other kinds stay hidden. A new "Cabinet of Curiosities" shelf groups entries by chapter in manifest order. Locked entries show a dark specimen tile with "?" and the hint. Unlocked entries show a lit tile with the name, tier colour (existing `RarityStyle`), rule summary, the date of the first qualifying evidence at its known precision, and 1–3 evidence links (TV-334). Awards are one-shot (family `curiosity`, key = id) and pay the OD-05 trophy bonus of the tier. Absent idents/types make an entry UNAVAILABLE (hidden).
- **Accept:** No exact predicate alias with the TV-1188 families (lifetime distance, annual first-year discoveries, airport editions, metro gateways and continent completion). Reuse an existing award key if equivalent; do not pay twice. One fixture per entry on and either side of each boundary (23:00/04:59, 50/12,000/15,000 km, both date-line directions, New Year midnight in the departure zone, Friday 13th in local time, offset shift 10 h, the 100-hour sum, a missing letter, a code reused after closure, 365 days before closure/after opening). DATE_ONLY never satisfies a timed filter; planned, cancelled and deleted flights never unlock; deleting evidence revokes, restore is quiet; one reveal per operation. `JourneyFacts` stays within the query budget for 10,000 flights.
- **Verify:** `scripts/check.sh shared '*Curiosit*'`, `scripts/check.sh backend '*Achievement*'`, `scripts/check.sh backend '*QueryBudget*'`, `scripts/check.sh composeApp '*Achievement*'`
- **Owner extension (PR #866):** Generations of Wings: activate only after reviewed type-specific service-entry dates. See [Travel Pattern Trophies](../product/TRAVEL_PATTERN_TROPHIES.md). Do not publish a second award for an equivalent rule.

### TV-380 - Add Curiosities for continents, calendars, returns and elevation
**PLANNED** · Med · M · P1 · Depends: TV-363, TV-395 · Lanes: shared-domain/curiosities, backend-places/continents
- **Run:** code · Why: implement the manifest kinds with TV-325 presence, explicit date precision and TV-395 geography.
- **Owner priority:** Reactivated 2026-12-23 with TV-1188; all existing evidence and dependency gates remain.
- **Parallelization:** TV-395 owns continent catalogue; this ticket adds CuriosityKinds and integration only.
- **Source:** NH-05/06 · [Manifest](../product/curiosities.json)
- **Touch:** `CuriosityKinds`, `JourneyFactsLoader` (dated country presence), seven locales.
- **Catalogue copy:** Reuse Google-cached public explanations by curiosity ID. Localize parameterized hints and evidence with reviewed templates. Never submit journey facts.
- **Spec:** Consume TV-395's cited UN M49 continent/subregion catalogue. Implement the kinds PRESENCE_ON_CALENDAR, PRESENCE_ON_DATE, CONTINENTS, ALL_OF, REVISIT and ELEVATION, activating the 20 TV-380 entries. Country presence = TV-325 counted countries; same-date and same-year rules use only presence with a known local date (DATE_ONLY counts; month or year precision does not).
- **Accept:** Every ISO-249 code maps once. Transit-only countries never count. Fixtures: 2/3/6/7 continents, a year boundary, 29 February, 25 December at 23.4°S vs 23.5°S, a same-day crossing through a qualifying stay, 9- vs 10-year gap, Vatican and Rome on one date, −99/−100 m, a catalogue peak never counting, an attraction slug missing from the catalogue (entry hidden).
- **Verify:** `scripts/check.sh shared '*Curiosit*'`, `scripts/check.sh backend '*Achievement*'`
- **Owner extension (PR #866):** New Pages on Return: reuse the existing return evidence, add the new-place condition only with known return/stay association. See [Travel Pattern Trophies](../product/TRAVEL_PATTERN_TROPHIES.md). Do not publish a second award for an equivalent rule.

### TV-383 - Compute Marginalia: surprising facts from your flights
**PLANNED** · Med · M · P1 · Depends: TV-390 · Lanes: shared-domain/marginalia
- **Parallelization:** Pure Marginalia depends on shared facts, not the Cabinet UI or curiosity scoring.
- **Source:** NH-20/21, LW-01..36 · [Manifest](../../backend/src/main/resources/catalogue/marginalia.json) · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** move `docs/product/marginalia.json` to `catalogue/marginalia.json` (repoint docs links), new shared `marginalia/{MarginaliaEngine,MarginaliaFacts}.kt`, catalogue value readers for aircraft production and airport passengers, seven locales (`marginalia.<id>`).
- **Catalogue copy:** Use the Google cache for standalone public fact descriptions only. Keep placeholders, plural forms and personal comparisons in reviewed local templates.
- **Spec:** Implement the pinned `MarginaliaEngine` for the 47 facts whose `ticket` is TV-383, exactly as their `metric` and `showWhen` say. Each result carries the fact id, typed values for the template, a stable "surprise" rank (editorial impact within groups, interleaved by group position, then fixed editorial priority) and 1–3 evidence links. Formatting uses the user's locale and existing distance unit setting. Airport geography variants are bounded exact scans, distinct from TV-384 presence points; Island Hopper requires consumer wiring of verified physical island IDs (never country/archipelago IDs); Two Worlds, One City requires verified canonical served-city IDs and physical continent IDs per airport (not country-level continent). No UI here beyond tests; consumers are TV-374, TV-385, TV-388 and TV-389.
- **Accept:** One fixture per fact at, below and above its threshold; timed-only facts ignore DATE_ONLY flights and say so in evidence; zero flights returns nothing; 10,000 flights in under 150 ms on the JVM test runner; every template renders in seven locales without missing placeholders.
- **Verify:** `scripts/check.sh shared '*Marginalia*'`

### TV-386 - Draw your Mappa Mundi: the world resized by your travels
**PLANNED** · High · M · P2 · Depends: TV-390, TV-393, TV-395 · Lanes: compose-ui/mappa-mundi, shared-domain/mappa-mundi, file/app-route, file/dashboard-overview
- **Run:** design · Why: Deliver premium visual and interaction design against the established contracts.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Parallelization:** Reuse TV-393 layout algorithm and TV-395 continent mapping; no curiosity award dependency.
- **Source:** NH-12/19, LW-05 · [Voice](../product/NEXT_HORIZON_VOICE.md#tripventory-lexicon)
- **Touch:** new route `#/mappa-mundi` (`AppRoute`, move any touched `App.kt` block out first), new `mappamundi/{MappaMundiScreen,MappaMundiCanvas}.kt`, `composeResources/files/map/world_territories.bin` (read only, for centroids), Overview atlas tile action "See your Mappa Mundi", seven locales.
- **Spec:** Like a medieval mappa mundi, the world is drawn by what mattered to you, not by geography. Each counted country is a circle at its projected centroid (Equal Earth, centroid of its largest polygon). Its area is proportional to the chosen measure: **Visits** (default; distinct dated presence episodes), **Days** (known presence days; offered only when at least 70% of episodes have a known length) or **Discoveries** (distinct airports, cities and places collected there). Use TV-393's deterministic circle relaxation. Fill by continent palette (TV-395, 3:1 contrast in the dark app theme); ring by the country's rarity tier (`RarityStyle`). Names appear inside circles large enough for them, otherwise on tap. Unvisited countries are faint 2 dp dots at their true position, hidden with one toggle. On open, the true map morphs into the redrawn one in 900 ms; with reduced motion it appears directly. Tapping a circle opens its EntityCard with the measure value ("9 visits since 2004"). Caption: "The world, drawn by your travels."
- **Accept:** Same data gives identical geometry (golden test); 0, 1, 2, 60 and 249 countries; one dominant country does not push others off-canvas (layout scales to fit); Days hidden below 70% coverage; TalkBack/VoiceOver label "Italy, 9 visits, Rare"; 60 fps pan/zoom on the web smoke; no network beyond the existing footprint read.
- **Verify:** `scripts/check.sh shared '*MappaMundi*'`, `scripts/check.sh composeApp '*MappaMundi*'`, Overview smoke

### TV-359 - Show discovery questions on their road trip and GPX candidate
**PLANNED** · Med · S · P2 · Depends: TV-352 · Lanes: backend-aviation/discovery, compose-ui/discovery, file/discovery-prompt
- **Source:** NH-23, AW-07/08/09 · follow-up of TV-352 (flights only: prompts carry no trip or GPX source id yet)
- **Touch:** `DiscoveryPromptDto` (optional `roadTripId`/`gpxCandidateId`), prompt producer, `RoadTripDetailPage`, `RoadTripGpxImportPanel`, `FlightDiscoveryPrompts`.
- **Spec:** Where the producer already has an exact road-trip or GPX-candidate source id, expose it and list the open prompts on that trip or candidate with the producer's wording and actions. No new proximity scan, no match by place/date, no inferred path.
- **Accept:** GPX suggestion cannot create a visit on render; show distance only when the producer supplies it; a dismissed prompt stays gone after reload; open-jaw uses the TV-289 airport trip.
- **Verify:** `scripts/check.sh composeApp '*DiscoveryPrompt*'`, `scripts/check.sh backend '*Discovery*'`

### TV-360 - Reveal your traveller Traits and engrave the top two in your Worldmark
**PLANNED** · High · M · P2 · Depends: TV-351, TV-363 · Lanes: shared-domain/travel-dna, compose-ui/cabinet, file/wrapped-deck
- **Run:** design · Why: Deliver premium visual and interaction design against the established contracts.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Parallelization:** Use the shared facts from TV-390.
- **Source:** NH-13/14/19 · [Rules](../product/NEXT_HORIZON_TRAVEL_DNA.md) · [Decision](../architecture/OWNER_DECISIONS.md#next-horizon-approvals)
- **Touch:** move `docs/product/travel-dna-proposal.json` to `catalogue/travel-dna.json` (dna-v1.0), new shared `dna/TravelDnaEvaluator.kt`, `JourneyFacts`, `achievements/AchievementsScreen` (new "Traits" / "Cechy" section), `wrapped/AtlasRings.kt` (centre glyphs), seven locales.
- **Catalogue copy:** Cache translations of static public trait explanations by trait ID. Keep creative labels editorial. Never submit the assigned trait, scores or personal evidence.
- **Spec:** Implement the evaluator described in the rules document (bands, coverage, nested specialists, at most two headline axes) over `JourneyFacts` and existing airport/fleet statistics. Ship the labels whose `ticket` is TV-360; the others stay hidden until TV-382/379. Pure Kotlin integer counts; UNKNOWN is separate from not matched. Each Trait shows its icon, band (Supported or Strong), count, base and 1–3 evidence links (TV-334). The two headline Traits are engraved in the Worldmark centre as their icons with names beneath (TV-351 emblem); with none, the centre stays the plain globe. Private to the user, no TP; the Worldmark export shows Traits only when the user keeps the existing "Numbers only" toggle off.
- **Accept:** The 30 existing fixtures plus one supported/strong/unknown fixture per new label; 1/1 sparse vs substantial; 10 known of 100 flights; ties; overflow. A correction recomputes Traits and the Worldmark centre. No extra airport reads per label.
- **Verify:** `scripts/check.sh shared '*Dna*'`, `scripts/check.sh composeApp '*Achievement*'`, `scripts/check.sh composeApp '*Wrapped*'`

### TV-382 - Add Travel DNA labels for places, stays and years
**PLANNED** · Med · M · P2 · Depends: TV-360, TV-380 · Lanes: shared-domain/travel-dna, compose-ui/cabinet
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Source:** NH-13/14 · [Rules](../product/NEXT_HORIZON_TRAVEL_DNA.md)
- **Touch:** `catalogue/travel-dna.json`, `TravelDnaEvaluator`, `JourneyFacts` (dated presence, stays, road trips), seven locales.
- **Catalogue copy:** Cache translations of static public trait explanations by trait ID. Keep creative labels editorial. Never submit the assigned trait, scores or personal evidence.
- **Spec:** Ship the labels whose `ticket` is TV-382 using existing sets (capitals, World Icons, microstates, high altitude, border crossings), country rarity, presence latitude, stay lengths and known years. Same evaluator, privacy and evidence as TV-360.
- **Accept:** One supported/strong/unknown fixture per label; sets with unknown membership stay UNKNOWN; stays without a known end are excluded from the base.
- **Verify:** `scripts/check.sh shared '*Dna*'`

### TV-384 - Add Marginalia about places, people and the centre of your world
**PLANNED** · Med · M · P2 · Depends: TV-383, TV-380, TV-411 · Lanes: shared-domain/marginalia, backend-places/marginalia, backend-marginalia/read
- **Run:** code · Why: Implement the bounded contract and verify named regression tests.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Source:** NH-20/21 · [Manifest](../../backend/src/main/resources/catalogue/marginalia.json)
- **Touch:** `MarginaliaEngine`, readers for `country-population.properties` and `tourist-arrivals.properties`, new `geography/infrastructure/jdbc/NearestNamedPlaceQuery.kt` (one indexed KNN over capitals, Top Cities 250 and airports), seven locales.
- **Catalogue copy:** Use the Google cache for standalone public fact descriptions only. Keep placeholders, plural forms and personal comparisons in reviewed local templates.
- **Spec:** Implement the 13 TV-384 facts. Centre of your world: unit-vector mean of distinct presence points (each canonical entity once), shown only when the mean vector length is at least 0.05; name the nearest named place with distance and an 8-point compass direction. Population and visitor facts use only counted UN-193 countries with a known value.
- **Accept:** Antipodal pair (degenerate mean hidden), all points in one city, missing population values excluded from both numerator and world sum, a Christmas presence at 23.4°S vs 23.5°S; the KNN query uses its index (EXPLAIN in test) and runs once per evaluation.
- **Integration:** Extend TV-411's bounded projection/catalogue inputs with these reviewed facts; preserve source interval eligibility and private typed redaction. No second feed.
- **Verify:** `scripts/check.sh shared '*Marginalia*'`, `scripts/check.sh backend '*NearestNamedPlace*'`

### TV-411 - Serve one private scoped Marginalia projection
**PLANNED** · High · M · P2 · Depends: TV-383, TV-390 · Lanes: backend-marginalia/read, shared-domain/marginalia-read, backend-footprint/journey-facts, shared-domain/journey-facts, file/period-eligibility
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Contract:** [Pinned JourneyFacts and Marginalia](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces); TV-375 inclusive local-date range rule.
- **Touch:** one authenticated read-only application service, bounded ID-scoped catalogue value loader, shared typed summary DTO/client and fixtures; extend existing JourneyFacts assembly only as necessary to retain source intervals.
- **Spec:** One authenticated read under a read-only REPEATABLE READ transaction loads existing authoritative JourneyFacts/footprint once, evaluates MarginaliaEngine, returns ordered typed facts (id, variant, values, evidence, caveats, coverage/as-of/availability) with no raw history. Preserve engine editorial order, existing locale/unit settings, unique reviewed manifest IDs (current 47+13 facts, no silent truncation), 1–3 evidence links per fact; no unbounded text or raw coordinates. Resolve catalogue inputs by touched canonical IDs, not name/geography guesses. Lifetime and inclusive date range share one pure eligibility policy: include whole recorded intervals only, undated/ambiguous excluded from dated ranges; retain actual global landing classification (never recalculate on truncated history). Presence.localDate alone is insufficient: scope original sources by ID and authoritative interval/precision; both flight endpoints must lie inside range (including date-line crossings), a stop belongs to an eligible whole trip, visits require the full recorded precision interval. Reuse existing date precision policy; never invent missing bounds. TV-384 extends the same service with its reviewed place-fact inputs, not a second endpoint. Private account-scoped response; only authorized typed evidence IDs/summary values; no public endpoint, raw travel history, persistence or scoring changes. Any client cache is account+scope isolated and uses existing invalidation/erasure. Consumers TV-374/385/389 apply existing typed redaction before share, omitting facts that cannot be safely rendered.
- **Accept:** Distinct accounts, auth/IDOR, lifetime vs year/cross-year range, MONTH visit split, undated, corrected/deleted evidence, onward flight outside range, actual diversion, missing catalogue inputs and unavailable vs empty; preserve evidence/units/locale, stable bounded output and O(U) + indexed touched reads. Test no raw journey records, unrelated identifiers, private coordinates or per-fact queries; evidence IDs are opaque and authorized. TV-375/389 reuse the same period eligibility semantics; no UI dependency on another consumer.
- **Verify:** scripts/check.sh shared '*Marginalia*' && scripts/check.sh backend '*Marginalia*'; independent HIGH contract/privacy/query review. UI TV-374/385/389.

### TV-385 - Show Marginalia beside your records and share any of them
**PLANNED** · Med · M · P2 · Depends: TV-383, TV-270, TV-411 · Lanes: compose-ui/records, file/record-book, file/wrapped-deck
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Source:** NH-20/21/24 · [Manifest](../../backend/src/main/resources/catalogue/marginalia.json)
- **Touch:** records screen (`records.*`), new `records/MarginaliaShelf.kt`, `wrapped/WrappedLayout` (one new single-fact card), seven locales; TV-411 summary client.
- **Catalogue copy:** Reuse resolved catalogue text with its attribution. Never translate a rendered personal note or share payload. Use authored text where attribution cannot travel.
- **Spec:** Rename the screen "Records & Marginalia" / "Rekordy i Na marginesie". Below the existing records, list every shown fact as a margin note: large number or phrase first, sentence below, an evidence link. Each note has "Share" that renders one 4:5 or 9:16 card through the existing Wrapped renderer: the fact in large type, a small Worldmark-style corner mark, no dates or IDs unless the user keeps them (existing privacy toggles).
- **Accept:** Empty state when no fact qualifies; long German strings at 200% font; share preview equals export; no network call to share.
- **Execution:** Consume TV-411's private typed fact projection; no local recomputation or raw-history fetch. Use `MarginaliaFormatter` and its caveats, typed value hierarchy (no extracting numbers from sentences); missing template/input hides fact. Redact typed inputs before rendering share; omit facts whose identity/date/location cannot be safely suppressed. Existing Records/Worldmark/Wrapped components only; HIGH actual-output and privacy review.
- **UI reference:** Place a lazy margin-note shelf after Records; value/phrase is the hero, one concise sentence, quiet evidence link and Share action. Keep the existing app's card geometry, spacing, text styles and restrained collector mark. Share uses one redacted 4:5/9:16 layout with clear focal value, safe-zone corner Worldmark, no clipping/overflow; text-only/no numeric value, empty and long translations have deliberate layouts. Review actual dark compact/wide shelf plus both export formats before merge.
- **Verify:** `scripts/check.sh composeApp '*Marginalia*'`, `scripts/check.sh composeApp '*Wrapped*'`, Achievements smoke

### TV-374 - Leave one margin note on Overview each day
**PLANNED** · Med · M · P2 · Depends: TV-335, TV-337, TV-340, TV-344, TV-347, TV-383, TV-396, TV-411 · Lanes: compose-ui/margin-note, file/dashboard-overview
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Parallelization:** TV-396 owns the card, provider contract and bounded selector. Wire real providers here; missing optional TV-384/388/373 sources remain absent until implemented, not fabricated.
- **Source:** NH-07/09/15/20/22, AW-01, LW-25/26, FS-09 · [Marginalia](../../backend/src/main/resources/catalogue/marginalia.json) · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost)
- **Touch:** real provider adapters under `overview/marginnote/`, existing feature APIs and MarginaliaEngine. Reuse TV-396 card and selector.
- **Catalogue copy:** Reuse resolved catalogue text with its attribution. Never translate a rendered personal note or share payload. Use authored text where attribution cannot travel.
- **Spec:** One card "Margin note" / "Na marginesie" below the atlas: one sentence in large type, its evidence line and one action into the owning screen. Candidates in order: On This Day if it matches today (TV-344); the conditional scenario headline for the soonest own PLANNED flight within 60 days (TV-337); then a pool rotated by local day-of-year over stable slots for flight Marginalia facts (TV-383) interleaved with Within Reach top set (TV-335), one airport-only country (TV-340), one pre-closure historic airport (TV-347); skip unavailable slots within the existing attempt cap, without eager reads; TV-406 adds the remaining producers (TV-384, TV-388, TV-373). Try at most three candidates per load, each one bounded read; the first nonempty wins and stays fixed for that account and local date. "Not today" hides it until tomorrow; a section switch turns it off. No feed, counter, streak, notification or score.
- **Accept:** Pure selector tests for order, rotation, all-empty (card hidden), date change and account switch. Each note shows only what its producer returned; offline shows nothing rather than stale notes; overview budget unchanged when the card is off; all locales.
- **Read-model/selector:** Consume TV-411 once lazily per load; reuse TV-396 MarginNoteProvider/Selector and card. Fixed priority On This Day → eligible scenario; rotate stable manifest-ordered fact slots interleaved with Within Reach/airport-only/historic slots. Each slot is eligible for at most one attempt per load; after three empty attempts hide the card, even if an untried slot might contain a fact. Memoize the single bounded Marginalia response across its slots; persist stable account/day candidate identity, not text, and revalidate on correction, day rollover, account/offline changes. TV-406 extends same slots and scenario response. Test actual max three bounded reads, zero when disabled/dismissed/offline; no demo/synthetic personal notes.
- **UI reference:** Existing MarginNoteCard under atlas; title subdued, fact prominent, evidence secondary, one action plus Not today. Wrap actions and long localized facts on narrow/200% text, no empty skeleton/card flash, no stale note; MED+ actual-output review.
- **Verify:** `scripts/check.sh composeApp '*MarginNote*'`, Overview smoke

### TV-387 - Redraw your Mappa Mundi for any year and share it
**PLANNED** · Med · M · P2 · Depends: TV-386, TV-270 · Lanes: compose-ui/mappa-mundi, compose-ui/wrapped, file/wrapped-deck
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Source:** NH-17/19/24 · [Voice](../product/NEXT_HORIZON_VOICE.md#tripventory-lexicon)
- **Touch:** `MappaMundiLayout`, `MappaMundiScreen` (period chips), `wrapped/WrappedLayout` (Mappa Mundi card), seven locales.
- **Spec:** Add All time and each known year period chips; switching animates circles between layouts in 600 ms. Then & Now pairs two chosen years side by side. Share exports the current view as a 4:5 or 9:16 card through the existing renderer with the period title (2026, redrawn) and, unless Numbers only is on, the measure legend. TV-399 adds cross-feature reveal, journey and Almanac integration.
- **Accept:** A year with one country; a year whose countries were all known before; circles still sized by that year's measure; export equals preview; no coordinates, dates or IDs in the filename.
- **Verify:** `scripts/check.sh shared '*MappaMundi*'`, `scripts/check.sh composeApp '*MappaMundi*'`, `scripts/check.sh composeApp '*Reveal*'`, Mappa Mundi smoke

### TV-388 - Brief every planned flight before you board
**PLANNED** · Med · M · P1 · Depends: TV-338 · Lanes: backend-aviation/potential, compose-ui/flights/detail, file/flight-detail
- **Run:** ui · Why: the existing Briefing card still needs actual flight-detail visual verification and precise unknown-state fixtures.
- **Source:** NH-08/09 · [Curiosities](../product/curiosities.json) · [Marginalia](../../backend/src/main/resources/catalogue/marginalia.json)
- **Touch:** `FlightPotentialService` (add briefing fields), `FlightPotentialCard` (rename Briefing / Odprawa), seven locales.
- **Catalogue copy:** Reuse cached public airport or curiosity descriptions. Build the actual briefing, times and personal hints locally without sending flight details.
- **Spec:** Extend the planned-flight card into a Briefing with, in order: great-circle distance and its share of Earth's circumference; scheduled duration; clock change ("You land 7 hours ahead"); equator or date-line crossing; destination airport rarity, annual passengers when under 1,000,000, and its special approach if any; first time on this aircraft type or in this country/airport; TV-398 adds conditional Curiosities independently. Nothing is awarded before completion.
- **Accept:** A planned A380, Lukla, and equator-crossing fixtures; DATE_ONLY plan shows no clock change; scenario never writes; cancelled plans show no briefing; offline shows the last loaded briefing with a timestamp.
- **Handoff:** Existing planned-flight potential response carries both scenario and Briefing fields for the same eligible flight. TV-406 reads once and uses Briefing only as fallback; preserve explicit unknown/conditional provenance and no extra call.
- **Verify:** `scripts/check.sh backend '*FlightPotential*'`, `scripts/check.sh composeApp '*FlightPotential*'`, Flights smoke

### TV-389 - Turn Wrapped into Almanac, Chapter and Chronicle with their own titles
**PLANNED** · Med · M · P2 · Depends: TV-375, TV-383, TV-363, TV-411 · Lanes: compose-ui/wrapped, shared-domain/wrapped, file/wrapped-deck
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Source:** NH-19/24, LW-25..30 · [Titles](../../backend/src/main/resources/catalogue/marginalia.json) · [Voice](../product/NEXT_HORIZON_VOICE.md#tripventory-lexicon)
- **Touch:** `wrapped.*` strings in seven locales, `WrappedDeckBuilder` (keep < 48 KB; put titles in new `wrapped/AlmanacTitles.kt`), `WrappedStudioScreen`.
- **Spec:** Rename the user-facing feature: a year deck is the "Almanac" ("Almanach"), a TV-375 journey deck is a "Chapter" ("Rozdział") and the lifetime deck is the "Chronicle" ("Kronika"). The cover shows a generated title chosen by `marginalia.json` `almanacTitles` (first match) over that period's facts. Add two cards after the existing ones: "Margin notes" (the top three Marginalia facts of the period) and "Curiosities" (curiosities first unlocked in the period, as lit specimen tiles; hidden when none). Route names and stored data keep their technical IDs.
- **Accept:** Title selector fixtures for every title and the default; a period with no facts omits the margin card; old share links and stored settings keep working; all locales fit at 200% font.
- **Read-model reuse:** TV-411 returns facts for the selected TV-375 scope; never filter lifetime results after evaluation. Reuse approved title selector, typed redaction and Wrapped layout. Verify period-specific titles/top facts and no stale scope/account. HIGH visual/privacy review of actual cover and both new card types.
- **Verify:** `scripts/check.sh shared '*Wrapped*'`, `scripts/check.sh composeApp '*Wrapped*'`, Wrapped smoke

### TV-350 - Compare two known-year atlases on Overview
**PLANNED** · Med · S · P2 · Depends: TV-278, TV-325 · Lanes: backend-footprint/overview, compose-ui/overview, file/dashboard-overview, file/overview-stats-service, file/user-footprint-repository
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional comparison/preview work beyond R0; implement when higher-priority eligible work is exhausted.
- **Source:** NH-17, LW-01/19 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#dates-and-historical-availability)
- **Touch:** `OverviewEraScrubber`, `OverviewStatsService` (`through`), `UserFootprintRepository`.
- **Spec:** "Then & Now" / "Kiedyś i dziś": keep the cumulative scrubber and offer a second year on demand (`compareThrough`). Evaluate both cutoffs under the same lens/edition from one fact load; a fact counts by a cutoff only when its whole interval ends by Dec 31 of that year, a range crossing it is indeterminate, undated is separate. Show signed gained/lost country IDs and each country's earliest recorded year. No historical rarity/TP from present-day tiers. Existing single-era callers and cache keys unchanged.
- **Accept:** Year-only fact counts at year end; crossing range indeterminate; equal counts with different IDs stay visible; correction/restore updates both; rapid selection changes never show a stale reply; existing era p95 holds.
- **Verify:** `scripts/check.sh backend '*Overview*'`, `scripts/check.sh composeApp '*Era*'`, `scripts/check.sh backend '*QueryBudget*'`

### TV-367 - Show what one road trip uniquely added to the atlas
**PLANNED** · Med · M · P2 · Depends: TV-325 · Lanes: backend-footprint/trip-contribution, compose-ui/trips, file/road-trip-detail, file/user-footprint-repository
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional comparison/preview work beyond R0; implement when higher-priority eligible work is exhausted.
- **Source:** PI-01, LW-23 · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces)
- **Touch:** `JdbcUserFootprintRepository.stops` (carry `road_trip_id`), road-trips controller, new `roadtrip/TripUniqueContributionCard.kt` (keep `RoadTripPanel` < 48 KB), `RoadTripDetailPage`.
- **Spec:** On a COMPLETED own trip's detail show "Only this trip" / "Tylko ta podróż": the countries and cities whose sole credit is this trip's own non-transit stops. Compute by evaluating the footprint with and without those stops (pinned scenario); no flight or visit is linked to a trip, so they always stay. Show each item with its stop; hide the card when nothing is unique. Read only: never deletes or models Trash.
- **Accept:** Two trips in one country, equal net count with different IDs, independent visit and flight keep credit, trip with no eligible stop. One trip per request; private, bounded, never persisted.
- **Verify:** `scripts/check.sh backend '*Footprint*'`, `scripts/check.sh composeApp '*RoadTrip*'`

### TV-369 - Preview a small selection of compatible planned flights together
**PLANNED** · High · M · P2 · Depends: TV-338 · Lanes: backend-aviation/potential, file/flight-extras-controller, compose-ui/flights
- **Run:** design · Why: Deliver premium visual and interaction design against the established contracts.
- **Priority note:** Optional comparison/preview work beyond R0; implement when higher-priority eligible work is exhausted.
- **Source:** NH-08c/09c · [Contract](../architecture/ROADMAP_ARCHITECTURE.md#forecast-boundary)
- **Touch:** `FlightPotentialService`, `FlightExtrasController` (`POST /api/v1/flights/potential` {flightIds 1–8}), Flights list selection, `FlightPotentialCard`, `TimelineValidator`.
- **Spec:** Let the user select 1–8 own PLANNED legs in Flights and evaluate them once through TV-337's list form, returning the same DTO. Reject overlapping legs (`TimelineValidator` without a typed relation) or legs sharing a departure slot as alternatives; preserve unrelated actual evidence. No automatic grouping, itinerary builder or predicted score.
- **Accept:** Shared airport counts once; adding an onward leg can lose an earlier country; overlapping alternatives rejected. One leg equals TV-338's answer; duplicate IDs deduped; a stale or deleted leg invalidates the whole answer. No extra query per leg; zero writes.
- **Verify:** `scripts/check.sh backend '*FlightPotential*'`, `scripts/check.sh composeApp '*Flight*'`

### TV-381 - Add Curiosities for longitudes, antipodes and great journeys
**PLANNED** · Med · M · P2 · Depends: TV-380 · Lanes: shared-domain/curiosities
- **Run:** code · Why: implement the specified antipode buckets, longitude sums and sliding windows over JourneyFacts.
- **Owner priority:** Reactivated 2026-12-23 with TV-1188; all existing evidence and dependency gates remain.
- **Source:** NH-05/06 · [Manifest](../product/curiosities.json)
- **Touch:** `CuriosityKinds` (SPATIAL, SEQUENCE), `catalogue/curiosities.json`, seven locales.
- **Catalogue copy:** Reuse Google-cached public explanations by curiosity ID. Localize parameterized hints and evidence with reviewed templates. Never submit journey facts.
- **Spec:** Implement SPATIAL and SEQUENCE over `JourneyFacts`, activating the five TV-381 entries. Antipodes: bucket presence points into 10° cells and compare only neighbouring antipodal cells with the haversine distance. Around the World: walk completed flights in UTC order inside any 365-day window that starts and ends in one country, summing signed shortest longitude deltas. Grand Tour: sliding 30-day window over dated counted-country presence. Overland Odyssey: distinct countries of one completed road trip's stops.
- **Accept:** 360° vs 359°, eastward and westward, a window broken by a soft-deleted flight; antipode at 499/501 km; 10 vs 9 countries in 30 days; 20,000 points under 200 ms on the JVM test runner; no geo graph loaded.
- **Verify:** `scripts/check.sh shared '*Curiosit*'`
- **Owner extension (PR #866):** The Unbroken Loop, Another Way Home, Three Ways to Wander and Same Journey, Different Tracks: post-original-scope extensions, with explicit completed modes/association or timed evidence. See [Travel Pattern Trophies](../product/TRAVEL_PATTERN_TROPHIES.md). Do not publish a second award for an equivalent rule.

### TV-379 - Add Travel DNA labels that need place classification
**PLANNED** · Med · M · P2 · Depends: TV-382, TV-349 · Lanes: shared-domain/travel-dna, backend-places/dna-catalogue
- **Run:** code · Why: map categories under the existing classifier, M49 and UNKNOWN rules.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Source:** NH-13/14 · [Rules](../product/NEXT_HORIZON_TRAVEL_DNA.md)
- **Touch:** new `catalogue/travel-dna-classifiers.tsv` (`place_detail.category_code` → nature/heritage/mountain/volcano/waterfall/park/island/remote/polar), `catalogue/travel-dna.json`, `TravelDnaEvaluator`, seven locales.
- **Catalogue copy:** Cache translations of static public trait explanations by trait ID. Keep creative labels editorial. Never submit the assigned trait, scores or personal evidence.
- **Spec:** Ship the labels whose `ticket` is TV-379 through a reviewed category-to-classifier table; WORLD_WEAVER and REGION_COLLECTOR use TV-395's M49 subregions and TV-349 seals. Mode labels (OVERLAND, RAIL, SEA, MULTIMODE) and WIDE_BODY stay UNKNOWN until transport-mode or aircraft body-class data exists; record that in the status file.
- **Accept:** Every category code maps or is explicitly unclassified; coverage below the manifest minimum yields UNKNOWN; multi-part places count once.
- **Verify:** `scripts/check.sh shared '*Dna*'`, `scripts/check.sh backend '*Catalog*'`

## Regional Voices and collection-local presence (TV-600–699)

Owner-approved evidence contract: [Regional Voices](../product/NEXT_HORIZON_REGIONAL_VOICES.md). Independent epic; no administrative-region entities or new scoring. The pure shared evaluator and policy tests are provided by TV-348; the following tickets deliver actual catalogue, integration and UI. TV-600 catalogue review and TV-601 projection implementation can proceed in parallel using the approved contract and fixtures. TV-602 integrates both; TV-603 can curate independently; TV-604 publishes only after the verified pilot.

### TV-600 - Review and resolve the Catalan Quartet pilot catalogue
**PLANNED** · Med · M · P2 · Depends: TV-348, TV-234 · Lanes: backend-places/regional-catalogue
- **Run:** source-research · Why: Verify named facts, rights and evidence from reliable sources; do not activate unapproved integrations.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Parallelization:** Resolve catalogue and criteria independently of country-seal publication; TV-602 integrates Explore.
- **Source:** [Regional Voices A.1](../product/NEXT_HORIZON_REGIONAL_VOICES.md#a1-approved-evidence-adapter-and-first-vertical-slice-2026-12-12)
- **Touch:** reviewed catalogue JSON/TSV, canonical ID resolver, seven locale resources, source/version and rights evidence.
- **Catalogue copy:** Stage any public collection description once in EN, optionally PL. Leave Google cache generation to publication. Keep source research and eligibility decisions internal.
- **Spec:** Resolve four fixed criteria (Catalonia, Andorra, Valencian Community, Balearic Islands) into typed existing airport, visible city, attraction and independently evidenced ISO alternatives. Audit real airport coordinates/dated identity, administrative or explicit language-area boundary, existing place IDs and exact scope. Use static reviewed membership, no fake regions, unreviewed aliases or full catalogue scan per user. Reject ambiguous/missing IDs, unsupported target types, multi-region ambiguity, empty criteria, duplicate criteria/collections; never reduce the denominator silently. Withhold pilot until all four are verified.
- **Lookup:** `RegionalPresenceEvaluatorTest.kt` for existing STAY/TRANSIT and canonical-target semantics; extend the catalogue sync fixture, not the evaluator. Use the linked A.1 criterion table as the fixture seed, not proof.
- **Execution:** This is the four-slot pilot only: Catalonia, Andorra, Valencian Community, Balearic Islands. Pin exact existing IDs, typed alternatives, and the catalogue edition; for each retained alternative record boundary/site evidence, its dated source and rights, and the seven labels. Document unresolved or disputed alternatives as withheld. If a criterion cannot be verified, keep the 4-slot denominator and report the pilot blocked. No runtime promotion, new geography, scoring, or TV-602 UI.
- **Accept:** BCN/GRO inside Catalonia, LEU in Spain not Andorra, validated Valencian scope, Palma/IBZ only their island-region slot. In the same fixtures prove TRANSIT and airport ground-only do not qualify; an eligible airport stay does not imply a city visit. Reject ambiguous/unsupported targets, duplicate IDs and missing source/locale entries; leave the pilot unpublished if any slot is unresolved. No marketing-city inference. All seven labels, reviewed sources and stable IDs; exact aliases reused.
- **Verify:** `scripts/check.sh backend '*Regional*'`, catalogue sync integration fixture.

### TV-601 - Project regional presence from existing confirmed travel facts
**PLANNED** · High · M · P2 · Depends: TV-327, TV-371 · Lanes: backend-footprint/regional, backend-places/regional-read, file/user-footprint-repository
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Parallelization:** Develop against TV-348 evaluator and synthetic fixed-criterion edition; TV-602 requires TV-600 reviewed catalogue before publication.
- **Touch:** shared `RegionalPresenceEvaluator`, `UserFootprintService` / existing repository, fixed ISO projection, bounded authenticated collection/member read model.
- **Spec:** Reuse the same eligible facts and FootprintPolicy result once per user/read. Feed STAY actual landing IDs and Because provenance, confirmed non-transit road-trip city stops, eligible visible city/attraction visits and independently resolved whole-territory evidence. Check actual landed/diverted destination and completed-only repository filters. No second classifier, no use of generic visitedEntityIds for airports, no parent-only evidence for subregions. Preserve existing city/country propagation and privacy. Group alternatives OR, criteria AND; return immutable edition, k/N, state, missing criterion and bounded evidence links. Do not write region visits or trophy grants. Unknown catalogue state is unavailable. Recompute on threshold, corrections, onward imports, deletion/restore. Reuse shared read/cache/mutation invalidation; index only touched targets.
- **Accept:** STAY BCN/GRO counts Catalonia but not city; same-day transit, takeoff-only, ground-only, planned/unconfirmed/cancelled/deleted flight or stop, Spain-only and Madrid do not. Override COUNT/TRANSIT and threshold change, actual diversion, road trip and attraction, multiple evidence dedup, alternative retained on correction, restored facts, independent Andorra slot, no cross-user evidence. Verify fixed denominator across lenses; no new GeoEntity/visit/TP. Test O(U + M) indexed projection, no full graph or query per criterion.
- **Verify:** `scripts/check.sh shared '*RegionalPresence*'`, `scripts/check.sh backend '*Regional*'`, PostGIS repository/authorization integration.

### TV-602 - Publish Regional Voices pilot in Explore
**PLANNED** · Med · M · P2 · Depends: TV-601, TV-336, TV-349, TV-600 · Lanes: compose-ui/explore, file/world-set-card, file/collectible-emblems
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Parallelization:** Only publish the reviewed pilot after TV-600 and TV-601. Country seal UI integration remains required.
- **Touch:** existing Explore/WorldSet presentation, regional progress DTO, detail/evidence/missing pieces, seven locales, CollectibleEmblems.
- **Catalogue copy:** Use the Google cache for reviewed Regional Voices descriptions. Keep language names, boundaries and eligibility wording editorial.
- **Spec:** Show Catalan Quartet as a visual-only collection in Regional Voices, beside Language Worlds. Reuse adaptive grid and detail with four named criteria, collected/unvisited/unavailable state, existing place/flight/trip evidence links and exact scope. Explain airport STAY qualifies region criterion, not city visit. No new nav stack, region counter, TP, leaderboard or award key. Reuse read cache and update on existing fact corrections. Hide unpublished editions.
- **Accept:** historical import auto-populates, BCN stay shows correct flight evidence but Barcelona city remains unvisited, transit/unknown clearly distinguished, 0/partial/full/unavailable and correction/restore, seven locales/200% font, no extra mandatory user entry, privacy-respecting preview.
- **Verify:** `scripts/check.sh composeApp '*Regional*'`, Explore E2E smoke.

### TV-603 - Curate and expand regional language collections
**PLANNED** · Med · M · P2 · Depends: TV-600 · ReleaseRequires: TV-602 · Lanes: backend-places/regional-catalogue
- **Run:** source-research · Why: stage named Regional Voices candidates against existing IDs and rights criteria, withholding ambiguous cases.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Parallelization:** Curate further editions independently of pilot UI. Do not publish expanded editions until pilot passes TV-602 and its regressions.
- **Touch:** reviewed regional catalogue, evidence mapping, seven locale labels, emblems.
- **Catalogue copy:** Stage any public collection description once in EN, optionally PL. Leave Google cache generation to publication. Keep source research and eligibility decisions internal.
- **Spec:** Review Celtic Six, Cantonese Arc, French Footsteps, Tamil Triangle and Caribbean language regions first, then remaining 26 candidate concepts in the Regional Voices spec. Resolve existing IDs and boundaries/rights, use STAY only when physical presence suffices, not landmark/summit criteria. Stage reviewed editions only, with no production publication. Split into bounded PRs and withhold ambiguous or unsafe criteria; TV-604 owns publication after the pilot. No duplicate awards, automatic new points, or regional entities.
- **Accept:** Toronto vs Québec, Rome vs South Tyrol, Hong Kong vs Guangdong, Saba vs Bonaire, New Delhi vs Tamil Nadu; explicit status distinctions and source dates; no silent denominator changes; all staged fixtures pass; TV-604 runs the pilot integration regressions.
- **Handoff:** Record a machine-readable allowlist of reviewed edition IDs, source versions, fixed criterion IDs/denominators and explicit withheld entries with the existing catalogue, reviewed seven-locale labels/emblem assets and representative pilot-compatible visual references; TV-604 consumes it without recuration or new design.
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
**PLANNED** · Med · S · P0 · Depends: TV-325, TV-327 · Lanes: shared-domain/reveal-contract, file/flight-api-models
- **Touch:** new shared/api/ConfirmedChangeDto.kt, shared pure discovery diff and fixtures.
- **Spec:** Extract TV-331 pinned wire contract and deterministic diff over already resolved before/after inputs, stable keys, bounds and unavailable attribution. No transaction, scoring changes or mutations. TV-331 wires actual reads; TV-332 uses synthetic fixtures.
- **Accept:** FIRST_ITEM, zero/retry, 100 cap, deterministic stable keys, unknown attribution and serialization compatibility.
- **Execution:** Implement pinned wire DTOs and pure diff from same-edition resolved before/after inputs, not raw facts. Diff canonical new entity IDs, newly completed sets, each newly unlocked trophy-tier key. FIRST_ITEM only on zero→eligible transition (stable reserved refId FIRST_STAMP); do not duplicate the same logical award if producer identifies it as First Stamp trophy. Dedupe `kind:refId[:tier]`; priority FIRST_ITEM, completed sets, trophy tiers, new entities; stable canonical key order within kind. Exact distinct total before 100 cap. UNAVAILABLE/zero/retry must not fabricate discoveries; verify multi-tier, aliases, shuffled input, 100/101, unknown and serialization. HIGH independent contract review; TV-331 owns coherent attribution and TV-332 UI.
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
- **Run:** mech · Needs: render · Why: wires an existing Wrapped entry point.
- **Touch:** WorldRevealModal and flight-detail journey action.
- **Spec:** Extract TV-339's optional Wrap up this journey action. Only after an explicitly confirmed actual flight, open TV-375 with the actual local-date span; keep ordinary reveal navigation and never treat PLANNED as actual.
- **Accept:** Actual diversion, retry no duplicate award, date span and back navigation.
- **Verify:** scripts/check.sh composeApp '*Reveal*'

### TV-398 - Add conditional Curiosities to the flight Briefing
**PLANNED** · Med · S · P1 · Depends: TV-388, TV-363 · Lanes: backend-aviation/potential, compose-ui/flights, file/flight-detail
- **Run:** code · Why: extract conditional hints into the existing FlightPotentialCard with zero writes; pinned implementation, independent vision review of locked-hint and no-hint states on compact and wide screens before Ready.
- **Owner priority:** Reactivated 2026-12-23 with TV-1188; all existing evidence and dependency gates remain.
- **Touch:** FlightPotentialService, FlightPotentialCard, CuriosityEvaluator.
- **Catalogue copy:** Reuse cached public airport or curiosity descriptions. Build the actual briefing, times and personal hints locally without sending flight details.
- **Spec:** Extract TV-388's final Curiosities within reach group using the TV-337 scenario and actual eligible facts plus the one plan; show only hint for locked entries. No predicted award or write.
- **Accept:** Friday 13th, time-zone and transit variants, zero writes, no unsupported name, cancelled and stale cases.
- **Verify:** scripts/check.sh backend '*FlightPotential*' && scripts/check.sh composeApp '*FlightPotential*'

### TV-399 - Connect Mappa Mundi to reveal, journeys and Almanac
**PLANNED** · Med · S · P2 · Depends: TV-387, TV-333, TV-389 · Lanes: compose-ui/mappa-mundi, file/world-reveal, file/wrapped-deck
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Touch:** WorldRevealModal, MappaMundiScreen, WrappedLayout.
- **Spec:** Extract the cross-feature integrations from TV-387: after actual confirmed change bloom new country circles one by one (scale 0→1 with ring, 150 ms fade under reduced motion, cap 12 then +N); journey period from TV-375 and Almanac card The year, redrawn from same export.
- **Accept:** First discovery, multi-country cap, reduced motion, journey period, export equals preview, no private filename metadata.
- **Execution:** Reuse TV-387 geometry, TV-333 reveal lifecycle and TV-375 exact period scope. Animate only new confirmed country IDs, cap 12 then +N; no per-frame layout recomputation, stale/unknown/empty quiet, cancel on exit/account change. Same redacted export model as Almanac preview. HIGH actual-frame and privacy review.
- **UI reference:** Follow the existing Mappa Mundi artwork: keep layout/camera stable while new circles bloom in stable order, ring accent only on new circles, preserve readable labels and legend. Reduced motion 150 ms fade; never animate unrelated circles. Review first/mid/final and overflow frames, both preview/share formats; no private filename metadata.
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

### TV-412 - Polish the saved flight detail page
**PLANNED** · Med · S · P1 · Lanes: compose-ui/flights/detail, file/flight-detail
- **Run:** ui · Why: pinned flight-detail reference and responsive screenshot acceptance.
- **Touch:** Flight detail, scheduled/actual summary, flight-specific weather layout and existing flight E2E.
- **Spec:** Use the shipped FlightListItem and TripventoryTheme as the visual reference. Preserve airport rarity cards, navigation, map, all data and actions. Put the route and actual details in the primary column, country credit/time zones/aircraft/current weather in the supporting column; stack responsively, preserve readable labels and date-only precision. No API/domain changes or new design tokens.
- **Accept:** Phone/wide, dark-only UI, long translations and increased text scale, loading/unavailable country credit, reachable editing/share/calendar/delete actions. V2 final screenshots and independent review.
- **Verify:** scripts/check.sh composeApp '*Flight*' and flight-detail web smoke.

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
**PLANNED** · Low · S · P2 · Depends: TV-602, TV-603 · Lanes: backend-places/regional-catalogue, compose-ui/explore, file/world-set-card, file/collectible-emblems
- **Run:** code-low · Why: Mechanical implementation within the pinned contract; retain independent acceptance review.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Touch:** regional catalogue publication gate, Explore fixtures, reviewed locale/emblem resources.
- **Catalogue copy:** Use the Google cache for reviewed Regional Voices descriptions. Keep language names, boundaries and eligibility wording editorial.
- **Spec:** Publish only reviewed TV-603 editions after TV-602 pilot passes. Verify canonical IDs, source versions, all seven labels, typed evidence, fixed denominators and no region entities/TP. Withhold unresolved criteria and keep pilot regression suite.
- **Accept:** All TV-603 acceptance fixtures, pilot regressions, authorization, no duplicate awards, explicit unavailable/withheld status.
- **Execution:** Consume TV-603 reviewed edition IDs/versions/criteria allowlist and TV-602 pilot evidence. Validate exact staged IDs, evidence, labels/emblems, denominators, authorization and regressions; use established publication mechanism only; withhold mismatches. HIGH independent evidence/authorization review before publication; escalate missing publication contract.
- **UI reference:** Reuse TV-602 Regional Voices grid/detail and approved TV-603 emblems; no new visual system. Verify actual representative empty/partial/full/unavailable edition cards, readable region-vs-country evidence and stable responsive layout; HIGH visual review alongside publication evidence.
- **Verify:** scripts/check.sh backend '*Regional*' && scripts/check.sh composeApp '*Regional*'

### TV-405 - Attribute newly completed country seals to confirmed travel
**PLANNED** · Med · S · P1 · Depends: TV-349, TV-331 · Lanes: backend-achievements/scoring, backend-imports/confirmation, file/achievement-evaluator
- **Run:** code · Why: wire seal awards into the implemented TV-331 transition.
- **Tier:** Med, because it integrates canonical keys into an implemented transition and adds no rule.
- **Touch:** confirmed-change award keys, country-seal edition fixtures and attribution tests.
- **Spec:** Integrate TV-349 country_seals awards into TV-331 before/after discovery transition; use canonical stable keys and existing one-shot bonus, same edition, no materialized rewards or duplicate points. No fabricated first discovery; restore remains quiet.
- **Accept:** 4/5 to 5/5 actual eligible stay emits one key, transit does not, duplicate retry zero, correction/deletion revokes and restore quiet; shared country groups award independently without entity TP double-counting.
- **Verify:** scripts/check.sh backend '*Reveal*' && scripts/check.sh backend '*Achievement*'

### TV-406 - Complete the daily Margin Note provider collection
**PLANNED** · Low · S · P2 · Depends: TV-374, TV-384, TV-388, TV-373 · Lanes: compose-ui/margin-note
- **Run:** code-low · Why: Mechanical implementation within the pinned contract; retain independent acceptance review.
- **Priority note:** Optional engagement work beyond R0; implement when higher-priority eligible work is exhausted, refine with usage data when available.
- **Touch:** individual provider adapters and selector fixtures, no Overview shell change.
- **Catalogue copy:** Reuse resolved catalogue text with its attribution. Never translate a rendered personal note or share payload. Use authored text where attribution cannot travel.
- **Spec:** Add place Marginalia, actual planned-flight Briefing headline and seeded Logbook memory providers to TV-374. Keep the existing priority, three bounded reads, stable daily selection, offline hide and per-account privacy. Do not fetch hidden or unavailable providers.
- **Accept:** Every producer participates with the prescribed ordering and rotation; all-empty hidden, unknown excluded, no extra requests, switch/date/account behavior unchanged.
- **Execution:** Use TV-374's concrete selector contract and TV-388's existing planned-flight response: keep On This Day then scenario headline; only use the Briefing fallback for the same eligible own flight when the scenario is empty, from the same read. Add TV-384 qualified place-fact slots and one deterministic actual Logbook memory from a bounded existing page to TV-374's rotation; no synthetic facts or additional fetch. Test fixed order, stable candidate identity, stale/deleted evidence, account/day changes, offline and max three reads. Escalate missing adapter data/identity rather than fabricate.
- **UI reference:** Keep TV-396 MarginNoteCard's single editorial sentence/evidence/one action; use real long localized facts and ensure actions wrap at narrow/200% text. No new card style or second overview panel. MED+ review actual content and navigation.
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
**PLANNED** · Med · M · P0 · Depends: TV-501, TV-539 · Lanes: compose-ui/motion/desktop-qualification
- **Run:** ops · Needs: docker · Why: the remaining isolated benchmark needs a Docker daemon and the pinned image.
- **Resume merged claim:** `tv-540-desktop-ffmpeg-4k60-qualification` @ `f7a96092cb54502272e4e5907e968a86e9dc23d4`.
- **Resume:** Preserve [completed host measurements](https://github.com/mkordas/tripventory/blob/752cdf47a0d61f4d1bb277b19b19632f10d0ddb6/docs/implementation/status/TV-540.md). Run the remaining isolated Debian 30/60 s matrix, retain exact probe results and compare peak RSS per process. Do not mark complete from the Ubuntu sample alone.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** JVM test harness and documented Linux device benchmark.
- **Spec:** Benchmark streaming 4K/60 synthetic 30/60s 9:16 and 4:5; measure peak memory, disk, wall time, thermal limits where observable; isolate pinned FFmpeg/libx264 process, legal local test only. TV-514 implements adapter; TV-544 reviews rights.
- **Accept:** Probe exact dimensions/cadence/no audio, decoded colors/parity, cancellation, bounded memory, reproducible environment, no upload. No production or cross-OS claim.
- **Verify:** CHECK_RERUN=1 scripts/check.sh composeApp '*MotionDesktopQualification*' with the isolated image and both durations from the linked host report. Confirm the selected test count.

### TV-541 - Qualify initial mobile vector playback independently of video export
**PLANNED** · Med · M · P1 · Depends: TV-511, TV-527 · ReleaseRequires: TV-1189 · Lanes: compose-ui/motion/mobile-playback
- **Run:** ui · Why: fixed mobile playback behavior, native CI and visual acceptance; actual-device publication qualification is TV-1189.
- **Tier:** Med, because playback scope and exclusions are pinned; native CI covers implementation and TV-1189 preserves real-device evidence before mobile publication.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** Android/iOS common vector player and platform lifecycle tests.
- **Spec:** Show live vector scenes in app, responsive layout, adaptive display cadence, play/pause/scrub/replay, reduced motion and semantic transcript; no encoding, native MP4 APIs, video download or mobile export button in this ticket. TV-550–554 cover later personal Wrapped sharing. Verify foreground/background and account switching.
- **Accept:** Android and iOS playback with representative v1/v2 scenes, no MP4 fetch, no codec dependency, correct seek/timing and memory/lifecycle; independent of desktop release.
- **Verify:** scripts/check.sh composeApp '*Motion*'; Android emulator and iOS simulator smoke on the exact PR revision, registered visual evidence and a reproducible physical-device checklist for TV-1189. No local device required to claim; do not mark playback production-qualified here.

### TV-1189 - Qualify initial vector playback on physical mobile devices
**PLANNED** · Med · S · P1 · Depends: TV-541 · Lanes: tests/motion-mobile-device, docs/motion-mobile-qualification
- **Run:** ops · Needs: device · Why: the checklist and implementation are already prepared by TV-541; physical-device evidence is the purpose of this qualification.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md) and [local Motion release gate](../architecture/MOTION_LOCAL_EXPORT.md#release-gate).
- **Spec:** Execute the TV-541 checklist on a real Android and a real iOS device at the intended release revision; record device/OS/build, v1/v2 playback, play/pause/scrub/replay, accessibility/reduced motion, foreground/background, account switch, cadence/memory and no MP4 dependency. Ask for access or an operator-assisted run only when actual device evidence cannot be obtained. Use sanitized evidence; no personal history or credentials.
- **Accept:** Both platforms pass and evidence is recorded; otherwise this ticket stays incomplete and the affected mobile playback release stays off. Independent of desktop export, mobile encoding and the first product release where Motion is excluded.
- **Verify:** Real device runs on the applicable release revision; no emulator result claimed as a physical run.

### TV-543 - Evaluate optional local browser encoding capability
**PLANNED** · Med · S · P2 · Depends: TV-539 · Lanes: compose-ui/motion/web-qualification
- **Run:** code · Needs: web-research · Why: Implement the bounded contract and verify named regression tests.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** browser synthetic capability probe and documentation.
- **Spec:** Evaluate WebCodecs support and local MP4 muxing within Kotlin/Wasm constraints, profile/permissions/device limits and distribution rights. No dependency adoption without approval, no remote fallback. TV-546 implements only if viable; browser preview remains usable.
- **Lookup:** `MotionOutputProfile.kt` and `MotionOutputProfileTest.kt` fix native size, rate and frame-count limits. Do not edit the profile or implement TV-546.
- **Execution:** Add one dev/test-only synthetic numbered-frame probe. For 2160×3840 and 2160×2700, request 60 fps, silent, using the exact TV-539 native profiles; agree the codec/config/container to test before running the probe; check at least 600 distinct frames and separately record whether the 3,600-frame ceiling is supported. Record browser/version/OS/device, codec/config/container, exact encoded and inspected frame count/cadence, peak memory or unavailable measurement, elapsed time, and cancellation results. A capability API alone is not encoding evidence; preserve the fallback preview when unsupported. Do not add a muxer dependency, output user data, upload frames, or treat a codec claim as rights approval.
- **Accept:** Named browser fixtures for explicit unsupported status, verified native profile with no dropped/duplicated frames or silent fallback, cancellation with resource cleanup/no partial pickup, and zero frame upload. A reproducible unsupported, inconclusive, or rights-blocked finding satisfies qualification reporting, but does not enable export. TV-546 remains separate.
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
**PLANNED** · Med · M · P2 · Depends: TV-543, TV-515, TV-547 · Lanes: compose-ui/motion/web-encoder
- **Run:** ui · Why: wire the TV-543 qualified local path to capability states, cancellation and unavailable handling.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** local browser adapter and capability-aware UI.
- **Spec:** Only if TV-543 proves supported licensed path; true 4K/60 local silent output, bounded memory, local download. Default off if unsupported; no cloud fallback and no impact on desktop release.
- **Accept:** Actual profile probe, no audio/upload, cancellation and browser eviction, honest unavailable reason.
- **Verify:** scripts/check.sh composeApp '*Motion*'; browser qualification

### TV-547 - Clear exact codec licence and distribution obligations
**EXTERNAL CONFIG REQUIRED** · High · S · P0 · Depends: TV-544 · Lanes: docs/motion-licensing
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** signed-off legal and distribution evidence.
- **Spec:** Under OD-47 qualify a free compliant encoder candidate; obtain actual exact build, patent/licence/distribution and packaging clearance, notices and source obligations. No second generic library vote for proven compliant zero-cost choice. Escalate fees or unclear rights; no purchase/redistribution until cleared.
- **Accept:** Exact reviewed build, rights and obligations satisfied and evidence recorded; unresolved means remain gated.
- **Verify:** Independent legal/licence evidence; owner approval for fees or unresolved rights.

### TV-548 - Activate reviewed owner-only MCP configuration
**EXTERNAL CONFIG REQUIRED** · High · S · P2 · Depends: TV-530, TV-523 · Lanes: ops/motion-mcp
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed transport/auth configuration and runbook.
- **Spec:** OD-48 conditionally authorizes owner-only MCP; verify compatible client/transport, delegated identity, least privilege, consent and revocation, actual owner configuration and positive security review. No repeat direction vote; no auto render/post or private history. Keep paste path independent.
- **Accept:** Real approved connection, deny other users, revoke access; default off until ready.
- **Verify:** Security review and configured conformance.

### TV-549 - Connect owner creator and Doctor to exact local export
**PLANNED** · Med · M · P1 · Depends: TV-533, TV-514, TV-515 · Lanes: compose-ui/motion/editor-export
- **Run:** code · Why: implement the pinned local renderer contract and deterministic failure paths.
- **Delivery:** [Earth delivery contract](../architecture/EARTH_PREVIEW.md) · P1 owner desktop only. Preserve existing approval gates and ordinary vector playback.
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
- **Spec:** Propose distinctive names and inclusive TP thresholds using existing entity/trophy weights and representative synthetic travel profiles; compare progression and attainable milestones, zero TP unranked, no production scoring or flag change. TV-410 calibrates the selected direction, TV-408 approves exact names/bands, TV-409 implements.
- **Accept:** Multiple coherent alternatives, overlap-free bands, no leaderboard or invented user distribution, exact threshold table and seven-locale naming plan.
- **Verify:** Proposal and deterministic boundary examples.

### TV-410 - Calibrate the chosen twenty-stage Atlas Odyssey on real TP data
**PLANNED** · High · M · P0 · Depends: TV-407 · Lanes: docs/rank-calibration, backend-achievements/rank
- **Run:** arch · Why: reproducible calibration on real TP data; TV-408 owns the subsequent owner decision.
- **Contract:** [OD-42](../architecture/OWNER_DECISIONS.md) and [rank proposal](../product/EXPLORER_RANK_PROPOSAL.md).
- **Touch:** Reviewed calibration dossier and reproducible non-runtime fixtures; proposed twenty-stage table in rank proposal (not approved until TV-408).
- **Spec:** Use real seeded canonical catalogue, existing resolver and trophy rules to model feasible histories, including non-flight travellers, early progression, bulk import and plausible top-rank witness. Preserve approved finale, calibrate all 19 promotion gaps, review seven locales, document fixture occupancy and uncertainty (not a user-population distribution); follow the complete calibration deliverable in the rank proposal. No private user data, new scoring or production flag.
- **Accept:** Reproducible TP calculations against actual catalogue version; no unattainable or fabricated top-rank witness; exact proposed names and inclusive thresholds with examples and locale review; owner-ready table for TV-408.
- **Verify:** Reproducible calibration command and rank/TP fixture checks.

### TV-408 - Approve exact Explorer Rank names and thresholds
**EXTERNAL CONFIG REQUIRED** · High · XS · P0 · Depends: TV-410 · Lanes: docs/rank-approval
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** OWNER_DECISIONS approval evidence.
- **Spec:** OD-42 selects twenty-stage Atlas Odyssey and endorsed finale. Owner approves exact calibrated names/bands and seven-locale table from TV-410, not provisional OD-14 or D bands. Keep flag false until TV-409.
- **Accept:** Explicit approval of final calibrated thresholds and names; no repeated edition vote.
- **Handoff:** Record approved core presentation scope and final emblem/visual direction alongside exact table; do not silently approve proposed Rank Atlas/share/reveal extensions. TV-409 implements only that scope.
- **Verify:** Owner approval.

### TV-409 - Enable approved Explorer Rank progression
**PLANNED** · Med · M · P1 · Depends: TV-408 · Lanes: shared-domain/rank, backend-achievements/rank, compose-ui/cabinet, file/achievement-service, file/achievements-screen
- **Run:** ui · Why: implement the TV-408-approved table only.
- **Tier:** Med, because TV-408 holds the owner decision; this ticket implements the approved table with generated boundary tests.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing rank policy, configuration, approved emblem resources, Achievements rank presentation and seven locales.
- **Spec:** Implement only approved bands, read-time TP, zero unranked, no leaderboard; enable after regression and seven-locale checks.
- **TP experience:** Carry the requested compact TP progress design through TV-408 scope approval. Reuse `TpBanner` with total, approved title, current-band meter and exact TP to the named next rank. Use (total − current minimum) / (next minimum − current minimum), clamp and never round an unfinished band to 100%. Introduce ordinary First Steps quietly. An exceptional first save may earn a higher title: show only the actual final title once, with no intermediate reveal or TP cap (see the ATH → JNX calibration fixture). Lead with the new title at promotion even at 0%. Show no next goal at the top. Keep TP visible without inventing a rank when disabled or unknown. Inline details explain entity/trophy totals and the latest verified change when available, with sources and known event dates distinct from entry time. For a distant rank, prefer a closer verified collection milestone alongside the gap. No new history store, score, screen or streak.
- **Accept:** Boundaries, dynamic revocation, no scoring change, privacy and flag rollback.
- **TP regression:** Use [first sessions](../product/EXPLORER_RANK_PROPOSAL.md#first-sessions-and-returning-travellers-tv-409-acceptance) with approved thresholds. Check first flight, return, within-band gain, exact promotion, next minimum minus one, top, correction and unavailable evidence. After a multi-rank import, show only the final state with no replay of TV-332 highlights or `newHighUnlocks` queue for that batch. Confirm unrelated unlocks survive. Verify screen-reader text includes title and remaining TP, reduced motion and 200% wrapping.
- **Execution:** Reuse `ExplorerRank.of`, `AchievementService`'s nullable code/flag and `UiTextAchievements.rankName`; exact TV-408-approved codes/names/minima only. Generate tests from the approved table: ascending unique minima/codes, m−1/m/m+1, negative/zero/max Int, unknown server code, flag off/on, undo and unchanged TP. Keep rank read-time, no new score or persistence. Implement only owner-approved core presentation scope; if broader Rank Atlas/progress/emblem scope has not been approved, record decision with TV-408 before expanding; no implicit approval. HIGH independent correctness/visual review before enablement.
- **UI reference:** Follow [Celestial Cartography and core acceptance](../product/EXPLORER_RANK_PROPOSAL.md): distinct silhouette family, consistent 96×96 geometry, simplified 24dp/48dp/ceremonial art, chapter accents independent of rarity; current/earned/future distinguishable without colour. Existing Achievements header; if approved, exact band progress/next gap and inline Rank Atlas, top/zero/unknown/flag-off deliberate. No fake rank, raw localization key, badge wall or new navigation. Review actual 20-emblem contact sheet and representative header/Atlas screenshots (where in approved scope), dark UI and 200% text.
- **Verify:** scripts/check.sh shared '*ExplorerRank*' && scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp '*Achievement*'; Achievements smoke and required visual evidence.

### TV-605 - Curate next Atlas Series editions
**PLANNED** · High · M · P2 · Depends: none · Lanes: docs/collections-605
- **Run:** source-research · Why: Verify named facts, rights and evidence from reliable sources; do not activate unapproved integrations.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** non-runtime reviewed physical collections including divided islands, archipelagos and enclaves proposal.
- **Catalogue copy:** Stage any public collection description once in EN, optionally PL. Leave Google cache generation to publication. Keep source research and eligibility decisions internal.
- **Spec:** Prepare every sensible physical Atlas Series under OD-43 (divided islands, archipelagos, enclaves and other defensible collections); exact canonical roster, sources and rights, criteria, evidence precision, distinct awards/overlap, proposed tier and TP under OD-05; no runtime scoring or publication. Batch reviewed editions for TV-608.
- **Accept:** Stable edition, unknown/ambiguous withheld, duplicate-award review, correction/restore, seven-locale labels; no fabricated facts.
- **Verify:** Reviewed manifest and rule fixtures.
- **Owner extension (PR #866):** Planet of Ecosystems, Climate Mosaic, River Chronicles, Beyond the Ridgeline, Earth Through Time, Architectural DNA, Masterworks Trail, Age of Civilizations and Rails of Wonder: staged candidate predicates and art; retain TV-608 approval and missing-data gates. See [Travel Pattern Trophies](../product/TRAVEL_PATTERN_TROPHIES.md). Do not publish a second award for an equivalent rule.

### TV-608 - Approve exact physical collections including divided islands, archipelagos and enclaves scoring and editions
**EXTERNAL CONFIG REQUIRED** · High · XS · P1 · Depends: TV-605 · Lanes: docs/collection-approval-605
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner decision ledger.
- **Spec:** Owner approves exact reviewed edition, trophy key, tier/TP and revocation/overlap policy. No blanket approval or runtime change.
- **Accept:** Explicit approval of named editions and scoring; unresolved remains gated.
- **Verify:** Owner approval.

### TV-611 - Publish approved physical collections including divided islands, archipelagos and enclaves trophies
**PLANNED** · Med · M · P2 · Depends: TV-608, TV-330 · Lanes: backend-achievements/scoring, backend-places/collection-605, compose-ui/explore, file/achievement-evaluator
- **Run:** ui · Why: publish approved physical editions through existing Explore and trophy rules.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed catalogue, achievement integration and Explore UI.
- **Catalogue copy:** Reuse the approved edition’s public description via the Google cache. Preserve reviewed trophy names and exact qualification rules. Never translate individual evidence.
- **Spec:** Implement only approved editions/rules; reuse canonical evidence, no double entity TP, no new region entities or synthetic visits; one-shot trophy with revocation and quiet restore.
- **Accept:** Exact denominator, duplicate/overlap, correction, restore, unknown, privacy, seven locales, no award for unsupported evidence.
- **Verify:** scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp '*Explore*'

### TV-606 - Propose Regional Voices completion trophy rules
**PLANNED** · Med · M · P1 · Depends: none · Lanes: docs/collections-606
- **Contract:** [OD-44 Regional Voices](../architecture/OWNER_DECISIONS.md#od-44) and [OD-05 trophy scale](../architecture/OWNER_DECISIONS.md#od-05).
- **Touch:** docs-only proposal; write only `docs/product/REGIONAL_VOICES_TROPHY_PROPOSAL.md` and ticket status; read `FootprintPolicy.kt`, `RegionalPresenceEvaluator.kt`, and `RegionalPresenceEvaluatorTest.kt`.
- **Lookup:** Only when a selected criterion needs a canonical candidate: `backend/src/main/resources/catalogue/iso-territories.json` for fixed ISO, `backend/src/main/resources/catalogue/sets/top-cities.tsv` for visible cities, `backend/src/main/resources/catalogue/standalone-sights.tsv` for standalone sights. Search exact IDs or slugs in the relevant file only; these lists do not prove eligibility or exhaust the catalogue. Withhold an unresolved example.
- **Catalogue copy:** Stage any public collection description once in EN, optionally PL. Leave Google cache generation to publication. Keep source research and eligibility decisions internal.
- **Spec:** Under OD-44 prepare exact fixed-criterion Regional Voices completion trophy rules, roster, canonical IDs, sources and rights, evidence precision, overlap/revocation, proposed tier and TP under OD-05. No individual regional TP or regional entities; no runtime scoring or publication. Approval TV-609.
- **Accept:** Stable edition, unknown/ambiguous withheld, duplicate-award review, correction/restore, seven-locale labels; no fabricated facts.
- **Implementation order:** 1. Read OD-44/OD-05 in `docs/architecture/OWNER_DECISIONS.md` and the criteria in `docs/product/NEXT_HORIZON_REGIONAL_VOICES.md`. Use `FootprintPolicy` / `RegionalPresenceEvaluator` and their existing tests as the evidence oracle. 2. Write one reviewable proposal in `docs/product/` with an edition header, fixed-criteria roster, withheld appendix and the rule fixtures below; lookup only the canonical IDs needed by the roster. 3. End with a TV-609 approval checklist of exact edition/key/tier/TP, unresolved evidence and any overlap disposition; leave approvals and publishing untouched.
- **Execution:** Publish a docs-only proposal for TV-609; start with the reviewed criteria and evidence model in [qualification](../product/NEXT_HORIZON_REGIONAL_VOICES.md#a-qualification-contract) and [pilot evidence](../product/NEXT_HORIZON_REGIONAL_VOICES.md#a1-approved-evidence-adapter-and-first-vertical-slice-2026-12-12), treating example locations as research leads, not approved members. For each proposal pin edition/trophy key, stable criterion IDs, localized title keys with seven labels, reviewed typed canonical alternatives, qualifying evidence and exclusions, source URL/date/boundary version/rights, rationale, and proposed OD-05 trophy tier and matching bonus TP. Use OR within a criterion and AND across the complete fixed roster. Qualify through existing FootprintPolicy/RegionalPresenceEvaluator evidence, never by marketing name, centroid, proximity or country alone for a subregion. Flag whole-territory fixed-ISO only where independently supported. Record overlap against existing seals and comparable criteria; an identical completion is a linked reference or withheld, not a second award. Keep unresolved membership in a withheld appendix with the denominator intact.
- **Regression fixtures:** Include table-driven examples: valid STAY vs TRANSIT/take-off/PLAN/ground-only, two qualifying alternatives for one criterion, ambiguous/missing canonical ID, duplicate completion, loss of last source and restore with no duplicate award. No code, flags, telemetry, region rows, synthetic visits, scoring rules or published awards; TV-609 approves exact roster/key/tier/TP and TV-612 owns publishing.
- **Verify:** Reviewed manifest and rule fixtures.

### TV-609 - Approve exact regional fixed criterion completion scoring and editions
**EXTERNAL CONFIG REQUIRED** · High · XS · P1 · Depends: TV-606 · Lanes: docs/collection-approval-606
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** owner decision ledger.
- **Spec:** Owner approves exact reviewed edition, trophy key, tier/TP and revocation/overlap policy. No blanket approval or runtime change.
- **Accept:** Explicit approval of named editions and scoring; unresolved remains gated.
- **Verify:** Owner approval.

### TV-612 - Publish approved regional fixed criterion completion trophies
**PLANNED** · Med · M · P2 · Depends: TV-609, TV-604 · Lanes: backend-achievements/scoring, backend-places/collection-606, compose-ui/explore, file/achievement-evaluator
- **Run:** ui · Why: apply approved regional criteria using existing Explore, revocation and restore rules.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed catalogue, achievement integration and Explore UI.
- **Catalogue copy:** Reuse the approved edition’s public description via the Google cache. Preserve reviewed trophy names and exact qualification rules. Never translate individual evidence.
- **Spec:** Implement only approved editions/rules; reuse canonical evidence, no double entity TP, no new region entities or synthetic visits; one-shot trophy with revocation and quiet restore.
- **Accept:** Exact denominator, duplicate/overlap, correction, restore, unknown, privacy, seven locales, no award for unsupported evidence.
- **Verify:** scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp '*Explore*'

### TV-607 - Curate sourced historical place and experience editions
**PLANNED** · High · M · P2 · Depends: none · Lanes: docs/collections-607
- **Run:** source-research · Why: Verify named facts, rights and evidence from reliable sources; do not activate unapproved integrations.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** non-runtime reviewed historical intervals and separately confirmed experiences proposal.
- **Catalogue copy:** Stage any public collection description once in EN, optionally PL. Leave Google cache generation to publication. Keep source research and eligibility decisions internal.
- **Spec:** Under OD-45 prepare exact historical validity intervals and separately confirmed experiences, canonical IDs, sources/rights, date precision, distinct award and duplicate/overlap policy, proposed tier and TP under OD-05. No inferred historical experience or runtime scoring. Approval TV-610.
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
**PLANNED** · Med · M · P2 · Depends: TV-610, TV-330 · Lanes: backend-achievements/scoring, backend-places/collection-607, compose-ui/explore, file/achievement-evaluator
- **Run:** ui · Why: apply approved historical intervals through existing Explore and evidence rules.
- **Priority note:** Optional collection work beyond R0; implement when higher-priority eligible work is exhausted. Existing approval and publication gates still apply.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** reviewed catalogue, achievement integration and Explore UI.
- **Catalogue copy:** Reuse the approved edition’s public description via the Google cache. Preserve reviewed trophy names and exact qualification rules. Never translate individual evidence.
- **Spec:** Implement only approved editions/rules; reuse canonical evidence, no double entity TP, no new region entities or synthetic visits; one-shot trophy with revocation and quiet restore.
- **Accept:** Exact denominator, duplicate/overlap, correction, restore, unknown, privacy, seven locales, no award for unsupported evidence.
- **Verify:** scripts/check.sh backend '*Achievement*' && scripts/check.sh composeApp '*Explore*'


## Owner-approved import, privacy and operational expansion (TV-700–720)

### TV-700 - Stage bulk country history without invented dates
**PLANNED** · High · M · P0 · Depends: TV-263 · Lanes: backend-imports/country-history, shared-domain/country-history
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** canonical territory disambiguation and Tier C proposal fixtures.
- **Execution:** Before reading source run `python3 scripts/import-review-packet.py TV-700` once. The opt-in packet gives pinned REVIEW_RISK and READ_RANGE; start with the listed seams; expand to relevant callers, contracts and tests when evidence is missing, following AGENTS.md. If an anchor moved, resolve the named declaration first. Keep independent review after implementation.
- **Spec:** Accept bounded country list with optional supported visit precision/unknown, lens-aware disambiguation, no city/airport/flight/date fabrication, dedup and explicit confirm per selected proposal. Respect country manual marking opt-in. TV-701 UI.
- **Accept:** Ambiguous Congo/territories, unknown vs exact precision, duplicate, privacy, edit/dismiss, no writes before confirmation.
- **Verify:** scripts/check.sh backend '*Proposal*'

### TV-701 - Review and confirm bulk country memories in onboarding
**PLANNED** · Med · M · P1 · Depends: TV-700 · Lanes: compose-ui/imports/country-history
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing Discovery Inbox/Quick Capture and locales.
- **Execution:** Before reading source run `python3 scripts/import-review-packet.py TV-701` once. The opt-in packet gives pinned REVIEW_RISK and READ_RANGE; start with the listed seams; expand to relevant callers, contracts and tests when evidence is missing, following AGENTS.md. If an anchor moved, resolve the named declaration first. Keep independent review after implementation.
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
**PLANNED** · High · M · P2 · Depends: TV-702, TV-263 · Lanes: backend-imports/gmail-sync
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; fake-backed development and independent security assessment permitted. Restricted live Gmail scopes require owner authorization and the existing publication gate.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** provider-neutral sync port, cursor and fixtures.
- **Spec:** Incremental cursor, bounded candidate retrieval, idempotency, cancellation/rebooking reconciliation, revocation and backoff. Fake messages only; stage proposals, no raw persistence or external AI transfer. TV-705 UI.
- **Accept:** Replay, expired cursor, revocation, account isolation, delete, no auto-completion, no unrelated mail.
- **Verify:** scripts/check.sh backend '*Mailbox*'

### TV-704 - Implement Gmail OAuth connector behind disabled flag
**PLANNED** · High · M · P2 · Depends: TV-702 · Lanes: backend-imports/gmail-auth
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; fake-backed development and independent security assessment permitted. Restricted live Gmail scopes require owner authorization and the existing publication gate.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** OAuth callback/token vault and fake provider tests.
- **Spec:** Read-only approved-design scope, CSRF/PKCE where applicable, encrypted token storage, disconnect/revoke, no logs/secrets; mock provider only until TV-706 actual approvals. TV-705 controls.
- **Accept:** Scope escalation denied, token expiry, revocation, no unrelated mail or live access in CI.
- **Verify:** scripts/check.sh backend '*Mailbox*'

### TV-705 - Review synchronized bookings and account connection controls
**PLANNED** · High · M · P2 · Depends: TV-703, TV-704 · Lanes: compose-ui/imports/gmail, compose-ui/settings/gmail
- **Run:** secure · Needs: vision, render · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; fake-backed development and independent security assessment permitted. Restricted live Gmail scopes require owner authorization and the existing publication gate.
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
- **Spec:** Record source/version evidence, unresolved rights, platform candidates, bounded processing and privacy contracts in [Boarding-pass dossier](status/TV-707.md). No purchase or raw boarding pass storage. Gate A tickets TV-724–728 precede real integration; separate gate B tickets TV-711, TV-734–736 govern publication.
- **Accept:** Explicit unresolved rights, independent per-path gates, synthetic failure cases, no real PII, platform permissions.
- **Verify:** Reviewed dossier.

### TV-708 - Define shared boarding-pass parsing and local capture contracts
**PLANNED** · High · L · P2 · Depends: TV-707 · Lanes: shared-domain/bcbp, compose-ui/imports/ocr
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Execution:** Pin the shared proposal/parser boundary first, then implement the local capture boundary against it. Preserve both acceptance suites and the 500 net LOC maximum; if the full scope cannot fit, split before claim rather than omit criteria. TV-710 exercises both boundaries; real decoder, adapter rights/permissions and publication gates stay independent.

**Shared proposal/parser contracts**
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** shared typed results, limits and synthetic test contracts.
- **Spec:** Implement typed proposals, bounded errors and date/passenger uncertainty contracts. Invented grammar is test-only; real mapping belongs exclusively to TV-729. TV-710 exercises contracts.
- **Accept:** Bounded/fuzz tests, atomic multileg rejection contract, unknown dates, no fabricated values or raw logging; no production fake parser.
- **Verify:** scripts/check.sh shared '*BoardingPass*'

**Local capture contracts**
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** platform-neutral adapter contracts and synthetic fixtures.
- **Spec:** Implement session isolation, resource budgets, cancellation, provenance and disabled production adapters; test-only fakes. Real platform adapters belong to TV-730–733. TV-710 exercises contracts.
- **Accept:** Timeout/account-switch races, native-resource lifetime, cumulative buffers, fail-closed paths, no production fake scanner or raw logging.
- **Verify:** scripts/check.sh composeApp '*BoardingPass*'

### TV-710 - Review and confirm scanned boarding-pass proposals
**PLANNED** · High · M · P2 · Depends: TV-708, TV-263 · Lanes: compose-ui/imports/boarding-pass
- **Run:** secure · Needs: vision, render · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** existing proposal review and permission UI.
- **Spec:** Build accessible, localized, editable Tier C review with pass-region provenance, explicit passenger confirmation and year resolution. Exercise fake adapters only in tests; production stays unavailable until a real path and its gate B are cleared. Keep sanitized in-memory review separate from raw capture.
- **Accept:** No implicit completed flight, no cross-pass enrichment, dates/duplicates/conflicts, retained safe edits across backgrounding, account/logout invalidation, no production fake, seven locales.
- **Verify:** scripts/check.sh composeApp '*Import*'

### TV-711 - Clear Android boarding-pass barcode production release
**EXTERNAL CONFIG REQUIRED** · High · S · P1 · Depends: TV-710, TV-729, TV-730 · Lanes: ops/boarding-pass/android-barcode
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** Android barcode release evidence and flag.
- **Spec:** Gate B for Android barcode only; verify real parser, ZXing adapter, release artifacts, device/privacy/egress evidence and OD-49 conditions. Do not enable Android OCR or iOS paths.
- **Accept:** Positive Gate A and B evidence, benchmark and actual-device regression pass, rollback/default off; no other path enabled.
- **Verify:** External approval evidence and device results.

### TV-712 - Implement private notes and future-self capsules lifecycle
**PLANNED** · High · M · P2 · Depends: TV-272 · Lanes: backend-private-memories, shared-domain/private-memories
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional private-memory work beyond R0; implement when higher-priority eligible work is exhausted; preserve privacy and erasure guarantees.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** new private note/capsule API, storage and archive/erasure.
- **Spec:** Owner-only private notes/list entries, optional supported date precision and future unlock date, no scoring, public sharing or automatic notifications. Explicit deletion, archive, synchronous server erasure, offline/account isolation. TV-713 UI.
- **Accept:** Cross-account, lock until date, timezone, archive, delete/erase, unknown date, no raw logs.
- **Verify:** scripts/check.sh backend '*Memor*' && scripts/check.sh backend '*Account*'

### TV-713 - Add private memory and capsule controls
**PLANNED** · Med · M · P2 · Depends: TV-712 · Lanes: compose-ui/logbook/memories
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional private-memory work beyond R0; implement when higher-priority eligible work is exhausted; preserve privacy and erasure guarantees.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** existing Logbook and private entry forms.
- **Spec:** Create/edit/delete private notes/lists/capsules, step-only dates, clear private labels, unlock date and no notification assumption, archive visibility.
- **Accept:** Empty/offline/error, date precision, deletion, account switch, accessible seven locales.
- **Verify:** scripts/check.sh composeApp '*Logbook*'

### TV-714 - Prepare cost-free GCP deployment infrastructure
**PLANNED** · Med · M · P0 · Depends: TV-262, TV-272, TV-273 · Lanes: ops/gcp-iac
- **Run:** ops · Why: static IaC and a reproducible cost dossier; nothing is provisioned.
- **Tier:** Med, because nothing is provisioned and no credential is needed; the owner applies it in TV-275.
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** deploy/gcp, template variables and dry-run checks.
- **Spec:** Prepare Cloud Run + Cloud SQL PostGIS IaC, least-privilege IAM, secret references, backup and rollback, budgets as parameters and full monthly cost estimate including fixed/variable costs and scale scenarios under OP-06, no actual provisioning or paid resources. No motion render worker. TV-275 cutover.
- **Accept:** Static validate/plan without cloud spend, no credentials committed, encrypted backup plan, reproducible config and dated reproducible development/production cost dossier for 1k/10k/100k MAU (fixed/variable, region, assumptions, currency, storage, network, backups, logs, signing, providers, free-tier limits and uncertainty). EUR 0 remains the current approved budget.
- **Verify:** IaC validate and local checks; reproduce the estimate from documented inputs and check all cost categories/scenarios; no cloud provisioning.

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
**PLANNED** · Med · M · P1 · Depends: TV-716 · Lanes: backend-telemetry, compose-ui/telemetry
- **Run:** secure-pinned · Needs: vision, render · Why: normative anonymous-funnel contract, adversarial checks and remaining Settings privacy visual evidence.
- **Tier:** Med, because [ANONYMOUS_FUNNELS](../architecture/ANONYMOUS_FUNNELS.md) (TV-716) is the normative contract: the closed 14-event allowlist, counters, suppression and retention.
- **Contract:** [Anonymous funnels](../architecture/ANONYMOUS_FUNNELS.md) (normative, TV-716) · [Owner decisions](../architecture/OWNER_DECISIONS.md).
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
- **Spec:** OP-04: development only on a verified free/trial plan within its terms. Prepare exact production commercial tier, costs, permitted use/cache/distribution, attribution, quota and configuration for explicit owner approval. Do not purchase or activate production automatically; TV-275 cutover gate.
- **Accept:** Explicit plan/budget/rights approval, verified credentials and disabled fallback.
- **Verify:** External approval evidence.


### TV-721 - Add opt-in historical Gmail discovery and coverage controls
**PLANNED** · High · M · P2 · Depends: TV-703, TV-704, TV-705 · Lanes: backend-imports/gmail-history, compose-ui/imports/gmail-history
- **Run:** secure · Needs: vision, render · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; fake-backed development and independent security assessment permitted. Restricted live Gmail scopes require owner authorization and the existing publication gate.
- **Contract:** [Gmail sync security](../architecture/GMAIL_SYNC_SECURITY.md#future-opt-in-historical-discovery-and-attachments-tv-721723).
- **Touch:** Existing fake-backed sync scheduler and Discovery Inbox, historical range selection and progress UI.
- **Spec:** Offer separately opted-in 12-month, five-year and all-available-history scans alongside the 90-day MVP; fixed receipt-time slices, newest-first proposals, bounded resumable scanning, cancel/pause, explicit coverage gaps and fair daily sync. Preserve origin, passenger confirmation, unknowns and Tier C staging. Seven locales, accessible controls; no new scopes, raw persistence, external AI or live expansion before TV-723.
- **Accept:** Dense and changing mailbox pages, old notices with future travel, expired cursors, cancel/erasure, replay, quota fairness, independent daily sync, no implied completed travel or full coverage.
- **Verify:** scripts/check.sh backend '*Mailbox*' && scripts/check.sh composeApp '*Import*'

### TV-722 - Qualify and implement bounded booking attachment extraction
**PLANNED** · High · M · P2 · Depends: TV-703, TV-705 · Lanes: backend-imports/gmail-attachments, compose-ui/imports/gmail-attachments
- **Run:** secure · Needs: vision, render · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; fake-backed development and independent security assessment permitted. Restricted live Gmail scopes require owner authorization and the existing publication gate.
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


### TV-724 - Approve BCBP mapping rights
**EXTERNAL CONFIG REQUIRED** · High · S · P1 · Depends: TV-707 · Lanes: ops/boarding-pass/rights-bcbp
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** IATA edition, permitted subset and fixtures.
- **Spec:** Gate A: Obtain written rights basis for exact normative mapping and standard-derived fixtures. Record exact approved source/version, permitted use/distribution, applicable notices and independent written clearance before adoption (OD-49); escalate fees or unresolved rights. If unavailable or rejected keep this gate unresolved; do not mark implemented or adopt the path.
- **Accept:** Positive path-specific written evidence; no purchase, no implied permission for another path.
- **Verify:** External approval evidence.

### TV-725 - Approve Android boarding-pass barcode SDK
**PLANNED** · High · S · P2 · Depends: TV-707 · Lanes: ops/boarding-pass/rights-android-barcode
- **Run:** source-research · Why: Verify named facts, rights and evidence from reliable sources; do not activate unapproved integrations.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** ZXing and picker dependencies.
- **Spec:** Gate A: OD-49 conditionally approves this candidate direction. Review exact resolved ZXing artifact and picker terms, actual permitted use/distribution, privacy and notices. Record positive exact evidence before adoption. Escalate fees, unclear rights or material privacy deviations; no repeated candidate vote.
- **Accept:** Positive path-specific licence/privacy/permission evidence; otherwise leave gate unresolved (status EXTERNAL CONFIG REQUIRED) and no adoption. No purchase or implied permission for another path.
- **Execution:** Use shared TV-707 dossier as the evidence template (exact artifact/SDK and source/version, use/distribution, notices, permissions, data/diagnostics destinations, unresolved terms, independent outcome); write path-specific findings in this ticket's status, not a shared writable dossier. Share matching picker research with TV-726; no implied approval of TV-724 or another path.
- **Verify:** Independent exact artifact/SDK rights and privacy review.

### TV-726 - Approve Android boarding-pass OCR SDK
**PLANNED** · High · S · P2 · Depends: TV-707 · Lanes: ops/boarding-pass/rights-android-ocr
- **Run:** source-research · Why: Verify named facts, rights and evidence from reliable sources; do not activate unapproved integrations.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** bundled ML Kit and picker dependencies.
- **Spec:** Gate A: OD-49 conditionally approves this candidate direction. Review exact bundled local ML Kit artifact, diagnostics categories/destinations and picker terms, actual permitted use/distribution, privacy and notices; obtain explicit owner acceptance of any non-payload diagnostics before adoption, as required by TV-707. Record positive exact evidence before adoption. Escalate fees, unclear rights or material privacy deviations; no repeated candidate vote.
- **Accept:** Positive path-specific licence/privacy/permission evidence; otherwise leave gate unresolved (status EXTERNAL CONFIG REQUIRED) and no adoption. No purchase or implied permission for another path.
- **Execution:** Reuse matching TV-725 picker evidence if available; otherwise review independently using TV-707 fields. Record bundled ML Kit exact artifact, diagnostics categories/destinations and explicit owner acceptance for non-payload diagnostics. No shared approval or Gate B clearance.
- **Verify:** Independent exact artifact/SDK rights and privacy review.

### TV-727 - Approve iOS boarding-pass barcode SDK
**PLANNED** · High · S · P2 · Depends: TV-707 · Lanes: ops/boarding-pass/rights-ios-barcode
- **Run:** source-research · Why: Verify named facts, rights and evidence from reliable sources; do not activate unapproved integrations.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** Vision barcode and Photos picker.
- **Spec:** Gate A: OD-49 conditionally approves this candidate direction. Review Apple Vision barcode SDK version, minimum OS and picker terms, actual permitted use/distribution, privacy and notices. Record positive exact evidence before adoption. Escalate fees, unclear rights or material privacy deviations; no repeated candidate vote.
- **Accept:** Positive path-specific licence/privacy/permission evidence; otherwise leave gate unresolved (status EXTERNAL CONFIG REQUIRED) and no adoption. No purchase or implied permission for another path.
- **Execution:** Use TV-707 evidence fields; independently record exact Vision barcode SDK/OS revision and Photos picker terms. Reuse matching TV-728 picker evidence if available, without sharing approval.
- **Verify:** Independent exact artifact/SDK rights and privacy review.

### TV-728 - Approve iOS boarding-pass OCR SDK
**PLANNED** · High · S · P2 · Depends: TV-707 · Lanes: ops/boarding-pass/rights-ios-ocr
- **Run:** source-research · Why: Verify named facts, rights and evidence from reliable sources; do not activate unapproved integrations.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** Vision text and Photos picker.
- **Spec:** Gate A: OD-49 conditionally approves this candidate direction. Review Apple Vision text SDK version, supported revisions/languages, minimum OS and picker terms, actual permitted use/distribution, privacy and notices. Record positive exact evidence before adoption. Escalate fees, unclear rights or material privacy deviations; no repeated candidate vote.
- **Accept:** Positive path-specific licence/privacy/permission evidence; otherwise leave gate unresolved (status EXTERNAL CONFIG REQUIRED) and no adoption. No purchase or implied permission for another path.
- **Execution:** Use TV-707 evidence fields; independently record exact Vision text revision, supported languages/OS and Photos picker terms. Reuse matching TV-727 evidence if available; no implied barcode or Gate B clearance.
- **Verify:** Independent exact artifact/SDK rights and privacy review.

### TV-729 - Implement approved production BCBP decoder
**PLANNED** · Med · M · P2 · Depends: TV-708, TV-724 · Lanes: shared-domain/bcbp
- **Run:** secure-pinned · Why: parse only the approved subset under TV-708 bounds, typed rejection and no-retention rules.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** real Kotlin mapping and approved synthetic fixtures.
- **Spec:** Implement only approved subset, strict atomic parsing, typed uncertainty and no raw retention. Wire behind disabled production capability; TV-730/732 consume it and TV-711/735 gate publication.
- **Accept:** Real approved fixtures, truncation/fuzz/limits, leap and year ambiguity, no fabricated dates/passenger persistence; fake grammar cannot satisfy completion.
- **Verify:** scripts/check.sh shared '*BoardingPass*'

### TV-730 - Implement Android boarding-pass barcode recognition
**PLANNED** · Med · M · P2 · Depends: TV-708, TV-710, TV-725, TV-729 · Lanes: compose-ui/imports/android-barcode
- **Run:** secure-pinned · Why: apply the approved Android barcode adapter contract with offline, memory, cancellation and logout tests.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** Android barcode adapter and existing review wiring.
- **Spec:** Implement approved real barcode recognition with bounded single-image picker, per-pass region/provenance, process memory and lifecycle controls from dossier; register only behind disabled capability. TV-711 gates publication. No fake production implementation or cloud fallback.
- **Accept:** Real supported format/language fixtures, fresh-install offline test, denied/provider failure, bounded buffers, cancellation and logout races, benchmark evidence; no raw data persistence/logging.
- **Verify:** scripts/check.sh composeApp '*BoardingPass*' and platform device qualification.

### TV-731 - Implement Android boarding-pass OCR
**PLANNED** · Med · M · P2 · Depends: TV-708, TV-710, TV-726 · Lanes: compose-ui/imports/android-ocr
- **Run:** secure-pinned · Why: apply the approved Android OCR adapter contract with offline, memory, cancellation and logout tests.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** Android OCR adapter and existing review wiring.
- **Spec:** Implement approved real OCR recognition with bounded single-image picker, per-pass region/provenance, process memory and lifecycle controls from dossier; register only behind disabled capability. TV-734 gates publication. No fake production implementation or cloud fallback.
- **Accept:** Real supported format/language fixtures, fresh-install offline test, denied/provider failure, bounded buffers, cancellation and logout races, benchmark evidence; no raw data persistence/logging.
- **Verify:** scripts/check.sh composeApp '*BoardingPass*' and platform device qualification.

### TV-732 - Implement iOS boarding-pass barcode recognition
**PLANNED** · Med · M · P2 · Depends: TV-708, TV-710, TV-727, TV-729 · Lanes: compose-ui/imports/ios-barcode
- **Run:** secure-pinned · Why: apply the approved iOS barcode adapter contract with offline, memory, cancellation and logout tests.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** iOS barcode adapter and existing review wiring.
- **Spec:** Implement approved real barcode recognition with bounded single-image picker, per-pass region/provenance, process memory and lifecycle controls from dossier; register only behind disabled capability. TV-735 gates publication. No fake production implementation or cloud fallback.
- **Accept:** Real supported format/language fixtures, fresh-install offline test, denied/provider failure, bounded buffers, cancellation and logout races, benchmark evidence; no raw data persistence/logging.
- **Verify:** scripts/check.sh composeApp '*BoardingPass*' and platform device qualification.

### TV-733 - Implement iOS boarding-pass OCR
**PLANNED** · Med · M · P2 · Depends: TV-708, TV-710, TV-728 · Lanes: compose-ui/imports/ios-ocr
- **Run:** secure-pinned · Why: apply the approved iOS OCR adapter contract with offline, memory, cancellation and logout tests.
- **Priority note:** Optional beyond R0; implement within the dossier and existing dependencies. Actual SDK rights, device evidence and release gates still apply.
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** iOS OCR adapter and existing review wiring.
- **Spec:** Implement approved real OCR recognition with bounded single-image picker, per-pass region/provenance, process memory and lifecycle controls from dossier; register only behind disabled capability. TV-736 gates publication. No fake production implementation or cloud fallback.
- **Accept:** Real supported format/language fixtures, fresh-install offline test, denied/provider failure, bounded buffers, cancellation and logout races, benchmark evidence; no raw data persistence/logging.
- **Verify:** scripts/check.sh composeApp '*BoardingPass*' and platform device qualification.

### TV-734 - Clear Android boarding-pass OCR production release
**EXTERNAL CONFIG REQUIRED** · High · S · P1 · Depends: TV-710, TV-731 · Lanes: ops/boarding-pass/android-ocr
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** Android OCR release evidence and independent capability flag.
- **Spec:** Gate B for Android OCR only. Verify approved real implementation, release artifacts, device benchmark, permission/privacy/egress, OD-49 conditions and rollback. Other paths remain independently gated.
- **Accept:** Positive applicable Gate A/B evidence, actual-device regression pass, default off and fail-closed capability; no other path enabled.
- **Verify:** External approval evidence and device results.

### TV-735 - Clear iOS boarding-pass barcode production release
**EXTERNAL CONFIG REQUIRED** · High · S · P1 · Depends: TV-710, TV-729, TV-732 · Lanes: ops/boarding-pass/ios-barcode
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** iOS barcode release evidence and independent capability flag.
- **Spec:** Gate B for iOS barcode only. Verify approved real implementation, release artifacts, device benchmark, permission/privacy/egress, OD-49 conditions and rollback. Other paths remain independently gated.
- **Accept:** Positive applicable Gate A/B evidence, actual-device regression pass, default off and fail-closed capability; no other path enabled.
- **Verify:** External approval evidence and device results.

### TV-736 - Clear iOS boarding-pass OCR production release
**EXTERNAL CONFIG REQUIRED** · High · S · P1 · Depends: TV-710, TV-733 · Lanes: ops/boarding-pass/ios-ocr
- **Contract:** [Boarding-pass dossier](status/TV-707.md).
- **Touch:** iOS OCR release evidence and independent capability flag.
- **Spec:** Gate B for iOS OCR only. Verify approved real implementation, release artifacts, device benchmark, permission/privacy/egress, OD-49 conditions and rollback. Other paths remain independently gated.
- **Accept:** Positive applicable Gate A/B evidence, actual-device regression pass, default off and fail-closed capability; no other path enabled.
- **Verify:** External approval evidence and device results.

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
- **Run:** arch · Why: Resolve the cross-module implementation and prove the pinned invariants.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** Android-specific local encoder adapter and synthetic tests.
- **Spec:** Evaluate existing native MediaCodec/MediaMuxer capabilities and rights; implement bounded device-local silent H.264 encoding from common frames, no dependency change without approval. Target 4K/60 on capable devices; explicitly propose any lower profiles for separate approval. Use fixture frames; TV-552 UI and TV-553 release verification. No cloud fallback, arbitrary editorial authoring or screen recording.
- **Accept:** Probe actual dimensions/cadence/no audio, decoded frame parity, backpressure, memory/thermal/disk, lifecycle/cancel, capability detection and cleanup; unsupported devices remain preview-only.
- **Verify:** scripts/check.sh composeApp '*Motion*'; Android device qualification

### TV-551 - Qualify and implement iOS local Wrapped encoder
**PLANNED** · High · M · P2 · Depends: TV-539, TV-535 · Lanes: compose-ui/motion/ios-encoder
- **Run:** arch · Why: Resolve the cross-module implementation and prove the pinned invariants.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** iOS-specific local encoder adapter and synthetic tests.
- **Spec:** Evaluate native AVFoundation capabilities and rights; implement bounded device-local silent H.264 encoding from common frames, no dependency change without approval. Target 4K/60 on capable devices; explicitly propose any lower profiles for separate approval. Use fixture frames; TV-552 UI and TV-554 release verification. No cloud fallback, arbitrary editorial authoring or screen recording.
- **Accept:** Probe actual dimensions/cadence/no audio, decoded frame parity, backpressure, memory/thermal/disk, lifecycle/cancel, capability detection and cleanup; unsupported devices remain preview-only.
- **Verify:** scripts/check.sh composeApp '*Motion*'; iOS device qualification

### TV-552 - Add mobile Wrapped save and share controls for Instagram
**PLANNED** · Med · M · P2 · Depends: TV-541, TV-513, TV-545 · Lanes: compose-ui/motion/mobile-share, file/wrapped-studio, file/platform-bridge
- **Run:** ui · Why: Implement the pinned feature and verify actual UI and interactions.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** existing Wrapped Studio, common encoder port and platform share bridge.
- **Spec:** Personal deterministic Wrapped only. Build capability-aware local Save video / Share video controls with fake encoders, exact redacted revision/profile, explicit confirmation, cancel/retry/progress, seven-day managed artifact lifecycle, save fallback, system share sheet (Instagram when installed). Preserve existing PNG/ZIP. No direct Instagram SDK, login, automated post, network rendering or new navigation. Per-platform activation flags stay off until TV-553/554.
- **Accept:** Fake unsupported/qualified encoder, stale privacy/revision, identity switch, cancellation, evicted file, no Instagram available, 7 locales and accessibility. No silent downgrade, no MP4 required to play vectors.
- **Verify:** scripts/check.sh composeApp '*Motion*' && scripts/check.sh composeApp '*Wrapped*'

### TV-553 - Release qualified Android personal Wrapped video sharing
**PLANNED** · Med · S · P2 · Depends: TV-550, TV-552 · Lanes: tests/motion-android-export, ops/motion-android-export
- **Run:** secure · Why: verify the qualified Android export against the device, rights, privacy and handoff gates.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** Android qualification matrix and per-platform flag/runbook.
- **Spec:** Verify actual device/profile performance, rights and platform disclosures before enabling Android only. Validate OS share and save on supported devices including Instagram handoff where available. If legal or platform approval missing, mark EXTERNAL CONFIG REQUIRED. No dependency on iOS, desktop export, optional browser or MCP.
- **Accept:** Actual silent video cadence/profile, privacy, lifecycle/cancel, seven-day TTL, share failure fallback, existing PNG/ZIP and vector player regression, feature rollback; no unapproved lower profile.
- **Execution:** Use the shared mobile qualification evidence format: exact build/device/OS/profile, measured cadence/dimensions/no audio, decoded parity, resource use, save/share, cancel/TTL, privacy, rights/disclosures and rollback. Reuse matching TV-550/552 evidence; record Android outcomes separately; leave Android off if incomplete, regardless of iOS. Share checklist with TV-554 if available.
- **Verify:** Android device matrix and documented rights/approval evidence

### TV-554 - Release qualified iOS personal Wrapped video sharing
**PLANNED** · Med · S · P2 · Depends: TV-551, TV-552 · Lanes: tests/motion-ios-export, ops/motion-ios-export
- **Run:** secure · Why: verify the qualified iOS export against the device, rights, privacy and handoff gates.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [OD-17 and local motion export](../architecture/MOTION_LOCAL_EXPORT.md#later-mobile-wrapped-sharing-tv-550554-p2).
- **Touch:** iOS qualification matrix and per-platform flag/runbook.
- **Spec:** Verify actual device/profile performance, rights and platform disclosures before enabling iOS only. Validate OS share and save on supported devices including Instagram handoff where available. If legal or platform approval missing, mark EXTERNAL CONFIG REQUIRED. No dependency on Android, desktop export, optional browser or MCP.
- **Accept:** Actual silent video cadence/profile, privacy, lifecycle/cancel, seven-day TTL, share failure fallback, existing PNG/ZIP and vector player regression, feature rollback; no unapproved lower profile.
- **Execution:** Reuse the TV-553 checklist if available (same independent checks otherwise); use matching TV-551/552 evidence only. Record actual iOS build/device/OS/profile, output, resource, share, lifecycle, privacy/rights and rollback evidence; never substitute Android results or wait for Android. Leave iOS off if incomplete.
- **Verify:** iOS device matrix and documented rights/approval evidence

## E13 - Interactive Earth and desktop reels

<!-- active-sprint-next: TV-1201, TV-1204, TV-1205, TV-1203, TV-1208, TV-1262, TV-1263, TV-1206, TV-1209, TV-1211, TV-540, TV-513, TV-514, TV-515, TV-1267, TV-517, TV-520, TV-521, TV-522, TV-523, TV-529, TV-530, TV-532, TV-533, TV-549 -->

This extends dispatch priority only. No new R0 release dependencies. For the existing partial desktop benchmark continue TV-540 from its status evidence.

[Owner direction](../architecture/OWNER_DECISIONS.md) · [Shared contract, data candidates, algorithm and acceptance](../architecture/EARTH_PREVIEW.md).
The first user outcome is the offline Best window card on the flight page. The globe preview with both windows follows. P0 computation, P1 free imagery and P1 E8 owner desktop work can proceed independently. No paid acquisition, new service, navigation advice, automatic publishing or new mobile export. Verify on synthetic inputs before any live source. Keep active sprint reservations intact.

**Build order.** Now, in parallel: TV-1201 → TV-1204 → TV-1205; TV-1203 → TV-1208; TV-1212; TV-1220–TV-1224. Once TV-1205 and TV-1208 pass, TV-1262 (first release) → TV-1263, TV-1264. TV-1268 reconciles the live wrapper only after #887 lands or closes; neither it nor #887 gates the first release. Globe preview: TV-1191 + TV-1262 → TV-1206, then TV-1193 + TV-1206 → TV-1209 → TV-1211. TV-1255 needs TV-1211 and TV-1192.

**Merged tickets.** The removed IDs stay retired: TV-1202 → TV-1204, TV-1207 → TV-1208, TV-1210 → TV-1206, TV-1228 → TV-1227, TV-1230 → TV-1229, TV-1261 → TV-1245.

**Every UI ticket here.** Add the named test tags, all seven locales in the same PR, and registered captures. The app is dark only.

### TV-1200 - Reconcile globe contracts on main
**PLANNED** · Med · M · P2 · Depends: none · Lanes: docs/earth-globe
- **Run:** code · Why: map landed globe interfaces to real ticket dependencies; no new code.
- **Priority note:** PR #921 is merged. Reconcile against current main; keep pure flight calculations, raster adapters and E8 independent.
- **Contract:** [Integration](../architecture/EARTH_PREVIEW.md#integration-with-open-branches).
- **Touch:** `docs/architecture/EARTH_PREVIEW.md`, `docs/implementation/NEXT_BACKLOG.md`.
- **Spec:** Compare #921 against main and record the actual module, registration and ticket mappings in EARTH_PREVIEW. On landing wire TV-1206 to the implemented base globe, TV-1236 to the base globe with close-up qualification as a release check, TV-1246 to Motion registration and TV-1255 to device qualification. If absent keep this bridge pending and retain independent work, never create placeholder upstream records. Make TV-1209 depend on TV-1193, TV-1246 depend on TV-1194, and TV-1236 on TV-1197 only if TV-1197 changes the texture path.
- **Accept:** Run backlog doctor and inspect all four consumers via --ready before and after the reconciliation. No branch-only imports or circular prerequisites. One ticket computes window advice.
- **Verify:** Run bash scripts/backlog-item.sh --doctor and validate every referenced source or ticket.

### TV-1201 - Build preview input online and offline
**PLANNED** · Low · S · P0 · Depends: none · Lanes: shared-domain/flight-preview/input
- **Run:** code-low · Why: pinned types, source order and failure states.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `shared/.../flight/preview/PreviewInput.kt` and `PreviewInputTest.kt` (new).
- **Spec:** Add `PreviewInput` with `GeoPoint` geometry, path kind and optional UTC bounds. Add two pure builders in the contract's source order: from `FlightJourneyDto`, and from `FlightActivityDto` or `DateOnlyFlightDto` plus airport coordinates passed in by the caller. Return a sealed result: `Ready`, `MissingEndpoint`, `SameAirport`, `Cancelled` or `InvalidCoordinates`. Bad or reversed times keep `Ready` without a clock.
- **Accept:** Tests cover both builders giving equal geometry for one flight, revised over scheduled times, date-only, month and year precision without a clock, reversed time, missing destination, same airport, cancelled and NaN coordinates.
- **Verify:** Run scripts/check.sh shared '*PreviewInput*'.

### TV-1203 - Establish the pure daylight predicate
**PLANNED** · Low · S · P0 · Depends: none · Lanes: shared-domain/flight-preview/sun-predicate
- **Run:** code-low · Why: existing pure formula, fixed input and parity fixtures; no live code change.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `shared/.../explore/SunLight.kt` and `SunLightTest.kt` (new); read `WindowDiscovery.kt` solely as the reference.
- **Spec:** Define `isSunUp(point, epochMs, heightMeters): Boolean?` using the current main `horizonEvents` threshold (-0.833° plus height-dependent horizon depression), `FlightJourneyEngine.subsolarPoint`, and the same valid 0–20,000 m height range/default 0 m. Invalid coordinates return unknown (null), never darkness. Do not edit any live wrapper, side, horizon range or held PR. TV-1208 uses this helper; TV-1268 later replaces the inline live predicate.
- **Accept:** Pin reference results for equator, date line, polar day/night, exact threshold, altitude 0/10,500 m, invalid and unknown input. Compare fixed-coordinate crossings with main's existing `horizonEvents` within its existing bisection precision. No change to live code, no dependency on #887.
- **Verify:** Run scripts/check.sh shared '*SunLight*'.

### TV-1268 - Reconcile the live window wrappers with shared daylight and horizon helpers
**PLANNED** · Low · S · P2 · Depends: TV-1203, TV-1204 · Lanes: shared-domain/explore/window, file/window-discovery
- **Run:** code-low · Why: behavior-preserving delegation to tested existing pure functions only.
- **Priority note:** PR #887 is merged. Verify the final contract on main before extracting wrappers; do not activate paid provider calls. The offline Best window card remains independent.
- **Contract:** [Integration](../architecture/EARTH_PREVIEW.md#integration-with-open-branches).
- **Touch:** `shared/.../explore/WindowDiscovery.kt` and its existing regression tests.
- **Spec:** Make the final live `horizonEvents` and `windowViews` wrappers delegate to TV-1203 and TV-1204 pure helpers only where their formulas and semantics match. If #887 changes a threshold, first preserve the final approved live behavior in a fixture and explicitly distinguish the two contracts rather than silently changing the preview or live result.
- **Accept:** Capture the final live baseline before extracting: date line, below 1500 m, missing heading, 600 s boundary, equator, polar day/night and altitude. All results, side, order and times remain unchanged after delegation. No data or provider changes.
- **Verify:** Run scripts/check.sh shared '*WindowDiscovery*' and '*SunLight*'.

### TV-1204 - Find the closest pass of each sight along the route
**PLANNED** · Low · M · P0 · Depends: TV-1201, TV-805 · Lanes: shared-domain/flight-preview/encounters, shared-domain/explore/index
- **Run:** code-low · Why: the exact corridor query exists; the added fields and fixture are pinned.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `shared/.../explore/ExploreIndex.kt`, `shared/.../explore/GeoBounds.kt`, `shared/.../flight/preview/PreviewPath.kt` and `PreviewEncounters.kt` (new), with tests.
- **Spec:** Add `Geodesic.horizonMeters(height)`. Next to `ExploreIndex.along`, add `passesAlong(path, halfWidthM)` that shares its loop and also returns distance along the path, signed side offset and the interior flag. `PreviewPath` keeps cumulative metres for seeking by distance (binary search, `FlightJourneyEngine` interpolation, local forward course; incoming course at the last point). `PreviewEncounters` queries each contiguous part at 130 km and reduces to one pass per place. Do not sample the route, and do not change `along` results.
- **Accept:** Offsets match the golden fixture within 100 m; the reverse route mirrors every sign. Also test 179°E → 179°W, a polar route, a curved path that changes side, a UNESCO site with several components, a gap with no bridging, and a zero-length segment. Seeking 80%, 5%, 80% returns identical positions.
- **Verify:** Run scripts/check.sh shared '*PreviewEncounters*', scripts/check.sh shared '*PreviewPath*' and scripts/check.sh shared '*ExploreIndex*'.

### TV-1205 - Decide which window has better views
**PLANNED** · Low · S · P0 · Depends: TV-1204 · Lanes: shared-domain/flight-preview/advice
- **Run:** code-low · Why: formula, thresholds, wording states and golden numbers are pinned.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `shared/.../flight/preview/WindowAdvice.kt` and `WindowAdviceTest.kt` (new).
- **Spec:** Implement the contract's assumed height, range table, eligibility, side score, 15% tie rule and moved-route check as one pure function over TV-1204 passes. Take an optional `inDaylight(pass)` input, which TV-1208 supplies; without it the result says that daylight is unknown. Return the verdict (`FIRM`, `LIKELY`, `DEPENDS`, `COMPARABLE`, `NO_SIGHTS`), side, ordered left, right, below and dark lists, and the reason. Keep scores internal.
- **Accept:** The golden fixture gives right and `FIRM`, with the listed scores; its reverse gives left. On a long synthetic route at full height: one weight-3 peak 40 km to each side → `COMPARABLE`; one weight-1 natural site 12 km right → `LIKELY` right; the same plus one 60 km left → `DEPENDS`; a sight at 9 km → below. Test exactly 15%, all sights dark, and permuted catalogue input giving the same result. Include a synthetic 45 km lateral corridor variant that reverses a side stable at ±10 km; FIRM describes model sensitivity, not actual routing.
- **Verify:** Run scripts/check.sh shared '*WindowAdvice*'.

### TV-1262 - Show the best window side on the flight page
**PLANNED** · Low · M · P0 · Depends: TV-1205, TV-1208 · Lanes: compose-ui/flight/best-window, file/flight-detail-page
- **Run:** ui-lite · Why: placement, copy, states and tags are pinned; acceptance needs inspected captures.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../flight/preview/BestWindowCard.kt` (new), `composeApp/.../FlightDetailPage.kt`, seven locale files, `scripts/screenshot-views/flight-best-window.json` (new).
- **Spec:** Add one card in `flight-detail-primary-column`, directly after `FlightJourneyEntryButton`, for flights that have not departed: status is not cancelled or completed, and the revised or scheduled departure is in the future (for a date-only flight, until that day or period ends). Build the input on `Dispatchers.Default` from the prepared journey or the cached flight and airport snapshot, plus the installed Explore catalogue. Make no request. Use the existing panel style, no new colours. Content, in order:
  1. Title "Best window".
  2. Verdict for great-circle geometry: `FIRM` "Estimated route: right side"; `LIKELY` "Estimated route: probably right"; use "Planned route" instead for filed geometry. `DEPENDS` "Depends on the route flown"; `COMPARABLE` "Both sides are similar"; `NO_SIGHTS` "No known sights near this route", or "Known sights pass in darkness" when the dark list is nonempty and the clock is known.
  3. Up to three sights of the better side, each with name, distance to the side and approximate time. All times on the card use the departure airport's time zone and say so. `DEPENDS` and `COMPARABLE` show the best two of each side under "Left" and "Right". Tapping a sight opens its place card.
  4. Sunrise or sunset when known: "Sunset on the left around 18:40".
  5. Note: "Based on the shortest route and typical cruise height. Clouds may hide the view."
- **States:** No card for cancelled, departed or completed flights, or without both airports. Without a catalogue, show the existing `flight_journey.no_catalogue` text. Without a clock, show no times and add "Flight time unknown, so some sights may pass in the dark."
- **Test tags:** `flight-best-window`, `flight-best-window-verdict`, `flight-best-window-sight-<placeId>`, `flight-best-window-sun`, `flight-best-window-note`.
- **Accept:** Works in airplane mode for a cached flight that was never prepared. Compose tests cover all five verdicts, every state above, a place tap and switching flights while computing. The verdict reads as one sentence including route provenance in a screen reader and does not rely on colour. Add a synthetic winter-evening route entirely in darkness, then the same geometry without UTC bounds: the timed case must not recommend daylight sightseeing, while date-only shows daylight unknown and no clock labels. Capture ZRH–NCE and one `DEPENDS` route at 360 dp, 412 dp, wide, and 200% text in German. No visit, archive write or added request.
- **Verify:** Run scripts/check.sh composeApp '*BestWindow*'.

### TV-1263 - Mark Want-list sights in window advice
**PLANNED** · Low · S · P1 · Depends: TV-1262 · Lanes: compose-ui/flight/best-window
- **Run:** ui-lite · Why: pinned line, existing Want state and symbol.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../flight/preview/BestWindowCard.kt`, seven locale files.
- **Spec:** Read `ExploreState.inkStateOf(placeId)`. Put the existing Want symbol beside each sight in state `WANT`, and move Want sights first within the shown side. When the leading side has at least one, add one line: "3 places you want to see pass on the right", using plural rules. Count all eligible sights on that side, not only the three shown. The Want list never changes the score or the verdict.
- **Accept:** Zero, one, two and five Want sights in Polish and English plurals; `DEPENDS` shows a count per side; removing a Want updates the line; the verdict is identical with and without a Want list.
- **Test tags:** `flight-best-window-want`.
- **Verify:** Run scripts/check.sh composeApp '*BestWindow*'.

### TV-1264 - Recap the sights passed on a flown route
**PLANNED** · Low · S · P1 · Depends: TV-1262 · Lanes: compose-ui/flight/best-window, file/flight-detail-page
- **Run:** ui-lite · Why: reuses the pass calculation, the card layout and saved tracks.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../flight/preview/FlownPastCard.kt` (new), `composeApp/.../FlightDetailPage.kt`, seven locale files.
- **Spec:** After landing, replace the Best window card with "You flew past" when a recorded track is saved on the device. Run `PreviewEncounters` over the contiguous parts from `FlightJourneyEngine.prepareReplay`, with observed heights. List up to five sights by the contract's sight score, with side and distance. Parts without data stay blank; add "Parts of the track are missing" when a gap exists. Say "flew past", never "saw" or "visited". An estimated route shows no recap.
- **Accept:** A complete track, a track with a gap over the best sight (that sight is absent), a diverted flight, a restricted archive (no card) and no saved track. No visit, stamp or Want change is written.
- **Test tags:** `flight-flown-past`, `flight-flown-past-sight-<placeId>`.
- **Verify:** Run scripts/check.sh composeApp '*FlownPast*'.

### TV-1206 - Compare both windows on the globe preview
**PLANNED** · Med · M · P0 · Depends: TV-1191, TV-1262 · Lanes: compose-ui/flight/window-preview, file/live-flight-journey-screen
- **Run:** ui · Why: connects existing advice to the globe; layout and states are judged in captures.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../flight/journey/LiveFlightJourneyScreen.kt`, `composeApp/.../flight/preview/WindowPreviewPanel.kt` (new), seven locale files, `scripts/screenshot-views/flight-journey.json`.
- **Spec:** Before departure, open Journey on the route frame with a panel below the globe (right column when wide): the TV-1262 verdict, Both/Left/Right filter, sight list and a draggable time strip. Reuse its input, advice and wording. An unprepared flight offline shows this preview instead of `RetryState`. Selecting a sight seeks the same globe; Back restores the flight page and its scroll. Live and replay modes are unchanged. Add a spoken ordered summary and a selected state that does not rely on colour.
- **Accept:** Test sparse, daylight, dark, comparable, `DEPENDS`, no-clock and no-catalogue states, and switching flights during a seek. Capture phone and wide, plus Polish and German at 200% text. No raw keys, score or percentage; no screen-reader update per animation frame; no GPS, archive write, live request or second preview entry. Test tags: `flight-preview-panel`, `flight-preview-side-<side>`, `flight-preview-strip`, `flight-preview-sight-<placeId>`.
- **Verify:** Run scripts/check.sh composeApp '*WindowPreview*'.

### TV-1208 - Compute daylight, sunrise and glare along the route
**PLANNED** · Low · M · P0 · Depends: TV-1203 · Lanes: shared-domain/flight-preview/sun, shared-domain/flight-preview/clock
- **Run:** code-low · Why: step, thresholds and glare range are pinned; the daylight test is reused.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `shared/.../flight/preview/PreviewClock.kt` and `PreviewSun.kt` (new), with tests.
- **Spec:** `PreviewClock` maps distance fraction to approximate UTC inside valid bounds, and returns only the fraction otherwise. `PreviewSun` supplies `inDaylight` for a pass, sunrise and sunset events with approximate time and window side, and glare intervals per side, all as pinned under Sun. Never apply the fixed-coordinate `horizonEvents` to a moving route.
- **Accept:** Clock: midnight UTC, leap day, reverse seek, unknown arrival, equal bounds and date line. Sun: polar day and night, sunrise across UTC midnight, two crossings, a westbound flight with a long sunset, missing clock, and a sunset ahead of the aircraft (no side claimed). No duplicated boundary event.
- **Verify:** Run scripts/check.sh shared '*PreviewClock*' and scripts/check.sh shared '*PreviewSun*'.

### TV-1209 - Offer left and right window cameras
**PLANNED** · Med · M · P0 · Depends: TV-1193, TV-1206 · Lanes: compose-ui/flight/preview-camera
- **Run:** ui · Why: connects existing camera modes; motion and controls are judged in captures.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../flight/preview/WindowCamera.kt` (new), the globe camera state from #921.
- **Spec:** Use the `SIDE_LEFT` and `SIDE_RIGHT` globe modes from TV-1193 with the local course, synchronized with the scrubber; define no pose here. Switch between Frame, Follow, Left, Right and Free with an explicit return action. Pause follow while dragging. Show simulated perspective and absence of weather data. Label Left and Right "Simulated view from above the route", because the camera is far higher than the aircraft. Mode changes use the globe's own transition, or are instant with reduced motion.
- **Accept:** Reverse direction, horizon crossing, reduced motion, interrupted drag and 360 dp controls. No camera jump when scrubbing backward. Test tags: `flight-preview-camera-<mode>`, `flight-preview-camera-reset`.
- **Verify:** Run scripts/check.sh composeApp '*WindowCamera*'.

### TV-1211 - Verify interactive preview without connectivity
**PLANNED** · Med · M · P0 · Depends: TV-1209 · Lanes: tests/earth/flight
- **Run:** ui · Why: offline, privacy and speed limits need an end-to-end check with captures.
- **Contract:** [Verification](../architecture/EARTH_PREVIEW.md#verification).
- **Touch:** `composeApp/src/commonTest/.../flight/preview/`, `e2eTest/.../LiveFlightJourneyWebE2ETest.kt`.
- **Spec:** Add synthetic ZRH–NCE, reverse, polar and date-only scenarios to Journey tests. Toggle offline, select a side, seek a sight, rotate, restore Frame and exit. Assert zero added external calls, visits, personal track writes and background loops. Cover a prepared flight and a flight that only exists in the flight cache.
- **Accept:** Capture both sides on phone and wide, run a live replay regression including an archived gap, and require input, passes, Sun and advice for SIN–JFK with 1,500 places to take ≤50 ms at p95 on the CI JVM after warm-up, off the main thread.
- **Verify:** Run scripts/check.sh composeApp '*FlightPreviewOffline*'.

### TV-1212 - Parse both physical runway ends
**PLANNED** · Low · S · P1 · Depends: none · Lanes: backend-airports/runway-parser
- **Run:** code-low · Why: pure row decoder with fixed columns and fixtures.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `backend/.../geography/imports/` runway row decoder (new) beside `OurAirportsImportService.kt`; leave `importRunways()` as is.
- **Spec:** Extend the existing OurAirports import path with a pure runways.csv row decoder using the Airport contract. Preserve identifiers as strings, nullable end pairs and exact source edition. Do not change airport scoring facets.
- **Accept:** CSV fixtures cover 07L/25R, quoted commas, zero coordinates, one partial end, displaced thresholds, invalid feet, water and closed strips.
- **Verify:** Run scripts/check.sh backend '*RunwayRow*'.

### TV-1213 - Persist versioned runway geometry
**PLANNED** · Med · M · P1 · Depends: TV-1212 · Lanes: backend-airports/runway-store, file/our-airports-import-service
- **Run:** code · Why: atomic edition import with a schema change and no ranking change.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `backend/.../geography/imports/OurAirportsImportService.kt`, runway persistence (new), `V1213__airport_runways.sql`.
- **Spec:** Use `V1213__airport_runways.sql`; versions follow the ticket number and may apply out of order. Key by stable airport identity and runway ID. Upsert a validated complete edition atomically, reconcile missing rows only after successful full import. Keep existing longest-strip facet semantics unchanged.
- **Accept:** Replay identical edition, update one direction, skip unknown airport, reject incomplete snapshot without data loss and compare old ranking output.
- **Verify:** Run scripts/check.sh backend '*RunwayImport*'.

### TV-1214 - Expose bounded runway details
**PLANNED** · Low · S · P1 · Depends: TV-1213 · Lanes: backend-airports/runway-read
- **Run:** code-low · Why: one optional field on an existing read, with a query-count test.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `backend/.../geography/application/AirportIntelligenceService.kt`, `backend/.../geography/api/AirportIntelligenceModels.kt`.
- **Spec:** Extend the existing airport detail read with optional ordered surfaces and source edition. Batch by canonical airport ID. Do not include surfaces in every search item. Missing geometry returns no drawable pair.
- **Accept:** Test reused IATA, zero rows, parallel suffix ordering, stable serialization and bounded query count for a large hub.
- **Verify:** Run scripts/check.sh backend '*RunwayDetail*'.

### TV-1215 - Decode optional runway geometry offline
**PLANNED** · Low · S · P1 · Depends: TV-1214 · Lanes: shared-domain/airport/runways
- **Run:** code-low · Why: backward-compatible optional fields with corrupt-input tests.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `shared/.../api/AirportIntelligenceModels.kt` and its cache tests.
- **Spec:** Add backward-compatible optional DTOs to airport detail, preserving existing cache invalidation. Retain the last valid edition and never merge different editions of opposite ends.
- **Accept:** Old response, corrupt pair, unsupported kind and offline reread keep airport detail usable. No fabricated coordinates.
- **Verify:** Run scripts/check.sh shared '*RunwayDetail*'.

### TV-1216 - Compute runway outlines and headings
**PLANNED** · Med · M · P1 · Depends: TV-1215 · Lanes: shared-domain/airport/runway-overlay
- **Run:** code · Why: geometry with pinned projection, precision and date-line cases.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `shared/.../airport/RunwayOverlay.kt` (new).
- **Spec:** Project valid paired endpoints to a centreline. Use true heading or geodesic endpoint bearing, width when known, and separate threshold ticks. Select direction by end identity. Use the current camera transform for both markers and labels.
- **Accept:** Assert centreline endpoints within one logical pixel at three scales, reversed direction, parallel strips and date line. Unknown width stays a line.
- **Verify:** Run scripts/check.sh shared '*RunwayOverlay*'.

### TV-1217 - Show the airport and selectable directions
**PLANNED** · Med · M · P1 · Depends: TV-1216 · Lanes: compose-ui/airport/runway
- **Run:** ui · Why: new map section whose labels and hierarchy are judged in captures.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `composeApp/.../AirportPassport.kt`, `composeApp/.../airport/AirportRunwayMap.kt` (new), seven locale files.
- **Spec:** Add a compact map to Airport Profile with a whole-airport initial frame, readable end labels, scale and length. Tap either end or select from an accessible list. Highlight direction and show Reset. Do not require imagery.
- **Accept:** Phone/wide captures of intersecting and missing strips. Closed ends cannot start simulation. Preserve profile scroll and full airport names. Test tags: `airport-runway-map`, `airport-runway-end-<ident>`, `airport-runway-reset`.
- **Verify:** Run scripts/check.sh composeApp '*AirportRunway*'.

### TV-1218 - Preview takeoff and approach without guessing
**PLANNED** · Med · M · P1 · Depends: TV-1217, TV-1209 · Lanes: compose-ui/flight/runway
- **Run:** ui · Why: simulated motion must look clearly simulated; judged in captures.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `composeApp/.../flight/preview/RunwaySimulation.kt` (new), `composeApp/.../flight/preview/WindowPreviewPanel.kt`.
- **Spec:** Offer separate departure and arrival selectors using Airport Profile geometry. Before selection zoom to airport only. After selection animate a straight illustrative path aligned to the chosen end, separate it from cruise with a cut. Reset on flight or edition change.
- **Accept:** Simulated label throughout, no invented assignment, no discontinuous line through terminal. Verify two directions, missing arrival and cancellation. Test tags: `flight-runway-departure`, `flight-runway-arrival`, `flight-runway-simulated`.
- **Verify:** Run scripts/check.sh composeApp '*SimulatedRunway*'.

### TV-1219 - Overlay an observed track without claiming an assignment
**PLANNED** · Low · S · P1 · Depends: TV-1216 · Lanes: shared-domain/flight-replay/runway
- **Run:** code-low · Why: clipping and gap rules reuse existing replay code.
- **Contract:** [Airport](../architecture/EARTH_PREVIEW.md#airport).
- **Touch:** `shared/.../airport/RunwayReplay.kt` (new).
- **Spec:** Clip available observed samples to the airport viewport and split gaps using FlightJourneyEngine. Preserve provenance and archive restrictions. Do not persist derived runway selections.
- **Accept:** Two close parallel strips, one isolated point, stale track and a restricted archive never produce an actual-runway badge.
- **Verify:** Run scripts/check.sh shared '*RunwayReplay*'.

### TV-1220 - Check free overview imagery
**PLANNED** · Med · S · P1 · Depends: none · Lanes: docs/earth/gibs
- **Run:** source-research · Why: official layer, terms and native resolution must be read at source.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `docs/research/earth/gibs.md` (new).
- **Spec:** Read the NASA endpoint in Imagery. Record layer ID, projection, matrix IDs, max native resolution, response headers, credit, permitted commercial interactive use and quotas in docs/research/earth/gibs.md. Stop before tile access if terms are unclear.
- **Accept:** Dated evidence and explicit allow/deny/unknown by use. Compare installed NASA art to avoid requests at equivalent detail.
- **Verify:** Run bash scripts/backlog-item.sh --doctor and validate every referenced source or ticket.

### TV-1221 - Check Polish aerial coverage
**PLANNED** · Med · S · P1 · Depends: none · Lanes: docs/earth/poland
- **Run:** source-research · Why: Polish data licence and service terms differ and must be read at source.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `docs/research/earth/pl.md` (new).
- **Spec:** Inspect GUGiK sheet index and service rules for KRK and a Kraków attraction. Separate data reuse from embedding the service. Document native resolution, date, licence, required credit and CORS in docs/research/earth/pl.md.
- **Accept:** Record one real footprint and one unavailable case. Absent service permission leaves downloads-only or denied status.
- **Verify:** Run bash scripts/backlog-item.sh --doctor and validate every referenced source or ticket.

### TV-1222 - Check Spanish aerial coverage
**PLANNED** · Med · S · P1 · Depends: none · Lanes: docs/earth/spain
- **Run:** source-research · Why: Spanish data licence and service terms differ and must be read at source.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `docs/research/earth/es.md` (new).
- **Spec:** Inspect PNOA maximum-actuality COG metadata for ALC and Alicante city, and separately qualify the direct viewing endpoint. Record exact sheet, dates, projection, terms, attribution and native scale in docs/research/earth/es.md.
- **Accept:** Document both 3D sampling and modified video rights independently of 2D viewing. Missing evidence disables that use.
- **Verify:** Run bash scripts/backlog-item.sh --doctor and validate every referenced source or ticket.

### TV-1223 - Qualify local mosaic and height inputs
**PLANNED** · Med · S · P1 · Depends: none · Lanes: docs/earth/copernicus
- **Run:** source-research · Why: edition, datum and derivative credit must be read at source.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `docs/research/earth/copernicus.md` (new).
- **Spec:** Record exact Sentinel quarterly RGB and GLO-30 editions, coverage gaps, vertical datum, no-data values, derivative credits and download limits in docs/research/earth/copernicus.md. Use official sources in Imagery.
- **Accept:** Provide separately reproducible metadata checks for one coast and one mountain. No shared credentials or claim of 3D buildings.
- **Verify:** Run bash scripts/backlog-item.sh --doctor and validate every referenced source or ticket.

### TV-1224 - Define use-specific image permissions
**PLANNED** · Low · S · P1 · Depends: none · Lanes: shared-domain/earth/policy
- **Run:** code-low · Why: immutable types and refusal rules are pinned.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `shared/.../earth/EarthPolicy.kt` (new package).
- **Spec:** Implement immutable descriptor, cache key, allowed-use enum and typed refusal reasons from Imagery in shared/earth. Require explicit permission, unexpired edition and geographic coverage before resolution.
- **Accept:** A display-only source fails export and region requests. Edition, style and density isolate cache entries. Unknown use always fails closed.
- **Verify:** Run scripts/check.sh shared '*EarthPolicy*'.

### TV-1225 - Select the simplest free viewing source
**PLANNED** · Med · M · P1 · Depends: TV-1220, TV-1221, TV-1222, TV-1224 · Lanes: shared-domain/earth/registry
- **Run:** code · Why: source selection order over reviewed descriptors.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `shared/.../earth/EarthRegistry.kt` (new).
- **Spec:** Populate a reviewed allowlist from the three reports. Select one permitted source per area by scale and rights. Prefer direct anonymous EPSG:3857 raster requests. If none qualify retain installed art and document the gap. No user-provided hosts or funded infrastructure.
- **Accept:** Inject mock overlapping coverages, expired licence, overzoom and empty registry. Verify ordering and that no URL is built for a denied request.
- **Verify:** Run scripts/check.sh shared '*EarthRegistry*'.

### TV-1226 - Translate tile matrix coordinates
**PLANNED** · Low · S · P1 · Depends: TV-1224, TV-801 · Lanes: compose-ui/explore-map/earth-grid
- **Run:** code-low · Why: coordinate arithmetic with exact corner fixtures.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/map/EarthGrid.kt` (new), reusing `OsmTileMath.kt`.
- **Spec:** Adapt existing TileKey and MapCameraState using explicit matrix origin, resolution and tile size. Wrap x only at a global seam, clip y to Mercator bounds. Reject incompatible regional grids for direct display.
- **Accept:** Test NW/SE corners, 256/512 density, row/column order, antimeridian and polar limits with synthetic tiles.
- **Verify:** Run scripts/check.sh composeApp '*EarthGrid*'.

### TV-1227 - Load visible imagery within one shared budget
**PLANNED** · Med · M · P1 · Depends: TV-1226, TV-1225 · Lanes: compose-ui/explore-map/earth-fetch, compose-ui/explore-map/earth-provider, file/osm-tile-controller
- **Run:** code · Why: shared cache extraction, cancellation and provider failure rules.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/map/OsmTileController.kt`, `composeApp/.../explore/map/ImageBudget.kt` and `EarthTileLoader.kt` (new).
- **Spec:** Extract neutral cancellation and LRU mechanics from `OsmTileController` with separate policies. Put all decoded map images behind one budget: 48 MiB on Android and iOS, 64 MiB on Web and desktop. Expose a reservation that the globe picture and globe tiles also use. Deduplicate identical in-flight requests and reject wrong MIME or dimensions. Bind the reviewed endpoint with the selected descriptors and existing platform HTTP adapters: build paths from vetted templates, reject off-list redirects and never attach Tripventory authentication. Follow the contract's retry rules; CARTO keeps its own automatic retries. An empty registry stays usable.
- **Accept:** Mock rapid pan, 401/403/429, offline, huge decode, slow old response after switch and eviction. Assert at most four requests, zero startup work and no automatic imagery retry. With Explore tiles and a globe reservation open together, total decoded bytes stay under the cap. Assert exact fixture requests, no GPS or account fields and denied origins rejected. Live checks only for approved origins.
- **Verify:** Run scripts/check.sh composeApp '*EarthLoader*' and scripts/check.sh composeApp '*OsmTile*'.

### TV-1229 - Switch Explore between Atlas, Map, Satellite and Hybrid
**PLANNED** · Med · M · P1 · Depends: TV-1227 · Lanes: compose-ui/explore-map/layers, compose-ui/explore-map/credits, file/explore-interactive-map-pane
- **Run:** ui · Why: layer control and credits are judged in captures.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/ExploreInteractiveMapPane.kt`, `composeApp/.../explore/map/EarthLayers.kt` and `EarthCredit.kt` (new), seven locale files.
- **Spec:** Use `ExploreInteractiveMapPane` and the existing basemap slot. Keep camera, selection, pins, filters and list unchanged. Hybrid uses approved vector labels above imagery. Show Satellite and Hybrid only when TV-1225 has a source permitted for display; with none, the control looks as it does today. Outside a source's area keep the choice, show Atlas and say "No satellite images here". Leave in-flight window mode offline. Add one credit control outside the bottom sheet and navigation, reused by every Earth surface: aerial or satellite, edition, metres per pixel if known, and capture date or "date unknown".
- **Accept:** Register phone/wide captures with partial coverage, failed tile and switch mid-pan. No dark tint on imagery, blank map, hidden attribution or second gesture handler. An empty registry hides both choices. Open the credit with TalkBack and keyboard; a previous credit disappears only with its pixels, including mixed-source frames. Test tags: `explore-layer-<layer>`, `explore-layer-unavailable`, `earth-credit`.
- **Verify:** Run scripts/check.sh composeApp '*EarthLayers*' and scripts/check.sh composeApp '*EarthCredit*'.

### TV-1231 - Frame attractions by geometry
**PLANNED** · Low · S · P1 · Depends: TV-801 · Lanes: compose-ui/explore-map/sight-bounds
- **Run:** code-low · Why: bounding-box arithmetic with pinned padding.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/map/EarthSightFrame.kt` (new).
- **Spec:** Fit approved polygons or bounding boxes with 12% padding and safe insets. For point-only records use existing detail zoom capped by source. Compute minimal longitude span across the seam. Never infer property boundaries.
- **Accept:** Pin a building, an island crossing 180°, a large park and invalid geometry. All valid vertices remain visible.
- **Verify:** Run scripts/check.sh composeApp '*EarthSightFrame*'.

### TV-1232 - Show imagery on Explore attraction details
**PLANNED** · Med · M · P1 · Depends: TV-1229, TV-1231 · Lanes: compose-ui/explore/sight, file/explore-sight-map
- **Run:** ui · Why: sight framing and return path are judged in captures.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/ExploreSightMap.kt`.
- **Spec:** Reuse ExploreSightMap and the layer control on explicit tap. Support outline, full-screen and return to same list position. No auto-download on feed cards. Keep Atlas when HD unavailable.
- **Accept:** Capture mountain, city, island and missing geometry. Verify a tap selects the right ID, coverage badge and restored scroll on back. Test tags: `sight-map-expand`, `sight-map-layer`, `sight-map-close`.
- **Verify:** Run scripts/check.sh composeApp '*EarthSight*'.

### TV-1233 - Align runway and replay overlays with aerial imagery
**PLANNED** · Med · M · P1 · Depends: TV-1229, TV-1217, TV-1219 · Lanes: compose-ui/airport/runway
- **Run:** ui · Why: overlay legibility and alignment are judged in captures.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../airport/AirportRunwayMap.kt`.
- **Spec:** Reuse Earth basemap, units, labels and source credit under Airport Profile. Switch to imagery without refitting and keep strip lines legible at both scales. Preserve track gaps.
- **Accept:** Inspect KRK and ALC if approved, synthetic otherwise. Compare runway endpoints against independent control points, report residuals and suppress misregistered overlay beyond documented source uncertainty. Test tags: `airport-runway-layer`, `airport-runway-misaligned`.
- **Verify:** Run scripts/check.sh composeApp '*EarthAirport*'.

### TV-1234 - Define the portable imagery manifest
**PLANNED** · Low · S · P1 · Depends: TV-1224, TV-1223 · Lanes: shared-domain/earth/manifest
- **Run:** code-low · Why: versioned format with pinned fields and rejection cases.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `shared/.../earth/EarthManifest.kt` (new), read by the app and written by the TV-1235 script.
- **Spec:** Implement versioned local manifest with source, edition, coverage, CRS, scale, use grants, credit, byte counts, expiry and SHA-256 per object. Canonicalize order and reject duplicate keys, traversal or unexpected URLs.
- **Accept:** Synthetic round trip, bad digest, unsupported version, expired licence and oversized input. Keep all bulk assets outside Git.
- **Verify:** Run scripts/check.sh shared '*EarthManifest*'.

### TV-1235 - Prepare a local region from authorized files
**PLANNED** · Med · M · P1 · Depends: TV-1234, TV-1221, TV-1222 · Lanes: scripts/earth-raster
- **Run:** ops · Why: reproducible command-line conversion with hash checks.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `scripts/earth/prepare_region.py`, `scripts/tests/test_earth_raster.py` (new), `scripts/check-digest.sh`.
- **Spec:** Build a local-only reproducible raster conversion command using available open geospatial tooling outside the app. Clip an explicit AOI, reproject georeferenced inputs to Web Mercator, preserve alpha and no-data, produce bounded pyramids and manifest. No service crawling.
- **Accept:** Run tiny synthetic sheet twice and compare pixel/manifest hashes. Test seam, cloud mask, unknown projection and input byte cap. Provide exact invocation and tool versions.
- **Verify:** Run python3 -m unittest discover -s scripts/tests -p 'test_earth_raster*.py' with synthetic local inputs; add the same line to scripts/check-digest.sh so CI runs it, and confirm a nonzero test count.

### TV-1236 - Resolve globe tile residency across graphics backends
**PLANNED** · High · M · P1 · Depends: TV-1191, TV-1227, TV-1234 · ReleaseRequires: TV-1197 · Lanes: compose-ui/globe/imagery
- **Run:** arch · Why: no texture strategy is chosen yet; decide it from measured platform limits.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../globe/` renderer and shader programs from #921, `docs/architecture/GLOBE_RENDERING_ENGINE.md`.
- **Spec:** In the existing globe renderer compare a bounded texture atlas with projected clipped surface patches. Measure real shader limits, seam error and texture churn across Skia, AGSL and legacy fallback. Implement the smallest viable shared residency boundary, document the choice and keep old render path. Take all texture memory from the TV-1227 budget, including the bundled globe picture.
- **Accept:** Use a numbered synthetic grid at poles, horizon and seam. Require ≤1 px shared-edge error, bounded live textures, no GPU readback in gestures, and fallback on context loss. Record device gaps. Total decoded images stay within the platform cap while Explore tiles are cached.
- **Verify:** Run scripts/check.sh composeApp '*GlobeResidency*'.

### TV-1237 - Refine the visible globe without flicker
**PLANNED** · Med · M · P1 · Depends: TV-1236 · Lanes: compose-ui/globe/imagery
- **Run:** code · Why: level selection with pinned hysteresis and fade.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../globe/GlobeLod.kt` (new).
- **Spec:** Resolve visible globe patches with the shared policy. Choose level from projected texel size, use 20% hysteresis and 180 ms parent-to-child fade. Keep parent through missing siblings. Suppress fade for reduced motion.
- **Accept:** Record fast zoom, reverse, cache eviction and sparse local patch. One outstanding fetch per key and no view of the back hemisphere.
- **Verify:** Run scripts/check.sh composeApp '*GlobeLod*'.

### TV-1238 - Use a verified local image pack
**PLANNED** · Med · M · P1 · Depends: TV-1235, TV-1237 · Lanes: compose-ui/globe/local
- **Run:** code · Why: verified local reads through the existing texture path.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../globe/GlobeLocalPack.kt` (new).
- **Spec:** Bind validated local pack reads to the same texture path. Restrict reads to manifest members and the current viewport. Release descriptors on close and react to deletion. Keep this independent of managed regional downloads.
- **Accept:** Toggle airplane mode mid-zoom and swap editions. Detect corruption and fail to installed art with preserved camera and attribution.
- **Verify:** Run scripts/check.sh composeApp '*GlobeLocal*'.

### TV-1239 - Register permitted imagery with existing region storage
**PLANNED** · Med · M · P2 · Depends: TV-1238, TV-834 · Lanes: compose-ui/explore-map/offline
- **Run:** code · Why: extends the existing region manager with rights and atomic install.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/map/OfflineRegions*.kt` from TV-834.
- **Spec:** Extend TV-834 for licensed packages with declared size, explicit opt-in, resume, atomic install and deletion. No background prefetch, no bulk tile service requests. Keep partial downloads non-drawable.
- **Accept:** Quota, interruption, expired rights and checksum failure preserve the working edition. Region removal invalidates both renderers.
- **Verify:** Run scripts/check.sh composeApp '*EarthRegions*'.

### TV-1240 - Animate a continuous Earth dive and pullback
**PLANNED** · Med · M · P1 · Depends: TV-1237, TV-1209 · Lanes: compose-ui/globe/camera
- **Run:** code · Why: pinned camera maths with drift limits.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../globe/EarthDive.kt` (new).
- **Spec:** Add pure keyframes to the existing camera timeline. Interpolate log distance with smoothstep, shortest quaternion arc, and screen-space target lock at handoff. Crossfade to the aligned tangent plane only inside the valid overlap. Reverse uses the same path.
- **Accept:** Measure ≤2 px target drift during handoff at three aspect ratios. Check poles, seam, antipodal move, seek, interrupt and immediate reduced-motion finish.
- **Verify:** Run scripts/check.sh composeApp '*EarthDive*'.

### TV-1241 - Connect takeoff, cruise and approach in HD
**PLANNED** · Med · M · P1 · Depends: TV-1240, TV-1218, TV-1233 · Lanes: compose-ui/flight/preview-camera
- **Run:** ui · Why: timing across three shots is judged in captures.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../flight/preview/WindowCamera.kt`, `composeApp/.../flight/preview/FlightFilm.kt` (new).
- **Spec:** Compose a 30 s default preview with 5 s departure, 18 s cruise and 7 s arrival. Use airport-wide framing unless selected, animate plane along illustrative segments, keep provenance and enable skip. Never force online access.
- **Accept:** Scrub each boundary with/without selected ends, offline and lost network. Return from Free without replaying. Ensure projected aircraft and route coincide. Test tags: `flight-film-play`, `flight-film-skip`.
- **Verify:** Run scripts/check.sh composeApp '*EarthFlight*'.

### TV-1242 - Fly from globe to an attraction
**PLANNED** · Med · M · P1 · Depends: TV-1240, TV-1232 · Lanes: compose-ui/explore/sight
- **Run:** ui · Why: presets are pinned; framing is judged in captures.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/ExploreSightMap.kt`, `composeApp/.../explore/map/SightShot.kt` (new).
- **Spec:** Add Fly here to the expanded sight map. Keep a single canvas active. Camera distance is 1.6 × the sight frame diagonal. Presets: `ISLAND` looks straight down with no orbit; `PEAK` and `VOLCANO` look 30° down and orbit 90° in 12 s; everything else looks 45° down and orbits 30° in 6 s. Restore the exact camera on exit.
- **Accept:** Check missing HD, interruption, keyboard back, reduced motion and wide layout. Register three distinct category captures. Test tags: `sight-fly`, `sight-fly-stop`.
- **Verify:** Run scripts/check.sh composeApp '*EarthFly*'.

### TV-1243 - Decode bounded elevation samples
**PLANNED** · Low · S · P1 · Depends: TV-1234 · Lanes: shared-domain/earth/elevation
- **Run:** code-low · Why: bilinear sampling with hand-computed fixtures.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `shared/.../earth/EarthElevation.kt` (new).
- **Spec:** Support local GLO-30 derivatives only. Keep vertical datum, source spacing and void mask. Bilinear interpolate valid neighbours, reject unknown conversions, avoid interpolating through voids.
- **Accept:** Flat ocean, ramp, negative elevation, void corner and shared tile edge. Compare against hand-computed heights.
- **Verify:** Run scripts/check.sh shared '*EarthElevation*'.

### TV-1244 - Qualify a bounded terrain surface
**PLANNED** · High · M · P1 · Depends: TV-1243, TV-1236 · Lanes: compose-ui/globe/terrain
- **Run:** arch · Why: no mesh strategy is chosen yet; decide it from measured platform limits.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../globe/GlobeTerrain.kt` (new), `docs/architecture/GLOBE_RENDERING_ENGINE.md`.
- **Spec:** Choose a patch mesh strategy after comparing shared edge stitching and skirts on current Compose targets. Use real scale, common datum, frustum culling and screen-space error. Keep flat imagery on incapable devices. Do not fork the camera or introduce buildings.
- **Accept:** Benchmark ridge, valley, shore, horizon and missing patch. Record triangle and frame budgets by platform, seam artifacts, memory pressure and failover under repeated disposal.
- **Verify:** Run scripts/check.sh composeApp '*GlobeTerrain*'.

### TV-1245 - Explain terrain masking in window advice
**PLANNED** · Med · M · P1 · Depends: TV-1243, TV-1206 · Lanes: shared-domain/flight-preview/occlusion, compose-ui/flight/window-preview
- **Run:** ui · Why: pinned line-of-sight calculation plus an explanation judged in captures.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `shared/.../flight/preview/WindowOcclusion.kt` (new), `composeApp/.../flight/preview/WindowPreviewPanel.kt`, seven locale files.
- **Spec:** Consume elevation samples along the aircraft-to-sight chord with curvature in the common datum. Step no coarser than available cell spacing within a bounded local corridor. If sample budget or coverage is insufficient return unknown. Exclude only definitely blocked sights and show why. In the preview, show blocked sights in a collapsed "Hidden by mountains" list. Read elevation only while the preview is visible, recompute once per route edition and cancel on exit.
- **Accept:** Synthetic ridge hides the low sight while a high peak remains visible. Missing datum, void and unknown aircraft altitude never imply clear weather or guaranteed visibility. Capture phone and wide with a ridge that flips the advice, a void that changes nothing, and a removed pack that resets it. No elevation read at startup. Test tag: `flight-preview-hidden`.
- **Verify:** Run scripts/check.sh shared '*WindowOcclusion*' and scripts/check.sh composeApp '*WindowTerrain*'.

### TV-1246 - Extend the registered Motion globe with geographic shots
**PLANNED** · Med · M · P1 · Depends: TV-1194, TV-535, TV-528 · Lanes: compose-ui/motion/globe
- **Run:** code · Why: extra camera presets on the registered scene, with seek tests.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `composeApp/.../motion/scenes/` globe scene from TV-1194, `shared/.../domain/motion/MotionSchemaRegistry.kt`.
- **Spec:** Build on TV-1194. Add orbit, frame, chase and overhead presets via the existing component registry and generated schema. Inputs are approved anchors, duration and normalized progress only. Keep v1 hashes stable.
- **Accept:** At frames 0, middle and last compare sequential and random seeks including backward jumps. Reject non-finite poses and private coordinates in editorial payloads.
- **Verify:** Run scripts/check.sh composeApp '*MotionEarth*'.

### TV-1247 - Validate assets against the exact film revision
**PLANNED** · Low · S · P1 · Depends: TV-1234, TV-528 · Lanes: shared-domain/motion/earth-assets
- **Run:** code-low · Why: hash and permission checks with pinned failure cases.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `shared/.../domain/motion/MotionEarthAssets.kt` (new).
- **Spec:** Bind ordered local object hashes, approved use, credits and edition to immutable project revision. Recheck before encoding. Disallow access to display-only cache, paths or arbitrary remote asset references.
- **Accept:** An edited source, revoked permission, changed revision or missing credit blocks export with a specific object ID. Order changes alone preserve canonical hash.
- **Verify:** Run scripts/check.sh shared '*MotionEarthRights*'.

### TV-1248 - Plan shot coverage before local rendering
**PLANNED** · Med · M · P1 · Depends: TV-1246, TV-1247, TV-1238, TV-1240 · Lanes: compose-ui/motion/earth-assets
- **Run:** code · Why: deterministic asset selection with a zero-network proof.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `composeApp/.../motion/artifacts/` shot planner (new).
- **Spec:** Evaluate each output camera at native cadence, union visible keys by edition, resolve local parents deterministically and freeze the selected set. Check disk and rights before rendering. Expose a missing-area list and explicit re-preview on lower detail.
- **Accept:** Offline 2700-frame run with a fake source records zero network calls. Missing middle tile blocks unapproved substitution. Reordered seeks preserve source IDs.
- **Verify:** Run scripts/check.sh composeApp '*MotionEarthPack*'.

### TV-1249 - Define runway versus distance comparison
**PLANNED** · Low · S · P1 · Depends: TV-1216, TV-528 · Lanes: shared-domain/motion/earth-comparison
- **Run:** code-low · Why: typed input and arithmetic with exact expected values.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `shared/.../domain/motion/MotionRunwayComparison.kt` (new).
- **Spec:** Add a typed comparison input using SI values and verified identities. Distinguish strip length, end-to-end distance and observed track. Derive ratios before rounding, forbid invalid denominator and unsupported superlatives.
- **Accept:** Synthetic 3700 m vs 400 m gives 9.25. Verify seven-locale formatting, unit conversion, tied ranks and actual-vs-scheduled labels.
- **Verify:** Run scripts/check.sh shared '*MotionRunway*'.

### TV-1250 - Draw runway highlights and route counters
**PLANNED** · Med · M · P1 · Depends: TV-1249, TV-1246 · Lanes: compose-ui/motion/earth-comparison
- **Run:** ui · Why: label placement over moving imagery is judged in frames.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `composeApp/.../motion/scenes/RunwayComparisonScene.kt` (new), `composeApp/.../motion/scenes/MotionSceneRegistry.kt`.
- **Spec:** Compose existing TV-528 counters, flag labels and aircraft trace on geographic anchors. Use original neutral plane art unless type verified. Highlight physical ends and show scale only on overhead shots. Keep rank and distance outside platform controls.
- **Accept:** Check 4:5 and 9:16 start/mid/end, moving labels, long names, tie, dark terrain and reduced motion. Verify exact final values and no marker drift.
- **Verify:** Run scripts/check.sh composeApp '*MotionRunway*'.

### TV-1251 - Build the repeatable 45 second countdown fixture
**PLANNED** · Low · S · P1 · Depends: TV-1249, TV-526 · Lanes: shared-domain/motion/countdown
- **Run:** code-low · Why: synthetic fixture with exact frame ranges.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `shared/src/jvmTest/.../domain/motion/` countdown fixture and test (new).
- **Spec:** Extend the existing ten-route fixture as a separate version with Film frame ranges, explicit tie, parallel traces in one slot, seven locales, private-data-free IDs and end hold. Do not overwrite the original golden.
- **Accept:** Validate all 2700 frames partition exactly once, ten unique slots, final totals and schema rejects an invented component. Keep fixture synthetic.
- **Verify:** Run scripts/check.sh shared '*MotionCountdown*'.

### TV-1252 - Bind approved route evidence to editorial facts
**PLANNED** · Med · M · P1 · Depends: TV-516, TV-1249 · Lanes: backend-motion/public-facts/earth
- **Run:** code · Why: extends the existing public resolver with expiry and scope rules.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `backend/.../motion/application/catalogue/`.
- **Spec:** Extend the existing public resolver with endpoints, source date, distance method, schedule validity and airport geometry. Preserve exclusions for unsupported and expired data. Require reviewed global scope before claiming a worldwide record.
- **Accept:** A stale airline listing, seasonal closure, missing timetable or ambiguous airport cannot produce a current commercial ranking. Test pending proofs and scoped alternative titles.
- **Verify:** Run scripts/check.sh backend '*MotionRouteFacts*'.

### TV-1253 - Preview an owner-only satellite reel
**PLANNED** · Med · M · P1 · Depends: TV-1250, TV-1251, TV-1252, TV-1248, TV-517, TV-529 · Lanes: compose-ui/motion/editor
- **Run:** ui · Why: Studio template controls are judged in captures.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `composeApp/.../motion/` owner Studio from TV-517 and TV-529, seven locale files.
- **Spec:** Offer the countdown template in desktop Studio, select approved public subjects, review ordering, revise headline, choose shot and replay exact revision. Display coverage and licence issues inline. Keep synthetic examples visibly marked.
- **Accept:** Deny ordinary identity and private lookup, edit one slot, verify new revision and unchanged prior preview. Inspect both formats including hook, transition and final credits. Test tags: `motion-earth-template`, `motion-earth-coverage`, `motion-earth-approve`.
- **Verify:** Run scripts/check.sh composeApp '*MotionEarthStudio*'.

### TV-1254 - Qualify the local owner reel end to end
**PLANNED** · Med · M · P1 · Depends: TV-1253, TV-549, TV-518, TV-522, TV-531 · Lanes: tests/motion-release/earth
- **Run:** ui · Why: decoded output is compared with preview frames by eye.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** Motion release tests and `docs/implementation/status/TV-1254.md`.
- **Spec:** Run both portrait formats through the qualified desktop adapter after explicit confirmation. Decode frame count, timestamps, silent streams, cover, captions, credits and random samples. Check cancellation, seven-day cleanup and network isolation.
- **Accept:** Require 2700 video frames at 60 fps, no audio, no unapproved assets or screen capture. Compare preview landmark locations and final stats. Retain measured report, no production claim on fake encoder.
- **Verify:** Run scripts/check.sh composeApp '*MotionEarthExport*'.

### TV-1255 - Qualify interactive preview on device
**PLANNED** · Med · M · P0 · Depends: TV-1192, TV-1211 · Lanes: tests/earth/device
- **Run:** ui · Why: device timing, memory and captures on real hardware.
- **Contract:** [Verification](../architecture/EARTH_PREVIEW.md#verification).
- **Touch:** `docs/implementation/status/TV-1255.md`, preview performance test.
- **Spec:** Reuse the upstream device matrix. Measure baseline and preview on the same build and route across Android, iOS and Web. Compare cold launch, p50/p95 frame time, peak decoded bytes and retained textures after ten open-close cycles. Record hardware and thermal state.
- **Accept:** No imagery at startup, no growing retained textures, target 60 fps with 30 fps fallback and ≤5% median inactive-screen regression across five paired trials. Publish missing evidence explicitly.
- **Verify:** Run scripts/check.sh composeApp '*FlightPreviewPerf*'.

### TV-1256 - Verify HD and terrain in the app
**PLANNED** · Med · M · P1 · Depends: TV-1241, TV-1242, TV-1244, TV-1245, TV-1255 · Lanes: tests/earth/qualification
- **Run:** ui · Why: layer, terrain and failure behaviour on real hardware.
- **Contract:** [Verification](../architecture/EARTH_PREVIEW.md#verification).
- **Touch:** `docs/implementation/status/TV-1256.md`, Earth qualification test.
- **Spec:** Run the same device protocol on a coast, mountain, city and island. Switch layers during network loss. Check byte cap, denial, credits, screen-reader list, thermal fallback and no extra requests on unrelated screens.
- **Accept:** Record signed-off coverage matrix by use, compare to no-HD build, disable only unsupported layers. Keep the offline preview independently releasable.
- **Verify:** Run scripts/check.sh composeApp '*EarthQualification*'.

### TV-1257 - Orbit summits and fly over terrain
**PLANNED** · Med · M · P2 · Depends: TV-1244, TV-1242 · Lanes: compose-ui/explore/sight
- **Run:** ui · Why: orbit framing over terrain is judged in captures.
- **Contract:** [Imagery](../architecture/EARTH_PREVIEW.md#imagery).
- **Touch:** `composeApp/.../explore/map/SightShot.kt`.
- **Spec:** Add opt-in terrain to the expanded map. Orbit around actual summit coordinates at constant target, clip below-surface poses and let drag interrupt. Fall back to the same overhead frame when unavailable.
- **Accept:** Test ridge, missing elevation, extreme tilt and reduced motion. No hidden animation after leaving. Record phone and wide captures. Test tags: `sight-terrain`, `sight-terrain-unavailable`.
- **Verify:** Run scripts/check.sh composeApp '*EarthOrbit*'.

### TV-1258 - Replay confirmed road trips and saved journeys
**PLANNED** · Med · M · P2 · Depends: TV-1240 · Lanes: compose-ui/journeys/replay
- **Run:** code · Why: ordered stops and gaps on an existing camera.
- **Contract:** [Integration](../architecture/EARTH_PREVIEW.md#integration-with-open-branches).
- **Touch:** `composeApp/.../RoadTripMapHandoff.kt`, `composeApp/.../journeys/JourneyReplay.kt` (new).
- **Spec:** Use ordered saved stops or GPX geometry in the same camera. Draw gaps and unknown order without connecting them. Preserve stop IDs and transport type. Never infer a flight for a road leg or credit visits.
- **Accept:** Revisit a city twice, cross the date line, include an unordered group and verify no phantom line or saved activity changes.
- **Verify:** Run scripts/check.sh composeApp '*EarthJourney*'.

### TV-1259 - Add deterministic mountain flyovers
**PLANNED** · Med · M · P2 · Depends: TV-1244, TV-1248 · Lanes: compose-ui/motion/earth-terrain
- **Run:** code · Why: terrain shots with seek parity and frozen data.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `composeApp/.../motion/scenes/` terrain scene (new).
- **Spec:** Register terrain orbit and ridge crossing as optional public shots. Freeze height edition and bounds in the same pack, export at real scale. Preserve overhead option when data unavailable after explicit revision.
- **Accept:** Check seek parity at ridge line, clipped horizon, expired DSM and watermark attribution. Ensure no online sampling in frame loop.
- **Verify:** Run scripts/check.sh composeApp '*MotionEarthTerrain*'.

### TV-1260 - Match an Earth dive to a local owner shot
**PLANNED** · Med · M · P2 · Depends: TV-1253, TV-1247 · Lanes: compose-ui/motion/editor
- **Run:** code · Why: local media matching with strict access and rights checks.
- **Contract:** [Film](../architecture/EARTH_PREVIEW.md#film).
- **Touch:** `composeApp/.../motion/` owner Studio and desktop media picker.
- **Spec:** Allow one explicitly selected rights-cleared original still or silent clip in desktop preview, align a manual anchor, bearing and crop to the final geographic pose. Use local opaque handles, strip location metadata, reject unsupported decoders and audio tracks. No upload or indexing of private media.
- **Accept:** Test revoked local access, relink by digest, mismatched file, cancellation and no path in script or archive. Require preview approval and the same export gates before output.
- **Verify:** Run scripts/check.sh composeApp '*MotionEarthMatch*'.

### TV-1265 - Carry previewed sights into Flight Mode
**PLANNED** · Med · M · P2 · Depends: TV-1262 · Lanes: compose-ui/explore/flight-mode, shared-domain/flight-preview/handoff
- **Run:** ui · Why: merges planned and live lists in one panel, judged in captures.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../explore/FlightMode.kt`, `shared/.../flight/preview/PreviewHandoff.kt` (new), seven locale files.
- **Spec:** When Flight Mode opens within the scheduled window of one flight, offer "Use the sights from your flight". The user confirms; nothing starts GPS by itself. Show planned sights under "Coming up", ordered by distance along the route, and remove each one when the live position has passed it by 20 km. The live position always decides the side. If the aircraft is more than 50 km from the planned route, hide the planned list and say "Your flight is on a different route". Without GPS keep the approximate times and label them.
- **Accept:** On-route, 60 km off-route, no GPS fix, two overlapping flights (ask which one), a diverted flight and app restart. Works in airplane mode. No visit is credited and the preview is not stored as an observed track. Test tags: `flight-window-planned`, `flight-window-planned-off-route`.
- **Verify:** Run scripts/check.sh shared '*PreviewHandoff*' and scripts/check.sh composeApp '*FlightMode*'.

### TV-1266 - Name city lights on night flights
**PLANNED** · Med · S · P2 · Depends: TV-1262 · Lanes: compose-ui/flight/best-window
- **Run:** ui-lite · Why: the existing card, night-score formula, list limit and states are pinned; inspect captures.
- **Contract:** [Flight](../architecture/EARTH_PREVIEW.md#flight).
- **Touch:** `composeApp/.../flight/preview/BestWindowCard.kt`, seven locale files.
- **Spec:** Consume TV-1205 `WindowAdviceResult.nightCitySights` and optional `nightAdvice`; the shared engine owns eligibility, canonical dedup, scoring and missing-clock behavior. Show up to three under "City lights", separate from the daylight/Sun verdict. When supplied, show the separate night recommendation; never recompute scores or replace daylight advice in the UI.
- **Accept:** Full night, dusk in mid-flight, polar day, no city in range, a capital that is also a Top City (listed once) and no clock (no section). The daylight verdict is unchanged. Test tag: `flight-best-window-city-lights`.
- **Verify:** Run scripts/check.sh composeApp '*BestWindow*'; verify real night/mixed/no-clock card captures.

## E10 - Explore: The Living Atlas (high product priority)

Owner-directed (2026-12-12, OD-37). Contracts: [product](../product/EXPLORE_LIVING_ATLAS.md) and [technical](../architecture/EXPLORE_ARCHITECTURE.md); every ticket links the one section it needs. P0 = map, Been/Want, signature art and automatic visits; P1 = lenses, album, exports and motion, shippable independently. Tier is reasoning risk, not priority.

**Start in parallel, no prerequisites:** TV-800 (map stack), TV-805 (index), TV-806 (Want + state), TV-812 (art registry), TV-813 (art renderer), TV-819 (visit profiles). **Remaining gates:** TV-888 (qualified zero-cost tiles; everything else proceeds on ATLAS), TV-871 (actual art pilot choice before shards), TV-889 (per-platform GPS evidence and release); TV-885 rejected Memory Scan, TV-886 postponed. **Critical paths:** map `805 → 801/804 → 808 → 809/810 → 811 → 836`; art `812/813 → 870 → 869 → 871 → 890 → 40 shards → 817 → 836`; visits `819 → 820/821 → 822 → 823/824 → 825 → 889`.

**Reuse, do not rebuild:** catalogue and UNESCO import (TV-230–233/293/294), place snapshot and offline store (TV-260–262), check-in and entity page (TV-235/284), Discovery Inbox (TV-256), GPX review (TV-254/279), set reads and hunts (TV-327/335/336/353), evaluator (TV-330), archive and privacy (TV-271/272), screen states (TV-391), Studio and Motion (TV-270/503/535).

### TV-1144 - Copy public attraction pin coordinates
**IMPLEMENTED** · Med · XS · P2 · Depends: none · Lanes: explore/place-coordinate-copy
- **Run:** code · Why: existing place card and clipboard pattern; phone and desktop evidence independently reviewed.
- **Vision:** [Map-first Explore](../product/PRODUCT_VISION.md) and [OD-37/OD-58](../architecture/OWNER_DECISIONS.md). A traveller can paste the same public catalogue pin into another map or a message without retyping the displayed coordinates.
- **Scope:** Only active attraction cards with valid coordinates. A separately labelled copy action writes locale-independent decimal degrees to the local clipboard; success appears only after confirmed write. Retain the map link.
- **Non-goals:** No private/GPS positions, visit or score changes, public share links, new requests, routing, or changes to coordinates.
- **Accept:** From Explore → attraction card, verify the existing map action and copy action coexist, clipboard contains only the pin, and missing/invalid coordinates are not copied. Use both phone and desktop Chromium plus applicable registered evidence.

### TV-800 - Qualify the OSM basemap stack and tile source
**PLANNED** · High · S · P0 · Depends: none · Lanes: docs/explore-map-stack
- **Contract:** [Map surface, TV-800 decision rule](../architecture/EXPLORE_ARCHITECTURE.md#map-surface)
- **Touch:** New `docs/architecture/EXPLORE_MAP_DECISION.md`; throwaway spike branches only (no product code, no `libs.versions.toml` change).
- **Spec:** Spike candidates A and B from the decision rule on Android, iOS and Web/Wasm against the `ExploreMap` contract with 2,000 synthetic markers. Measure pan/zoom frame times, marker lock to the basemap, memory, cold start, offline behaviour, accessibility. Draft the quiet Tripventory style in the candidate's style format. Price tiles at 1k/10k/100k MAU and list licence, attribution, cache/offline and data-processing terms.
- **Accept:** Decision record names qualified MapLibre or shared Compose fallback, marker path, tile source, style ownership, pinned versions, attribution/cache/privacy terms and cost scenarios. Evidence for Android, iOS and Web/Wasm. TV-888 records exact compliant zero-cost selection under OD-38; escalate only exceptions. No dependency merged in this spike.
- **Verify:** Decision record review; `scripts/check-changed.sh`

### TV-888 - Record qualified zero-cost OSM stack and provider evidence
**PLANNED** · High · XS · P0 · Depends: TV-800 · Lanes: docs/explore-map-approval
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md) (OD-38/51/58).
- **Touch:** `OWNER_DECISIONS.md` qualification evidence.
- **Spec:** Qualify CARTO for the non-commercial hobby deployment under OD-58. Apply OD-38 and TV-800: MapLibre only if all three platform tests pass; otherwise shared Compose. Record exact stack/version, compliant tile source, attribution, cache/offline terms, data processing and zero incremental spend. No public OSM production raster endpoint. Escalate only fees, unresolved rights/privacy or scope exceptions; no repeat stack vote.
- **Accept:** Positive platform and provider evidence, documented zero-cost selection and no unresolved rights/privacy issue; otherwise keep ATLAS fallback and record blocker; move TV-888 to EXTERNAL CONFIG REQUIRED if no compliant option can be qualified. TV-802 requires positive evidence. If CARTO fails qualification, keep TV-836 blocked. ATLAS stays available for development and error/offline fallback only; not an approved usable first release.
- **Execution:** Consume TV-800 exact three-platform dossier; apply OD-38/51 without a repeat spike/vote. Independently validate matching provider terms, attribution/cache/offline/privacy and zero incremental cost at declared use; record evidence/version and blockers, keep ATLAS fallback if unqualified. No public OSM production raster endpoint or unapproved reduced-scope release.
- **Verify:** TV-800 qualification dossier and independent terms/privacy review.

### TV-805 - Build the pure Explore index: filter, sort, cluster and count
**PLANNED** · High · M · P0 · Depends: none · Lanes: shared-domain/explore-index
- **Contract:** [Catalogue index](../architecture/EXPLORE_ARCHITECTURE.md#catalogue-index) · [derived status](../architecture/EXPLORE_ARCHITECTURE.md#explore-state)
- **Touch:** New `shared/.../explore/{ExplorePlace,ExploreQuery,ExploreIndex,ExploreState,GeoBounds}.kt` + common tests.
- **Spec:** Implement pinned local index, including actual-evidence interval and intent projection, filters/sorts, component-aware serial bounds, deterministic clustering, explicit unmapped results and geodesic within/along; no network or new evaluator.
- **Accept:** Property tests: mapped IDs counted once, global total includes unmapped, component-only viewport, exact counts, antimeridian, max-zoom collisions, stable keys, historical import after Want, same-day/unknown dates, repeat visit and correction; benchmark 20k.
- **Verify:** `scripts/check.sh shared '*Explore*'`

### TV-801 - Build the shared Explore map: camera, gestures and atlas basemap
**PLANNED** · High · M · P0 · Depends: TV-805 · Lanes: compose-ui/explore-map/core
- **Contract:** [Map surface](../architecture/EXPLORE_ARCHITECTURE.md#map-surface)
- **Touch:** New `composeApp/.../explore/map/{MapCameraState,ExploreMap,AtlasBasemap,MapNodeLayer}.kt`; reuse `map/WorldMapData.kt`, `map/AntimeridianUnwrap.kt`.
- **Spec:** Implement `MapCameraState`, `ExploreMap` and the `ATLAS` basemap exactly as pinned, on all three platforms from common code. Draw `MapNode`s with a placeholder dot/ring (TV-818 swaps in art). Call `onSettled` once per gesture end and on integer-zoom change. Keep the existing static maps untouched.
- **Accept:** Common tests: project/unproject round-trip, wrap at ±180°, fit bounds across the antimeridian, zoom clamps, keyboard and wheel, settle fires once. 2,000 nodes pan without a per-frame query. Focus order follows prominence; every node has a content description.
- **Verify:** `scripts/check.sh composeApp '*ExploreMap*'` && `TASK=compileKotlinWasmJs scripts/check.sh composeApp`

### TV-804 - Feed the Explore index from the place snapshot
**PLANNED** · High · S · P0 · Depends: TV-805 · Lanes: backend-places/snapshot, shared-domain/place-snapshot, file/place-snapshot-service
- **Contract:** [Catalogue index, Snapshot](../architecture/EXPLORE_ARCHITECTURE.md#catalogue-index)
- **Touch:** `JdbcPlaceSnapshotRepository`, `PlaceSnapshotService`, `shared/.../api/PlaceSnapshotModels.kt`, `offline/places/PlaceSnapshotCodec.kt`, new `explore/ExploreCatalogue.kt` (snapshot → `ExploreIndex`).
- **Spec:** Extend TV-261 snapshot with canonical active attraction/UNESCO edition, full country memberships, localized names/fallback, art key, verified components, profile version and eligibility; null coordinates remain unmapped. Maintain TVPL1 compatibility during rolling update, version/invalidate TVPL2, reuse existing store and city search. Resolve referenced alias conflicts via owner decision, no silent merge.
- **Accept:** Real canonical count parity with TV-293/294, active/closed/historical and nullable geometry, component-only views, all seven locales/fallback, stale edition/profile, old client/server compatibility, quota and invalidation. No duplicate canonical ID.
- **Verify:** `scripts/check.sh backend '*PlaceSnapshot*'` && `scripts/check.sh shared '*PlaceOffline*'` && `scripts/check.sh shared '*Explore*'`

### TV-806 - Store private Want and serve the Explore state
**PLANNED** · High · M · P0 · Depends: none · Lanes: backend-places/want, file/personal-archive
- **Contract:** [Want](../architecture/EXPLORE_ARCHITECTURE.md#want) · [Explore state](../architecture/EXPLORE_ARCHITECTURE.md#explore-state)
- **Touch:** Flyway `V806__place_want.sql`; new `backend/.../explore/{api,application,infrastructure/jdbc}`; archive export/import and account erasure; `shared/.../api/ExploreStateModels.kt`; `docs/api/EXPLORE_STATE.md`.
- **Spec:** Implement private Want intent episodes and revisioned explicit set/clear/fulfilment-link/history-delete actions; return bounded current evidence summaries, revision-bound paged history and edition/revision through existing footprint, not ingestion time. Canonical merges, archive/erase and idempotency per pinned contract.
- **Accept:** Historical import cannot fulfil newer Want; ambiguous same-day/undated stays open, explicit link valid only to active qualifying evidence, repeat visit fulfils Go again, delete/correct/restore recompute; stale toggle cannot overwrite newer intent; cross-account, archive, erase and unchanged TP.
- **Verify:** `scripts/check.sh backend '*Explore*'` && `scripts/check.sh backend '*Account*'`

### TV-807 - Keep Want working offline
**PLANNED** · High · M · P0 · Depends: TV-805, TV-806 · Lanes: shared-domain/offline-want, file/sync-mutation-service, file/travel-data-api
- **Contract:** [Want, Offline](../architecture/EXPLORE_ARCHITECTURE.md#want) · [client `ExploreState`](../architecture/EXPLORE_ARCHITECTURE.md#explore-state)
- **Touch:** `shared/.../offline/OfflineMutationStreams.kt`, `backend/.../sync/SyncMutationService`, new `composeApp/.../ExploreStateStore.kt`, `TravelDataApi`.
- **Spec:** Extend existing causal outbox with revisioned intent operations and account-scoped evidence overlay, explicit conflict handling; merge pending visit/stop/create/edit/delete/restore without losing surviving evidence. Atomic edition/revision refresh and stale label.
- **Accept:** Offline retries, reordered multi-device mutations, uncertain client clock, stale clear, duplicate operations, delete one of two visits, historical import, account switch, quota and conflict recovery; no cross-user leak or fabricated fulfilment.
- **Verify:** `scripts/check.sh shared '*Offline*'` && `scripts/check.sh backend '*Sync*'` && `scripts/check.sh composeApp '*ExploreState*'`

### TV-808 - Open Explore on a map with a synchronized list
**PLANNED** · High · M · P0 · Depends: TV-801, TV-804, TV-807 · Lanes: compose-ui/explore/map-shell, file/explore-screen, file/app-route
- **Contract:** [Explore layout](../product/EXPLORE_LIVING_ATLAS.md#explore-layout) · [Map](../product/EXPLORE_LIVING_ATLAS.md#map)
- **Touch:** `composeApp/.../explore/ExploreScreen.kt` (becomes a thin switch), new `composeApp/.../explore/{ExploreMapScreen,ExplorePlaceList,ExploreCounterLine,ExploreViewModel}.kt`, `AppRoute.kt`, 7 locales.
- **Spec:** Map view by default; the existing hub becomes the Collections view (`#/explore/collections`), all legacy routes still resolve. Phone: three-stop sheet; wide: side pane. One `ExploreViewModel` holds camera, query and selection; map settle re-queries the index; row tap centres the map; selection and camera survive a detail visit. Counter line from `Counts`. Accept the existing Collections `Browse in Explore` action as a preselected UNESCO facet and carry it into the map/list view without resetting filters. Load only `PlaceOfflineCatalogue.exploreCatalogue` validated editions; retain previous valid copy on refresh failure. Clusters as progress rings (placeholder art until TV-818). Full list mode works with the map hidden; states via `common/ScreenStates.kt`.
- **Accept:** List and map counting nodes agree for all mappable IDs; unmapped separately visible in global list, component-only area, maximum zoom collision, antimeridian, offline/stale/empty fallback, selection restore, seven locales, 48dp/200% text and Web smoke.
- **Verify:** `scripts/check.sh composeApp '*Explore*'` && `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-809 - Unify Explore place actions
**PLANNED** · Med · M · P0 · Depends: TV-808 · Lanes: compose-ui/explore/actions, file/entity-card, file/App.kt
- **Execution:** Actions plus the marker preview exceed the 500 net LOC maximum. TV-824 still depends on TV-822 and TV-826 still depends on TV-810, so neither consumer is independently ready; moving the preview to TV-897 does not delay them. This ticket keeps the full Been/Want acceptance suite. TV-897 keeps the preview acceptance suite.
- **Contract:** [Been and Want](../product/EXPLORE_LIVING_ATLAS.md#been-and-want)
- **Touch:** New `composeApp/.../explore/{PlaceActions,ExploreBulkWant}.kt`, `EntityDetailPage.kt`, `ExplorePlaceList.kt`, 7 locales.
- **Spec:** Reuse HumanCheckInSheet for Been; Want intent set/clear and Go again through TV-807. Derive fulfilment only from actual qualifying evidence, no routine prompt; optional explicit fulfilment link for ambiguous chronology and private history delete/reset. Bulk Want only, exact undo. One shared action model for the list and the entity page.
- **Accept:** Four accessible states, historical import after Want does not fulfil it, same-day ambiguous remains open, repeat visit and correction/delete, offline conflict, no TP from Want, bulk undo.
- **Verify:** `scripts/check.sh composeApp '*Explore*'` && `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-897 - Show Explore marker previews and serial components
**IMPLEMENTED** · Med · M · Depends: TV-809
- **Delivered:** [PR #317](https://github.com/mkordas/tripventory/pull/317) and [TV-897 status](status/TV-897.md). Component accessibility follow-ups do not reopen the original feature.
- **Contract:** [Map, Tap a marker](../product/EXPLORE_LIVING_ATLAS.md#map)
- **Touch:** New `composeApp/.../explore/ExplorePlacePreview.kt`, `map/EntityGeometryMap.kt` (reuse), `TravelDataApi` (existing entity detail).
- **Spec:** Compact preview card: canonical art key, name, country, rarity, official UNESCO kind independently of attraction category, up to three set names, distance when a location is known, Been/Want buttons from TV-809, link to the entity page. For `componentCount > 1` load components from the existing entity detail and draw them from zoom 10; they select the parent property. No visit from proximity, no summit inference.
- **Accept:** Serial and transboundary property; overlapping markers cycle on repeated tap; component load failure keeps the preview usable; returning from the entity page restores the preview; one row per canonical property everywhere.
- **Verify:** `scripts/check.sh composeApp '*Explore*'`

### TV-810 - Filter, sort and search places on the map
**PLANNED** · Med · M · P0 · Depends: TV-808 · Lanes: compose-ui/explore/filters
- **Contract:** [Finding places](../product/EXPLORE_LIVING_ATLAS.md#finding-places)
- **Touch:** New `composeApp/.../explore/{ExploreFilterBar,ExploreSortMenu,ExploreLayers}.kt`, `OmniSearchBar.kt`, 7 locales.
- **Spec:** Reuse search/filter contracts, `UnescoKindFacet`, `UnescoKindFilterBar` (All UNESCO explicitly selects all three; clear removes only that facet), and curated city layer from OD-11 snapshot separately from attraction index, public filter/camera restore; private status, personal set IDs and exact-location-derived camera never silently exported. Airport context and density TV-891. Stable local sort, no uncurated city progress. Accept an optional canonical system-set scope and collected/missing filter from TV-828/336; preserve the scope on map/list switches without exporting personal state.
- **Accept:** Every filter/sort has a common test through the view model; empty result offers "clear filters" and "search everywhere"; unknown dates sort last; existing Omni-Search behaviour and tests unchanged; no uncurated city shown as progress.
- **Verify:** `scripts/check.sh composeApp '*Explore*'`

### TV-802 - Add the qualified CARTO tile basemap behind the map contract
**PLANNED** · High · M · P0 · Depends: TV-801, TV-888 · Lanes: compose-ui/explore-map/osm, file/libs-versions
- **Run:** review · Needs: vision, render · Why: extend native smoke fixtures and inspect Android and iOS tile alignment and fallback against the existing map contract.
- **Resume:** Keep the [shared layer and Web coverage from #466](status/TV-802.md). Add synthetic native smoke tests and record the remaining device evidence. Keep live CARTO disabled in CI, PR previews and unqualified native builds. TV-836 owns live qualification.
- **Contract:** [Map surface](../architecture/EXPLORE_ARCHITECTURE.md#map-surface); [`EXPLORE_MAP_DECISION.md`](../architecture/EXPLORE_MAP_DECISION.md) (TV-800).
- **Touch:** `composeApp/.../explore/map/OsmBasemap*.kt` and, only if the record says so, thin platform adapters; `gradle/libs.versions.toml` only as approved in TV-888.
- **Spec:** Implement the qualified CARTO basemap behind the existing map contract exactly as TV-888 states: tile fetch with bounded memory and only provider-permitted disk caching, attribution, cross-fade with `ATLAS` at the pinned zoom, automatic failover to `ATLAS` on error/offline. If the record selects per-platform adapters, split this ticket into one ticket per platform before coding.
- **Accept:** Android, iOS and Web show synthetic tiles frame-locked to markers; airplane mode and a failing tile host fall back without an error screen; permitted cache is bounded and evicts; attribution is visible on tiles; no tile request carries account data; Web console clean. Use the existing owner-only Web origin for Web. Native builds use `ATLAS` outside synthetic tests until TV-836 verifies the TV-888 restrictions for each platform under the [OD-58 extension](../architecture/OWNER_DECISIONS.md#tv-888-od-38-explore-basemap-qualification-evidence-2026-12-17).
- **Verify:** `scripts/check.sh composeApp '*ExploreMap*'` && `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; record synthetic Android/iOS device smoke in the status file. Synthetic fixtures only; live verification belongs to TV-836 and is not required to complete TV-802.

### TV-803 - Author the quiet Tripventory dark map style
**PLANNED** · Med · S · P0 · Depends: TV-888 · Lanes: ops/explore-style
- **Contract:** [Map](../product/EXPLORE_LIVING_ATLAS.md#map); [`EXPLORE_MAP_DECISION.md`](../architecture/EXPLORE_MAP_DECISION.md).
- **Touch:** Style source in the format and location the decision record names.
- **Spec:** Paper-like land, soft water, hairline borders, minimal labels (countries, major cities, then towns from zoom 9), no POI icons, no commercial points. Dark style matched to `TripventoryTheme`. Labels follow the UI language where the tile source supports it, else the local name. Configure qualified CARTO style selection or style source only where the decision record supports and permits it.
- **Accept:** Miniatures and cluster rings keep ≥ 3:1 contrast on land, water, forest and urban fills in the dark style; screenshots at zoom 4/8/12/16 for five reference cities in the status file; Required provider and map-data attribution intact.
- **Verify:** Screenshot review in the PR with synthetic tile fixtures only. Live style verification belongs to TV-836 and is not required to complete TV-803. Never use live CARTO in CI or PR previews.

### TV-812 - Write the art registry, per-place briefs and shard plan
**PLANNED** · High · M · P0 · Depends: none · Lanes: catalogue-art/registry, docs/explore-art
- **Contract:** [Registry and briefs](../architecture/EXPLORE_ARCHITECTURE.md#registry-and-briefs)
- **Touch:** Sharded catalogue-art/registry/<shard>.tsv, briefs, deterministic registry generator/test; existing illustration keys, canonical catalogue edition.
- **Spec:** Generate pinned canonical manifest and shard ownership, per-place briefs (2–4 defining features, ≥2 factual references with rights, viewpoint, tokens), preserve aliases and resolve outstanding identity conflicts. Split oversized shards before claim; use disjoint registry and pack chunks.
- **Accept:** Exact bijection, no missing/duplicate/alias IDs, deterministic regeneration, each shard ≤45 or explicit split, complete briefs, source/rights spot audit and no shared write contention.
- **Verify:** `python3 scripts/generate-art-registry.py --check` && `./gradlew -q verifyStaticDataPolicy`

### TV-813 - Build the place-art format, pack compiler and shared renderer
**PLANNED** · High · M · P0 · Depends: none · Lanes: compose-ui/place-art/renderer, catalogue-art/tooling
- **Contract:** [Asset format](../architecture/EXPLORE_ARCHITECTURE.md#asset-format) · [Renderer](../architecture/EXPLORE_ARCHITECTURE.md#renderer)
- **Touch:** New `shared/.../art/{PlaceArtSvgSubset,PlaceArtPack}.kt`, `composeApp/.../art/{PlaceArt,PlaceArtRasterizer,PlaceArtStore}.kt`, Gradle task `:composeApp:placeArt` (`pack`), `scripts/place-art.sh`; three hand-made fixture drawings.
- **Spec:** Strict SVG-subset parser (rejects anything outside the subset), binary pack writer/reader with chunking and index, lazy LRU store, and `PlaceArt` with three LODs, four ink states, rarity frame, ribbon, postmark and `progress` ink-in as pinned. Emblem placeholder for missing art. Expose `CollectorMark.Place` for Studio/Motion.
- **Accept:** Malformed, oversized and out-of-subset files rejected with a precise message; pack round-trip; golden renders for 3 LODs × 4 states × light/dark identical on JVM and consistent on Android, iOS and Wasm; low-memory eviction; no path data in `.kt`; pack chunks `< 512 KB`.
- **Verify:** `scripts/check.sh shared '*PlaceArt*'` && `scripts/check.sh composeApp '*PlaceArt*'` && `./gradlew -q verifyStaticDataPolicy`

### TV-870 - Add the art validator, contact sheets and recognition test
**PLANNED** · High · M · P0 · Depends: TV-812, TV-813 · Lanes: catalogue-art/validator
- **Contract:** [Quality gates](../architecture/EXPLORE_ARCHITECTURE.md#quality-gates)
- **Touch:** `:composeApp:placeArt` (`validate`, `sheet`), `scripts/place-art.sh`, new `catalogue-art/REVIEW.md` (reviewer procedure for G3/G4).
- **Spec:** Implement G1 and G2 (rasterised 32×32 silhouette IoU against the whole edition, `sibling_of` exemptions), per-shard and `--final` modes, contact-sheet PNGs, and a recognition-test generator that emits for each place the ICON render plus five shuffled candidate names and records the independent reviewer's answer in the bound per-place artwork-review evidence before updating the registry. Verify actual renderer/direction, SVG, place, brief and factual-review bindings and G1–G4 evidence per the architecture contract. Add a CI job that runs `validate` on changed shards.
- **Accept:** Fixtures: an unreviewed near-duplicate pair blocks G2; a visually illegible essential silhouette fails G1; an incomplete other shard does not fail a shard run; `--final` fails on any non-`REVIEWED` row or stale/missing bound evidence (including an edited SVG with updated registry hash, changed direction, brief or renderer version); sheets are deterministic; the recognition candidates never leak the answer by order or filename.
- **Verify:** `scripts/place-art.sh validate --shard fixtures/01` && `scripts/check.sh composeApp '*PlaceArt*'`

### TV-869 - Run the three-direction art pilot
**PLANNED** · High · M · P0 · Depends: TV-870 · Lanes: catalogue-art/pilot, docs/explore-art
- **Contract:** [Signature art](../product/EXPLORE_LIVING_ATLAS.md#signature-art) · [Place art](../architecture/EXPLORE_ARCHITECTURE.md#place-art)
- **Touch:** New `catalogue-art/pilot/{engraved,papercut,poster}/*.svg`, `catalogue-art/pilot/COMPARISON.md` with rendered sheets.
- **Spec:** Draw the same eight hard subjects (lattice tower, cathedral among similar cathedrals, ruin, old town, peak, waterfall, serial-property motif, abstract cultural landscape) in three directions: engraved stamp, paper-cut diorama, geometric poster. Render each in the real UI at 24/48/128 dp, ghost and inked, dark UI on the map and independent palette samples in a stamp sheet. Report per direction: recognisability (G4 result), cost per icon, how well a second author can match it.
- **Accept:** Owner-ready comparison in the PR with a recommendation. If no direction reaches the bar, say so plainly and propose the alternative (commissioned illustrator for hero places, or a tighter style) rather than proceeding.
- **Verify:** `scripts/place-art.sh sheet --shard pilot` + comparison review

### TV-871 - Approve the signature art direction
**EXTERNAL CONFIG REQUIRED** · High · XS · P0 · Depends: TV-869 · Lanes: docs/explore-art-approval
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md) (OD-37).
- **Touch:** `OWNER_DECISIONS.md` approval evidence.
- **Spec:** Present three actual rendered TV-869 pilot directions and proposed golden set; owner picks one or rejects all. OD-39 explicitly requires the real comparison first.
- **Accept:** Recorded choice from the actual pilot. No shard starts before it.
- **Verify:** Owner selection from rendered pilot.

### TV-890 - Draw the golden set and freeze the style guide
**PLANNED** · Med · M · P0 · Depends: TV-871 · Lanes: catalogue-art/golden, docs/explore-art
- **Run:** art · Why: approved golden SVG direction, actual rendered comparison and review.
- **Resume:** Reuse the four merged pilot SVG experiments and review record from [PR #316](https://github.com/mkordas/tripventory/pull/316); continue the remaining golden set and style guide, not a second pilot.
- **Contract:** [Golden-set execution](../explore-art/GOLDEN_SET_EXECUTION.md#execution-order) · [Place art](../architecture/EXPLORE_ARCHITECTURE.md#place-art) · [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract)
- **Touch:** New `catalogue-art/STYLE.md`; golden sources in their assigned shard folders; pinned budgets in `EXPLORE_ARCHITECTURE.md`.
- **Spec:** In the approved direction, finish 24 golden places spanning every category and the hardest look-alike families. Freeze `STYLE.md`: construction rules, tone usage, LOD rules, do/don't pairs, the fixed 12-hue accent palette, final budgets. Golden places count once in their shards. Use the fixed 24 and existing approved direction; Brugge is a style reference, not a 25th golden place.
- **Execution:** Reuse the protected originals unchanged; use vetted pilot studies as references only. Sketch from merged DRAFT briefs in a non-production scratch area, calibrate the first contrasting batch, then have the owner review renders in the PR. Original golden SVGs use the lightweight owner review record, without a two-source licence dossier. Require factual readiness only before production promotion, not claim or sketch; keep unresolved high-risk visual decisions separate.
- **Accept:** Golden 24 pass G1–G4; one further icon drawn from `STYLE.md` alone by a different session is indistinguishable in style (recorded); golden renders committed as the reference for later review.
- **Verify:** Before promotion: `python3 scripts/generate-art-registry.py --check --require-ready --shard golden`; on CI/cloud: `scripts/place-art.sh validate --shard golden`.

### TV-818 - Show the miniatures everywhere a place appears
**PLANNED** · Med · M · P0 · Depends: TV-809, TV-813, TV-897 · ReleaseRequires: TV-817 · Lanes: compose-ui/place-art/consumers, compose-ui/explore-map/core, compose-ui/explore/preview, compose-ui/explore/actions, file/collectible-emblems, file/world-set-card, file/entity-card, file/trophy-card, file/discovery-prompts
- **Contract:** [Signature art, Where it appears](../product/EXPLORE_LIVING_ATLAS.md#signature-art) · [Renderer](../architecture/EXPLORE_ARCHITECTURE.md#renderer)
- **Touch:** `composeApp/.../explore/map/MapNodeLayer.kt`, `ExplorePlaceList.kt`, `ExplorePlacePreview.kt`, `EntityDetailPage.kt`, `WorldSetCard.kt`, `map/CollectedLandmarkLayer.kt`, `achievements/TrophyCard.kt`, `DiscoveryPromptsSection.kt`.
- **Spec:** Replace category emblems with `PlaceArt` on map pins (GLYPH), cluster rings (top member), list rows and preview (ICON), entity hero (PLATE), set and collection members, trophy member strips and Discovery Inbox suggestions. Emblems stay on filter chips and as explicitly labelled category fallback for places without reviewed originals outside the first featured edition. State, rarity frame and ribbon come from the renderer.
- **Accept:** TV-336 member tiles use the same PlaceArt renderer and state vocabulary; correct canonical art and aliases, four states, no jank, labelled category fallback outside the featured edition, never credited as an original, accessible descriptions; preview and existing detail both wired; release still requires TV-817.
- **Execution:** Use `PlaceArt(size=…)`/`PlaceArtRasterizer` and `ArtLod.forSize`/`forSizePx`; target GLYPH ≤28dp, ICON 29–72dp, PLATE >72dp. Render at actual layout size, no consumer-specific LOD policy. Shared ATLAS overlay works independently of optional OSM; if a qualified TV-800 adapter exists, reuse its exact marker path. Resolve canonical artKey/aliases, existing four-state evidence and rarity/ribbon only. Keep declared narrow consumer lanes; split into claimable integration slices only when useful, with the same release gate. No new visit inference or artwork. HIGH visual/performance review; TV-817 remains the staged release gate.
- **UI reference:** Use Living Atlas signature art: optically centered recognizable glyphs, cluster ring/top member clear at map zoom and no marker jitter; consistently aligned icon rows and large unobstructed hero, visible state/ribbon independent of colour. Keep category filter emblems; labelled category fallback outside the featured edition. Compare actual map/list/preview/detail/set/trophy/discovery outputs at target sizes and four states, dark UI, dense map and scroll; never trade touch targets or legibility for art.
- **Verify:** `scripts/check.sh composeApp '*PlaceArt*'` && `scripts/check.sh composeApp '*Explore*'`

### TV-881 - Ink a place in with a dated postmark when it is collected
**PLANNED** · Med · S · P0 · Depends: TV-818 · IntegratesWith: TV-333 · Lanes: compose-ui/place-art/moment
- **Run:** ui · Needs: vision, render · Why: collection moment judged on captures.
- **Contract:** [After the trip, The moment](../product/EXPLORE_LIVING_ATLAS.md#after-the-trip)
- **Touch:** New `composeApp/.../explore/InkInMoment.kt`; hook after successful manual `HumanCheckInSheet` on detail and Memory Hunt. Automatic receipt trigger is owned by TV-822/824 and the postcard action by TV-835.
- **Spec:** On the first confirmed manual Been, animate `PlaceArt(progress)` from ghost to inked (≈ 1.2 s), stamp the postmark (date, or "some time" when undated) and offer "Continue" and "Undo" for a single manual visit. Do not display a postcard placeholder. One moment at a time; several new places queue into a single summary. Reduced motion: static inked art with postmark. For a non-featured place without reviewed art, use its labelled category emblem and the same dated state; do not invent artwork, evidence or dates.
- **Accept:** Fires once when a manual visit inks a previously unvisited place; a rejected duplicate leaves the original visit intact without replaying the animation, including after reload; undated visit shows no invented date; undo reverts state and art; accessible announcement; does not block navigation.
- **Verify:** `scripts/check.sh composeApp '*InkIn*'`; Chromium must confirm the real duplicate submission returns 409, retains one visit with no second animation, and supports failed/retried Undo, with exact phone and desktop captures without the postcard control.

### TV-817 - Gate the featured art edition for the first Explore release
**PLANNED** · Med · M · P0 · Depends: TV-890 · Lanes: catalogue-art/coverage
- **Run:** ops · Why: exact 24-key validation and existing evidence binding; independent vision reviewer checks the gallery fallback.
- **Tier:** Med, because the 24 golden keys, the rejection rules and the evidence binding are pinned.
- **Contract:** [Quality gates](../architecture/EXPLORE_ARCHITECTURE.md#quality-gates), OD-58.
- **Touch:** Named featured-set manifest from the [fixed TV-890 golden edition](../explore-art/GOLDEN_SET_EXECUTION.md#execution-order), art validator/test, release qualification wiring and status evidence.
- **Spec:** Release-scope validation uses the exact 24 canonical art keys of the fixed golden edition and rejects missing, duplicate, non-canonical or stale-reviewed entries. Reuse unchanged G1–G4 and REVIEWED evidence binding; do not dilute `--final`, which still covers the full active catalogue in TV-901. Other places keep their pins and show a labelled category emblem if no reviewed original exists.
- **Accept:** Scoped gate fails when one featured key is replaced even if the manifest still has 24 entries, or any featured original/evidence is missing/stale; all 24 reviewed originals present and denominator visible; verify an unfeatured place is discoverable with the fallback; category emblems never count as originals. No visit, points, canonical ID, artwork direction or visibility changes.
- **Verify:** Scoped validator negative fixtures + real phone and desktop gallery for a featured original and an unfeatured fallback; existing full-validator contract tests still pass.

### TV-901 - Complete the full-catalogue original-art audit
**IMPLEMENTED** · Med · S · P2 · Depends: TV-837, TV-838, TV-839, TV-840, TV-841, TV-842, TV-843, TV-844, TV-845, TV-846, TV-847, TV-848, TV-849, TV-850, TV-851, TV-852, TV-853, TV-854, TV-855, TV-856, TV-857, TV-858, TV-859, TV-860, TV-861, TV-862, TV-863, TV-864, TV-865, TV-866, TV-867, TV-868, TV-872, TV-873, TV-874, TV-875, TV-876, TV-877, TV-878, TV-879 · Lanes: catalogue-art/coverage
- **Evidence:** [TV-901](status/TV-901.md) · [Full edition audit](../explore-art/campaign/TV-901.tsv) · [Final approval](../explore-art/campaign/G5-04.json).
- **Run:** art · Why: runs the existing final validator over every shard.
- **Tier:** Med, because the existing `--final` gate defines done.
- **Contract:** [Quality gates](../architecture/EXPLORE_ARCHITECTURE.md#quality-gates), OD-58.
- **Spec:** Run existing `--final` for the whole edition, resolve cross-shard near-duplicates and failures, and record the full denominator with version-bound G1–G4 evidence. This deferred quality milestone does not gate the first owner-only Explore release.
- **Accept:** 100% of active canonical attractions `REVIEWED`; no category fallback counted as original; full contact sheets linked; removal/merge updates the registry and evidence together.
- **Verify:** `scripts/place-art.sh validate --final` and static data policy.

### TV-819 - Curate automatic-visit profiles for places
**PLANNED** · High · M · P0 · Depends: none · Lanes: catalogue-data/gps-visit-profiles, file/place-snapshot-service
- **Contract:** [Profiles](../architecture/EXPLORE_ARCHITECTURE.md#profiles)
- **Touch:** New `catalogue/gps-visit-classes.tsv`, sharded `catalogue/gps-visit-profiles/` resources, `scripts/generate-gps-visit-profiles.py` (+ test), loader in `shared/.../explore/autovisit/VisitProfile.kt`; `PlaceSnapshotService` exports `autoVisit`.
- **Spec:** Versioned reviewed visit-zone polygons/multipolygons or defensible circles, exclusion zones, dwell/accuracy/motion, source rights and point role; explicit compatible overlap pairs, safe suggestion zones, default SUGGEST only where reviewed safe, otherwise OFF. Sync profile bundle/version; no auto from representative pins or unreviewed classes.
- **Accept:** Road/hotel overlap, adjacent and nested attractions, antimeridian, invalid/excluded geometry, unsafe/closed, transboundary/peak/cave/serial review only, profile invalidation and no AUTO without individually reviewed safe zone.
- **Verify:** `python3 scripts/generate-gps-visit-profiles.py --check` && `scripts/check.sh shared '*AutoVisit*'` && `scripts/check.sh backend '*PlaceSnapshot*'`

### TV-820 - Detect visits on the device from live location fixes
**PLANNED** · Med · M · P0 · Depends: TV-805, TV-819 · Lanes: shared-domain/auto-visit
- **Run:** code · Why: a pure detector inside the pinned contract.
- **Tier:** Med, because [the detector contract](../architecture/EXPLORE_ARCHITECTURE.md#detector) pins containment, exclusions, fix rules and rearm.
- **Contract:** [Detector](../architecture/EXPLORE_ARCHITECTURE.md#detector)
- **Touch:** New `shared/.../explore/autovisit/{AutoVisitDetector,GeofencePlanner,LocationFix,VisitReceipt}.kt` + replay fixtures in common tests.
- **Spec:** Implement pinned pure detector with uncertainty-disc containment, exclusions, independent fresh monotonic fixes, overlap compatibility, bounded memory and geofence rearm planner. Uncertain profiles or overlapping incompatible candidates only suggest; skip Been/suppressed/OFF; no raw disk samples.
- **Accept:** Replay true visits and drive-through, train, flyover, hotel next door, jitter, duplicate/out-of-order samples, mock, gaps, uncertain overlaps, explicitly compatible nested places, border suggestion, sparse geofence/rearm, restart and consent reset.
- **Verify:** `scripts/check.sh shared '*AutoVisit*'`

### TV-821 - Record automatic visits through the existing visit service
**PLANNED** · Med · M · P0 · Depends: TV-819 · Lanes: backend-places/auto-visit, file/visit-episode-service, file/personal-archive, file/sync-mutation-service
- **Run:** secure · Why: location-derived writes through the visit service.
- **Tier:** Med, because the receipt, consent epochs, expiry and revocation are pinned in [Commit](../architecture/EXPLORE_ARCHITECTURE.md#commit).
- **Contract:** [Commit](../architecture/EXPLORE_ARCHITECTURE.md#commit)
- **Touch:** `visits/domain/VisitEpisode.kt` (`GPS_AUTOMATIC`), `VisitEpisodeService`, `VisitController`, Flyway `V821__auto_visit_consent_receipt_tombstone.sql`, `sync/SyncMutationService`, archive/erasure, `docs/api/AUTO_VISITS.md`.
- **Spec:** Add GPS_AUTOMATIC receipt, consent epochs separating standing foreground and background intervals, revisioned suppress/reset and atomic undo via existing visits/outbox. Server validates capture interval and profile, idempotency under timeline lock, first-visit dedup and explicit revocation. Natural expiry allows qualified prior receipts within 14 days; revoked epochs cancel unsynced awards. Receipt self-asserted, no raw coordinates.
- **Accept:** Expiry vs revoke while offline, cross-device stale consent, duplicate across local dates, old receipt after reset, profile withdrawal, manual visit wins, archive/erase, no raw coordinate fields/logs; same TP as ordinary visit.
- **Verify:** `scripts/check.sh backend '*AutoVisit*'` && `scripts/check.sh backend '*Visit*'` && `scripts/check.sh backend '*Account*'`

### TV-822 - Detect visits while the app is open and in Android Travel Mode
**PLANNED** · High · M · P0 · Depends: TV-820, TV-821, TV-807 · Lanes: platform/location-android, compose-ui/auto-visit/engine
- **Run:** arch · Why: Android background behavior implementation can start with pinned contract and native CI; actual device evidence remains required for completion.
- **Contract:** [Platform](../architecture/EXPLORE_ARCHITECTURE.md#platform)
- **Touch:** New `composeApp/.../autovisit/{AutoVisitEngine,LocationSource}.kt` (common), `androidApp/.../{TravelModeGeofenceService,TravelModeBootReceiver}.kt`, `AndroidManifest.xml`; reuse `AndroidGpsLocationRecorder`.
- **Spec:** Wire shared engine and Android foreground/Travel Mode location via reviewed profile bundle and existing outbox; region hints wake bounded verification bursts, expiry/stop/revoke distinct, account partitioned queued coordinate-free receipts, no raw disk samples. Verify actual OS APIs/dependency approval; foreground fallback on restrictions.
- **Ink-in handoff:** Connect the first accepted automatic receipt to the existing TV-881 hook after sync; suppress replay and duplicate events. Keep automatic Undo/suppression in TV-824.
- **Accept:** Offline qualified receipt sync after expiry, revoke cancels, foreground and background consent distinct, sparse movement rearm, reboot/force-stop/denied/approximate permissions, account switch, no silent always-on tracking.
- **Verify:** `scripts/check.sh composeApp '*AutoVisit*'`; Android device run recorded in the status file

### TV-823 - Add iOS Travel Mode with region monitoring
**PLANNED** · Med · M · P0 · Depends: TV-822 · Lanes: platform/location-ios
- **Run:** secure · Why: apply the iOS region budget, expiry and revocation contract with native lifecycle and real-device checks.
- **Contract:** [Platform](../architecture/EXPLORE_ARCHITECTURE.md#platform)
- **Touch:** `composeApp/src/iosMain/.../IosTravelModeMonitor.kt`, `IosDeviceLocationRecorder.kt`, `Info.plist` usage strings (7 locales).
- **Spec:** Implement iOS region monitoring under actual supported permission/OS lifecycle, ≤18 plus reserved rearm; bounded burst, expiry/revocation, foreground fallback, no Swift product code. Explicitly document force-quit/OS wake limits.
- **Accept:** Real-device true and missed wakes, reboot/termination/force-quit, permission changes, expiry and revoke, sparse/dense regions, foreground fallback and seven locales.
- **Verify:** `scripts/run-ios-xcode-tests.sh`; iOS device run recorded in the status file

### TV-824 - Switch automatic visits on, see receipts and undo them
**PLANNED** · Med · M · P0 · Depends: TV-822, TV-809 · Lanes: compose-ui/auto-visit/controls, compose-ui/settings/auto-visit
- **Run:** secure · Needs: vision, render · Why: consent, permissions, receipts and undo for location data.
- **Tier:** Med, because consent states and controls are pinned in [automatic visits](../product/EXPLORE_LIVING_ATLAS.md#automatic-visits).
- **Contract:** [Automatic visits](../product/EXPLORE_LIVING_ATLAS.md#automatic-visits)
- **Touch:** New `composeApp/.../autovisit/{AutoVisitSettings,TravelModeSheet,AutoVisitReceiptCard}.kt`, `settings/`, `DiscoveryPromptsSection.kt`, `timeline/LifeLogbookPanel.kt`, 7 locales.
- **Spec:** Show default-off foreground consent and separately enabled Travel Mode (finite or explicit until-off), status/pause/stop/revoke, expiry/extend, receipts and sync status, explain self-asserted evidence and visit still reveals place. Undo/suppression management and reset for auto visits/dismissed suggestions; no old receipt resurrection. One-tap uncertain review.
- **Consent flow:** Two separate switches, both off by default: automatic visits while the app is open, and Travel Mode. Travel Mode opens one full-screen in-app disclosure before any system prompt; only its affirmative button starts Travel Mode, while back, dismiss or leaving counts as no. A duration is chosen there (default 7 days). Turning off, letting it expire and revoking are explained as different actions. Show every engine state, including paused with its reason, refused background start, "open the app" and "another device took over" (`needsRenewal`).
- **Disclosure text:** Plain words in all seven locales: Tripventory uses **location in the background, even when the app is closed or not in use**, to notice arrival at curated places and record the visit; exact positions stay on the device; the place, time and accuracy of a detected visit synchronize with the account; how to turn it off. Name every feature that uses background location, claim no advertising or analytics use, and link the privacy policy. It is separate from terms and other consents.
- **Permissions:** Ask only from the user's action, one step at a time: precise location, notifications, then background location with its own explanation (Android 11+ opens system settings). Handle denied, denied permanently, approximate only, "while using the app", notifications or the Travel Mode channel off, phone location off, and later revocation. Each has a short explanation and a link to the right settings page; nothing asks again by itself, and foreground detection keeps working where allowed. Move the request out of `startTravelMode`, so no prompt can appear before the disclosure.
- **Google Play:** Prepare, without submitting, in `docs/ops/STORE_READINESS.md`: the background-location declaration for Travel Mode as the single declared feature and why the foreground is not enough, the `location` foreground-service declaration, the script for the short demonstration video (feature, disclosure, system prompt), Data safety answers and the privacy-policy section on background location and automatic visits. Check the current rules in the live console: [background location](https://support.google.com/googleplay/android-developer/answer/9799150), [prominent disclosure](https://support.google.com/googleplay/android-developer/answer/11150561), [foreground services](https://support.google.com/googleplay/android-developer/answer/13392821), [Data safety](https://support.google.com/googleplay/android-developer/answer/10787469). The manifest permission alone triggers the declaration, also while the feature is switched off, so no build containing `ACCESS_BACKGROUND_LOCATION` may be uploaded before the declaration is ready; otherwise the release build must leave the permission out. Add a release check on the merged release manifest that fails while it contains the permission without the recorded declaration; until then this is only a written rule in the checklist. Submission and approval stay owner actions.
- **Accept:** The status never says that Travel Mode is on while no place is watched: without reviewed profiles it cannot be switched on, or a separate state says that no supported place is available yet. On a phone, signing out while a check is running stops it and its status at once, and a second account sees no consent, place or receipt of the first (left open by case 12 of the TV-822 [device test](../testing/TRAVEL_MODE_DEVICE_TEST.md)). No system prompt before the affirmative disclosure action, and no consent stored after back or dismiss; every permission path above is tested; disclosure, declaration text, privacy policy and actual behaviour agree. Default off, actual AUTO no tap, SUGGEST needs confirmation; undo/reset, expired offline pending vs revoked, permission denial, until-off reminder, no raw location claim beyond auto samples, accessibility and 7 locales.
- **Verify:** `scripts/check.sh composeApp '*AutoVisit*'`

### TV-825 - Qualify automatic visits in the field on Android and iOS
**PLANNED** · Med · M · P0 · Depends: TV-823, TV-824 · Lanes: tests/auto-visit, docs/auto-visit-qualification
- **Run:** ops · Why: prepare the protocol, deterministic fixtures and field checklist first; real per-platform device samples and operator participation remain mandatory for completion.
- **Tier:** Med, because sample sizes, targets and the fallback (narrow the scope or ship switched off) are pinned.
- **Contract:** [Detector](../architecture/EXPLORE_ARCHITECTURE.md#detector) · [Platform](../architecture/EXPLORE_ARCHITECTURE.md#platform)
- **Touch:** New `docs/testing/AUTO_VISIT_QUALIFICATION.md`; calibrated values back into `EXPLORE_ARCHITECTURE.md` and the profile files; feature flag default off.
- **Spec:** Calibrate with pilot ≥30 positive/60 negative labelled events, then independent held-out field qualification per platform ≥100 true visits and ≥300 non-visits spanning compact profiles, dense/sparse areas, overlaps, transport, indoor/urban canyon and OS versions. Report precision/recall with confidence intervals and misses by profile/device; no tuning on held-out set. Target zero false AUTO in mandatory adversarial/held-out fixtures and ≥80% recall on qualified supported AUTO visits (suggestions separate); if missed target narrow profile scope/retest or disable auto. Matched 24h baseline and typical travel bursts, store/privacy review incl. coordinate-free auto requests and distinct trip/tile traffic; kill switch. Measure slow arrivals separately: one 8-minute burst per region entry can miss a visitor who queues before entering the visit zone. The TV-822 [device test](../testing/TRAVEL_MODE_DEVICE_TEST.md) is a precondition, not field evidence. **Android arrival delay:** standard Android checks framework region alerts only about every 30 minutes, so visits shorter than that are often missed. Measure the delay from arrival to the check per device and stay length, and bring the owner a decision before TV-889: accept and say so in the app, or approve Google Play services geofencing (a new dependency, which OD-40/OD-51 currently leave out).
- **Accept:** Recorded per-platform field evidence with sample breakdown, zero false auto in required fixtures, target recall and incremental battery budget met, offline expiry/revocation/reset, permission/OS failure, data-flow network audit. No claim of global proof from finite sample; TV-889 remains per-platform evidence and release gate under OD-40.
- **Verify:** `scripts/check.sh shared '*AutoVisit*'` && `scripts/check.sh backend '*AutoVisit*'`; recorded field evidence

### TV-1199 - Encrypt automatic visit data stored on the device
**PLANNED** · High · M · P0 · Depends: TV-822 · Lanes: shared-offline/auto-visit-encryption, compose-ui/auto-visit/storage
- **Run:** secure · Why: visit receipts say where and when a person was; the owner requires encryption before any production rollout.
- **Contract:** [Detector](../architecture/EXPLORE_ARCHITECTURE.md#detector) ("bounded encrypted account-scoped coordinate-free receipts"). Blocks TV-889; it does not block TV-823–TV-825 development.
- **Touch:** `composeApp/.../autovisit/{AutoVisitStore,AutoVisitEngine}.kt`, `shared/.../offline/OfflineOutbox.kt`, `composeApp/src/androidMain/.../AndroidEncryptedRefreshTokenStore.kt`, a new iOS Keychain counterpart.
- **Spec:** Encrypt everything automatic visits store: queued receipts and queued consent commands, the account state (consent, suggestions, suppression, announced IDs), its `.safety` journal with pending withdrawals, and the Android wake binding in `tripventory_travel_mode` (account, consent epoch, end time; a keyed digest is enough there). Reuse the Android Keystore AES-256-GCM code of `AndroidEncryptedRefreshTokenStore`: extract one small cipher from it and give automatic visits a key alias of their own; keep the stored refresh token readable. iOS has no such store yet, so keep the key in the Keychain, on this device only, and use platform AES-GCM. No own cryptography, no new dependency without approval, no key or plaintext in logs. Bind each ciphertext to its account and purpose. The key must be usable in a Travel Mode wakeup while the phone is locked (after the first unlock), so it must not demand user authentication.
- **Failure and migration:** Encrypt existing plaintext entries once, then remove the plaintext. A lost or invalid key, or changed ciphertext, means detection is off and unsent automatic receipts are dropped; edits typed by the user are never lost or blocked. Never fall back to plaintext. A withdrawal that the server has not received yet must not disappear silently with the key: detection stays off, and the app shows that consent must be withdrawn again or withdraws every epoch of the account on the next sync. Keep revocation and its cancellation of receipts one consistent change, also when the process dies midway.
- **Out of scope:** Encrypting the other offline edits or the read cache, server-side encryption, Web (no automatic visits), and any change to the receipt contract.
- **Accept:** Stored bytes contain no place ID, time or consent in plaintext on Android and iOS; restart, reboot before and after first unlock, app update, migration interrupted midway, key loss, tampering, account switch, sign-out, revocation and erasure are covered; two outbox instances still never overwrite each other; manual offline edits work as before; no measurable delay when Explore opens.
- **Verify:** `scripts/check.sh shared '*Outbox*'` && `scripts/check.sh composeApp '*AutoVisit*'`; Android instrumented Keystore test; iOS Simulator Keychain test; independent security review of the exact commit

### TV-889 - Approve automatic visits for production
**EXTERNAL CONFIG REQUIRED** · High · XS · P0 · Depends: TV-825, TV-1199 · Lanes: docs/auto-visit-approval
- **Contract:** [Owner decisions](../architecture/OWNER_DECISIONS.md) (OD-37).
- **Touch:** `OWNER_DECISIONS.md` approval evidence; feature flag.
- **Spec:** OD-40 approves standing foreground/background consent including until-off, coordinate-free self-asserted receipts, offline expiry/revocation and suppression reset. Verify per-platform independent field results, permission/disclosure, retention, privacy and rollback evidence from TV-825. Receipts at rest must be encrypted (TV-1199) and the TV-824 Google Play declarations approved. No production enablement on policy approval alone; escalate deviations, not the accepted model.
- **Accept:** Recorded positive evidence per platform and fail-closed configuration; flag stays off wherever evidence is incomplete.
- **Verify:** Independent field/security/privacy evidence and release config review.

### TV-826 - Open the Dream Map of everything you want
**PLANNED** · Med · S · P1 · Depends: TV-809, TV-810 · Lanes: compose-ui/explore/dream-map
- **Contract:** [Finding places, Lenses](../product/EXPLORE_LIVING_ATLAS.md#finding-places) · [Been and Want](../product/EXPLORE_LIVING_ATLAS.md#been-and-want)
- **Touch:** New `composeApp/.../explore/lens/DreamMapLens.kt`, 7 locales.
- **Spec:** Lens chip: open Wants on the map and in a list grouped by country, with nearest (when a location is known) and longest-waiting first; a "Dreams fulfilled" section with wanted → inked duration when both dates are known; Go again shown separately. Fit the camera to the Wants.
- **Accept:** Empty, one and 500 Wants; multi-country place listed once; fulfilled section never invents a duration; offline; no points from Want.
- **Verify:** `scripts/check.sh composeApp '*Explore*'`

### TV-827 - Find what is around you, with a compass and a surprise
**PLANNED** · Med · S · P1 · Depends: TV-810 · Lanes: compose-ui/explore/around-me
- **Contract:** [Finding places, Lenses](../product/EXPLORE_LIVING_ATLAS.md#finding-places)
- **Touch:** New AroundMeLens.kt and SurpriseMe.kt in compose/explore/lens; one-shot location expect in `commonMain/kotlin/io/tripventory/compose/PlatformBridge.kt` (54–65 shows the bridge declaration pattern; this is the top-level compose file, not a platform subpackage), matching actuals, 7 locales.
- **Lookup:** Bridge actuals (open the relevant host only): `androidMain/kotlin/io/tripventory/compose/platform/PlatformBridge.kt` (156–175), `iosMain/kotlin/io/tripventory/compose/platform/PlatformBridge.kt` (196–205), `jvmMain/kotlin/io/tripventory/compose/platform/PlatformBridge.kt` (37–46), `wasmJsMain/kotlin/io/tripventory/compose/platform/PlatformBridge.kt` (159–168). Read the rememberOpenMapPoint pattern, not a location acquisition API; browser location.hash is navigation.
- **Lookup:** `DeviceLocationRecorder.kt` (4–25) is the existing continuous recorder contract, not the one-shot adapter. Permission references only: Android androidApp/src/main/kotlin/io/tripventory/android/AndroidGpsLocationRecorder.kt (25–51); iOS composeApp/src/iosMain/kotlin/io/tripventory/compose/IosDeviceLocationRecorder.kt (76–107). Do not start the recording flow or reuse its always/background permission.
- **Lookup:** `ExploreIndex.kt` (427–465, within) already supplies geodesic distance/bearing and orders hits; extend the antimeridian radius case in `ExploreIndexPropertyTest.kt` (216–241) for radius/polar checks.
- **Spec:** Around Me: one-shot location (or map centre when denied), radius 10/25/50/100/250 km ring, list by distance with straight-line distance and compass bearing to each place, nearest-uncollected highlighted. Surprise me: seeded pick of one uncollected place in the current filter, avoiding the last ten. All through `ExploreIndex.within`; the position is used once and not stored.
- **Accept:** Denied or unavailable location falls back to map centre with a clear label; antimeridian and polar distances; no place within the radius offers the next radius; seeded picks reproducible in tests; opening this lens never enables automatic visits.
- **Verify:** `scripts/check.sh shared '*Explore*'` && `scripts/check.sh composeApp '*Explore*'`

### TV-830 - Show the places around your next trip
**PLANNED** · Med · M · P1 · Depends: TV-827, TV-832 · IntegratesWith: TV-388, TV-373 · Lanes: compose-ui/explore/next-trip, file/flight-detail
- **Run:** code · Why: existing evaluator, index, strip and link with pinned return state; no routing or new visual direction.
- **Tier:** Med, because its inputs are the TV-832 evaluator and the local index, with no routing.
- **Contract:** [Finding places, Lenses](../product/EXPLORE_LIVING_ATLAS.md#finding-places)
- **Touch:** New `composeApp/.../explore/lens/NextTripLens.kt`, `FlightDetailPage.kt` (one strip), `RoadTripDetailPage.kt` (one link).
- **Spec:** Use existing planned destination and conditional evaluator TV-832 for set-finishing counts; actual recorded track corridor via local index, stop-radius fallback labelled, no routing or automatic Been.
- **Accept:** No planned flights hides the chip; multiple trips ordered by date; an airport is never shown as a visited city; no track → no corridor claim; selection and dates preserved on return.
- **Verify:** `scripts/check.sh composeApp '*Explore*'` && `scripts/check.sh composeApp '*Flight*'`

### TV-829 - Show existing hunts on the map
**PLANNED** · Low · S · P1 · Depends: TV-810, TV-335, TV-336, TV-353 · Lanes: compose-ui/explore/hunts, file/entity-card
- **Run:** mech · Why: exact existing IDs, map action and restored filter; normal CI capture and independent visual review suffice.
- **Contract:** [Finding places, Lenses](../product/EXPLORE_LIVING_ATLAS.md#finding-places)
- **Touch:** `composeApp/.../explore/WorldSetCard.kt`, `EntityDetailPage.kt`, new `composeApp/.../explore/lens/HuntLens.kt`.
- **Spec:** Add a "Show on map" action to Almost There (TV-335), missing members (TV-336) and Memory Hunt (TV-353) that opens Explore with `ExploreFilter.ids` set to exactly the ids those surfaces already hold, and a back link that restores the previous filter. No new query, selection or evaluator. If the ids are not available client-side, stop and escalate.
- **Accept:** Same places and counts as the source surface; private set stays private; back restores filter and camera.
- **Verify:** `scripts/check.sh composeApp '*Explore*'`

### TV-832 - Show what a place would unlock
**PLANNED** · Med · M · P1 · Depends: TV-897 · Lanes: backend-achievements/explore-impact, compose-ui/explore/impact
- **Run:** ui · Why: a what-if over the existing evaluator with remaining Explore marker-preview visual verification.
- **Tier:** Med, because parity with a real check-in is the acceptance oracle, and there is no new scorer.
- **Contract:** [Finding places, What this unlocks](../product/EXPLORE_LIVING_ATLAS.md#finding-places); [pinned interfaces](../architecture/ROADMAP_ARCHITECTURE.md#pinned-interfaces) (`AchievementInputs`).
- **Touch:** New `backend/.../achievements/application/PlaceImpactService.kt` + endpoint `POST /api/v1/achievements/place-impact`, `ExplorePlacePreview.kt`.
- **Spec:** Use existing TV-330 evaluator plus canonical visit/propagation projection, up to 20 selected places; report conditional sides/unknowns and delta, union not sum. No new scorer or writes.
- **Accept:** Parity: the predicted delta equals the real delta after an actual check-in in fixtures; already-Been place → zero; overlapping sets; unresolved trophy families reported as unavailable; no write; within the query budget.
- **Verify:** `scripts/check.sh backend '*PlaceImpact*'` && `scripts/check.sh composeApp '*Explore*'`

### TV-833 - Share an area, export your Dream Map and open a place in maps
**PLANNED** · Med · S · P1 · Depends: TV-826 · Lanes: compose-ui/explore/share, shared-domain/explore-export
- **Run:** secure-pinned · Why: public area links and local exports.
- **Tier:** Med, because the formats, privacy stripping and the no-hosted-export rule are pinned.
- **Contract:** [Finding places](../product/EXPLORE_LIVING_ATLAS.md#finding-places)
- **Touch:** New `shared/.../explore/ExploreLink.kt`, `composeApp/.../explore/ExploreShareMenu.kt`; reuse `journey/GpxCodec.kt`, `MapLinks.kt`.
- **Spec:** Public area link only explicit camera/public filters; strip private IDs/status and require deliberate confirmation of any location-derived centre. Local GPX, KML and GeoJSON export of Dream Map/Been with preview and explicit OS handoff; safe XML/JSON serialization, coordinates and privacy controls. No hosted personal export.
- **Accept:** Malformed/oversized/injection tests, roundtrip all formats, user-specific data absent from public links, location-derived centre confirmation, cancel no write, cross-account isolation.
- **Verify:** `scripts/check.sh shared '*Explore*'` && `scripts/check.sh composeApp '*Explore*'`

### TV-834 - Download offline map regions
**PLANNED** · High · M · P1 · Depends: TV-802 · Lanes: compose-ui/explore-map/offline
- **Run:** arch · Why: offline storage within tile licence limits.
- **Contract:** [Map surface](../architecture/EXPLORE_ARCHITECTURE.md#map-surface); [`EXPLORE_MAP_DECISION.md`](../architecture/EXPLORE_MAP_DECISION.md) offline terms.
- **Touch:** New `composeApp/.../explore/map/OfflineRegions*.kt`, platform storage via `ChunkedLocalStore` blob storage (TV-266).
- **Spec:** Only as the approved tile terms allow: download the visible region or a country to a size-capped pack with progress, cancel, checksum, expiry and delete; total quota with eviction. The catalogue, art and state are already offline; this adds tiles only.
- **Accept:** Airplane-mode map of a downloaded region; interrupted and corrupt downloads recover; quota enforced; attribution kept; never bulk-fetch from a source whose terms forbid it.
- **Verify:** `scripts/check.sh composeApp '*ExploreMap*'`; device evidence in the status file

### TV-828 - Browse the stamp album by country, continent and set
**PLANNED** · Med · M · P1 · Depends: TV-818, TV-810 · Lanes: compose-ui/explore/album
- **Run:** ui · Needs: vision, render · Why: album browsing over existing sets.
- **Contract:** [After the trip, Stamp album](../product/EXPLORE_LIVING_ATLAS.md#after-the-trip)
- **Touch:** New `composeApp/.../explore/album/{StampAlbumScreen,StampAlbumPage}.kt`, `AppRoute.kt` (`#/explore/album/...`), 7 locales; continent membership from `continents-m49.json` (TV-395).
- **Spec:** Album pages for a country, a continent or a set: a grid of miniatures (ghost/want/inked with postmark dates), exact `inked k of N`, catalogue edition, tap → preview. A transboundary place appears on each of its countries' pages and once in totals. Each page exports as a 9:16 share card through the existing Studio export path. Collection Passport: reuse TV-336 progress/member UI, offer album and list modes, collection-scoped search, country grouping, descriptive 25/50/75/90/100% milestones (no points), a unique set cover and a completed showcase; link Map mode to TV-810 with set and collected/missing filters.
- **Accept:** Counts equal the index for the same filter; zero-member and fully inked pages (gold seal); long pages stay smooth (lazy grid); share card has no coordinates and respects privacy settings; no new region entity, no points.
- **Verify:** `scripts/check.sh composeApp '*Album*'`

### TV-887 - Show the Atlas ledger and scrub the atlas through time
**PLANNED** · High · M · P1 · Depends: TV-810, TV-1135 · Lanes: compose-ui/explore/ledger, shared-domain/explore-stats
- **Run:** design · Needs: vision, render · Why: new ledger and time-scrubbing interaction.
- **Contract:** [After the trip, Atlas ledger and Time machine](../product/EXPLORE_LIVING_ATLAS.md#after-the-trip)
- **Touch:** New `shared/.../explore/ExploreStats.kt`, `composeApp/.../explore/{AtlasLedger,ExploreTimeMachine}.kt`; reuse `OverviewEraScrubber.kt`.
- **Periods:** Year cutoffs, period counts and the new, revisited and unknown split come from `TravelAnalytics` (TV-1135) with Explore's evidence mapped to `AnalyticsEvidence`; `ExploreStats.kt` adds only intent episodes and ledger rows, never a second period classifier.
- **Spec:** Use actual evidence intervals and intent episodes per Historical projection; year cutoff counts definitely occurred visits, separate unknown/straddling dates; current corrected record/current catalogue, no fabricated historical app state. Reuse era scrubber, exact set/category counts, dream fulfilment and longest open intent.
- **Accept:** Historical import, partial month/year, unknown, repeat visits, delete/correct/restore, same-day Want, fulfilled/re-want episodes, history removal, final cutoff reconciliation and period export parity.
- **Verify:** `scripts/check.sh shared '*ExploreStats*'` && `scripts/check.sh composeApp '*Explore*'`

### TV-831 - Count the places under your flight paths
**PLANNED** · High · S · P2 · Depends: TV-887 · Lanes: shared-domain/explore-flyover, compose-ui/explore/ledger
- **Run:** design · Why: Deliver premium visual and interaction design against the established contracts.
- **Priority note:** Optional Explore follow-on beyond R0; implement when higher-priority eligible work is exhausted.
- **Contract:** [After the trip, Atlas ledger](../product/EXPLORE_LIVING_ATLAS.md#after-the-trip)
- **Touch:** New `shared/.../explore/FlyoverStats.kt`, `AtlasLedger.kt`; reuse `flight/FlightRouteGeometry.kt`.
- **Spec:** Count distinct curated places within a documented great-circle corridor of completed/diverted flights using actual endpoints and geodesic point-to-segment distance (or bounded approximation with error tests), antimeridian/poles, no actual-overflight assertion. Reuse existing geometry and local index; label estimated proximity, never Been or points.
- **Accept:** Known geometry fixtures, long/short/dateline/polar/degenerate routes and approximation bounds, cancelled/planned excluded, distinct count, background budget measured, no privacy leak.
- **Verify:** `scripts/check.sh shared '*Flyover*'` && `scripts/check.sh composeApp '*Explore*'`

### TV-835 - Put Explore into Wrapped and the Studio
**PLANNED** · High · M · P2 · Depends: TV-818, TV-826, TV-887 · Lanes: compose-ui/wrapped/explore, compose-ui/studio/explore
- **Run:** design · Why: Deliver premium visual and interaction design against the established contracts.
- **Priority note:** Optional Explore follow-on beyond R0; implement when higher-priority eligible work is exhausted.
- **Contract:** [After the trip, Wrapped](../product/EXPLORE_LIVING_ATLAS.md#after-the-trip) · [`CollectorMark.Place`](../architecture/EXPLORE_ARCHITECTURE.md#renderer)
- **Touch:** `wrapped/{WrappedInputLoader,WrappedLayout,CollectorCardCanvas}.kt`, `motion/CollectorArtwork.kt`, 7 locales.
- **Spec:** Use existing redacted Wrapped facts and Studio PlaceArt templates for inked places, rarest ink, fulfilled dreams and period stamp sheet; existing Dream Map/postcard reusable by TV-892. Historical precision and privacy preserved, no extra renderer.
- **Accept:** Correct period boundaries/undated bucket, no invented durations, privacy/redaction and 7 locales; totals match ledger.
- **Verify:** `scripts/check.sh composeApp '*Wrapped*'` && `scripts/check.sh composeApp '*PlaceArt*'`

### TV-882 - Animate the miniatures in motion scenes
**PLANNED** · High · M · P2 · Depends: TV-818, TV-887, TV-509 · IntegratesWith: TV-505, TV-511 · Lanes: compose-ui/motion/scenes/places
- **Run:** design · Why: Deliver premium visual and interaction design against the established contracts.
- **Priority note:** Optional Explore follow-on beyond R0; implement when higher-priority eligible work is exhausted.
- **Contract:** [Renderer, `progress` and Motion](../architecture/EXPLORE_ARCHITECTURE.md#renderer); [Motion frame contract](../architecture/MOTION_ENGINE.md).
- **Touch:** New `motion/scenes/{PlaceInkInScene,AtlasTimeLapseScene}.kt`; scene registry.
- **Spec:** Two scenes on the existing frame contract and scene registry: a place inking in stroke by stroke with layer parallax and postmark, and the atlas time-lapse (the map inking in year by year from the time-machine state). Deterministic per frame; redacted facts only; no second renderer.
- **Accept:** Frame-exact determinism tests; reduced-motion static variant; undated visits appear only in the closing frame; registered in the scene registry and previewable in the Studio.
- **Verify:** `scripts/check.sh composeApp '*Motion*'`

### TV-884 - Ink places in while a road trip is being recorded
**PLANNED** · Med · S · P1 · Depends: TV-822 · Lanes: compose-ui/auto-visit/trip-recording
- **Run:** code · Why: hooks recording into existing ink moments; use synthetic fixes and native CI before actual platform qualification.
- **Contract:** [Platform, trip recording source](../architecture/EXPLORE_ARCHITECTURE.md#platform)
- **Touch:** `RoadTripPanel.kt` recording path, `autovisit/LocationSource.kt`.
- **Spec:** Feed separately consented live trip recorder samples when auto consent is valid. Existing track upload is explicitly separate from coordinate-free auto receipts; imported GPX never feeds detector. Dedup stops/visits and define deletion provenance: standalone direct evidence survives unrelated track deletion unless explicitly dependent; explicit dependent evidence is invalidated/reviewed.
- **Accept:** Live pedestrian detection, driving exclusion, setting off, later stop dedup, track deletion and privacy disclosure.
- **Verify:** `scripts/check.sh composeApp '*AutoVisit*'` && `scripts/check.sh composeApp '*RoadTrip*'`

### TV-883 - Alert about wanted places nearby and recap the day
**PLANNED** · Med · S · P1 · Depends: TV-824 · Lanes: compose-ui/auto-visit/alerts
- **Run:** secure · Why: location-based alert code and native tests can start before device qualification; actual behavior is verified before production enablement.
- **Contract:** [Automatic visits, Nearby alerts and day recap](../product/EXPLORE_LIVING_ATLAS.md#automatic-visits)
- **Touch:** New `composeApp/.../autovisit/{NearbyAlerts,DayRecapCard}.kt`, platform notification adapters, 7 locales.
- **Spec:** Optional nearby alerts and evening recap within enabled Travel Mode; notification toggles default off until separately enabled, caps and quiet hours, permission denied in-app only. Recap uses actual qualified day evidence; share through existing redacted Studio path (TV-892).
- **Accept:** Permission denied, opt-in and off, expiry/revoke stops alerts, caps, local timezone/day correction, no public exact times or coordinates.
- **Verify:** `scripts/check.sh composeApp '*AutoVisit*'`

### TV-885 - Record rejected Memory Scan scope
**IMPLEMENTED** · High · XS · P1 · Depends: none · Lanes: docs/memory-scan-approval
- **Contract:** [Automatic visits, Memory Scan](../product/EXPLORE_LIVING_ATLAS.md#automatic-visits); [Owner decisions](../architecture/OWNER_DECISIONS.md).
- **Touch:** `OWNER_DECISIONS.md` approval evidence.
- **Spec:** OD-41: owner explicitly rejects Memory Scan (photo GPS/date extraction for past visit suggestions). No implementation or production activation.
- **Accept:** Recorded no; TV-886 postponed until a new explicit owner decision.
- **Verify:** Owner decision OD-41, 2026-12-13.

### TV-886 - Suggest past visits from the photos you pick (rejected scope)
**POSTPONED** · High · M · P1 · Depends: TV-885, TV-809 · Lanes: compose-ui/memory-scan, shared-domain/memory-scan
- **Contract:** [Automatic visits, Memory Scan](../product/EXPLORE_LIVING_ATLAS.md#automatic-visits) · [`ExploreIndex.within`](../architecture/EXPLORE_ARCHITECTURE.md#catalogue-index)
- **Touch:** New `shared/.../explore/memoryscan/{PhotoPlaceMatcher,ExifLocation}.kt`, platform system photo pickers (no library permission), new `composeApp/.../explore/MemoryScanSheet.kt`, 7 locales.
- **Spec:** Historical proposal only; rejected by OD-41. Do not dispatch or implement unless a new explicit owner decision reopens scope. The user picks photos in the system picker; read only GPS position and capture date on the device; match to places within the profile radius; group into suggestions ("14 photos at Machu Picchu, May 2019") with the date prefilled at the precision the photos support. One tap confirms through the existing check-in; nothing is recorded otherwise. No image bytes, thumbnails or positions are stored or sent.
- **Accept:** Photos without position are ignored; matching is deterministic; already-Been places are not suggested; confirm creates one ordinary manual visit; cancel leaves no trace (verified: no storage write, no request); works with the picker's limited access on Android, iOS and Web.
- **Verify:** `scripts/check.sh shared '*MemoryScan*'` && `scripts/check.sh composeApp '*MemoryScan*'`

### TV-880 - Raise the hundred best-known places to hero plates
**PLANNED** · High · M · P1 · Depends: TV-817 · Lanes: catalogue-art/hero
- **Run:** art · Needs: vision, render · Why: hero plates for signature places.
- **Tier:** High. Art direction across a hundred signature plates must survive parallax, ink animation and poster export while preserving small icons.
- **Contract:** [Signature art](../product/EXPLORE_LIVING_ATLAS.md#signature-art)
- **Touch:** `hero = true` sources and briefs only.
- **Spec:** Second pass over the hero places: richer PLATE backdrop and detail layers, layer separation that reads well in parallax and stroke-by-stroke ink-in, checked at poster size (9:16 export). Owner reviews the hero contact sheet in the PR.
- **Accept:** All hero places pass G1–G4 again; GLYPH and ICON renders unchanged or better; each hero plate holds up at 1080 px wide.
- **Verify:** `scripts/place-art.sh validate --final`

### TV-836 - Qualify Explore and hand off the owner-only Web build
**PLANNED** · High · M · P0 · Depends: TV-802, TV-803, TV-810, TV-809, TV-897, TV-817, TV-881 · ReleaseRequires: TV-888, TV-802, TV-803, TV-810, TV-809, TV-897, TV-817, TV-881 · Lanes: tests/explore-release, ops/explore-release
- **Run:** review · Needs: vision, render · Why: independent Explore qualification first; owner-only live handoff remains an acceptance gate.
- **Contract:** [Release gates](../product/EXPLORE_LIVING_ATLAS.md#release-gates) · [Testing](../architecture/EXPLORE_ARCHITECTURE.md#testing)
- **Touch:** New `docs/testing/EXPLORE_QUALIFICATION.md`, `e2eTest/.../ExploreWebE2ETest.kt`, owner-only handoff evidence; keep wider release flags off.
- **Spec:** Qualify on reference Android, iOS and the browser matrix: gestures, map/list parity, Been/Want, offline first run and reconnect, tile failure, low memory, seven locales, 200 % text, screen reader, keyboard, dark UI regardless of system preference, attribution. Measure the pinned budgets with the real catalogue and a 20,000-place stress fixture. Automatic visits (TV-889) and P1 lenses stay separately flagged. First usable delivery is the existing private owner-only Web environment from protected main, not a public release or a change to supported platforms. Reuse the existing environment; do not provision another. Verify owner authentication, exact protected-main revision, private HTTPS, provider-qualified host-restricted key, privacy notice, quota controls, attribution and offline/error fallback; fail closed if any prerequisite is missing. Keep live credentials out of PR workflows, shared Codespaces, Git, logs and artifacts. Record safe evidence and negative access/ref/origin checks; use synthetic fixtures in CI.
- **Accept:** Budgets met and recorded; 100% reviewed originals for the fixed 24 featured keys (TV-817), with labelled category fallback elsewhere; cross-account isolation, no broken route, zero console errors, private Web on the exact protected main commit. Qualified TV-888 live CARTO works with attribution on the existing qualified owner-only Web origin; otherwise TV-836 remains blocked. Use synthetic native fixtures and the `ATLAS` fallback in CI. For the private Android and iOS extension, verify each signed app restriction, runtime configuration, allowed and rejected access, attribution, quota and offline fallback under OD-58 before enabling that platform. Report Web, Android and iOS separately. ATLAS is runtime fallback, not an authorized standalone delivery. Full-catalogue art TV-901 and ratings TV-899 do not block this delivery.
- **Verify:** `scripts/check-changed.sh` && `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`

### TV-899 - Calibrate attraction ratings privately on 48 places
**IMPLEMENTED** · Med · M · Depends: none
- **Delivered:** [PR #424](https://github.com/mkordas/tripventory/pull/424), [TV-899 status](status/TV-899.md). The private calibration is complete; keep the archived procedure as reference, not as instructions to repeat it. TV-902 delivered the public product scores independently.
- **Contract:** OD-58 and [existing pilot dossier](../research/top-1000/scoring-calibration-pilot.md). Reuse prior single-editor research as a baseline only, not as calibrated/approved ratings.
- **Spec:** Pin 48 distinct canonical non-ambiguous place IDs across type, region and strength. Two independent blinded passes on the same anonymized ordering; each scoped onsite experience has dated factual anchors and concise distinct reasons per provisional criterion (such as WOW). Compare disagreement, overlap and top-10/rank sensitivity under provisional options; flag duplicate reasons or confounding by fame, access or season.
- **Accept:** Exactly 48 identities and two independent judgments each; owner receives the private evidence packet and recommendation. Public repo may contain the protocol, not the raw calibration scores, worksheets or private packet. This does not prohibit the distinct reviewed editorial dataset under TV-902. An optional owner-only local UI may present only the frozen 48-place pilot with private data outside the repository and outside staging or production; it must not be included in deployed builds. No final names/weights, public rating/ranking, public UI, product schema/API, staging catalogue, pins, visit credit or achievements. Final rubric and publication require separate owner approval. This is not a release prerequisite.
- **Verify:** Check cohort uniqueness/completeness and review independence; privately compare rankings and report unresolved disagreements.

### TV-902 - Ship repository-backed Tripventory Score and discovery
**IMPLEMENTED** · High · L · Depends: none
- **Delivered:** [PR #344](https://github.com/mkordas/tripventory/pull/344), [merge `a924b9b`](https://github.com/mkordas/tripventory/commit/a924b9bee93fffa871f462a09eeff01cb9ce6f80). On `main`: `sight_score`, `current_sight_score`, `JdbcPublishedSightScores` and 321 rated visitor subjects. Closing a draft alone would not satisfy this dependency.
- **Contract:** OD-58, [scoring contract](../research/top-1000/scoring-calibration-v03.md), [delivery status](status/TV-902.md) and [PR #344](https://github.com/mkordas/tripventory/pull/344). This is not the TV-899 calibration worksheet or a deployment.
- **Spec:** Version the reviewed seed in Git, bundle it at build time, and initialize eligible canonical scores at startup without a manual import or overwriting editorial operator edits. Make editorial scores and explanations available by default to signed-in accounts without owner entitlement. Keep optional personal scores outside Git; precise score-only sights are included in the public editorial ranking but do not grant membership or visit credit.
- **Accept:** A fresh database and an ordinary signed-in account show repository-backed ratings. Canonical controls use exact, published identities; rankings appear only with sufficient verified coverage. Preserve optional personal import isolation, and verify detail/filter/comparison, collections, card export and private Wrapped across relevant states.
- **Verified:** Hosted PostGIS, regular-account/API and Web tests plus current phone/desktop screenshots; all 321 are named visitor subjects. No coverage claim for a larger ranking.

## E10 art production shards (TV-837–868, TV-872–879)

Forty disjoint drawing batches, all P1 since the TV-1000 reset (beyond the featured edition they do not gate the release) and all blocked by TV-890 (golden set, after the owner picks the direction in TV-871). One contract for all of them: [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract) with [quality gates](../architecture/EXPLORE_ARCHITECTURE.md#quality-gates); the place list and briefs of a shard are `catalogue-art/briefs/<group>-<nn>.tsv`. Creative production is Med; the validator and the independent recognition review carry the quality bar.

### TV-837 - Draw curated non-UNESCO miniatures, shard 01/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-01
- **Evidence:** [TV-837](status/TV-837.md) · [G5 approved, revision 5](../explore-art/campaign/01/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/01`.
- **Accept:** every place of `non-unesco/01` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/01`

### TV-838 - Draw curated non-UNESCO miniatures, shard 02/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-02
- **Evidence:** [TV-838](status/TV-838.md) · [G5 approved, revision 2](../explore-art/campaign/02/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/02`.
- **Accept:** every place of `non-unesco/02` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/02`

### TV-839 - Draw curated non-UNESCO miniatures, shard 03/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-03
- **Evidence:** [TV-839](status/TV-839.md) · [G5 approved, revision 1](../explore-art/campaign/03/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/03`.
- **Accept:** every place of `non-unesco/03` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/03`

### TV-840 - Draw curated non-UNESCO miniatures, shard 04/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-04
- **Evidence:** [TV-840](status/TV-840.md) · [G5 approved, revision 2](../explore-art/campaign/04/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/04`.
- **Accept:** every place of `non-unesco/04` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/04`

### TV-841 - Draw curated non-UNESCO miniatures, shard 05/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-05
- **Evidence:** [TV-841](status/TV-841.md) · [G5 approved, revision 1](../explore-art/campaign/05/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/05`.
- **Accept:** every place of `non-unesco/05` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/05`

### TV-842 - Draw curated non-UNESCO miniatures, shard 06/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-06
- **Evidence:** [TV-842](status/TV-842.md) · [G5 approved, revision 2](../explore-art/campaign/06/approval.json). [Island supplement approved](../explore-art/campaign/G5-04.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/06`.
- **Accept:** every place of `non-unesco/06` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/06`

### TV-843 - Draw curated non-UNESCO miniatures, shard 07/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-07
- **Evidence:** [TV-843](status/TV-843.md) · [G5 approved, revision 1](../explore-art/campaign/07/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/07`.
- **Accept:** every place of `non-unesco/07` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/07`

### TV-844 - Draw curated non-UNESCO miniatures, shard 08/8
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/non-unesco/shard-08
- **Evidence:** [TV-844](status/TV-844.md) · [G5 approved, revision 1](../explore-art/campaign/08/approval.json). [Island supplement approved](../explore-art/campaign/G5-04.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `non-unesco/08`.
- **Accept:** every place of `non-unesco/08` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard non-unesco/08`

### TV-845 - Draw UNESCO cultural and mixed miniatures, shard 01/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-01
- **Evidence:** [TV-845](status/TV-845.md) · [G5 approved, revision 1](../explore-art/campaign/09/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/01`.
- **Accept:** every place of `unesco-cultural/01` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/01`

### TV-846 - Draw UNESCO cultural and mixed miniatures, shard 02/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-02
- **Evidence:** [TV-846](status/TV-846.md) · [Approved](../explore-art/campaign/10/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/02`.
- **Accept:** every place of `unesco-cultural/02` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/02`

### TV-847 - Draw UNESCO cultural and mixed miniatures, shard 03/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-03
- **Evidence:** [TV-847](status/TV-847.md) · [Approved](../explore-art/campaign/11/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/03`.
- **Accept:** every place of `unesco-cultural/03` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/03`

### TV-848 - Draw UNESCO cultural and mixed miniatures, shard 04/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-04
- **Evidence:** [TV-848](status/TV-848.md) · [Approved](../explore-art/campaign/12/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/04`.
- **Accept:** every place of `unesco-cultural/04` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/04`

### TV-849 - Draw UNESCO cultural and mixed miniatures, shard 05/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-05
- **Evidence:** [TV-849](status/TV-849.md) · [Approved](../explore-art/campaign/13/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/05`.
- **Accept:** every place of `unesco-cultural/05` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/05`

### TV-850 - Draw UNESCO cultural and mixed miniatures, shard 06/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-06
- **Evidence:** [TV-850](status/TV-850.md) · [Approved](../explore-art/campaign/14/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/06`.
- **Accept:** every place of `unesco-cultural/06` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/06`

### TV-851 - Draw UNESCO cultural and mixed miniatures, shard 07/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-07
- **Evidence:** [TV-851](status/TV-851.md) · [Approved](../explore-art/campaign/15/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/07`.
- **Accept:** every place of `unesco-cultural/07` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/07`

### TV-852 - Draw UNESCO cultural and mixed miniatures, shard 08/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-08
- **Evidence:** [TV-852](status/TV-852.md) · [Approved](../explore-art/campaign/16/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/08`.
- **Accept:** every place of `unesco-cultural/08` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/08`

### TV-853 - Draw UNESCO cultural and mixed miniatures, shard 09/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-09
- **Evidence:** [TV-853](status/TV-853.md) · [Approved](../explore-art/campaign/17/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/09`.
- **Accept:** every place of `unesco-cultural/09` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/09`

### TV-854 - Draw UNESCO cultural and mixed miniatures, shard 10/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-10
- **Evidence:** [TV-854](status/TV-854.md) · [Approved](../explore-art/campaign/18/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/10`.
- **Accept:** every place of `unesco-cultural/10` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/10`

### TV-855 - Draw UNESCO cultural and mixed miniatures, shard 11/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-11
- **Evidence:** [TV-855](status/TV-855.md) · [Approved](../explore-art/campaign/19/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/11`.
- **Accept:** every place of `unesco-cultural/11` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/11`

### TV-856 - Draw UNESCO cultural and mixed miniatures, shard 12/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-12
- **Evidence:** [TV-856](status/TV-856.md) · [Approved](../explore-art/campaign/20/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/12`.
- **Accept:** every place of `unesco-cultural/12` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/12`

### TV-857 - Draw UNESCO cultural and mixed miniatures, shard 13/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-13
- **Evidence:** [TV-857](status/TV-857.md) · [Approved](../explore-art/campaign/21/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/13`.
- **Accept:** every place of `unesco-cultural/13` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/13`

### TV-858 - Draw UNESCO cultural and mixed miniatures, shard 14/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-14
- **Evidence:** [TV-858](status/TV-858.md) · [Approved](../explore-art/campaign/22/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/14`.
- **Accept:** every place of `unesco-cultural/14` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/14`

### TV-859 - Draw UNESCO cultural and mixed miniatures, shard 15/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-15
- **Evidence:** [TV-859](status/TV-859.md) · [Approved](../explore-art/campaign/23/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/15`.
- **Accept:** every place of `unesco-cultural/15` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/15`

### TV-860 - Draw UNESCO cultural and mixed miniatures, shard 16/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-16
- **Evidence:** [TV-860](status/TV-860.md) · [Approved](../explore-art/campaign/24/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/16`.
- **Accept:** every place of `unesco-cultural/16` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/16`

### TV-861 - Draw UNESCO cultural and mixed miniatures, shard 17/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-17
- **Evidence:** [TV-861](status/TV-861.md) · [Approved](../explore-art/campaign/25/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/17`.
- **Accept:** every place of `unesco-cultural/17` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/17`

### TV-862 - Draw UNESCO cultural and mixed miniatures, shard 18/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-18
- **Evidence:** [TV-862](status/TV-862.md) · [Approved](../explore-art/campaign/26/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/18`.
- **Accept:** every place of `unesco-cultural/18` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/18`

### TV-863 - Draw UNESCO natural miniatures, shard 01/6
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-natural/shard-01
- **Evidence:** [TV-863](status/TV-863.md) · [Approved](../explore-art/campaign/27/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-natural/01`.
- **Accept:** every place of `unesco-natural/01` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-natural/01`

### TV-864 - Draw UNESCO natural miniatures, shard 02/6
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-natural/shard-02
- **Evidence:** [TV-864](status/TV-864.md) · [Approved](../explore-art/campaign/28/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-natural/02`.
- **Accept:** every place of `unesco-natural/02` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-natural/02`

### TV-865 - Draw UNESCO natural miniatures, shard 03/6
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-natural/shard-03
- **Evidence:** [TV-865](status/TV-865.md) · [Approved](../explore-art/campaign/29/approval-G5-03.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-natural/03`.
- **Accept:** every place of `unesco-natural/03` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-natural/03`

### TV-866 - Draw UNESCO natural miniatures, shard 04/6
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-natural/shard-04
- **Evidence:** [TV-866](status/TV-866.md) · [Approved](../explore-art/campaign/30/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-natural/04`.
- **Accept:** every place of `unesco-natural/04` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-natural/04`

### TV-867 - Draw UNESCO natural miniatures, shard 05/6
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-natural/shard-05
- **Evidence:** [TV-867](status/TV-867.md) · [Approved](../explore-art/campaign/31/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-natural/05`.
- **Accept:** every place of `unesco-natural/05` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-natural/05`

### TV-868 - Draw UNESCO natural miniatures, shard 06/6
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-natural/shard-06
- **Evidence:** [TV-868](status/TV-868.md) · [Approved](../explore-art/campaign/32/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-natural/06`.
- **Accept:** every place of `unesco-natural/06` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-natural/06`

### TV-872 - Draw UNESCO cultural and mixed miniatures, shard 19/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-19
- **Evidence:** [TV-872](status/TV-872.md) · [Approved](../explore-art/campaign/33/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/19`.
- **Accept:** every place of `unesco-cultural/19` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/19`

### TV-873 - Draw UNESCO cultural and mixed miniatures, shard 20/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-20
- **Evidence:** [TV-873](status/TV-873.md) · [Approved](../explore-art/campaign/34/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/20`.
- **Accept:** every place of `unesco-cultural/20` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/20`

### TV-874 - Draw UNESCO cultural and mixed miniatures, shard 21/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-21
- **Evidence:** [TV-874](status/TV-874.md) · [Approved](../explore-art/campaign/35/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/21`.
- **Accept:** every place of `unesco-cultural/21` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/21`

### TV-875 - Draw UNESCO cultural and mixed miniatures, shard 22/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-22
- **Evidence:** [TV-875](status/TV-875.md) · [Approved](../explore-art/campaign/36/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/22`.
- **Accept:** every place of `unesco-cultural/22` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/22`

### TV-876 - Draw UNESCO cultural and mixed miniatures, shard 23/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-23
- **Evidence:** [TV-876](status/TV-876.md) · [Approved](../explore-art/campaign/37/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/23`.
- **Accept:** every place of `unesco-cultural/23` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/23`

### TV-877 - Draw UNESCO cultural and mixed miniatures, shard 24/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-24
- **Evidence:** [TV-877](status/TV-877.md) · [Approved](../explore-art/campaign/38/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/24`.
- **Accept:** every place of `unesco-cultural/24` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/24`

### TV-878 - Draw UNESCO cultural and mixed miniatures, shard 25/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-25
- **Evidence:** [TV-878](status/TV-878.md) · [Approved](../explore-art/campaign/39/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/25`.
- **Accept:** every place of `unesco-cultural/25` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/25`

### TV-879 - Draw UNESCO cultural and mixed miniatures, shard 26/26
**IMPLEMENTED** · Med · M · P1 · Depends: TV-890 · Lanes: catalogue-art/unesco-cultural/shard-26
- **Evidence:** [TV-879](status/TV-879.md) · [Approved](../explore-art/campaign/40/approval.json).
- **Run:** art · Needs: vision, render · Why: original miniatures against the golden set.
- **Contract:** [Shard contract](../architecture/EXPLORE_ARCHITECTURE.md#shard-contract); shard key `unesco-cultural/26`.
- **Accept:** every place of `unesco-cultural/26` is `REVIEWED` (G1–G4), contact sheet in each PR.
- **Verify:** `scripts/place-art.sh validate --shard unesco-cultural/26`

### TV-891 - Add Hidden Gems, Wonder Density and airport context
**PLANNED** · Med · M · P2 · Depends: TV-827 · Lanes: compose-ui/explore/discovery-presets, shared-domain/explore-density
- **Run:** code · Why: presets over existing rarity and density data.
- **Contract:** [Additional discovery and export contracts](../architecture/EXPLORE_ARCHITECTURE.md#additional-discovery-and-export-contracts).
- **Catalogue copy:** Read cached catalogue descriptions with provenance, including in secondary disclosures. Keep safety warnings and structured counts on existing localization paths.
- **Spec:** Existing rarity Rare+ uncollected preset; local density of exact distinct filtered IDs at labelled zoom/scale; separate optional curated commercial airport context from existing catalogue, no attraction count or credit changes.
- **Accept:** Stable exact counts, antimeridian, no fake popularity, no city/airport inference, separate layer/list semantics; seven locales.
- **Verify:** scripts/check.sh shared '*Explore*' && scripts/check.sh composeApp '*Explore*'

### TV-892 - Create the Travel Masterpiece and reusable discovery posters
**PLANNED** · High · M · P2 · Depends: TV-835, TV-883 · Lanes: compose-ui/studio/explore-posters
- **Run:** design · Why: original composition and pagination for the Masterpiece poster.
- **Tier:** High. Design a coherent poster hierarchy from a single miniature to 1,600 places across paginated print and vertical exports.
- **Priority note:** Optional Explore follow-on beyond R0; implement when higher-priority eligible work is exhausted.
- **Contract:** [Additional discovery and export contracts](../architecture/EXPLORE_ARCHITECTURE.md#additional-discovery-and-export-contracts).
- **Spec:** Masterpiece composition for collected art; Atlas of Dreams reuses the Dream Map poster; Today's Discoveries reuses the day recap. Bounded deterministic poster layouts with readable pagination for large collections; explicit preview and export through existing Studio and PlaceArt, no new renderer.
- **Accept:** Zero/one/1,600 places, stable layout, correct states and actual date precision, 9:16 and print safe zones, private by default, redaction and no raw GPS or exact times.
- **Verify:** scripts/check.sh composeApp '*Wrapped*' && scripts/check.sh composeApp '*PlaceArt*'

### TV-893 - Add reusable animated discovery compositions to Motion Studio
**PLANNED** · High · M · P2 · Depends: TV-882, TV-892 · Lanes: compose-ui/motion/scenes/discovery-presets
- **Run:** design · Why: Deliver premium visual and interaction design against the established contracts.
- **Priority note:** Optional motion/authoring beyond R0; implement when higher-priority eligible work is exhausted. Existing release and rights gates still apply.
- **Contract:** [Additional discovery and export contracts](../architecture/EXPLORE_ARCHITECTURE.md#additional-discovery-and-export-contracts).
- **Spec:** Compose existing place ink-in and atlas time-lapse scenes into Masterpiece and Today's Discoveries templates; use existing MotionScript/capability registry and privacy facts. No new scene engine or publishing action; only supported export capabilities.
- **Accept:** Deterministic preview and frame parity, reduced motion, undated bucket, no privacy leak; unavailable export labelled.
- **Execution:** Use TV-882 registry and TV-892 approved poster/day-recap composition and redacted facts. Author two distinct deterministic MotionScript storyboards before coding (existing supported scenes/transitions, no new engine); pin order, durations, easing, safe zones and final hold in reusable fixtures, then implement from them. Keep undated evidence in closing bucket, reduced-motion still, actual frame parity and supported export only. HIGH independent creative/frame/redaction review.
- **UI reference:** Masterpiece: recognizable collected miniature(s) ink in, reveal the wider album/atlas, finish on a clean collectible hero with approved count/brand. Today's Discoveries: actual dated additions in stable editorial sequence, compact recap and closing card; no invented visit date or movement. Use TV-892 visual hierarchy and existing renderer, no crowded trophy montage or copied external style. Review actual start/mid/end/transition frames in 9:16/4:5 and small/large/empty/redacted fixtures; unsupported formats labelled.
- **Verify:** scripts/check.sh composeApp '*Motion*'

## E11 - Mobile-first UX refinement

### TV-894 - Focus mobile detail screens and reclaim navigation space
**PLANNED** · Med · M · P0 · Depends: TV-236, TV-274, TV-1001 · Lanes: compose-ui/app-shell, file/App.kt, file/AppChrome.kt
- **Run:** ui · Why: shell focus on detail screens, judged on captures.
- **Tier:** Med, because the §5.2 reference and the 390 px acceptance are pinned. An independent HIGH design verdict is still required.
- **Contract:** [PRODUCT_PRINCIPLES §5.2](../architecture/PRODUCT_PRINCIPLES.md#52-visual-composition-and-interaction-craft). Integrate after the active Quick Capture redesign (PR #265) is settled; do not overwrite its behavior.
- **Spec:** Inspect shared chrome and route exits. At narrow widths make flight/place detail focused: remove redundant global header, navigation and FAB only where safe; reclaim their layout clearance; preserve root navigation, local actions, return state, direct links, back, recording and sync/error affordances. Reuse shared theme and navigation, not a second mobile app. Keep wide behavior unless an intentional improvement is reviewed.
- **Accept:** At 390 px and a smaller phone viewport, actual flight/place content dominates the first viewport, no duplicate headers/actions, no empty FAB clearance, 48 dp targets and safe-area handling. Preserve all actions, desktop routes, native/browser back, keyboard access, long localized text, 200% text and error/recording states. No API/domain change. Track separate screen-specific density fixes only where still needed.
- **Verify:** Focused route/layout and existing navigation/Quick Capture tests; web smoke including root-to-detail/back and direct-link paths; V3 current-head captures for flight/place detail and representative root/wide states, independent HIGH design verdict.

### TV-895 - Simplify crowded collectible cards with progressive disclosure
**PLANNED** · Med · M · P1 · Depends: TV-235 · Lanes: compose-ui/country-cards, compose-ui/airport-previews, compose-ui/explore/collections
- **Contract:** [PRODUCT_PRINCIPLES §5.2](../architecture/PRODUCT_PRINCIPLES.md#52-visual-composition-and-interaction-craft).
- **Catalogue copy:** Read cached catalogue descriptions with provenance, including in secondary disclosures. Keep safety warnings and structured counts on existing localization paths.
- **Spec:** Keep identity, rarity, visit status, safety warnings and primary actions visible. Move secondary country facts and definition configuration, rare airport collector detail and UNESCO breakdown behind accessible inline disclosures. Preserve complete entity detail, counts and existing actions; no API or domain changes.
- **Accept:** Phone-first default cards, accessible 48 dp disclosure controls, per-entity state, no hidden warnings, no loss of taxonomy or statistics; retain existing compact Memory Hunt and search rows.
- **Verify:** Existing country comparison and collection smoke paths extended for collapsed and expanded states; current-head visual gate on phone and desktop.

### TV-896 - Put flight history first
**PLANNED** · Med · M · P1 · Depends: TV-236, TV-277 · Lanes: compose-ui/flights/history, file/App.kt, file/flight-list-screen
- **Run:** ui · Why: pinned flight-history layout, navigation and visual acceptance.
- **Spec:** Root Flights opens on saved history; compact full-history counts, search, collapsed advanced filters, local departure month groups. Explicit add and import actions; airport tools remain reachable above the list. Reuse shared Compose, existing capture and detail flows, no backend changes.
- **Accept:** Quick Capture and Discovery open the same editor directly; manual/date-only and offline paths preserved; successful scheduled capture returns to history. Preserve stable flight IDs and list position on detail return, localized PL/EN and all existing locales; no false airport-visit claims. Inspect phone and wide first-view captures.
- **Verify:** scripts/check.sh composeApp '*Flight*'; existing flight, Quick Capture and Android smoke tests; current-head Flights visual gate.

## E12 - Globe Rendering Engine

### TV-1191 - Show Flight Journey on a reusable 3D globe
**PLANNED** · High · L · P1 · Depends: none · IntegratesWith: TV-505 · ReleaseRequires: TV-1192 · Lanes: compose-ui/globe, compose-ui/flight/journey
- **Run:** ui · Needs: vision · Why: new renderer, new visual direction and actual screenshot qualification on phone and desktop.
- **Contract:** [Globe Rendering Engine](../architecture/GLOBE_RENDERING_ENGINE.md).
- **Scope:** One shared Compose/Skia engine with separate scene, camera and renderer. Flight Journey is the first consumer and keeps its 2D map. Overview, follow, chase and cinematic replay; day and night at the depicted instant; Atlas, Satellite and City lights styles; aircraft families with a generic fallback.
- **Accept:** Recorded, live, last-known, estimated, planned, abandoned and missing stretches are drawn differently and an estimate never looks observed. Antimeridian and polar routes are continuous. Works offline without a provider call. Reduced motion has no continuous movement. Controls are 48 dp and never overlap at 360 dp. Devices without fragment programs draw the Atlas fallback.
- **Non-goals:** Video export, a second journey engine, terrain, weather, clouds, liveries, invented pitch, roll or altitude.
- **Verify:** `scripts/check.sh composeApp '*Globe*'`; focused Web E2E `LiveFlightJourneyWebE2ETest`; registered phone, 360 dp and wide captures.

### TV-1192 - Qualify the globe on physical phones
**PLANNED** · Med · S · P1 · Depends: TV-1191 · Lanes: tests/globe-device, docs/globe-qualification
- **Run:** ops · Needs: device · Why: software-rendered browsers and offscreen frames cannot prove GPU frame time, heat or memory.
- **Contract:** [Globe Rendering Engine](../architecture/GLOBE_RENDERING_ENGINE.md).
- **Spec:** On one mid-range Android 13+, one Android 12 or older and one iPhone at the release revision, record frame time while dragging, in chase replay and in each style; memory before and after choosing a picture style; temperature after ten minutes of replay; TalkBack and VoiceOver order; and backgrounding during replay. Use synthetic journeys.
- **Accept:** 60 FPS target and at least 30 FPS sustained in Atlas, no memory growth across ten openings, and a correct fallback on the older Android. A failed row keeps the globe behind the flat map on that platform.
- **Verify:** Evidence with device, OS and build in the status document; no emulator result is reported as a device result.

### TV-1193 - Add a side view to the globe camera
**PLANNED** · Low · S · P1 · Depends: TV-1191 · Lanes: compose-ui/globe/camera
- **Run:** code-low · Why: one pure pose function and two camera modes; numbers and tests are pinned.
- **Contract:** [Globe Rendering Engine](../architecture/GLOBE_RENDERING_ENGINE.md).
- **Existing:** Which side has better views is decided elsewhere: TV-1204, TV-1205 and TV-1208 in E13 own sights, score and Sun. TV-1209 puts this camera into the flight preview. This ticket adds no advice, copy, buttons or catalogue reads.
- **Touch:** `composeApp/.../globe/GlobeCamera.kt`, `composeApp/.../globe/GlobeCameraState.kt`, `GlobeCameraTest.kt`.
- **Spec:** Add `GlobeCameraPose.sideView(position, courseDegrees, side)` and the modes `SIDE_LEFT` and `SIDE_RIGHT`. The pose targets the surface point 100 km to that side of the aircraft, with heading course − 90° or + 90°, `MIN_RANGE` and `MAX_TILT`. This is a raised view from about 58 km, not the view from a seat: the engine orbits a surface point and its map has no detail closer in. Do not change the renderer, the range limits or existing modes. The modes track the aircraft as Follow does; dragging takes over, and reduced motion switches at once.
- **Accept:** For 360 × 420 and 900 × 700 viewports, the aircraft is at 65–75% of the height, points 26, 82 and 120 km to the side are at 45–65%, and the horizon is at 30–37%. Left and right mirror each other; reversing the course swaps them. Also test courses across north, the date line, a position near a pole, and a missing course (the mode is not offered).
- **Verify:** `scripts/check.sh composeApp '*GlobeCamera*'`.

### TV-1194 - Use the globe as a Motion Engine scene
**PLANNED** · Med · M · P2 · Depends: TV-1191, TV-511 · Lanes: compose-ui/motion/globe
- **Run:** ui · Needs: vision · Why: register the existing renderer and camera timeline under the deterministic redacted scene contract.
- **Contract:** [Motion Engine](../architecture/MOTION_ENGINE.md) and [Globe Rendering Engine](../architecture/GLOBE_RENDERING_ENGINE.md#cinematic-camera-and-motion).
- **Spec:** Wrap `GlobeRenderer.draw` and `GlobeCameraTimeline` in a registered Motion scene for Wrapped and Travel Story (PR #849). The scene receives only redacted facts from TV-534.
- **Accept:** The same frame number always gives the same picture; personal Wrapped shows country highlights only and no individual personal route. MP4 stays with TV-514, TV-518 and TV-550 to TV-554, and no export claim is made here.
- **Verify:** Frame hash tests for repeated and out-of-order seeks; `scripts/check.sh composeApp '*MotionGlobe*'`.

### TV-1195 - Show a lifetime of travel on one globe
**PLANNED** · Med · M · P2 · Depends: TV-1191 · Lanes: compose-ui/overview/globe
- **Run:** ui · Needs: vision · Why: reuse visited tint and the specified completed-flight aggregation with count, accessibility and frame checks.
- **Contract:** [Globe Rendering Engine](../architecture/GLOBE_RENDERING_ENGINE.md).
- **Spec:** Visited territories come from the canonical 270-territory footprint and routes from completed flights, merged by airport pair with quiet weight by count. `GlobeScene.visitedKeys` already draws the tint. Entry point is the Overview map; no new endpoint unless existing reads are insufficient.
- **Accept:** Counts equal Overview for the active country lens; planned flights are excluded; 1,000 routes stay within the frame budget through merging; text equivalent for screen readers.
- **Verify:** `scripts/check.sh composeApp '*LifetimeGlobe*'`; registered phone and wide captures.

### TV-1196 - Share a private picture of a flight on the globe
**PLANNED** · Med · S · P3 · Depends: TV-1191 · Lanes: compose-ui/flight/journey-share
- **Run:** ui · Needs: vision · Why: composes a shareable card from an existing frame.
- **Contract:** [Globe Rendering Engine](../architecture/GLOBE_RENDERING_ENGINE.md).
- **Spec:** Render one still offscreen with the current style and camera and hand it to the platform share sheet through the existing card-sharing path. Off by default: flight number, date, exact position and live state. Live sharing with people stays with Live Moments (TV-1050 to TV-1063).
- **Accept:** Nothing is uploaded or stored on a server; the preview shows exactly what is shared; NASA credit is included when a picture style is used.
- **Verify:** Compose test of the redaction defaults; registered phone capture.

### TV-1197 - Add a physical relief style and sharper close-ups
**PLANNED** · Med · M · P3 · Depends: TV-1192 · Lanes: data/globe-imagery, compose-ui/globe/imagery
- **Run:** ui · Needs: vision · Why: dataset choice, colour and picture quality are judged by eye.
- **Contract:** [Globe Rendering Engine](../architecture/GLOBE_RENDERING_ENGINE.md).
- **Spec:** Add a relief style from a freely usable dataset such as Natural Earth or NASA topography. Bundled pictures are 4096 × 2048, about 10 km per pixel, and look soft in chase and short routes. Qualify regional tiles within the package budget or a documented optional download.
- **Accept:** Licence, checksum, size and rebuild script recorded; Atlas stays default and fully offline; no paid tile dependency; package growth measured.
- **Verify:** `python3 scripts/check-data-sources.py`; registered captures of short-haul and chase.

## R0 - Production readiness, travel intelligence and live moments (TV-1000 reset)

Contracts: [production readiness](../product/PRODUCTION_READINESS.md) (release definition and blockers), [design audit](../product/DESIGN_AUDIT_2026-12-19.md), [travel intelligence](../product/TRAVEL_INTELLIGENCE.md), [rating guide v0.4](../research/top-1000/RATING_GUIDE.md), [live moments](../architecture/LIVE_MOMENTS.md), [travel analytics](../architecture/TRAVEL_ANALYTICS.md), [model guide](../agent/MODEL_GUIDE.md). No ticket waits on a manual unblock. A ticket that needs an open PR's files shares that PR's lanes (TV-902 records PR #344's), so the dispatcher holds it until the PR merges or closes. Rating batches depend on TV-1000, which this PR's merge completes: that merge is the calibration approval.

### TV-1001 - Split App.kt below the size budget before new shell work
**PLANNED** · Med · M · P0 · Depends: none · Lanes: file/App.kt, compose-ui/app-shell/extract
- **Run:** code · Why: a behaviour-preserving extraction; compile and existing tests prove it.
- **Size:** Since PR #344 merged, `App.kt` is 65,190 bytes, 346 bytes under the hard limit.
- **Spec:** Move the options dialog and its sections into `compose/settings/SettingsHost.kt`, and route/chrome glue into existing `AppChrome.kt` or new `AppRouteHost.kt`. Pure moves plus parameter plumbing; no visual or behaviour change.
- **Accept:** `App.kt` < 48 KB with ≥ 8 KB headroom; every moved composable keeps its test tags; no new public API; no string or layout change.
- **Verify:** `scripts/check.sh composeApp`; web smoke `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; byte sizes recorded in the status file.

### TV-1002 - Register Settings, empty Overview, filter no-match and Achievements screenshot views
**PLANNED** · Low · S · P0 · Depends: none · Lanes: tests/screenshot-views/r0
- **Run:** mech · Needs: render · Why: manifests and one E2E scenario; no product code. Generating captures needs a browser, not vision.
- **Contract:** [Screenshot registry](../architecture/SCREENSHOT_REGISTRY.md); [defect register](../product/DESIGN_AUDIT_2026-12-19.md#defect-register). New group manifests `scripts/screenshot-views/settings.json` and `scripts/screenshot-views/achievements.json`, and additions to `overview.json` and `explore.json`. Reuse existing views (`explore-phone`, `explore-place-phone`, `explore-go-again-phone`) instead of duplicating them.
- **Spec:** Register and capture these views:
  - `settings-phone` and `settings-wide`: Settings opened with the existing `navigation-options` tag
  - `settings-privacy-phone`: scrolled to the privacy section
  - `explore-filter-no-match-phone`: a filter combination that matches nothing
  - `overview-empty-phone`: a fresh account with no travel
  - `achievements-phone` and `achievements-wide`: the Achievements root
  Use seeded fixtures. The only product change allowed is adding a missing stable test tag.
- **Accept:**
  - `scripts/screenshots.sh --registry settings` and `--registry achievements` list the new views.
  - The E2E scenario asserts each state by test tag and localized text.
  - The PR's own render publishes all seven at the tested head.
  - The independent reviewer, who has vision, inspects each capture and confirms it shows the named state. The author does not need vision.
- **Verify:** `scripts/check.sh` for the E2E filter of the new scenario; PR screenshot publication for the seven IDs.

### TV-1003 - Correct confusing copy and zero states found in the design audit
**PLANNED** · Low · S · P1 · Depends: none · Lanes: copy/r0-audit, compose-ui/collections/countries-heading, compose-ui/wrapped/keyboard-tip, compose-ui/trips/web-record
- **Run:** mech · Why: exact strings, formatting and conditional states; required captures are reviewed independently.
- **Contract:** [Design audit](../product/DESIGN_AUDIT_2026-12-19.md) items C1–C6 and defects D14, D16–D18. Seven locales, `Utf8Properties.parseStrict`, existing keys where possible.
- **Spec:**
  - **C1:** Collections shows `Countries` twice, as the section title and the card title. Keep one.
  - **C2:** Replace "counted with your definitions" with plain wording in all locales. EN: "Countries · your counting rules".
  - **C3:** Positive percentages below 1 % render `<1%`, zero renders `0%`, and `0.0%` never appears.
  - **C4:** Trips "0 known km" becomes "Distance unknown" when no distance is known.
  - **C5:** The Wrapped Studio keyboard tip shows only on wide layouts.
  - **C6:** On web, Trips replaces the disabled GPS-recording button with one line, "Record trips in the mobile app", and makes the import action primary.
- **Accept:**
  - Each item is visible in its registered capture: `collections-phone`, `dark-only-overview-phone`, `trips-phone`, `wrapped-studio-cards-phone`.
  - Locale parity holds.
  - At 200 % text, labels stay on two lines or fewer.
  - Unit tests cover the C3 formatting and the C4/C6 conditions.
- **Verify:** `scripts/check.sh composeApp '*Ui*'`; PR captures for the four views.

### TV-1004 - Run backend tests in parallel forks with isolated PostGIS
**PLANNED** · Med · M · P0 · Depends: none · Lanes: build/backend-test-forks, file/ci-workflow
- **Run:** ops · Why: pinned fork count and isolation; the measured gain is the acceptance.
- **Resume:** Review the unmerged [PR #863](https://github.com/mkordas/tripventory/pull/863) before starting; reuse valid work and measurements. The old closed reservation must be explicitly retired after confirming the writer has stopped.
- **Contract:** CI audit in [production readiness](../product/PRODUCTION_READINESS.md#ci-and-screenshot-economics): the JVM job is the PR critical path (median 10.0 min; `verifyJvm` 720 s; backend tests 566 s serial).
- **Spec:** `maxParallelForks = 2` (configurable) for backend tests, one PostGIS container per fork, unique schema or database per fork, no shared mutable state. Keep perf-tagged tests serial in their own task. Do not edit `.github/workflows/ci.yml` while an open PR edits it.
- **Accept:** Median of three PR runs: JVM job ≤ 6.5 min with no new flaky test across ten reruns of the slowest five suites. Report before/after timings from real runs. If the gain is < 20 %, close the PR with the measurements instead of merging.
- **Execution:** CI-only authoring is allowed; run the real isolated PostGIS/fork/restore validation on a Docker-capable hosted runner using synthetic fixtures. A local Docker installation is not a dispatch prerequisite. Do not waive execution, measurements or restore verification.
- **Verify:** `scripts/check.sh backend`; three CI runs; measurement table in the status file.

### TV-1005 - Triage Dependabot alerts and patch the build classpath
**PLANNED** · Med · S · P0 · Depends: none · Lanes: build/dependency-security
- **Run:** ops · Why: dependency triage and a proposed fix can start; protected version changes still need owner approval under AGENTS.md.
- **Spec:** For the 13 open alerts (critical: freemarker, bcprov; high: guava, bcprov, jose4j, jdom2, ws×2), find the dependency path (`./gradlew buildEnvironment`, `dependencyInsight`; yarn lock for `ws`). Classify runtime vs build-only. Propose the smallest constraint or plugin bump per path in the draft PR and ask the owner before changing protected versions. Continue independent triage and evidence; keep the ticket incomplete until required approval and verification.
- **Accept:** A table in the status file: alert, path, runtime exposure, fix, residual risk. No runtime-classpath critical/high alert remains open without an owner-accepted reason.
- **Verify:** `./gradlew buildEnvironment`, `scripts/check.sh backend`, Dependabot alert list after merge.

### TV-1006 - Enforce durable abuse limits on public, sign-in and AI endpoints
**PLANNED** · Med · M · P0 · Depends: none · Lanes: backend-ops/abuse-limits
- **Run:** secure · Why: authentication, public tokens and paid-provider cost.
- **Tier:** Med, because storage, limits and responses are pinned.
- **Contract:** [Production readiness](../product/PRODUCTION_READINESS.md#security-and-abuse). `TravelTextParsingService` keeps 20 calls/hour in memory per instance; no limits exist on `AuthSessionController` or `PublicSnapshotController`.
- **Spec:** Per-user daily AI parse quota stored in PostGIS (Flyway `V1006__ai_parse_quota.sql`, one row per user-day, atomic upsert), a configurable global daily cap that disables AI parsing with a localized message, and bounded per-IP token buckets for sign-in and public snapshot reads. Return 429 with `Retry-After`. Never log tokens, IPs or raw text.
- **Accept:** Limits survive restarts and multiple instances; concurrent requests cannot exceed the quota (Testcontainers race test); the client shows the localized message; existing flows unchanged under the limits.
- **Verify:** `scripts/check.sh backend '*Quota*'`, `scripts/check.sh backend '*RateLimit*'`; API docs updated.

### TV-1007 - Emit PII-free structured logs with request IDs
**PLANNED** · Low · M · P1 · Depends: none · Lanes: backend-ops/logging
- **Run:** code · Why: Spring Boot structured logging plus a pinned redaction list; request IDs already exist.
- **Spec:**
  - Set `logging.structured.format.console: ecs` in a `prod` section of `backend/src/main/resources/application.yml`. `application-local.yml` keeps the readable pattern.
  - `RequestCorrelationFilter` already sets `X-Request-Id` and MDC `requestId`; the ECS output must carry it as a field.
  - Add `PiiRedactingJsonMembersCustomizer` (Spring Boot `StructuredLoggingJsonMembersCustomizer`) that rewrites the message and exception text: emails, `Bearer` and share tokens, 43-character base64url runs that mix upper case, lower case and digits (the shape of a 256-bit token, so UUIDs, class names and stack frames are kept), latitude/longitude pairs with three or more decimals, and IATA booking references after `PNR`.
  - Never log request bodies, the `Authorization` header or the `Tripventory-Live-Link` header.
- **Accept:** A test logs a request carrying each PII kind and asserts none appears in the captured JSON; one request ID correlates the access and error lines; the local profile still prints readable lines.
- **Verify:** `scripts/check.sh backend '*Logging*'`.

### TV-1008 - Publish the data-source licence and attribution register
**PLANNED** · Med · M · P0 · Depends: none · Lanes: docs/legal/data-sources, data/attributions
- **Run:** research · Needs: web · Why: gather primary-source licence facts; unresolved UNESCO distribution approval remains a release blocker.
- **Catalogue copy:** Record Google Cloud Translation attribution, help links and indexable web markup from the catalogue workflow. Keep legal notices and source credits verbatim.
- **Spec:** `docs/legal/DATA_SOURCES.md` and `composeApp/.../composeResources/files/legal/attributions.json`: every bundled or fetched source (Wikidata CC0, GeoNames CC BY 4.0, OurAirports, Open-Meteo CC BY 4.0, CARTO/OSM ODbL, UNESCO, Eurostat, national statistics, fonts) with licence, URL, required attribution text and where it is shown. Record the UNESCO ShareAlike/distribution question as an explicit owner decision.
- **Accept:** Every source named in catalogue headers appears; data-doctor `UNESCO_LICENSE_REVIEW` has an owner-decided outcome or stays a named release blocker.
- **Verify:** A script check that each catalogue header source maps to a register row.

### TV-1009 - Draft the privacy policy and terms for owner and legal review
**PLANNED** · Med · S · P0 · Depends: none · Lanes: docs/legal/policies
- **Run:** research · Needs: web · Why: agents prepare sourced legal drafts; owner/legal review remains required before completion or publication.
- **Spec:** Draft `docs/legal/PRIVACY_POLICY.md` and `docs/legal/TERMS.md` from actual data flows (Google sign-in, PostGIS storage, optional Gemini parsing, Open-Meteo, CARTO tiles, share links, account deletion, analytics if TV-717 ships). Mark each claim with the code path that makes it true. Include the CARTO map-tile processing notice required by TV-888 evidence item E3.
- **Accept:** No claim without a code reference; open questions listed for the owner; nothing published in the app until the owner approves.
- **Verify:** Owner review recorded in the status file.

### TV-1010 - Prepare Android and iOS store submission evidence
**PLANNED** · Med · M · P0 · Depends: none · Lanes: androidApp/release, iosApp/release
- **Run:** ops · Why: signing preparation, privacy metadata, native CI and evidence checklist can proceed without store accounts or local devices.
- **Tier:** Med, because the checklist is fixed; authenticated signing, physical installation and actual store forms are later TV-1070/R9 release evidence.
- **Spec:** Android: release signing config without committed secrets, Data safety answers derived from TV-1009, target SDK check. iOS: `PrivacyInfo.xcprivacy` with required-reason APIs, location usage strings for OD-40 auto-visits, export compliance. One checklist in `docs/ops/STORE_READINESS.md`.
- **Accept:** Non-secret signing/configuration and applicable credential-free native CI build/smoke checks pass; privacy manifest, draft store answers with code/evidence references, unresolved questions and exact operator/authorized-assistant handoff steps are recorded. Do not claim real signing or store validation. TV-1070/R9 requires actual signed Android and iOS builds installed on physical devices, verified store forms and evidence before release.
- **Verify:** CI native jobs with no production credentials; checklist and privacy review. Use owner-held credentials only later in the authorized secure account/secret flow; no secret in Git, model prompts, logs or artifacts; no automatic submission, enrollment or release.

### TV-1011 - Verify low-passenger airport outliers, IATA A–F
**PLANNED** · Low · M · P0 · Depends: none · Lanes: data/airport-passengers/a-f, file/airport-passengers
- **Run:** verify · Why: one figure per row from a primary report, or an honest removal; the procedure is fixed.
- **Contract:** data-doctor `PASSENGER_LOW_OUTLIERS`; `backend/src/main/resources/catalogue/airport-passengers.tsv`. Rarity rules stay unchanged.
- **Spec:** For each row with 1–10 annual passengers and IATA starting A–F (78 rows): confirm metric and service from an operator, national statistics or regulator report; correct the figure and year with a direct URL; or remove the row so the airport becomes unknown rather than Mythic. Never estimate.
- **Record:** Append `iata`, `old_value`, `new_value` (or `REMOVED`), `year`, `source_url` and `checked_on` per row to `docs/data/passenger-outliers-<shard>.tsv`, where the shard is `a-f`, `g-m`, `n-s` or `t-z`.
- **Accept:** Every shard row has a direct source or is removed; data-doctor count drops by the shard size minus confirmed tiny figures, which are listed with their sources in the status file.
- **Verify:** `python3 scripts/data-doctor.py --json`; `scripts/check.sh backend '*Passenger*'`.

### TV-1012 - Verify low-passenger airport outliers, IATA G–M
**PLANNED** · Low · M · P0 · Depends: none · Lanes: data/airport-passengers/g-m, file/airport-passengers
- **Run:** verify · Why: one figure per row from a primary report, or an honest removal; the procedure is fixed.
- **Spec:** TV-1011 contract and rules for IATA G–M (69 rows).
- **Accept:** As TV-1011 for this shard.
- **Verify:** As TV-1011.

### TV-1013 - Verify low-passenger airport outliers, IATA N–S
**PLANNED** · Low · M · P0 · Depends: none · Lanes: data/airport-passengers/n-s, file/airport-passengers
- **Run:** verify · Why: one figure per row from a primary report, or an honest removal; the procedure is fixed.
- **Spec:** TV-1011 contract and rules for IATA N–S (57 rows).
- **Accept:** As TV-1011 for this shard.
- **Verify:** As TV-1011.

### TV-1014 - Verify low-passenger airport outliers, IATA T–Z
**PLANNED** · Low · S · P0 · Depends: none · Lanes: data/airport-passengers/t-z, file/airport-passengers
- **Run:** source-research · Needs: web-research · Why: discover and read operator or authority reports; a known-URL fetch is not enough.
- **Sequencing:** The four shards edit the same passenger TSV. Read-only research can happen in parallel, but the shared lane allows just one claimed writer; finish the started shards before publishing T–Z. FAA boardings and estimated totals are not verified annual passenger counts.
- **Spec:** TV-1011 contract and rules for IATA T–Z (35 rows).
- **Accept:** As TV-1011 for this shard.
- **Verify:** As TV-1011.

### TV-1015 - Resolve national capitals against the pinned GeoNames snapshot
**PLANNED** · Med · M · P1 · Depends: none · Lanes: data/city-identity/capitals
- **Run:** code · Needs: web · Why: deterministic matching against a downloaded snapshot; ambiguities go to review.
- **Contract:** data-doctor `CITY_IDENTITY`; `catalogue/sets/world-capitals.tsv` (195 rows). Names are not identities.
- **Spec:** Add a GeoNames ID column resolved against the pinned snapshot (country + feature class P + name/alternate names); list ambiguous or unmatched rows with candidates for review instead of guessing. Never change which city is the capital.
- **Accept:** 195/195 rows carry an ID or an explicit review entry; the sync uses the ID when present; tests cover two ambiguous names.
- **Verify:** `scripts/check.sh backend '*Capital*'`; data-doctor metrics.

### TV-1016 - Resolve Top Cities 1–125 against the pinned GeoNames snapshot
**PLANNED** · Low · M · P1 · Depends: TV-1015 · Lanes: data/city-identity/top-001-125, file/top-cities, file/city-identity-review
- **Run:** code-low · Needs: web · Why: reuses the TV-1015 matcher and column on a fixed row range.
- **Source:** Use only the pinned `geonamescache==3.0.2` wheel and SHA-256 from `scripts/resolve_city_set_geonames.py`; no independent web discovery or unpinned snapshot.
- **Spec:** TV-1015 rules for `catalogue/sets/top-cities.tsv` rows 1–125 in file order.
- **Accept:** As TV-1015 for this range.
- **Verify:** As TV-1015.

### TV-1017 - Resolve Top Cities 126–250 against the pinned GeoNames snapshot
**PLANNED** · Low · M · P1 · Depends: TV-1015 · Lanes: data/city-identity/top-126-250, file/top-cities, file/city-identity-review
- **Run:** code-low · Needs: web · Why: reuses the TV-1015 matcher and column on a fixed row range.
- **Source:** Use only the pinned `geonamescache==3.0.2` wheel and SHA-256 from `scripts/resolve_city_set_geonames.py`; no independent web discovery or unpinned snapshot.
- **Spec:** TV-1015 rules for rows 126–250.
- **Accept:** As TV-1015 for this range.
- **Verify:** As TV-1015.

### TV-1018 - Verify sight coordinates, slugs a–f
**PLANNED** · Low · M · P1 · Depends: none · Lanes: data/coordinates/a-f, file/coordinate-provenance
- **Run:** source-research · Needs: web-research · Why: discover and inspect authoritative coordinates and their underlying references; a known-URL fetch is not sufficient.
- **Contract:** `scripts/data/coordinate-provenance.json` (301 records; derive current statuses from the inventory), data-doctor `COORDINATE_VERIFICATION`.
- **Spec:** For slugs a–f (86 records): compare with the official site, UNESCO WHC page or Wikidata P625 with its underlying reference. Record `SOURCE_MATCHED` only after reviewing identity, point role, datum, licence and source distance; reserve `VERIFIED` for final human reviewer sign-off. Flag > 2 km differences and ambiguous, inaccessible or unreferenced evidence for review; leave those records `UNVERIFIED`; only correct a canonical pin with reviewed source evidence and matching point role, never silently. Preserve any already matched or verified records unless evidence requires a reviewed correction.
- **Accept:** Every shard record is either already matched/verified, newly `SOURCE_MATCHED`, or explicitly unresolved with candidate evidence or reason; `COORDINATE_EVIDENCE_MATCH` stays green. The final human-verification release gate is unchanged.
- **Evidence:** Before claim, find and open authoritative sources for three in-scope places without supplied URLs. Record what point each source describes and the source URL. A source for a surrounding region, visitor centre or other feature is not evidence for the named point. Missing or inaccessible references stay unresolved; never substitute search snippets. Applies to TV-1018–TV-1020.
- **Execution:** After claim, prepare once: `work=$(mktemp -d) && python3 scripts/coordinate-research.py inventory a-f --output "$work/inventory.tsv" && printf 'Scratch: %s\n' "$work"`. Retain the printed path (use it explicitly in later shell calls); read consecutive 20-row slices (first `sed -n '2,21p' "$work/inventory.tsv"`), not full sidecar/catalogue dumps. After creating the explicit slug→QID mapping and caching batched public responses, run `python3 scripts/coordinate-research.py wikidata "$work/mapping.json" "$work/response.json" --output "$work/candidates.jsonl"`; for other sources use `python3 scripts/coordinate-research.py compare "$work/points.json" --output "$work/distances.jsonl"`. Review new output in batches. Review actual references and semantics before writing evidence; these tools never approve or edit records.
- **Verify:** `python3 scripts/data-doctor.py --json`.

### TV-1019 - Verify sight coordinates, slugs g–o
**PLANNED** · Low · M · P1 · Depends: none · Lanes: data/coordinates/g-o, file/coordinate-provenance
- **Run:** source-research · Needs: web-research · Why: discover and inspect authoritative coordinates and their underlying references; a known-URL fetch is not sufficient.
- **Spec:** TV-1018 rules (automated `SOURCE_MATCHED`, human-only `VERIFIED`; unresolved stays `UNVERIFIED`) for slugs g–o (111 records).
- **Accept:** As TV-1018 for this shard.
- **Execution:** After claim, prepare once: `work=$(mktemp -d) && python3 scripts/coordinate-research.py inventory g-o --output "$work/inventory.tsv" && printf 'Scratch: %s\n' "$work"`. Retain the printed path (use it explicitly in later shell calls); read consecutive 20-row slices (first `sed -n '2,21p' "$work/inventory.tsv"`), not full sidecar/catalogue dumps. After creating the explicit slug→QID mapping and caching batched public responses, run `python3 scripts/coordinate-research.py wikidata "$work/mapping.json" "$work/response.json" --output "$work/candidates.jsonl"`; for other sources use `python3 scripts/coordinate-research.py compare "$work/points.json" --output "$work/distances.jsonl"`. Review new output in batches. Review actual references and semantics before writing evidence; these tools never approve or edit records. Reuse the evidence method from `docs/implementation/status/TV-1018.md` once if present; never repeat that shard or assume its conclusions apply.
- **Verify:** As TV-1018.

### TV-1020 - Verify sight coordinates, slugs p–z
**PLANNED** · Low · M · P1 · Depends: none · Lanes: data/coordinates/p-z, file/coordinate-provenance
- **Run:** source-research · Needs: web-research · Why: discover and inspect authoritative coordinates and their underlying references; a known-URL fetch is not sufficient.
- **Spec:** TV-1018 rules (automated `SOURCE_MATCHED`, human-only `VERIFIED`; unresolved stays `UNVERIFIED`) for slugs p–z (104 records).
- **Accept:** As TV-1018 for this shard.
- **Execution:** After claim, prepare once: `work=$(mktemp -d) && python3 scripts/coordinate-research.py inventory p-z --output "$work/inventory.tsv" && printf 'Scratch: %s\n' "$work"`. Retain the printed path (use it explicitly in later shell calls); read consecutive 20-row slices (first `sed -n '2,21p' "$work/inventory.tsv"`), not full sidecar/catalogue dumps. After creating the explicit slug→QID mapping and caching batched public responses, run `python3 scripts/coordinate-research.py wikidata "$work/mapping.json" "$work/response.json" --output "$work/candidates.jsonl"`; for other sources use `python3 scripts/coordinate-research.py compare "$work/points.json" --output "$work/distances.jsonl"`. Review new output in batches. Review actual references and semantics before writing evidence; these tools never approve or edit records. Reuse the evidence method from `docs/implementation/status/TV-1018.md` once if present; never repeat that shard or assume its conclusions apply.
- **Verify:** As TV-1018.

### TV-1021 - Make Settings a full-screen destination organized by user goals
**PLANNED** · Med · M · P0 · Depends: TV-1001, TV-1002 · Lanes: compose-ui/settings, file/App.kt
- **Run:** ui · Why: the layout is pinned by the defect register and judged on captures.
- **Tier:** Med, because the defect register (D1, D2, D23) pins the route, group order, two-pane breakpoint, rows and danger zone. An independent HIGH design verdict is still required.
- **Contract:** [Design audit — Settings](../product/DESIGN_AUDIT_2026-12-19.md#settings), defects D1–D2 and D23 (share-link button wrap); PRODUCT_PRINCIPLES §5; sole dark theme. Reuse the existing sections unchanged inside the new shell.
- **Spec:**
  - **Route.** Replace the 560 dp `AlertDialog` with `#/settings`, opened from the `navigation-options` gear. Each group has a deep link, `#/settings/<group>`.
  - **Layout.** Phone is full screen with a top app bar and back. At 840 dp and wider it is two-pane: a 320 dp group list, and the selected group's content on the right.
  - **Groups, in order:**
    1. Account: header with the signed-in display name and sign-out.
    2. Travel counting: existing `CountryCountingPreferencesSection`, with a summary row that shows the current counting universe ("193 countries").
    3. Privacy & sharing: existing `PrivacySettingsSection`, with a slot for TV-1054.
    4. Language: the current language as the row value.
    5. Your data: export and Trash.
    6. About: version, plus licences from TV-1008 when present.
    7. Danger zone: account deletion, last and below a divider, in the error colour.
  - Each group shows a title, a one-line purpose and its rows with current values.
- **Accept:**
  - Back returns to the origin route with its scroll and selection.
  - A direct link to every group works.
  - Every previous control is reachable in ≤ 2 taps.
  - Keyboard order follows the visual order.
  - 200 % text and reduced motion work.
  - `settings-phone`, `settings-wide` and `settings-privacy-phone` captures show the new design.
  - An independent HIGH design verdict gives two concrete observations.
- **Verify:** `scripts/check.sh composeApp '*Settings*'`; web smoke; PR captures `settings-*`.

### TV-1022 - Give the Explore map the first viewport and hide research tools
**PLANNED** · Med · M · P0 · Depends: TV-1002 · Lanes: compose-ui/explore/chrome, file/explore-map-screen
- **Run:** ui · Why: hierarchy pinned by the defect register and judged on captures.
- **Tier:** Med, because the defect register (D3–D7) pins the viewport share, the chrome rows and every copy change. It waits for PR #344 through the shared `file/explore-map-screen` lane (TV-902).
- **Contract:** [Design audit — Explore](../product/DESIGN_AUDIT_2026-12-19.md#explore), defects D3–D7. TV-894 owns detail-screen chrome; this ticket owns the root and the place sheet copy.
- **Spec:**
  - **D3:** On phone, merge search, locate and shuffle into one row. Fold Sort, Filters and Full list into one control with a count badge. Move the set chips into the filter sheet.
  - **D4:** Show "World sights preview" only behind the existing owner/dev flag, never in production builds.
  - **D5:** A filter with no match shows "No places match these filters" with a "Clear filters" action.
  - **D6:** Place detail replaces `Location: lat, lon` with a region line and an "Open in maps" action that reuses `MapLinks.kt`.
  - **D7:** Merge "Log another visit" and "Go again" into one action.
- **Accept:**
  - At 390 × 844 the `explore-map` node is ≥ 55 % of the viewport height (E2E bounding box), with at most two chrome rows above it (`explore-phone`).
  - The production build has no research chip (E2E with the flag off).
  - `explore-filter-no-match-phone`, `explore-place-phone` and `explore-go-again-phone` captures match the spec.
  - Existing Explore E2E pass.
  - An independent HIGH design verdict.
- **Verify:** `scripts/check.sh composeApp '*Explore*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`.

### TV-1023 - Rebuild Overview hierarchy and an honest first-run state
**PLANNED** · Med · L · P1 · Depends: TV-1001, TV-1002, TV-1136 · Lanes: compose-ui/overview/hierarchy, file/overview-travel-card
- **Run:** ui · Why: apply D8–D12 and the period contract across first-run and returning layouts on phone and wide screens.
- **Tier:** Med. Reconcile first-run and returning layouts with period comparisons, partial date precision and the map hierarchy across screen sizes.
- **Contract:** [Design audit — Overview](../product/DESIGN_AUDIT_2026-12-19.md#overview), defects D8–D12; [travel analytics](../architecture/TRAVEL_ANALYTICS.md) periods, comparison and presentation; TV-332/TV-370 own the First Stamp moment; TV-1024 owns partial-number rules; TV-1137 owns the drill-down.
- **Spec:**
  - **D8:** Returning users see a state headline: counted countries and continents, from the existing footprint read. "Collect the world." appears only in the empty state.
  - **D9:** The five stat tiles share one `surfaceContainerLow` surface. Accent colour goes on icons only.
  - **D10:** The "Sections" chooser moves behind an Edit action in the header.
  - **D11:** An empty account shows one invitation with the capture action, and no tiles.
  - **D12:** At 1440 px the map takes ≥ 60 % of the content width.
  - **D13, the period selector.** The top of the travel card has one row: the current year, the previous year, "All time" and "More".
    - "More" opens a compact sheet with:
      - every year that has dated evidence, newest first, each with its count of countries
      - "Month", a tap-only month stepper
      - "Custom range", using `StepDateRangeField` (OD-15)
    - A chosen month or range takes the place of "More", shown with its label and a clear action.
    - The Era scrubber stays inside All time.
    - The default stays All time. The selection is screen-scoped and survives recomposition.
    - Test tags:
      - The existing tags `overview-stats-year-all` and `overview-stats-year-<y>` stay on the equivalent controls.
      - New tags: `overview-period-more`, `overview-period-sheet`, `overview-period-month` and `overview-period-range`.
  - **D14, period figures.** Everything comes from `GET /api/v1/dashboard/analytics` (TV-1136). Compose computes no figure.
    - The card title names the period.
    - The headline is countries in the period, with "N new" under it.
    - The tiles:
      - flights, DATE_ONLY, MONTH and YEAR included, with TV-1024 coverage and a precision breakdown; possibly-in-period flights stay visible without inflating the selected period
      - new airports
      - cities
      - UNESCO sites
      - world sights

      Entity tiles show their count in the period and "N new"; flights show their count and precision coverage, never a meaningless new-flight metric. Lifetime omits the New/Revisited split.
    - Below them sits a quiet comparison line, for example "vs 2023: +5 countries · +3 flights", or "No earlier records".
    - All time adds a By year strip: one compact bar per year, with new countries highlighted. A bar selects its year.
    - First visit unknown is included in the visited count; "may fall in this period" is separate, never added to it.
    - Preserve existing distance, time in the air (with coverage), distinct-airline and visited-airport stats for the selected period. The records below (longest flight, top airport, top route, top airline, rarest find) follow the period as today.
    - Tiles open the TV-1137 drill-down once it ships. Until then they are not tappable.
- **Accept:**
  - Captures: `dark-only-overview-phone`, `dark-only-overview-wide`, `overview-empty-phone`, `overview-period-sheet-phone`, `overview-year-phone` (a past year with its comparison) and `overview-range-phone`.
  - No zero is shown for an unknown value.
  - Selecting a period updates every figure and the map together.
  - Every tile's accessibility label names its period.
  - A browser context with another `timezoneId` shows the same figures.
  - 200 % text is verified.
  - An independent HIGH design verdict.
- **Verify:** `scripts/check.sh composeApp '*Overview*'`; web smoke.

### TV-1024 - Show statistics honestly when data is partial
**PLANNED** · Med · M · P1 · Depends: none · Lanes: shared-domain/stats-honesty, compose-ui/overview/stats
- **Run:** code · Why: pure rules plus label changes inside existing tiles.
- **Contract:** [Production readiness — honest statistics](../product/PRODUCTION_READINESS.md#honest-statistics).
- **Spec:** Distance, time in the air and percentages carry a coverage state (complete, partial with count of missing inputs, unknown). Partial values show "at least" wording and the missing count; unknown shows "Unknown", never 0. Shared pure functions with tests; tiles only read them.
- **Accept:** Fixtures with missing times or airports never render 0 for unknown; seven locales.
- **Consumers:** The coverage states also read the missing-input counts that TV-1135 reports for distance and time in the air. Keep them in a shared type with no UI dependency.
- **Verify:** `scripts/check.sh shared '*Stats*'`; `scripts/check.sh composeApp '*Overview*'`.

### TV-1135 - Classify travel in any period with one shared function
**PLANNED** · Low · M · P1 · Depends: none · Lanes: shared-domain/travel-analytics
- **Run:** code · Why: the contract pins every type, rule and fixture; pure Kotlin with table-driven tests.
- **Contract:** [Travel analytics](../architecture/TRAVEL_ANALYTICS.md) facts, periods, status, repeat visits and comparison. Reuse `WrappedSpan` and `WrappedRange` (TV-375). Distance and time in the air carry the number of flights that lack coordinates or times; TV-1024's coverage states read those counts, so this ticket does not wait for it.
- **Spec:** Add `shared/src/commonMain/kotlin/io/tripventory/shared/domain/analytics/`:
  - `AnalyticsPeriod.kt` holds the five periods.
    - Each has `range(): WrappedRange?`: null for Lifetime; Jan 1 of the first evidence year to Dec 31 of `y` for `Through(y)`.
    - Each has a stable cache `key`: `all`, `y2024`, `m2024-02`, `r2023-12-20..2024-01-10`, `t2019`.
  - `AnalyticsFacts.kt` holds these types:
    - `AnalyticsKind { COUNTRY, AIRPORT, CITY, UNESCO, SIGHT }`
    - `AnalyticsEvidence(entityId, kind, span: WrappedSpan?, exactDays: Boolean, source: AnalyticsSource(kind, id))`
    - `AnalyticsFlight(segmentId, departureSpan: WrappedSpan, datePrecision, originAirportId, destinationAirportId, distanceKm: Int?, airMinutes: Int?, flightNumber: String?)`
    - `continentsOf: Map<String, Set<String>>`
  - `TravelAnalytics.kt` holds two functions:
    - `summarize(facts, period, compare, today): AnalyticsSummary`
    - `items(facts, period, kind, status): List<AnalyticsItem>`, sorted by (first day in the period, entity ID)
  - Implement exactly the contract's rules:
    - the four evidence cases and the four statuses
    - the start of the records
    - stays, which merge on touch and take lower bounds from coarse items; airport movements
    - possible duplicates
    - the comparison periods, including the year to date for the current year through `today`
    - By year, continents, and the `unknownReason` of every First visit unknown item
  - Constraints: no I/O, no platform code, each file < 48 KB.
- **Accept:** Table-driven `commonTest` fixtures, one per rule:
  - A country whose only evidence is a landing on 2024-03-04 is New in 2024, in March 2024 and in Range(2024-03-01..2024-03-31). It is not in period in 2023.
  - Adding a 2023 visit makes it Revisited in 2024.
  - An undated stop does not veto the first recorded dated visit: New with an `UNDATED_SOURCE` caveat; an earlier dated visit makes it Revisited.
  - A visit spanning 2024-02-20..2024-03-10 alone is Possibly in March; adding a separate exact March visit makes it First visit unknown, with `CROSSES_START`.
  - A trip stop dated only by its trip, 2023-12-28..2024-01-03:
    - Possibly in both years.
    - Inside Range(2023-12-20..2024-01-10).
    - A landing of that trip on 2023-12-28 makes the country inside 2023.
  - A YEAR-precision 2024 visit is inside 2024 and crossing in each month of 2024.
  - A flight dated 2023-12-31 counts in 2023 flights, and its arrival airport, dated 2024-01-01, counts in 2024.
  - DATE_ONLY, MONTH and YEAR flights count in Lifetime and every containing period, including airports and distance; they make time in the air partial. A MONTH flight counts in its month and year, a YEAR flight in its year; narrower overlapping periods list it as possible with its recorded precision and never invent a day. Equal coarse periods do not flag duplicate flights.
  - Stays:
    - A landing day, four visit days and a stop on consecutive days make 1 stay.
    - Trips in March and July make 2.
    - A MONTH visit alone gives "at least 1".
    - A duplicated landing on one day is 1 stay.
  - Two segments with the same origin, actual destination, date and flight number are one possible duplicate. Both still count.
  - Records start: with no dated item before 2023, 2023 shows its new counts with `recordsStart`.
  - Comparisons:
    - 2024 compares with 2023.
    - With `today` = 2024-06-30, 2024 compares Jan 1–Jun 30 with the same dates of 2023.
    - February 2024 against February 2023, before the records start, says "No earlier records".
    - Range and Lifetime have none.
  - `Through(2019)` leaves out undated items and reports them separately.
  - A property test over generated fixtures: count in period = New + Revisited + First visit unknown, and Possibly is never in the count.
- **Verify:** `scripts/check.sh shared '*TravelAnalytics*'`.

### TV-1141 - Record historical flights with month or year precision
**PLANNED** · Med · M · P1 · Depends: TV-250, TV-251, TV-277, TV-1135 · Lanes: backend-aviation/history-precision, shared-domain/flight-precision, compose-ui/flights/historical-capture, file/flight-api-models, file/flight-api-client, file/country-catalog-repository, file/flight-correction-service
- **Run:** ui · Needs: vision · Why: the implementing agent must inspect and refine how the new day/month/year selector and resulting labels read on compact capture, list and detail screens; independent domain and visual review remain required.
- **Contract:** [Travel analytics](../architecture/TRAVEL_ANALYTICS.md), Facts, Periods and owner decisions. Extend existing historical DATE_ONLY support rather than adding a second flight store.
- **Spec:**
  - Add MONTH and YEAR precision to the authoritative historical flight persistence and API. Record a departure year/month or year only as an explicit precision plus closed span; no fabricated day, clock time, offset, or occupied interval. Reuse existing activity identity, status, endpoints, provenance, deletion/restore and sync. Preserve DATE_ONLY and timed behaviour and existing clients; do not emit fake dates on legacy wire fields.
  - Extend manual/offline capture and correction to select full day, month or year, with separate precision-aware validation. MONTH/YEAR are historical confirmed records only; reject planned or live-state uses. Default to existing exact-date capture. Flight list/detail/logbook show the recorded precision, optional flight number, and actual endpoint for diversions; sorting may use a documented span key but never display it as a real day.
  - Imports may recognize unambiguous YYYY-MM or YYYY fields after explicit confirmation; ambiguous inputs remain reviewable, never coerced to Jan 1. No new import format or fabricated timestamps. Old clients and existing records continue to work.
  - No inferred timed layover or duration from coarse dates. Airport contact and flight count are eligible; country credit follows existing qualifying stay evidence or an explicit COUNT/transit decision. Reuse existing country-impact confirmation; neither takeoff alone nor an uncertain connection credits a country.
  - Expose departure span/precision and endpoint facts to TV-1136. Exclude coarse-only ordering from exact-day duplicate/overlap inference.
- **Accept:**
  - A completed MONTH flight (2024-03) and YEAR flight (2024) persist, round-trip through API and offline sync, and remain editable/deletable/restorable. No synthetic day or time in storage or UI.
  - Lifetime and 2024 include both; March includes the MONTH flight and lists the YEAR flight as possibly in that period. A date-only and timed fixture stay unchanged; neither coarse flight contributes invented duration.
  - A coarse arrival counts its airport; country credit respects an explicitly confirmed stay and transit exclusion. Planned/cancelled/soft-deleted records are not counted.
  - Seven-locale precision labels; existing registered flight capture/detail views updated as needed. Independent visual review by a vision-capable reviewer.
- **Verify:** `scripts/check.sh shared '*Flight*'`; `scripts/check.sh backend '*Flight*'`; `scripts/check.sh composeApp '*Flight*'`; focused web smoke; TV-1140 release test.

### TV-1136 - Serve period analytics from the authoritative travel facts
**PLANNED** · Med · M · P1 · Depends: TV-1135, TV-1141 · Lanes: backend-dashboard/analytics, file/overview-stats-service, file/user-footprint-repository, file/flight-api-models, file/flight-api-client
- **Run:** code · Why: one read over existing readers with pinned SQL rules; Testcontainers proves the cross-reader rule.
- **Tier:** Med, because it joins the landing, footprint, country and set readers under one snapshot and changes the facts behind Overview's existing figures.
- **Contract:**
  - [Travel analytics](../architecture/TRAVEL_ANALYTICS.md) facts, API and performance.
  - [Cross-reader consistency](../architecture/ROADMAP_ARCHITECTURE.md#cross-reader-consistency-binding).
- **Spec:**
  - **Facts.** `TravelAnalyticsFactsLoader.load(userId)` runs in one read-only `REPEATABLE READ` transaction and builds `AnalyticsFacts` (TV-1135):
    - **Flights and airport contacts** come from `JdbcCountryFlightLandings`, whose SQL already reads DATE_ONLY rows. Add the eligible-segment list with the contract's departure span/precision, actual endpoints, distance from airport coordinates, minutes when timed and the flight number. Include coarse flights from TV-1141. `timedFlights` stays for its callers.
    - **Countries from flights** are the landings whose `counted` decision is true. Takeoff and transit countries never enter.
    - **Other country, city and place evidence** comes from the `UserFootprintService` facts:
      - Add nullable `endsOn` and `precision` to `DirectVisitFact`.
      - Add the stop's own interval to `TripStopFact`, falling back to its trip's `starts_on` and `ends_on` as a coarse span. Defaults keep existing callers unchanged.
      - Spans never use `started_at AT TIME ZONE 'UTC'`. The existing `on_date` stays for its callers.
      - Propagated city and country credit is taken from `FootprintPolicy.evaluate`'s `Because` paths, with each path mapped to its source's span by source ID.
    - **Country filter.** Countries go through `CountryCatalogService`'s category inclusion, replacements and manual-mark setting.
    - **UNESCO and sights** are the active `collection_member` rows of `WORLD_UNESCO` and `TOP_1000_SIGHTS`, intersected with the visited IDs in one grouped SQL.
    - **Continents** come from the catalogue's country codes.
  - **Reads.**
    - `GET /api/v1/dashboard/analytics` and `GET /api/v1/dashboard/analytics/items`, exactly as the contract's API section states, in a new `TravelAnalyticsController.kt` under `/api/v1/dashboard`.
    - DTOs in a new `shared/src/commonMain/kotlin/io/tripventory/shared/api/TravelAnalyticsModels.kt`, plus `travelAnalytics` and `travelAnalyticsItems` in the existing API client.
    - The ETag is a hash of the body, and `If-None-Match` returns 304.
  - **Overview.** `OverviewStatsService` reads its year and lifetime figures from the same facts: flights, distance, airports, airlines and months.
    - DATE_ONLY, MONTH and YEAR flights count in their containing periods and Lifetime; narrower overlaps are exposed separately.
    - Years use the flight date; both `studioFlightCalendar` modes now return the origin-local date.
    - A country's `visits` becomes its stays.
    - Add `dateOnlyFlights`, `monthOnlyFlights`, `yearOnlyFlights`, `possibleFlights` and `minutesCoverage` to `OverviewStatsDto`, with safe defaults.
  - **Performance.** Add the contract's three reads to `QueryBudgetPerformanceTest`. Record EXPLAIN, p50 and p95 in the status file.
- **Accept:**
  - **Testcontainers fixtures:**
    - A COMPLETED DATE_ONLY flight counts in 2023 flights, airports and qualifying countries. A MONTH-only flight counts in its month/year; a YEAR-only flight counts in its year and appears as uncertain in each narrower overlapping period. Country stays for coarse flights require qualifying evidence or explicit confirmation.
    - A DIVERTED flight counts its actual destination, never the scheduled one.
    - A transit landing credits its airport and no country.
    - A soft-deleted flight disappears, and restoring it brings it back.
    - A manual country mark counts only with the setting on.
    - A category exclusion removes a country from every period.
  - **Cross-reader:**
    - Lifetime countries equal `CountryCatalogService`'s visited count.
    - Lifetime UNESCO sites and sights equal `CollectionProgressReader`'s collected counts.
    - Overview's 2023 flights equal `/analytics` 2023 flights.
  - Requests with `timeZone` = `Pacific/Kiritimati` and `Pacific/Pago_Pago` return identical figures for a New Year flight.
  - Owner isolation:
    - Another user's IDs return not found.
    - No response carries another account's data.
  - The items read pages in a stable keyset order across ties, and rejects a cursor after a preferences change.
  - Each of the three reads has p95 < 50 ms, with a SQL count independent of the number of years and the period length.
- **Verify:** `scripts/check.sh backend '*Analytics*'`; `scripts/check.sh backend '*OverviewStats*'`; `scripts/check.sh backend '*QueryBudget*'`.

### TV-1137 - Open the places and flights behind each Overview figure
**PLANNED** · Med · M · P1 · Depends: TV-1023 · Lanes: compose-ui/overview/drilldown, file/overview-travel-card
- **Run:** ui · Needs: render, vision · Why: one new sheet built from existing entity chips and rows, judged on registered captures.
- **Tier:** Med, because the sheet's layout and states need design judgement inside the pinned contract.
- **Contract:**
  - [Travel analytics](../architecture/TRAVEL_ANALYTICS.md) status, repeat visits, items read and presentation.
  - [Product Principles §3 and §5](../architecture/PRODUCT_PRINCIPLES.md).
- **Spec:**
  - **Opening.** Tapping a period tile or the headline countries figure opens one drill-down. A By year bar selects its year (TV-1023), not a second drill-down.
    - It is a bottom sheet on phones and a side panel at 1,200 px and wider.
    - Its title names the kind and the period, such as "Countries · 2024".
  - **Segments.** A segmented control shows New, Revisited and First visit unknown, each with its count. An empty segment is hidden.
    - A quiet "2 more may fall in this period" row opens the Possibly list.
  - **Rows.**
    - Countries, cities, UNESCO sites and sights reuse the explorable entity chip or card; airports reuse the airport chip.
    - Each row shows its stays ("3 stays", "at least 1") and its first and last day in the period. Tapping opens the entity detail.
    - Flight rows reuse the existing flight row and open the flight detail. An untimed flight shows its recorded precision (day, month or year); possible-in-period flights have their own list, and a possible duplicate links to both records.
  - **Unknowns.** A First visit unknown row names the crossing dated interval; a New row may show a quiet undated-source caveat.
    - It offers "Add a date", which opens that source's existing editor. The sheet refreshes after a save.
  - **Behaviour.**
    - Pages come from `GET /api/v1/dashboard/analytics/items`, 30 at a time, loaded on scroll.
    - Scroll position and segment survive recomposition, and closing returns focus to the tile.
    - Offline, the sheet shows cached pages with "As of …" and disables "Add a date".
  - **Views.** Register `overview-drilldown-countries-phone`, `overview-drilldown-countries-wide` and `overview-drilldown-flights-phone`.
- **Accept:**
  - The three captures exist.
  - Each tile opens its list, with counts that equal the tile and segments that add up to the figure.
  - On the registered view, a Compose Wasm Playwright test taps "Add a date" on an undated stop, saves an earlier date, and sees the row move from New to Revisited.
  - 200 % text, reduced motion and seven locales are verified.
  - An independent MED design verdict, with interaction evidence.
- **Verify:** `scripts/check.sh composeApp '*Overview*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`.

### TV-1138 - Build the Wrapped year from the period analytics
**PLANNED** · Med · M · P1 · Depends: TV-1136 · Lanes: shared-domain/wrapped, file/wrapped-deck, file/wrapped-input-loader
- **Run:** code · Needs: render · Why: maps a pinned summary onto existing slide line templates; deck tests assert lines and captures confirm layout.
- **Contract:**
  - [Travel analytics](../architecture/TRAVEL_ANALYTICS.md) comparison and presentation.
  - [API, presentation and cost](../architecture/ROADMAP_ARCHITECTURE.md#api-presentation-and-cost), the Wrapped pipeline and allowlisted aggregates.
- **Spec:**
  - **Input.** For a year deck, `WrappedInputLoader` makes one read: `GET /api/v1/dashboard/analytics?year=<y>&compare=true`.
    - It maps the result to `WrappedAnnualInput` in `WrappedMoreInput.kt`, a private allowlisted aggregate of counts and canonical IDs only. Names stay subject to the existing redaction.
    - Fields: period, countries, newCountries, revisitedCountries, firstUnknownCountries, flights, dateOnlyFlights, monthOnlyFlights, yearOnlyFlights, distance with coverage, newAirports, newCities, newUnesco, newSights, newContinents, comparison and recordsStart.
  - **Year deck.** New slide code goes in a new `WrappedAnnualSlides.kt`, so `WrappedDeckBuilder.kt` stays < 48 KB.
    - **Passport.** Replace `wrapped.line.airport_countries` with `wrapped.line.countries_visited` ("9 countries · 4 new"). Airport countries stay only on the Airport Collector slide.
    - **New this year.** A new `YEAR_DISCOVERIES` slide lists new countries, airports, cities, UNESCO sites, sights and continents.
      - Only lines with a nonzero value appear, and each is captioned "new in your records".
      - A year that starts the records is captioned "Your records start in <month year>".
    - **Year vs last.** `YEAR_VS_LAST` is built from the summary's comparison, not from `WrappedExtraSlides.yearVsLast(input.flights, year)`.
      - It no longer sets `timedFlightSubset`.
      - It is left out when there is no comparison.
    - **Flights.** Flight and distance lines read the summary, all recorded precisions included. Time in the air says "at least" when partial.
  - **Unchanged.** Lifetime and journey decks do not change.
  - **Share card.** The annual summary is the existing PNG export of the Passport and New this year slides, with the period label.
    - "Figures & Rarity only" hides names.
    - No new export path.
  - **Copy.** Add `wrapped.line.countries_visited` and `wrapped.slide.year_discoveries.*` in seven locales.
- **Accept:**
  - For a fixture account and year, the Passport and New this year lines equal the Overview analytics.
  - A year with only DATE_ONLY, MONTH or YEAR flights has flights > 0 and shows the comparison when earlier evidence exists.
  - A year with no earlier records leaves out Year vs last and names the records start.
  - Lifetime and journey decks are byte-identical before and after.
  - Redaction hides names.
  - The `wrapped-year-phone` capture is updated and a new `wrapped-year-discoveries-phone` view is registered.
  - The seven locales are in parity.
- **Verify:** `scripts/check.sh shared '*Wrapped*'`; `scripts/check.sh composeApp '*Wrapped*'`.

### TV-1139 - Mark the first recorded visit using the shared New rule
**PLANNED** · Med · S · P1 · Depends: TV-1136 · Lanes: backend-countries/first-time, file/country-catalog-repository
- **Run:** code · Why: one SQL ranking replaced by the contract's New rule over the facts TV-1136 loads; fixtures pin it.
- **Contract:** [Travel analytics](../architecture/TRAVEL_ANALYTICS.md) status of an entity, and the first-time star decision.
- **Spec:**
  - **Rule.** `CountryCatalogService.firstTimeCountriesByTrip` and `firstTimeCountriesByFlight` give a trip or flight the star for a country under the shared New rule, using its qualifying arrival/visit span and joint earliest supported interval when coarse records overlap.
    - The test is `TravelAnalytics` (TV-1135), run over the facts that `TravelAnalyticsFactsLoader` (TV-1136) loads.
    - This replaces `findFirstTimeWinners`' ordering by `visit.ends_on` and departure-first stop dates.
  - **Withheld.** A definitely earlier dated visit withholds the star. Undated evidence alone is not a veto; wholly undated sources cannot earn a dated star.
  - **Joint.** Sources with overlapping plausible earliest intervals may share the star. Do not invent a day or force a winner between coarse records.
  - **Label.** First recorded visit, not a proof of first-ever real-world travel.
- **Accept:**
  - An undated visit of Portugal does not remove the star from a 2024 Lisbon trip; dating it to 2015 does.
  - A MONTH-precision March 2019 visit and a landing on 2019-03-04 may share the earliest-window star; a confirmed February 2019 visit removes it.
  - A trip from 2019-03-01 to 2019-03-10 that holds that landing gets the star.
  - A landing and a trip that start on the same day both get it.
  - Deleting a definitely earlier dated visit restores the star on the next read.
  - Each fixture runs against the same account in Testcontainers.
- **Verify:** `scripts/check.sh backend '*FirstTime*'`; `scripts/check.sh backend '*CountryCatalog*'`.

### TV-1140 - Qualify annual statistics end to end
**PLANNED** · Low · M · P0 · Depends: TV-1137, TV-1138, TV-1139 · Lanes: tests/e2e/annual-stats
- **Run:** code-low · Why: one Playwright suite over existing helpers and a pinned fixture with pinned expected figures.
- **Contract:**
  - [Travel analytics](../architecture/TRAVEL_ANALYTICS.md).
  - [Production readiness](../product/PRODUCTION_READINESS.md) R7.
- **Spec:**
  - **Suite.** Add `e2eTest/src/test/kotlin/io/tripventory/e2e/AnnualStatisticsWebE2ETest.kt`, tagged `@Tag("release")`, on a fresh `@Tag("mobile")` context.
    - It seeds one account through the API the app uses, with the existing helpers in `WebE2ESupport.kt`. A missing helper, for a DIVERTED segment or an undated trip, is added there.
    - The fixture uses only past years, so the real date never changes the result.
  - **Fixture:**
    - **2023:**
      - WAW→LIS on 2023-03-10 and LIS→WAW on 2023-03-15, both timed.
      - WAW→PRG departing 2023-12-31 23:10 and arriving 2024-01-01 00:20 local.
      - A completed trip dated 2023-12-31..2024-01-03, with a Prague stop that has no dates of its own.
    - **2024:**
      - A DATE_ONLY flight MAD→WAW on 2024-02-14.
      - WAW→FRA 07:00–08:40, then FRA→JFK 10:30 on 2024-05-02. FRA is a transit under the default 360-minute threshold.
      - JFK→LIS on 2024-05-10, 08:00–20:00 local, recorded twice.
      - WAW→VIE on 2024-06-01, DIVERTED to BTS.
      - A MONTH-precision visit of Italy in July 2024.
      - An EXACT_DAY check-in on 2024-07-12 at a place in Italy that is a member of both `WORLD_UNESCO` and `TOP_1000_SIGHTS`, picked by stable ID from the E2E catalogue.
      - A completed undated trip with a Paris stop, plus an EXACT_DAY visit of Paris on 2024-09-14.
      - WAW→ATH on 2024-08-01, then soft-deleted.
  - **Expected figures.**

    | Period | Countries (new · revisited · first visit unknown · possibly) | Flights (DATE_ONLY · possible duplicates) | Airports (new) |
    |---|---|---|---|
    | 2023 | 2 (PT, PL · 0 · 0 · CZ) | 3 (0 · 0) | 2 (2) |
    | 2024 | 7 (US, SK, IT, FR · PL, PT · CZ · 0) | 6 (1 · 1) | 7 (PRG, MAD, FRA, JFK, BTS) |
    | February 2024 | 1 (0 · PL · 0 · 0), "No earlier records" | 1 (1 · 0) | 2 (1) |
    | 2023-12-20..2024-01-10 | 1 (CZ · 0 · 0 · 0) | 1 (0 · 0) | 2 (1) |
    | All time | 7 | 9 (1 · 1) | 7 |

    - None of these count: Spain (takeoff only), Germany (transit), Austria (the scheduled destination), Greece (deleted).
    - In 2024, Czechia is First visit unknown because its trip stop may fall on Dec 31; France is New in the recorded dated history, with an undated-source caveat.
    - 2024 has one new UNESCO site, one new sight and one new continent (North America).
    - Prague as a city is only possibly in 2024, because an airport never credits a city. Paris is New in the recorded dated history, with an undated-source caveat. Any other city follows the check-in place's `WITHIN_CITY_BOUNDARY` link, which the test reads from the catalogue fixture.
    - 2024 compares with 2023 as countries 7 vs 2, new 4 vs 2, flights 6 vs 3 and new airports 5 vs 2.
  - **Steps:**
    1. Select each period and assert the figures.
    2. Open the 2024 Countries drill-down and assert the three lists.
    3. "Add a date" on the undated Paris stop, set to 2022-09-14, moves France from New to Revisited. Reset that stop to its original undated state before the remaining fixture assertions.
    4. Restore the deleted flight: Greece and ATH join 2024 as new. Delete it again: they leave.
    5. Add two confirmed historical flights with MONTH (2022-04) and YEAR (2022) precision through the normal capture API; verify All time and 2022 include both, April 2022 includes the MONTH flight and lists the YEAR flight separately as possible, and neither fabricates a day or time. Delete them before the remaining fixture assertions.
    6. Set the transit threshold to 60 minutes: Germany joins 2024 as new. Then restore 360.
    7. Open the Wrapped 2024 deck. Its Passport and New this year lines equal Overview.
    8. Go offline through a route abort. The figures stay the same and are captioned "As of".
    9. Repeat the 2024 assertions in browser contexts with `timezoneId` `Pacific/Kiritimati` and `Pacific/Pago_Pago`. The figures are identical.
  - **Runs.** The suite runs in the nightly full run and in TV-1070.
- **Accept:**
  - The suite passes three consecutive times on a fresh context.
  - No console error and no fixed sleeps.
  - Each assertion uses test tags and localized text, with one `pl` pass.
- **Execution:** Write deterministic tests locally; hosted CI executes the real browser suite and captures applicable evidence. Independent review remains required.
- **Verify:** `TRIPVENTORY_E2E_INCLUDE_TAGS=release scripts/run-web-e2e.sh`.

### TV-1071 - Write the runbook, alert rules as code and a restore drill
**PLANNED** · Med · M · P0 · Depends: TV-714 · Lanes: ops/runbook, ops/monitoring-iac
- **Run:** ops · Why: the runbook sections, alert list and drill are pinned; nothing is provisioned.
- **Contract:** [Production readiness](../product/PRODUCTION_READINESS.md) R4.
- **Spec:**
  - **Runbook.** `docs/ops/PRODUCTION_RUNBOOK.md` covers deploy, rollback, restore, incident response, key rotation (OAuth, VAPID, share-token pepper) and the on-call checklist.
  - **Alerts.** `deploy/gcp/monitoring/*.yaml` defines policies for:
    - uptime on `/actuator/health`
    - a 5xx rate above 2 % over 5 min
    - p95 latency above 1.5 s
    - Cloud SQL CPU or storage above 80 %
    - budget at 50, 90 and 100 % of the approved budget
  - **Restore drill.** `scripts/ops/restore-drill.sh` restores a `pg_dump` into a local PostGIS container, runs a fixed smoke query set and records the duration.
  - **Targets.** Propose RPO 24 h and RTO 4 h. TV-1070 records whether the owner accepts them.
  - **Live sharing.** The runbook includes revoking all live links in an incident, and rotating the VAPID keys and the share-token pepper.
- **Accept:** The drill runs locally and in a manual workflow and records its time; a YAML schema test covers every policy; the runbook links every alert to an action.
- **Execution:** CI-only authoring is allowed; run the real isolated PostGIS/fork/restore validation on a Docker-capable hosted runner using synthetic fixtures. A local Docker installation is not a dispatch prerequisite. Do not waive execution, measurements or restore verification.
- **Verify:** `bash scripts/ops/restore-drill.sh --self-test`; the YAML test.

### TV-1072 - Add the core-flow release journey to the web E2E suite
**PLANNED** · Low · M · P0 · Depends: TV-357, TV-370 · Lanes: tests/e2e/release-journey
- **Run:** code-low · Why: one Playwright journey over existing helpers (`WebE2ESupport.kt`), asserted by test tags and localized text.
- **Contract:** [Production readiness](../product/PRODUCTION_READINESS.md) R5.
- **Spec:** Add `e2eTest/src/test/kotlin/io/tripventory/e2e/ReleaseJourneyWebE2ETest.kt` with one `@Tag("release")` journey on a fresh `@Tag("mobile")` context, reusing existing page helpers and fixtures: sign-in, add a flight, CSV import with confirmation (TV-357), first stamp (TV-370), Explore browse and check-in, Wrapped share link, then account deletion. Run it in the nightly full run and in TV-1070.
- **Accept:** The journey passes three consecutive times on a fresh context with no console error; each step asserts its expected state; no fixed sleeps.
- **Execution:** Write deterministic tests locally; hosted CI executes the real browser suite and captures applicable evidence. Independent review remains required.
- **Verify:** `TRIPVENTORY_E2E_INCLUDE_TAGS=release scripts/run-web-e2e.sh`.

### TV-1073 - Shard backend tests across three runners with one gate
**PLANNED** · Med · M · P1 · Depends: TV-1004 · Lanes: build/backend-test-shards, file/ci-workflow
- **Run:** ops · Why: pinned bin-packing, weights file and union gate; the measured gain is the acceptance.
- **Contract:** [CI and screenshot economics](../product/PRODUCTION_READINESS.md#ci-and-screenshot-economics); quality gates unchanged.
- **Spec:**
  - Add `ci/backend-test-weights.tsv` (test class, seconds) generated from JUnit XML.
  - `-PbackendShard=i/3` selects classes by greedy bin-packing on those weights. A class missing from the weights goes to shard 1.
  - Perf-tagged suites run in their own job.
  - A gate job requires all shards and compares the union of executed classes with the full class list, failing if any class is missing.
  - Edit only the JVM job block of `ci.yml`. The open perf PRs (#476, #447, #445, #435, #434, #376, #330) edit other jobs; rebase on any that merge first.
- **Accept:**
  - The median of three PR runs gives a JVM critical path ≤ 5.0 min (from 10.0).
  - The union check passes and fails on a deliberately dropped class.
  - No new flaky test across ten reruns of the slowest five suites.
- **Execution:** CI-only authoring is allowed; run the real isolated PostGIS/fork/restore validation on a Docker-capable hosted runner using synthetic fixtures. A local Docker installation is not a dispatch prerequisite. Do not waive execution, measurements or restore verification.
- **Verify:** `scripts/check.sh backend`; three CI runs; a measurement table in the status file.

### TV-1074 - Profile and shorten the production Wasm bundle build
**PLANNED** · Med · M · P1 · Depends: none · Lanes: build/wasm-bundle, file/ci-workflow
- **Run:** ops · Why: measurement-first build tuning that must keep the identical production artifact.
- **Contract:** [CI and screenshot economics](../product/PRODUCTION_READINESS.md#ci-and-screenshot-economics). The bundle is already cached by source hash (`scripts/ci-wasm-cache-key.py`), so this targets cache misses. No toolchain or version change (AGENTS.md).
- **Spec:**
  - Record `--profile` task timings for `:composeApp:wasmJsBrowserDistribution` on a cache miss.
  - Apply only levers that keep the output byte-identical or behaviour-identical:
    - task-graph pruning of unused distribution steps
    - Gradle build-cache hits for unchanged modules
    - splitting the backend JAR build into a parallel job
    - removing duplicate resource processing
  - Record each lever's before and after time.
- **Accept:** The median of three cache-miss runs gives a bundle step ≤ 3.5 min (from 6.4), with the same `wasm` hash for identical sources. Any lever that changes the artifact or skips an optimisation is rejected.
- **Verify:** Three CI runs; artifact hash comparison; a measurement table in the status file.

### TV-1075 - Rebalance Web E2E smoke shards by measured duration
**PLANNED** · Low · S · P1 · Depends: none · Lanes: tests/e2e-shards, file/ci-workflow
- **Run:** mech · Why: a measured follow-up only if the existing shard work leaves a verified bottleneck; no parallel implementation.
- **Contract:** `scripts/tests/test_e2e_shards.py` (disjoint groups, catch-all shard) and `scripts/e2e-run-metrics.py`.
- **Spec:**
  - Keep this ticket out of the active sprint while [PR #786](https://github.com/mkordas/tripventory/pull/786) owns the same workflow, shard registry and assertions. Do not start a parallel change.
  - After that PR resolves, compare at least three comparable hosted smoke runs on the resulting baseline using `scripts/e2e-run-metrics.py`. Compare wall-clock critical path and queue separately from class-worker time; do not assume the proposed six-shard layout is needed.
  - If a persistent shard bottleneck remains, propose only the smallest distinct partition justified by class timings and runner availability. Preserve the full/cross-browser matrix, aggregate gate, catch-all and exact single assignment of every smoke class.
  - If there is no distinct justified follow-up, retire this ticket rather than reactivating it.
- **Accept:** Only reactivate after identifying a distinct measured bottleneck and a bounded change that does not duplicate #786. Preserve the previous smoke coverage; no class runs twice.
- **Verify:** `python3 -m unittest discover -s scripts/tests -p test_e2e_shards.py`; matched hosted baseline and candidate evidence for any follow-up.

### TV-1076 - Measure Gradle cache misses and stop PR caches evicting them
**PLANNED** · Med · S · P1 · Depends: none · Lanes: ci/cache-hygiene, file/ci-workflow
- **Run:** ops · Why: a measurement with a fixed bar, then two standard cache settings.
- **Contract:** [CI and screenshot economics](../product/PRODUCTION_READINESS.md#ci-and-screenshot-economics). On `main`, a bundle cache miss costs 198–350 s against 20–24 s for a hit. The JVM job also varies between 438 and 689 s with the same test set.
- **Spec:**
  - Using `gh api`, record over the last 30 CI runs, per job:
    - the Gradle home cache restore result, from the setup-gradle job summary
    - the Wasm distribution cache restore result
  - If more than 10 % of PR runs miss the Gradle home cache, apply both changes, keeping each job's steps and gates:
    1. `cache-cleanup: on-success` on the main-branch setup-gradle steps
    2. a `pull_request: closed` workflow that deletes that PR's caches with `gh cache delete --ref refs/pull/<n>/merge`, using the `actions: write` permission only
- **Accept:**
  - A table of before and after miss rates over at least 10 PR runs each.
  - The change merges only if it cuts misses by at least half, or saves ≥ 30 s at the job median.
  - No job, test or gate is removed.
- **Verify:** `python3 -m unittest discover -s scripts/tests -p 'test_ci_*.py'`; the measurement table in the status file.

### TV-1087 - Run the static catalogue generator tests beside the JVM job
**PLANNED** · Low · S · P1 · Depends: none · Lanes: ci/jvm-job/catalogue-tests, file/ci-workflow
- **Run:** mech · Why: moves one existing step into its own parallel job with the same path rule.
- **Contract:** On `main` the step "Test static catalogue generators and provenance" takes 41–63 s inside the JVM job, which is the critical path.
- **Spec:** Move only that step into a parallel `catalogue-generators` job, with a checkout and `needs: changes`; use the JVM job’s selector and retain `${{ needs.changes.outputs.web }}` for conditional Web-bundle coverage. Add its outcome to an existing required aggregate, fail closed for selected runs, and do not edit repository branch protection. If no such aggregate can retain this evidence, stop and request owner approval for a separate required-check change.
- **Accept:** Compare matched median critical path and JVM duration across three runs. A broken generator must fail the existing required gate; exercise both a Web-selected run and a JVM-only run before claiming any savings.
- **Verify:** `python3 -m unittest discover -s scripts/tests -p 'test_check_changed*.py'`; three CI runs; the measurement table in the status file.

### TV-1088 - Profile the Android PR job and bring it under 4.5 minutes
**PLANNED** · Med · M · P2 · Depends: none · Lanes: ci/android-job, file/ci-workflow
- **Run:** ops · Why: measurement-first build tuning that keeps every instrumentation test.
- **Contract:** The Android job takes 388 s on PRs: 206 s to build the debug and instrumentation APKs, and 129 s of instrumentation tests. No toolchain or version change (AGENTS.md).
- **Spec:** Record a `--profile` and the emulator boot time on a cache hit and a miss. Then try, one at a time:
  - Gradle build-cache and configuration-cache reuse for the APK tasks
  - a cached emulator snapshot (AVD cache keyed by the system image)
  - building the test APK in parallel with the emulator boot
  Keep a lever only if it passes the measurement bar.
- **Accept:** The median of three runs is ≤ 270 s with the same tests and APKs. Otherwise, close the PR with the measurements.
- **Verify:** Three CI runs; the measurement table in the status file.

### TV-1077 - Split FlightCsvImportService below the 48 KB budget
**PLANNED** · Low · S · P1 · Depends: none · Lanes: backend-imports/csv-service, file/import-writers
- **Run:** code · Why: a behaviour-preserving extraction proven by the existing import tests.
- **Contract:** AGENTS.md file budget: the file is 49,997 bytes, over the 48 KB target. It shares `file/import-writers` with TV-356, so the two never run at once.
- **Spec:** Move row validation and staging into `CsvImportStaging.kt` and the commit loop into `CsvImportCommitter.kt` in the same package. Pure moves plus constructor wiring; no SQL, transaction or behaviour change.
- **Accept:** Each file is under 40 KB; the CSV and reveal tests pass unchanged; no public API change.
- **Verify:** `scripts/check.sh backend '*FlightCsvImport*'`, `scripts/check.sh backend '*Reveal*'`.

<!-- active-sprint-next: TV-1078 -->

### TV-1078 - Share one import batch store between CSV and calendar imports
**PLANNED** · Low · S · P2 · Depends: TV-1077 · Lanes: backend-imports/batch-store, file/import-writers
- **Run:** code-low · Why: a mechanical extraction after TV-1077 with pinned call sites, behavior, SQL scope and existing tests.
- **Contract:** Keep `CsvImportStaging.stagePreview` (via `FlightCsvImportService`) and `FlightIcsImportService.stagePreview` behavior identical. On an identical payload for the same user, inspect the latest matching persisted batch by `created_at DESC`; if it is not `COMMITTED` (including a partially committed review), reuse its ID. If the latest is committed, stage a fresh batch and recheck rows against the current log; never fall back to an older unfinished batch.
- **Spec:** Extract the duplicated `csv_import_batch` lookup and preview insertion into an `ImportBatchStore`, called by those two methods. Keep an explicit lookup scope: CSV currently matches by user and digest only, without filtering `source_schema`; ICS additionally requires `source_schema = 'ICS'`. Do not silently unify them. Preserve nonblank/size checks, SHA-256 of the current original UTF-8 bytes, timeline lock before lookup and batch operations, validation before insert, and the original transaction boundaries. Insert `PREVIEWED` with the original payload, digest and source schema; keep CSV passenger column defaults and ICS `requires_passenger_confirmation = TRUE`, `passenger_confirmed = FALSE`. Keep preview/row parsing, row counts, review/reset, commit and reveal unchanged. Commit status updates already live in `CsvImportCommitter` and ICS delegates commit; do not introduce a second status path. Do not implement boarding-pass or Gmail sources here.
- **Accept:** Both staging paths use the shared store. Add regression cases for same-digest unfinished reuse (including partial commit where supported), fresh preview after the latest batch is committed, cross-user isolation, distinct CSV/ICS lookup scopes, and unchanged ICS passenger gate. Existing API/output, transaction and lock order, migrations and UI are unchanged; no external research or visual evidence needed.
- **Verify:** Run the backend suites `FlightCsvImportIntegrationTest`, `FlightIcsImportIntegrationTest` and `ConfirmedChangeCaptureIntegrationTest` (e.g. `scripts/check.sh backend '*FlightCsvImportIntegrationTest*'` and equivalent filters, or exact hosted JVM CI in CI-only mode). Preserve the existing repeated/concurrent CSV commit, ICS passenger confirmation/re-upload, and partial-retry/concurrent ICS-confirm versus CSV-commit tests.

### TV-1025 - Polish personal records and the Wrapped Studio action row
**PLANNED** · Low · S · P1 · Depends: TV-1003 · Lanes: compose-ui/records, compose-ui/wrapped/actions
- **Run:** code-low · Why: pinned grouping and existing overflow actions; verify action reachability and retain independent capture review.
- **Contract:** [Design audit](../product/DESIGN_AUDIT_2026-12-19.md#defect-register) D15 and D16; release criterion R6.
- **Spec:**
  - **Records (D15).** In the personal-records composable (find it with `grep -rln personal-records composeApp/src/commonMain`), group records by holder entity ID before rendering. A holder with more than one extreme gets one card: the place name once, then the extremes as a comma-separated list ("Matterhorn · northernmost, highest"). Order cards by their first extreme's existing order. When the rarest item is Common, the line says "Rarest so far: Common" instead of implying a rare find.
  - **Wrapped Studio (D16).** One primary button, `Share`, keeps its current action and test tag. "Save image", "Save all" and "Share by link" move into an overflow menu anchored to a `More` icon button with `contentDescription` "More sharing options". Each keeps its test tag, so existing E2E selectors still work.
  - Add the new strings in all seven locales; reuse existing keys where the text is unchanged.
- **Accept:** `personal-records-elevation-phone` shows no repeated place name; `wrapped-studio-cards-phone` shows one primary action; the overflow reaches all three former actions in two taps (E2E); no action is lost; 200 % text keeps the overflow reachable.
- **Verify:** `scripts/check.sh composeApp '*Records*'`; `scripts/check.sh composeApp '*Wrapped*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; `Screenshots: personal-records-elevation-phone, wrapped-studio-cards-phone`.

### TV-1026 - Fix settled loading copy and unlabelled flight-list states
**PLANNED** · Low · S · P1 · Depends: none · Lanes: compose-ui/rarest-finds/settled, compose-ui/flights/list-hero
- **Run:** mech · Why: pinned loading states, plurals and a 48 h predicate with exact fixtures; required captures are reviewed independently.
- **Contract:** [Defect register](../product/DESIGN_AUDIT_2026-12-19.md#defect-register) D19–D21.
- **Spec:**
  - **D19:** Rarest finds shows "Airport sets appear once the offline catalogue loads." only while that catalogue is loading. A settled state with no airport set shows "No airport sets yet".
  - **D20:** The flight-list hero count carries its noun with plural forms ("3 flights") in all seven locales.
  - **D21:** A live-status chip (`ARRIVED`, `DEPARTED` and the others) appears only from scheduled departure until 48 h after scheduled arrival. Older flights show no live chip, and their status stays in detail.
- **Accept:** `rarest-finds-phone-dark` and `flight-list-phone` captures show the fixes; a unit test covers the 48 h boundary (47 h 59 min shown, 48 h 1 min hidden); Polish plural forms for 1, 2, 5 and 22 flights; 200 % text.
- **Verify:** `scripts/check.sh composeApp '*Rarest*'`, `scripts/check.sh composeApp '*FlightList*'`; PR captures for both views.

### TV-1030 - Re-score approved seeds 1–107 under rating guide v0.4
**PLANNED** · Med · M · P1 · Depends: TV-1000, TV-902 · Lanes: data/sight-scores/reseed-01
- **Run:** place-rating · Why: realistic-experience evidence per place, with sources.
- **Waits for:** TV-1000 supplies the approved guide and TV-902 supplies the actual seed file on `main`. Closing #344 without merging it does not unblock this ticket.
- **Contract:** [Rating guide v0.4](../research/top-1000/RATING_GUIDE.md) and its anchors; `seed:<seed key>` rows 1–107 of the seed file, in file order.
- **Catalogue copy:** Write only the EN research note. Never send it to Google. TV-1164 localizes the separate reviewed public explanation through the cache.
- **Spec:** Rate every `reseed-01` row of `docs/research/top-1000/ratings/manifest.tsv` into `ratings/reseed-01.tsv`, following the [batch rules](../research/top-1000/RATING_GUIDE.md#research-rules-for-batches):
  - Re-rate `atmosphere` and `experience` with one cited source per change.
  - Keep the intrinsic dimensions unless a v0.4 anchor shows inflation; say so in the note.
  - Put the old values and the reason in the note.
  - Never edit `approved-sight-score-seeds.tsv`: TV-1034 applies all three batches in one commit, so the product never ranks a mix of v0.3 and v0.4.
  - If PR #344 merged with a different seed list, correct only this batch's manifest rows first.
- **Accept:** `python3 docs/research/top-1000/validate_ratings.py` is green; every row is `RATED` or `UNKNOWN` with a reason; each changed value has a source and names its anchor; the reviewer spot-checks five random rows against the anchors; no rarity change.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1031 - Re-score approved seeds 108–214 under rating guide v0.4
**PLANNED** · Med · M · P1 · Depends: TV-1000, TV-902 · Lanes: data/sight-scores/reseed-02
- **Run:** place-rating · Why: realistic-experience evidence per place, with sources.
- **Waits for:** TV-1000 supplies the approved guide and TV-902 supplies the actual seed file on `main`. Closing #344 without merging it does not unblock this ticket.
- **Contract:** [Rating guide v0.4](../research/top-1000/RATING_GUIDE.md) and its anchors; `seed:<seed key>` rows 108–214 of the seed file, in file order.
- **Catalogue copy:** Write only the EN research note. Never send it to Google. TV-1164 localizes the separate reviewed public explanation through the cache.
- **Spec:** Rate every `reseed-02` row of `docs/research/top-1000/ratings/manifest.tsv` into `ratings/reseed-02.tsv`, following the [batch rules](../research/top-1000/RATING_GUIDE.md#research-rules-for-batches):
  - Re-rate `atmosphere` and `experience` with one cited source per change.
  - Keep the intrinsic dimensions unless a v0.4 anchor shows inflation; say so in the note.
  - Put the old values and the reason in the note.
  - Never edit `approved-sight-score-seeds.tsv`: TV-1034 applies all three batches in one commit, so the product never ranks a mix of v0.3 and v0.4.
  - If PR #344 merged with a different seed list, correct only this batch's manifest rows first.
- **Accept:** `python3 docs/research/top-1000/validate_ratings.py` is green; every row is `RATED` or `UNKNOWN` with a reason; each changed value has a source and names its anchor; the reviewer spot-checks five random rows against the anchors; no rarity change.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1032 - Re-score approved seeds 215–321 under rating guide v0.4
**PLANNED** · Med · M · P1 · Depends: TV-1000, TV-902 · Lanes: data/sight-scores/reseed-03
- **Run:** place-rating · Why: realistic-experience evidence per place, with sources.
- **Waits for:** TV-1000 supplies the approved guide and TV-902 supplies the actual seed file on `main`. Closing #344 without merging it does not unblock this ticket.
- **Contract:** [Rating guide v0.4](../research/top-1000/RATING_GUIDE.md) and its anchors; `seed:<seed key>` rows 215–321 of the seed file, in file order.
- **Catalogue copy:** Write only the EN research note. Never send it to Google. TV-1164 localizes the separate reviewed public explanation through the cache.
- **Spec:** Rate every `reseed-03` row of `docs/research/top-1000/ratings/manifest.tsv` into `ratings/reseed-03.tsv`, following the [batch rules](../research/top-1000/RATING_GUIDE.md#research-rules-for-batches):
  - Re-rate `atmosphere` and `experience` with one cited source per change.
  - Keep the intrinsic dimensions unless a v0.4 anchor shows inflation; say so in the note.
  - Put the old values and the reason in the note.
  - Never edit `approved-sight-score-seeds.tsv`: TV-1034 applies all three batches in one commit, so the product never ranks a mix of v0.3 and v0.4.
  - If PR #344 merged with a different seed list, correct only this batch's manifest rows first.
- **Accept:** `python3 docs/research/top-1000/validate_ratings.py` is green; every row is `RATED` or `UNKNOWN` with a reason; each changed value has a source and names its anchor; the reviewer spot-checks five random rows against the anchors; no rarity change.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1092 - Publish only repository-managed sight scores in one ranking
**PLANNED** · Low · S · P1 · Depends: TV-902 · Lanes: backend-places/sight-score/publication, file/sight-score-seeds, shared-domain/sight-score, file/entity-card
- **Run:** code · Why: one view predicate, one delete and one removed read path, each pinned below.
- **Contract:** [Rating guide — consistent rankings](../research/top-1000/RATING_GUIDE.md#consistent-rankings-while-recalibration-is-underway).
- **Spec:**
  - `V1092__publish_repository_scores_only.sql` recreates `current_sight_score` with `CREATE OR REPLACE VIEW`: the exact V902/V902_1 definition plus `AND s.repository_managed IS TRUE` on the scored rows. Columns, order and types are unchanged.
  - `ApprovedSightScoreSeedRunner`, in its existing transaction after the upserts, runs `DELETE FROM sight_score WHERE repository_managed IS TRUE AND geo_entity_id <> ALL(?)` with the IDs resolved from the seed file.
  - `JdbcPublishedSightScores` drops the `repository_managed IS NOT TRUE` query and its `officialRank = false` branch. The DTO field stays for wire compatibility and is always `true`. Remove the now-dead non-official branch in `EntityDetailPage.kt` and its test.
  - Before the upserts, the runner looks for seed-bound entities whose stored row is operator-managed (`repository_managed IS FALSE`), or legacy (`NULL`) with different values. TV-902's upsert never overwrites such a row, and the new view would hide it, so the seed would silently vanish. Startup fails and names those keys. `scripts/data-doctor.py` reports them as ERROR. Resolve one with a reviewed migration that deletes the operator row, or by dropping the seed.
  - `shared/.../SightScore.kt` accepts the methodology labels `0.3` and `0.4` (`SightScore.SUPPORTED_METHODOLOGIES`) instead of requiring `0.3`, so clients learn the new label before any server emits it (TV-1034). The default stays `0.3`.
  - Delete `scripts/import-reviewed-sight-scores.sql` and its doc references. Ratings enter only through seed-file PRs.
  - `scripts/data-doctor.py` reports the count of stored but unpublished operator or legacy rows as INFO.
- **Accept (PostGIS Testcontainers):**
  - An operator row and a legacy NULL row are absent from the view, the API and the place snapshot, and are still stored.
  - A repository row removed from the seed disappears on the next start; other rows keep their values.
  - A seed file with one invalid row rolls back, leaving the previous published set intact.
  - `ranked_count` equals the number of repository rows.
  - A second start is a no-op.
  - A seed bound to an entity with an operator row, or with a differing legacy row, fails startup naming the key.
  - `SightScore` decodes a cached snapshot carrying `0.3` and one carrying `0.4`, and rejects any other label.
- **Verify:** `scripts/check.sh backend '*SightScore*'`; `scripts/check.sh composeApp '*EntityDetail*'`; `python3 scripts/data-doctor.py --json`.

### TV-1034 - Publish the v0.4 seed re-score in one commit
**PLANNED** · Low · S · P1 · Depends: TV-1030, TV-1031, TV-1032, TV-1092 · Lanes: data/sight-scores/publish, file/sight-score-seeds, file/publish-ratings
- **Run:** code-low · Why: a deterministic generator plus a pinned Kotlin label switch and a PostGIS test; no rating judgement.
- **Contract:** [Rating guide — consistent rankings](../research/top-1000/RATING_GUIDE.md#consistent-rankings-while-recalibration-is-underway).
- **Spec:**
  - Add `docs/research/top-1000/publish_ratings.py --subject seed --seeds <seed file>`. It refuses unless `validate_ratings.py` is green and all three `reseed-*` files are complete.
  - For each `RATED` row it rewrites the five values, `source` (first cited URL) and `rationale` (reviewed, user-facing English explanation, never a raw research instruction or private note) of the seed row with the same key. Key, decision, override and row order are unchanged.
  - Each `UNKNOWN` row's seed row is removed and listed in the PR body and the status file. After TV-1092, the runner unpublishes it on the next start, so the place reads "Not rated yet" instead of keeping a v0.3 score.
  - Set `ApprovedSightScoreSeeds.REVIEW_REFERENCE` to `"TV-1034 rating guide v0.4 re-score"` and `REVIEWED_ON` to the PR's date. Change the default of `SightScore.methodology` to `0.4`. TV-1092 made `0.4` decodable, so cached `0.3` snapshots still load. Start only when the newest released app build includes TV-1092; before the first release that always holds.
  - Update `ApprovedSightScoreSeedsTest`. Unit-test the generator with a three-row fixture: RATED, UNKNOWN and a mixed rubric, which is refused.
  - Everything lands in one commit.
- **Accept:**
  - Every one of the 321 rows is either v0.4 or removed as UNKNOWN.
  - After a fresh start, every row of `current_sight_score` carries the new review reference and methodology `0.4` (PostGIS test). Nothing published still carries v0.3.
  - `validate_ratings.py` is green.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`; `scripts/check.sh backend '*SightScore*'`.

### TV-1093 - Load sight-score seeds and sight points from shard files
**PLANNED** · Low · S · P2 · Depends: TV-902 · Lanes: backend-places/sight-score/shards, file/sight-score-seeds
- **Run:** code-low · Why: a loader change with pinned paths, order and failures.
- **Contract:** AGENTS.md data budget: each TSV < 512 KB. Worldwide ratings (about 3,500 rows with rationale) exceed one file.
- **Spec:**
  - `ApprovedSightScoreSeeds` reads `catalogue/approved-sight-score-seeds.tsv`, then every `catalogue/sight-score-seeds/*.tsv` in file-name order, all with the same header.
  - `OfficialSightPoints` reads `catalogue/official-sight-points.tsv`, then `catalogue/sight-points/*.tsv` likewise.
  - A key that appears twice across files fails startup, naming both files. A header mismatch fails startup.
  - All files are applied in the runner's one transaction.
  - Add a resource test that fails any catalogue TSV over 512 KB.
- **Accept:** Two-shard fixtures load in order; a duplicate across shards and a bad header each fail with a clear message; with no shard directory, behaviour is byte-for-byte unchanged (snapshot test).
- **Verify:** `scripts/check.sh backend '*SightScore*'`; `scripts/check.sh backend '*SightPoint*'`.

### TV-1094 - Publish the worldwide attraction ratings in one commit
**PLANNED** · Low · M · P2 · Depends: TV-1093, TV-1287 · Lanes: data/sight-scores/worldwide, file/publish-ratings, file/rating-judgements
- **Run:** mech · Why: extends the TV-1034 generator to a second subject; the rows are already validated.
- **Contract:** [Rating guide — consistent rankings](../research/top-1000/RATING_GUIDE.md#consistent-rankings-while-recalibration-is-underway). Candidates without a canonical identity are visible and ranked but not visit-capable, exactly as TV-902 shows them.
- **Spec:**
  - Add `--subject attraction` to `publish_ratings.py`. It refuses unless `validate_ratings.py --rank attraction` succeeds (complete coverage).
  - Recheck TV-1287 against the publication inputs. Reconcile every attraction key, including delta rows, with exactly one published score, alias target or documented exclusion. Never emit a retired or ambiguous scope. Use reviewed public English explanations for the exact published subjects via TV-1164. Keep research notes separate. No batch-generated language variants.
  - It writes one `candidate:<id>` seed row per eligible `RATED` non-seed attraction row into `catalogue/sight-score-seeds/world-NN.tsv`, in shards under 512 KB.
  - `SEEDED` rows are skipped: their seed row is published when it is `RATED`, and listed with it when it is `UNKNOWN`. `UNKNOWN` rows are listed, never written.
  - A candidate is published only if its `candidate-preview.tsv` row exists and `audit_coordinates.py` reports a coordinate source for it. Others are listed as "awaiting coordinates" in the PR body.
  - Review reference `"TV-1094 rating guide v0.4 worldwide"`; methodology `0.4`.
  - One commit.
- **Accept:**
  - One attraction ranking covers the seeds and the worldwide rows. The Top 10/100/500/1,000/5,000 filters enable only at N official rows (existing UI rule).
  - The offline place snapshot carries the new scores after one ETag change.
  - The TV-836 Explore budgets still pass with the real catalogue.
  - A rerun of the generator is byte-identical.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`; `scripts/check.sh backend '*SightScore*'`; `scripts/check.sh shared '*Explore*'`.

### TV-1095 - Make published world sights visit-capable canonical attractions
**PLANNED** · Med · L · P2 · Depends: TV-1094, TV-1079 · Lanes: backend-places/world-sights/identity, data/world-sights/identity, file/sight-score-seeds
- **Run:** code · Why: prepare reviewed identity rows through the existing standalone-sight path; owner approval of the exact list is required at merge, not before claim.
- **Contract:**
  - [Catalogue capacity and nested collections (owner-approved direction)](../research/top-1000/README.md#catalogue-capacity-and-nested-collections-owner-approved-direction): one stable entity ID per place, with visits counted once across nested collections.
  - Publication rules (same README): reconcile identities, use verified coordinates and licences, and never create runtime entities automatically from staging data.
  - Canonical TP, rarity and city-credit rules are unchanged.
- **Catalogue copy:** Use the Google cache for optional public descriptions only. Preserve canonical names, endonyms and reviewed name overrides. Do not invent missing descriptions.
- **Spec:**
  - Reconcile the TV-1094 published and excluded keys against TV-1287 before promotion. Run `canonical_migration_preflight.py` over the `candidate:` rows published by TV-1094. Classify each row as:
    - `EXISTING`: the seed row moves to the existing `curated:` or `unesco:` key, with its score unchanged, and the `candidate:` row is removed in the same commit.
    - `NEW`: a stable standalone attraction. Its seed row is renamed from `candidate:<id>` to `sight:<id>` with the same `<id>`, so its `subjectId`, score and rank do not change.
    - `REVIEW`: ambiguous; it stays a candidate and is listed.
  - **Catalogue.** New rows go into `catalogue/standalone-sights-world/*.tsv` (the `standalone-sights.tsv` header, shards under 512 KB). `CuratedSightCatalogLoader.standaloneEntries` reads `standalone-sights.tsv`, then every world shard in file-name order, through the same `parseSet`, keeping its duplicate guards against World Set, UNESCO and existing standalone slugs. Names go into `standalone-sights-i18n/<locale>.properties` through `scripts/i18n/catalogue_i18n.py`. World rows require `<slug>.name` in all seven locales; `<slug>.description` stays required only for the existing rows.
  - **Canonical binding.** TV-902's `ApprovedSightScoreSeeds.parse` leaves every `sight:` and `candidate:` row unbound, so without this step a promoted place would be ranked but never visit-capable.
    - `publicationTargets(links, promotedSlugs, source)` gives a `sight:<slug>` entry whose slug is a world standalone entry the binding `Binding("TRIPVENTORY_CURATED_SIGHT", slug, CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:<slug>"))`. That is the external ID and UUID the standalone sync already writes.
    - `ApprovedSightScoreSeedRunner` and `EditorialCandidateScores` pass `CuratedSightCatalogLoader.standaloneWorldSlugs`.
    - Every other `sight:` row stays unbound, including TV-902's 161 official visitor points, and so does every `candidate:` row.
    - Startup fails, naming the slug, when:
      - a world standalone slug has no `sight:` seed row;
      - a promoted slug also appears in `official-sight-points.tsv`, `catalogue/sight-points/*.tsv` or a `curated:` seed;
      - after the catalogue sync, a bound row matches no ACTIVE `standalone_sight` entity. The runner checks this with one query before its upserts, because the upsert itself writes 0 rows silently.
  - **Geometry and pins.** `EditorialCandidateScores.official` takes a bound promoted row's name and point from its standalone entry, not from the candidate preview. It sets `canonicalIdentity` and `canonicalEntityId`, so the existing rule draws one canonical pin and hides the candidate pin.
  - Credit an attraction's city only when it is `WITHIN_CITY_BOUNDARY`. No synthetic visits, no merge of existing entities, and no change to existing IDs or visits.
- **Accept (PostGIS Testcontainers, plus the shared and Compose tests named):**
  - A three-row fixture (one `NEW`, one `EXISTING`, one `REVIEW`) passes end to end:
    - **Publication.** The `NEW` place has a `standalone_sight` entity with the deterministic UUID, a `TRIPVENTORY_CURATED_SIGHT` external ID and one `repository_managed` score row in `current_sight_score`.
    - **Ranking.** Every row's `subjectId`, score and rank are unchanged by the promotion (snapshot of `official()` before and after, ignoring the entity fields).
    - **Offline.** After one ETag change, the place snapshot carries the entity with its published score, and the Explore layer draws one pin for it.
    - **Visit capability.** `EditorialSightDto.canRecordVisit` is `true` with `canonicalEntityId` set. Visit and Want through the existing endpoints count once.
    - The `REVIEW` row stays a ranked candidate with `canRecordVisit = false`.
  - Each startup failure above has a negative test. A TV-902 official visitor point stays unbound.
  - Every `NEW` row has a coordinate source and licence in the data-source register (TV-1008).
  - `audit_duplicates.py --publication-only` and `publication_review.py` are green.
  - Existing visits and IDs are unchanged (snapshot test). TP, rarity and city credit of existing entities are unchanged.
  - `REVIEW` rows are listed in the status file.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`; `scripts/check.sh backend '*StandaloneSight*'`; `scripts/check.sh backend '*EditorialCandidate*'`; `scripts/check.sh backend '*PlaceSnapshot*'`; `scripts/check.sh shared '*Explore*'`; `python3 scripts/data-doctor.py --json`.
### TV-1033 - Rate airports with the same five-dimension score
**PLANNED** · Low · M · P1 · Depends: TV-1092 · Lanes: backend-places/sight-score/subjects, shared-domain/score-subject
- **Run:** code-low · Why: mirrors the implemented TV-902 schema for a second subject; table, view, seed format and read path are pinned.
- **Contract:** [Airport scores](../product/TRAVEL_INTELLIGENCE.md#airport-scores-tv-1033); [rating guide v0.4 — airports](../research/top-1000/RATING_GUIDE.md#airports). Keys, weights and scale are unchanged. Depends on the implemented TV-902 score schema on `main`, reached through TV-1092; the lane itself is not a completion signal.
- **Spec:**
  - `V1033__airport_scores.sql` adds `airport_score` and `current_airport_score` exactly as the contract states. The view ranks only `repository_managed IS TRUE` rows.
  - `approved-airport-score-seeds.tsv` holds the current v0.4 Changi anchor (`airport:SIN`, 930/920/1000/940/950, total 9.45).
  - `ApprovedAirportScoreSeedRunner` mirrors the TV-1092 attraction runner. In one transaction it upserts the seed rows and deletes repository rows absent from the file.
  - `JdbcPublishedAirportScores` reads `current_airport_score` for a set of airport IDs. Nothing calls it yet: TV-1097 exposes airport scores after TV-1096 publishes them, so no airport shows a ranking of one.
  - The attraction table and view are unchanged.
- **Accept:**
  - The migration is forward-only.
  - Attraction scores and ranks are unchanged byte for byte (snapshot test).
  - Airports never appear in `current_sight_score`, and attractions never appear in `current_airport_score`.
  - The airport rank counts only airports.
  - A non-airport entity in the airport seed file fails startup.
  - An operator airport row is not published.
- **Verify:** `scripts/check.sh backend '*Score*'`.

### TV-1035 - Add the Experience Intelligence catalogue and read API
**IMPLEMENTED** · Low · M · P1 · Depends: none · Lanes: backend-places/experience, shared-domain/experience
- **Run:** code · Why: a strict static loader and one read endpoint; file, grammar, failures, endpoint and DTO are pinned.
- **Catalogue copy:** Keep factors, months and timing structured. Resolve exceptional public prose from cached shard keys with provenance for TV-1038. Do not generate per-place text from codes.
- **Contract:** [Travel intelligence — Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Implemented as the v2 sharded profile + 22-factor engine (`ExperienceCatalogue`, `ExperienceService`, `PlaceExperienceController`, `ExperienceApiModels`, `ExperienceDomain`), automatic classpath shard discovery requiring `anchors`, canonical `experience-identities.tsv` binding, 10-attraction verified `anchors` shard with 29 factors across all 7 locales, and `scripts/validate-experience-intelligence.py`.
- **Accept:** Unknown stays unknown (every DTO field nullable, no defaults); negative tests for loader failures; `204` for a place without fresh data; seven-locale key parity.
- **Verify:** `python3 scripts/validate-experience-intelligence.py && scripts/check.sh backend '*Experience*' && scripts/check.sh shared '*Experience*'`.

### TV-1079 - Add the incremental catalogue translation tool and its checks
**PLANNED** · Low · S · P1 · Depends: none · Lanes: scripts/i18n, docs/i18n
- **Run:** code · Why: a deterministic script and checks pinned by the localized catalogue text contract.
- **Contract:** [Localized catalogue text](../product/TRAVEL_INTELLIGENCE.md#localized-catalogue-text).
- **Catalogue copy:** Reuse the Google adapter and persistent cache for approved public text. Keep editorial overrides, provenance and offline validation. Run both test_catalogue_i18n suites.
- **Spec:**
  - Add `scripts/i18n/catalogue_i18n.py`, with `--plan <dir>` (pairs to translate as TSV), `--apply <dir> <translations.tsv>` (writes values and state rows) and `--check [<dir>...]` (every check of the contract; no argument checks every registered catalogue).
  - The registry `scripts/i18n/catalogues.tsv` lists the i18n roots and their field caps. A root marked `sharded` treats each subdirectory as one translation unit with its own `translation-state.tsv`.
  - Add `docs/i18n/glossary.tsv` (`term`, `locale`, `translation`, with `=` meaning unchanged), which batch PRs never edit, and a per-unit `same-as-source.tsv` beside each `translation-state.tsv`.
  - Add the step to `scripts/check-changed.sh` for changed i18n files.
  - Tests in `scripts/tests/test_catalogue_i18n.py` cover:
    - a changed English value plans only its key
    - a deleted key leaves every locale
    - a placeholder mismatch fails
    - a 2.1× length fails
    - an untranslated four-word text fails
    - a Cyrillic letter in `pl` fails
    - a stale hash fails
- **Accept:** The tests pass; `--check` is green on the existing catalogues after one bootstrap run that records their state rows (`method = LEGACY`, no text change); the runtime is under 5 s for 10,000 keys.
- **Verify:** `python3 -m unittest discover -s scripts/tests -p test_catalogue_i18n.py`; `python3 scripts/i18n/catalogue_i18n.py --check`.

### TV-1036 - Research Experience Intelligence for the Top Sights 1–60
**PLANNED** · Med · M · P1 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-001-060, file/experience-identities
- **Run:** research · Needs: web-research · Why: discover and read place-specific evidence, then apply editorial judgement without inventing fields.
- **Spec:** Fill the v2 Experience Intelligence contract for the first 60 places of the Top Sights collection order (skipping places already covered in `anchors.tsv`), citing primary authority URLs per non-empty row with `verified_on` = research date. Leave unknown/unverified fields empty. Use the central 153-factor dictionary and typed quantities; keep all prose keys blank by default. No per-place translations or i18n directory for structured-only shards. Write only this batch's v2 profile/factor TSV shard (`catalogue/experience/<lane>.tsv`, `catalogue/experience-factors/<lane>.tsv`) plus new canonical UUID bindings in `catalogue/experience-identities.tsv`. Automatic shard discovery loads the new shard with no Kotlin edit.
- **Evidence:** Before claim, pass the full web-research client preflight in the [capability guide](../agent/MODEL_GUIDE.md#declaring-an-agent) with three examples and no pre-supplied URLs. Use assigned sights first; if only one or two remain, use all of them and supplement from the same collection for preflight only. If the assigned range is empty, record the empty range and stop without claiming or researching it. Open evidence for the exact attraction and visitor state; prioritize operators or managing authorities for access, booking, closures, and photography rules. Keep unconfirmed or inaccessible fields empty. A snippet, nearby attraction, or idealized condition is not evidence. These rules apply to every shard.
- **Accept:** Validator green; `catalogue_i18n.py --check` green; spot check of 10 rows by a reviewer with the cited URLs, plus a check that exceptional local notes, if any, are necessary and translated in all seven locales.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** `python3 scripts/validate-experience-intelligence.py && python3 scripts/i18n/catalogue_i18n.py --check && scripts/check.sh backend '*Experience*'`.

- **Catalogue copy:** Use codes first. Translate a small set of simple strings immediately in all seven locales. For bulk notes, the following replaces the six-locale fill instruction above. Use `catalogue_i18n.py --plan/--apply` only for editorial pairs (EN source, optional PL). Generate the rest via `google_catalogue.py plan`, publisher `fetch` and offline `apply`. No bulk LLM translations.

### TV-1037 - Research Experience Intelligence for the Top Sights 61–120
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-061-120, file/experience-identities
- **Run:** research · Needs: web-research · Why: as TV-1036.
- **Catalogue copy:** Prefer codes. Translate a few simple strings directly in all seven locales. For bulk notes use EN or EN + PL and the Google cache. No prose for code-only rows.
- **Spec:** TV-1036 rules for places 61–120.
- **Accept:** As TV-1036.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1036.

### TV-1080 - Research Experience Intelligence for the Top Sights 121–180
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-121-180, file/experience-identities
- **Run:** research · Needs: web-research · Why: as TV-1036.
- **Catalogue copy:** Prefer codes. Translate a few simple strings directly in all seven locales. For bulk notes use EN or EN + PL and the Google cache. No prose for code-only rows.
- **Spec:** TV-1036 rules for places 121–180 of the Top Sights collection order. If fewer places exist, cover the rest and close the batch.
- **Accept:** As TV-1036.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1036.

### TV-1081 - Research Experience Intelligence for the Top Sights 181–240
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-181-240, file/experience-identities
- **Run:** research · Needs: web-research · Why: as TV-1036.
- **Catalogue copy:** Prefer codes. Translate a few simple strings directly in all seven locales. For bulk notes use EN or EN + PL and the Google cache. No prose for code-only rows.
- **Spec:** TV-1036 rules for places 181–240 of the Top Sights collection order. If fewer places exist, cover the rest and close the batch.
- **Accept:** As TV-1036.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1036.

### TV-1082 - Research Experience Intelligence for the Top Sights 241–300
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-241-300, file/experience-identities
- **Run:** research · Needs: web-research · Why: as TV-1036.
- **Catalogue copy:** Prefer codes. Translate a few simple strings directly in all seven locales. For bulk notes use EN or EN + PL and the Google cache. No prose for code-only rows.
- **Spec:** TV-1036 rules for places 241–300 of the Top Sights collection order. If fewer places exist, cover the rest and close the batch.
- **Accept:** As TV-1036.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1036.

### TV-1083 - Research Experience Intelligence for the Top Sights 301–360
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-301-360, file/experience-identities
- **Run:** research · Needs: web-research · Why: as TV-1036.
- **Catalogue copy:** Prefer codes. Translate a few simple strings directly in all seven locales. For bulk notes use EN or EN + PL and the Google cache. No prose for code-only rows.
- **Spec:** TV-1036 rules for places 301–360 of the Top Sights collection order. If fewer places exist, cover the rest and close the batch.
- **Accept:** As TV-1036.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1036.

### TV-1084 - Research Experience Intelligence for the Top Sights 361–420
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-361-420, file/experience-identities
- **Run:** research · Needs: web-research · Why: as TV-1036.
- **Catalogue copy:** Prefer codes. Translate a few simple strings directly in all seven locales. For bulk notes use EN or EN + PL and the Google cache. No prose for code-only rows.
- **Spec:** TV-1036 rules for places 361–420 of the Top Sights collection order. If fewer places exist, cover the rest and close the batch.
- **Accept:** As TV-1036.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1036.

### TV-1085 - Research Experience Intelligence for the Top Sights 421–480
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/top-421-480, file/experience-identities
- **Run:** research · Needs: web-research · Why: as TV-1036.
- **Catalogue copy:** Prefer codes. Translate a few simple strings directly in all seven locales. For bulk notes use EN or EN + PL and the Google cache. No prose for code-only rows.
- **Spec:** TV-1036 rules for places 421–480 of the Top Sights collection order. If fewer places exist, cover the rest and close the batch.
- **Accept:** As TV-1036.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1036.

### TV-1038 - Show "Plan your visit" on place detail
**IMPLEMENTED** · Low · M · P1 · Depends: TV-1035 · Lanes: compose-ui/explore/place-visit-guide, file/travel-data-api, file/entity-card
- **Run:** code · Why: one existing card over a pinned DTO, ordered nullable rows and fixture states; no new visual direction.
- **Contract:** [Travel intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Implemented `TravelDataApi.experienceGuide`, `UiTextExperience`, 69 concise gender-neutral `experience.*` keys in all 7 locales (reusing `strings.shortMonthName`), `SightScoreProfile` intrinsic-vs-realistic reality split (`>= 1.2` pt friction note), `PlaceExperienceCard` (non-color polarity markers, 48 dp toggles, focus release), `EntityDetailPage` integration, unit tests, `PlaceExperienceWebE2ETest`, and registered screenshot view `place-experience-guide`.
- **Accept:** Seeded Colosseum renders; a place without data shows nothing; seven locales; phone clearance verified above fixed nav.
- **Verify:** `scripts/check.sh composeApp '*PlaceExperience*' && scripts/check.sh composeApp UiStringsTest`.

### TV-1170 - Add compact ExperienceSummaryDto to offline place snapshots and ExploreIndex
**PLANNED** · Med · M · P1 · Depends: TV-1035 · Lanes: shared-domain/explore-experience-snapshot, backend-places/snapshot-experience
- **Run:** code · Why: projects existing `ExperienceGuideDto.toCompactSummary()` into the existing snapshot DTO and client-side filter index with zero new endpoints or prose.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Add nullable `val experience: ExperienceSummaryDto? = null` to `PlaceExploreMetadataDto` (backwards-compatible default so older snapshots deserialize cleanly). In the place-snapshot builder, attach `source.buildGuide(entityId, "en", today)?.toCompactSummary()` only for `ACTIVE` `ATTRACTION` rows with fresh data. Extend `ExploreIndex` with pure client-side predicates: `bestInMonth(month: Int)`, `detourLevels: Set<DetourWorthiness>`, `stepFreeOnly: Boolean`, `excludeHighCrowdRisk: Boolean`. Do not serialize prose or URLs into the offline snapshot.
- **Edge cases:** Unknown (`experience == null`) is never matched by positive filters (`bestInMonth`, `stepFreeOnly`, `detourLevels`) and never falsely penalized by `excludeHighCrowdRisk` unless explicitly excluded. Test nullable highCrowdRisk/advanceBookingRequired/stepFreeAccessible explicitly; do not map null to false in DTOs or positive filters. Use the existing calendar endpoint only as an online fallback, not an additional catalogue. Check snapshot size budget stays well under existing caps.
- **Accept:** Older snapshots without `experience` decode to `null`; month wrap-around (`11..2`) matches Jan/Feb/Nov/Dec; unit tests cover unknown/null semantics and size overhead.
- **Verify:** `scripts/check.sh shared '*ExploreIndex*' && scripts/check.sh backend '*PlaceSnapshot*'`.

### TV-1171 - Add Seasonal Discovery and Experience filters to Explore
**PLANNED** · Low · M · P1 · Depends: TV-1170 · Lanes: compose-ui/explore/experience-filters
- **Run:** ui-lite · Why: wires pinned `ExploreIndex` predicates into existing Explore filter chips across 7 locales; requires screenshot check on phone and wide viewports.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Extend the existing Explore Collections WOW Calendar into a compact *Seasonal & Visit* filter strip in Explore reusing existing chip components: *Best in `<month>`* (defaults to current month, tap-only month picker reusing `strings.shortMonthName`), *Worth a journey / Major detour*, *Step-free*, and *Avoid peak crowds*. Add 7-locale keys in `i18n/*.properties` and `UiTextExperience.kt`. Register screenshot view `explore-experience-filters`.
- **Edge cases:** Empty result state when no loaded attraction matches a filter offers a single 48 dp *Reset filters* action; call `clearFocus(force = true)` before collapsing chips on Compose Web; verify 200% text scaling.
- **Accept:** Selecting month `1` surfaces wrap-around `11..2` attractions (e.g. Dholavira); unknown records never appear under `Step-free` or `Best in <month>`; Playwright smoke passes with phone clearance above fixed nav.
- **Verify:** `scripts/check.sh composeApp UiStringsTest && scripts/check.sh composeApp '*Explore*'` plus registered `explore-experience-filters` capture.

### TV-1172 - Show compact Experience Intelligence preview pills on Explore cards and map pins
**PLANNED** · Low · S · P1 · Depends: TV-1170 · Lanes: compose-ui/explore/place-preview-experience
- **Run:** ui-lite · Why: renders existing `ExperienceSummaryDto` fields as compact semantic pills inside existing `ExplorePlaceList` and marker preview cards.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** On `ExplorePlaceList` cards and map marker preview sheets, show at most 2 compact pills derived strictly from `PlaceExploreMetadataDto.experience`: detour badge (`WORLD_JOURNEY` / `MAJOR_DETOUR`), *Book ahead* (`advanceBookingRequired == true`), *Crowded peak* (`highCrowdRisk == true`), or *Best now* when the current UTC month is in `bestMonthsMask`. Use existing `TripventorySemanticColors` and non-color labels; hide entirely when `experience == null`.
- **Edge cases:** Keep row height bounded and wrap cleanly at 200% text scale and 390 px width; never show raw enum names or `UNKNOWN`.
- **Accept:** Seeded attractions show matching pills; unseeded attractions are visually unchanged; Playwright smoke verifies desktop and phone preview cards.
- **Verify:** `scripts/check.sh composeApp '*Explore*'` plus registered preview screenshot capture.

### TV-1173 - Persist and extend multi-interest Personal Experience Fit
**PLANNED** · Low · M · P2 · Depends: TV-1038 · Lanes: compose-ui/explore/personal-experience-fit
- **Run:** ui-lite · Why: displays existing `ExperienceFitEvaluator` output in a compact selectable lens without changing universal `SightScore` or rankings.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** The place detail multi-interest selector and `ExperienceFitEvaluator.evaluateCombined` are implemented. Reuse those; account-scoped interests already persist via ExploreStateStore/OfflineReadCache. Expose them in the existing Top Sights lens, and persist the existing explicit time and currency-specific admission budget across places and restarts. These are factual fit advisories, not universal score penalties. Where a verified amount is missing or currency differs, show unknown, not affordable. No new settings architecture.
- **Edge cases:** Selecting a preset must never re-sort the official ranking or alter stored scores; when `score == null` show matching advisories only without inventing a number; call `clearFocus(force = true)` when clearing a preset.
- **Accept:** Multiple presets and optional time/admission budget persist across detail navigation and restart, user/account boundaries hold, time and budget advice respects unknown and stale facts, and the universal SightScore badge never changes.
- **Verify:** `scripts/check.sh shared '*Experience*' && scripts/check.sh composeApp '*PlaceExperience*'`.

### TV-1174 - Research and extend existing Experience Variants data
**PLANNED** · Med · M · P2 · Depends: TV-1035 · Lanes: shared-domain/experience-variants, backend-places/experience-variants
- **Run:** research · Model: Gemini Helium high · Needs: web-research · Why: reconcile distinct access variants and identity evidence across independently scoped experiences; the typed loader and DTOs already exist.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Follow the current `EXTENDED_PROFILE_HEADER` and `VARIANT_FACTOR_HEADER` in the product contract; preserve the Trevi and Colosseum variants. Add independently sourced variants for Eiffel Tower stairs/second floor vs summit and Skocjan standard vs extended route, plus Matterhorn viewing versus separately scoped mountaineering only if identity and access evidence support it. Use stable variant IDs, explicit amounts/currency scale, month windows, time-of-day, limits and booking/access facts.
- **Edge cases:** Unknown cells remain empty; variant-specific factors must link to the corresponding `(place_key, variant_id)` profile; no implicit inherited conditions or achievements. Distinguish variants from independently catalogued child attractions.
- **Accept:** New independently sourced variant profiles and factors validate across seven locales; unchanged canonical scores; no duplicate identity or scope.
- **Verify:** `python3 scripts/validate-experience-intelligence.py && scripts/check.sh backend '*Experience*' && scripts/check.sh shared '*Experience*'`.

### TV-1175 - Polish and verify existing Experience Variants comparison and optimizer
**PLANNED** · Low · S · P2 · Depends: TV-1174 · Lanes: compose-ui/explore/place-visit-guide
- **Run:** ui-lite · Why: displays optional `variants` list inside the existing `PlaceExperienceCard` using pinned rows and formatting helpers.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Existing `PlaceExperienceCard` variant section and `ExperiencePlanningTools` picker render typed variant facts. The redesigned icon tiles, qualitative month/daypart charts and disclosure rows are the baseline. Add source-backed good/mixed windows and typed local time windows and objective-specific light/quiet/visibility/wildlife timing where available; compute solar hours via a qualified deterministic implementation, never inferred hourly curves. Improve comparison hierarchy using existing components; cover label, duration, independent season/timing, booking and guide facts, ticket cost in currency and explicit unknown state. Add mobile and desktop screenshot evidence and a semantic test for selecting a variant; avoid duplicating a second variant surface.
- **Edge cases:** Never imply a variant unlocks a separate `GeoEntity` or extra TP; verify clean wrapping at 390 px and 200% text scale.
- **Accept:** Trevi Fountain and Colosseum render distinct variants; attractions without variants are unchanged; Playwright smoke checks visibility and wrapping.
- **Verify:** `scripts/check.sh composeApp '*PlaceExperience*' && scripts/check.sh composeApp UiStringsTest`.

### TV-1176 - Add Smart Alternatives shard loader, DTOs, and canonical resolver
**PLANNED** · Low · M · P2 · Depends: TV-1035 · Lanes: shared-domain/experience-alternatives, backend-places/experience-alternatives
- **Run:** code-low · Why: reuses the canonical UUID binding and shard validator pattern for an optional attraction-to-attraction backup table.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Add `AlternativeReason` (`LOWER_CROWDS`, `BETTER_VALUE`, `EASIER_BOOKING`, `OFF_SEASON_BACKUP`, `STEP_FREE_OPTION`) and `ExperienceAlternativeDto(targetAttractionId, targetName, reason, note, sourceUrls, verifiedOn, stale)` to `ExperienceApiModels.kt`, plus optional `val alternatives: List<ExperienceAlternativeDto> = emptyList()` on `ExperienceGuideDto`. Load optional `catalogue/experience-alternatives/<shard>.tsv` (`place_key`, `alternative_place_key`, `reason`, `note_key`, `source`, `verified_on`; 24-month freshness), resolve `alternative_place_key` to an `ACTIVE` `ATTRACTION` via `experience-identities.tsv` and indexed `geo_entity` PK batch lookup, and forbid self-links and duplicate `(place_key, alternative_place_key)` pairs.
- **Edge cases:** If a target entity is no longer `ACTIVE`, omit that alternative silently rather than returning a broken link; missing alternative shard yields empty list.
- **Accept:** Negative tests reject self-links, duplicates, missing `note_key`, and non-HTTPS sources; integration test confirms target name resolves from `geo_entity`.
- **Verify:** `python3 scripts/validate-experience-intelligence.py && scripts/check.sh backend '*Experience*'`.

### TV-1177 - Show explorable Smart Alternatives chips in PlaceExperienceCard
**PLANNED** · Low · S · P2 · Depends: TV-1176 · Lanes: compose-ui/explore/place-visit-guide, file/entity-card
- **Run:** ui-lite · Why: reuses existing `PlaceChips` navigation pattern inside `PlaceExperienceCard` to open canonical backup attractions.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Pass `onOpenEntity` into `PlaceExperienceCard` from `EntityDetailPage`. When fresh `guide.alternatives` is non-empty, render a *Smart alternatives* row using explorable chips (`targetName` + localized `AlternativeReason` + optional short `note`) that navigate to `#/explore/<targetAttractionId>`. Hide when empty.
- **Edge cases:** Clear focus before navigating away; chips remain >= 48 dp touch height and wrap cleanly on phones.
- **Accept:** Clicking an alternative chip navigates to its canonical place detail card; empty list hides the section; 7 locales verified.
- **Verify:** `scripts/check.sh composeApp '*PlaceExperience*' && scripts/check.sh composeApp UiStringsTest`.

### TV-1178 - Add Trip and Collection Seasonal Timing Assistant
**PLANNED** · Low · M · P2 · Depends: TV-1170 · Lanes: compose-ui/collections/timing-assistant, shared-domain/trip-timing
- **Run:** ui-lite · Why: composes existing `MonthWindow.assessVisitMonths` over `Want` sets, Collections, and dated Road Trips with zero route planning or mutation.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Extend the implemented single-place optimizer by adding pure `:shared` `TripTimingAdvisor` returning per-place `SeasonTimingVerdict` (`PEAK_WINDOW`, `AVOID_WINDOW`, `MIXED_CAUTION`, `NEUTRAL`, `UNKNOWN`) and a compact *Best overlapping months* summary across a set of `ExperienceSummaryDto`s for an optional selected month or dated trip span. Surface one read-only summary strip in Collection detail and Road Trip detail screens listing only confirmed `AVOID_WINDOW` / `MIXED_CAUTION` warnings and `PEAK_WINDOW` highlights, explicitly noting how many items have unknown timing. No automatic itinerary reordering or route navigation.
- **Edge cases:** Collections where all places lack experience summaries show nothing (no alarming zero warning); wrap-around date ranges (`Dec–Jan`) evaluate both months accurately.
- **Accept:** Pure `:shared` tests cover peak/avoid/mixed/unknown/wrap-around cases; Collection UI renders concise warnings above phone bottom nav.
- **Verify:** `scripts/check.sh shared '*Timing*' && scripts/check.sh composeApp UiStringsTest`.

### TV-1179 - Link Attraction Achievement items to high-severity visit conditions
**PLANNED** · Low · S · P2 · Depends: TV-1038 · Lanes: compose-ui/explore/achievement-experience-hint
- **Run:** ui-lite · Why: a new visible, clickable hint in the existing checklist needs actual visual and interaction evidence; its data and predicates are pinned.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Pass optional `experienceGuide: ExperienceGuideDto?` from `EntityDetailPage` to `AttractionAchievementChecklist`. When any fresh factor in `{RESERVATION_DEMAND, TIME_LIMIT_INSIDE, PHYSICAL_DEMAND, ALTITUDE_EXPOSURE, GUIDE_POLICY, RENOVATION_CLOSURE}` has severity `HIGH` or `CRITICAL` (and polarity != `ENHANCES`), display one compact clickable prep line reusing `UiTextExperience.factorKey` that scrolls to or points at *Plan your visit*. Never alter achievement eligibility, confirmation rules, or TP.
- **Edge cases:** Null or all-stale guides render zero extra chrome; `ENHANCES` factors never trigger a warning hint.
- **Accept:** Unit test verifies exact filtering rule; Colosseum / Skocjan fixtures trigger appropriate prep line; unseeded attractions are unchanged.
- **Verify:** `scripts/check.sh composeApp '*Achievement*' && scripts/check.sh composeApp '*PlaceExperience*'`. Inspect the actual phone/wide checklist with the hint present and absent; exercise the link into Plan your visit.

### TV-1180 - Complete canonical coverage reporting and verify validator CI wiring
**PLANNED** · Med · S · P1 · Depends: TV-1035 · Lanes: scripts/experience-validator, ops/experience-ci
- **Run:** ops · Why: connects existing `scripts/validate-experience-intelligence.py` to CI hooks and adds read-only expiry/milestone flags.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** `--today`, `--expiring-within-days`, `--coverage-target`, factor/field coverage and `check-changed.sh` wiring now exist. The `/api/v1/places/experience-coverage` endpoint supplies the exact canonical ACTIVE ATTRACTION denominator and fresh guide/season/factor counts. Extend its reporting by continent/category and Top 1000, and generate deterministic, disjoint LOW research batches of 15–25 missing places toward 95% of eligible canonical attractions; prioritize top 1000 and category/geography gaps before long-tail attractions. Track verified fresh coverage, structured-only shard count, places with exceptional localized copy, and duplicate/missing research shard assignments. Aim for ≥95% of researched places without per-place translations; `--structured-only-shard` must reject prose-bearing or missing normal shards. Add a dry-run assertion for `check-changed.sh` and expiry CLI fixtures.
- **Edge cases:** Exit `0` when all valid even if coverage is below target (reporting mode, not a hard block on small batches); exit `1` on any schema, parity, or future-date error; add unit tests for `--expiring-within-days`.
- **Accept:** Accurate denominator and fresh numerator, explicit unmatched IDs; check-changed selects validator on shard edits; CLI expiry and coverage tested.
- **Verify:** `python3 -m unittest scripts/tests/test_validate_experience_intelligence.py && python3 scripts/validate-experience-intelligence.py --summary`.

### TV-1181 - Add read-only CC0 Wikidata/UNESCO candidate worksheet generator
**PLANNED** · Low · M · P2 · Depends: TV-1180 · Lanes: scripts/experience-bootstrap, docs/data-sources/experience
- **Run:** code-low · Why: generates reviewable staging worksheets from CC0/open structured feeds with zero auto-merge into production shards.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Add `scripts/bootstrap-experience-candidates.py` (offline fixture-testable, read-only toward `catalogue/experience*`) that joins `sets/unesco-sites.tsv`, curated set TSVs, and optional Wikidata JSON dumps (`CC0`) to emit a research worksheet listing unseeded attractions prioritized by continent/category gap, official website property (`P856`), coordinates, and missing primary-source URLs. Record source licensing boundaries (CC0 Wikidata vs primary operator facts vs prohibited copyrighted guide scraping) in `docs/data-sources/experience-sources.md`. Never write directly into `catalogue/experience/*.tsv`.
- **Edge cases:** Missing `P856` stays blank (never synthesized search URLs); outputs deterministic sorted TSV for repeatable diffs.
- **Accept:** Unit test with synthetic Wikidata JSON verifies deterministic worksheet output and zero mutations to `catalogue/`; licensing doc covers CC0, UNESCO, and operator terms.
- **Execution:** Consume local or explicitly provided pinned CC0 inputs; do not discover new sources, download arbitrary datasets or change licensing policy.
- **Verify:** `python3 -m unittest discover -s scripts/tests -p 'test_bootstrap_experience*.py'`.

### TV-1182 - Research Experience Intelligence for 50 global Peaks, Volcanoes & Mountains
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/nature-peaks-01, file/experience-identities
- **Run:** research · Needs: web-research · Why: balances non-urban alpine/volcanic coverage using primary park/mountaineering authority sources and editorial judgement.
- **Spec:** Follow TV-1036 rules for 50 canonical `ACTIVE` attractions from `catalogue/sets/peaks-volcanoes.tsv` (skipping `anchors.tsv`), writing profile/factor TSV shard `nature-peaks-01` plus `experience-identities.tsv` bindings. Prioritize `WEATHER_VISIBILITY`, `ALTITUDE_EXPOSURE`, `PHYSICAL_DEMAND`, `SEASONAL_VARIABILITY`, and permit/reservation factors from official park or forestry authorities.
- **Accept:** Validator green; `catalogue_i18n.py --check` green; 10-row source spot check and structured-only check (or explicit justification for exceptional translated copy) recorded.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** `python3 scripts/validate-experience-intelligence.py && python3 scripts/i18n/catalogue_i18n.py --check && scripts/check.sh backend '*Experience*'`.

### TV-1183 - Research Experience Intelligence for 50 global Waterfalls, Caves & Deserts
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/nature-water-caves-01, file/experience-identities
- **Run:** research · Needs: web-research · Why: captures hydrological seasonality, mist/visibility, guided-cave rules, and extreme-heat avoidance from primary authorities.
- **Spec:** Follow TV-1036 rules for 50 canonical `ACTIVE` attractions from `catalogue/sets/waterfalls-caves-deserts.tsv` (skipping `anchors.tsv`), writing profile/factor TSV shard `nature-water-caves-01` plus `experience-identities.tsv` bindings. Emphasize `avoid_months`, `SEASONAL_VARIABILITY`, `GUIDE_POLICY`, `PHOTO_DRONE_POLICY`, and `SAFETY_LOGISTICS`.
- **Accept:** As TV-1182.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1182.

### TV-1184 - Research Experience Intelligence for 50 global National Parks, Wildlife & Islands
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/nature-parks-01, file/experience-identities
- **Run:** research · Needs: web-research · Why: fills wildlife encounter probability, access/permit caps, and wet/dry season timing across continents.
- **Spec:** Follow TV-1036 rules for 50 canonical `ACTIVE` attractions from `catalogue/sets/national-parks.tsv` and `catalogue/sets/islands.tsv` (skipping `anchors.tsv`), writing profile/factor TSV shard `nature-parks-01` plus `experience-identities.tsv` bindings. Emphasize `WILDLIFE_PROBABILITY`, `AVAILABILITY_CAP`, `TRANSPORT_REACHABILITY`, `VALUE_FOR_MONEY`, and `RESERVATION_DEMAND`.
- **Accept:** As TV-1182.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** As TV-1182.

### TV-1185 - Research Experience Intelligence for 60 flagship non-European Cultural & UNESCO icons
**PLANNED** · Med · M · P2 · Depends: TV-1035, TV-1079 · Lanes: data/experience/world-cultural-01, file/experience-identities
- **Run:** research · Needs: web-research · Why: eliminates European seed skew early by prioritizing Asia, Africa, Americas, Oceania, and Middle East landmarks.
- **Spec:** Follow TV-1036 rules for 60 canonical `ACTIVE` attractions outside Europe from `world-icons-250.tsv` and `unesco-sites.tsv` (skipping `anchors.tsv`), writing profile/factor TSV shard `world-cultural-01` plus `experience-identities.tsv` bindings. Target balanced coverage across at least 4 continents and include religious-site dress/closure days, drone rules, and local-vs-foreign fee/value signals where officially stated.
- **Accept:** Validator reports `>= 4` continents added and green i18n checks; 10-row source spot check recorded.
- **Structured-first:** use specific predefined codes with evidence; no per-place copy by default; run `--structured-only-shard <lane>` for normal batches. Translate exceptional, genuinely unique notes in all seven languages only if needed.
- **Verify:** `python3 scripts/validate-experience-intelligence.py --summary && python3 scripts/i18n/catalogue_i18n.py --check && scripts/check.sh backend '*Experience*'`.

### TV-1186 - Re-verify expiring closure and operational factors by current code freshness
**PLANNED** · Low · S · P2 · Depends: TV-1180, TV-1036 · Lanes: data/experience/anchors, data/experience/top-001-060
- **Run:** verify · Why: checks named primary operator URLs for rows flagged by `--expiring-within-days 60` and updates `verified_on` or removes outdated details; no new editorial judgement.
- **Contract:** [Experience Intelligence](../product/TRAVEL_INTELLIGENCE.md#experience-intelligence).
- **Spec:** Run `python3 scripts/validate-experience-intelligence.py --expiring-within-days 60`, re-open each listed primary operator URL, update changed fee/booking/closure rows (with 7-locale updates via `catalogue_i18n.py` only for changed keys), and bump `verified_on` strictly for facts confirmed on the page. If a page is unreachable or removed, leave the row unchanged so it ages cleanly to `stale = true`.
- **Accept:** Every updated row has an exact checked date and reachable `https://` official URL; `validate-experience-intelligence.py` and `catalogue_i18n.py --check` pass.
- **Verify:** `python3 scripts/validate-experience-intelligence.py --expiring-within-days 60 && python3 scripts/i18n/catalogue_i18n.py --check && scripts/check.sh backend '*Experience*'`.

### TV-1040 - Add the Airport Knowledge Engine fact store and read API
**PLANNED** · Low · M · P1 · Depends: none · Lanes: backend-airports/knowledge, shared-domain/airport-knowledge
- **Run:** code · Why: a strict static loader and one read endpoint; file, fact codes, staleness and DTO are pinned.
- **Contract:** [Travel intelligence — Airport Knowledge Engine](../product/TRAVEL_INTELLIGENCE.md#airport-knowledge-engine).
- **Catalogue copy:** Carry provenance for cached airport knowledge prose. Leave fact codes, units, verification dates and source URLs structured.
- **Spec:** Implement the contract exactly, including the shard layout (`catalogue/airport-knowledge/*.tsv` and `airport-knowledge-i18n/<shard>/`, with Changi in `anchors.tsv`), with an injected clock for the 24-month staleness rule. No OSM-derived value unless the register (TV-1008) records ODbL handling.
- **Accept:** A missing row is unknown; a fact verified 24 months and 1 day before the pinned date returns `stale = true`; each loader failure has a negative test; seven-locale key parity.
- **Verify:** `scripts/check.sh backend '*AirportKnowledge*'`.
- **Data and sequencing:** TV-1040 covers the loader, read API and two verified Changi anchors delivered by [PR #506](https://github.com/mkordas/tripventory/pull/506). The foundation is implemented on main ([`5db7af3f`](https://github.com/mkordas/tripventory/commit/5db7af3f27932f568005277bd17e443222f18baf)); it does not wait for research. Top-200 coverage remains incomplete until TV-1041, TV-1042 and TV-1086 each deliver their separate shard. Each lane needs `web-research` in the actual client and the existing dependencies below.

### TV-1041 - Research airport knowledge for the 50 busiest airports
**PLANNED** · Low · M · P1 · Depends: TV-1040, TV-1079 · Lanes: data/airport-knowledge/top-001-050, file/airport-knowledge-identities, docs/research/airport-knowledge/top-001-050
- **Run:** source-research · Needs: web-research · Why: official-source verification of v1 fact codes and terminal-specific Airport Briefing records; an absent fact stays absent.
- **Contract:** [Airport Briefing standard](../product/TRAVEL_INTELLIGENCE.md#airport-briefing-standard-detailed-records-research--ui-contract) and [TV-1040 contract](../product/TRAVEL_INTELLIGENCE.md#storage-and-api-contract-tv-1040).
- **Spec:** Complete the existing v1 fact shard (`catalogue/airport-knowledge/top-001-050.tsv`), its i18n directory, and canonical ACTIVE bindings in `backend/src/main/resources/catalogue/airport-knowledge-identities.tsv`, plus source-backed, terminal-specific Airport Briefing JSON records under `docs/research/airport-knowledge/v1/top-001-050/<IATA>.json` for passenger ranks 1–50 in `airport-passengers.tsv`. Fill all confirmed v1 fields supported by the current loader (including `ARCHITECTURE` and `SIGNATURE_AMENITY` within 140 chars when source-backed). Own the reusable record format, lightweight deterministic validator and tests, five pilot airports (`HKG`, `LHR`, `SIN`, `DXB`, `ATL`) with 15 English scenario examples (city arrival, overnight arrival, transit), English copy, translation inputs (`catalogue_i18n.py` / TV-1079), review dates, and generated coverage/refresh report in #908. Detailed records may precede the production reader (TV-1198); do not claim those records are already visible in the app. Preserve one writing PR per lane, at most 10 airports per commit, and the shared `file/airport-knowledge-identities` publication lane.
- **Accept:** Pass the client `web-research` preflight without supplied URLs. Validate all v1 TSV rows, ACTIVE identity parity (`recordedIataCodes == shippedBindings.keys`), Airport Briefing JSON schema/references/evidence/coverage/freshness checks, and pilot scenario expectations. Include coverage matrix, measurable counts (with denominators), documented gaps, and review-due list in the PR. Independent reviewer opens official sources and checks at least 10 claims across the shard.
- **Verify:** `scripts/check.sh backend '*AirportKnowledge*'` and deterministic Airport Briefing validator tests.

### TV-1042 - Research airport knowledge for airports 51–100
**PLANNED** · Low · M · P2 · Depends: TV-1040, TV-1079 · Lanes: data/airport-knowledge/top-051-100, file/airport-knowledge-identities, docs/research/airport-knowledge/top-051-100
- **Run:** source-research · Needs: web-research · Why: official-source verification of v1 fact codes and terminal-specific Airport Briefing records; an absent fact stays absent.
- **Contract:** [Airport Briefing standard](../product/TRAVEL_INTELLIGENCE.md#airport-briefing-standard-detailed-records-research--ui-contract).
- **Catalogue copy:** Reuse the TV-1041 Google cache policy for architecture, signature amenities and bulk descriptions. Never translate source evidence or unavailable facts.
- **Spec:** Keep ranks 51–100, current shard and existing prerequisites. Reuse the published TV-1041 record format, validators, translation path and shared acceptance criteria. Produce both v1 TSV rows and detailed JSON records. Check only unverified or expired claims when prior evidence is reusable. Do not redesign the schema, repeat the pilot or wait for UI integration (TV-1198). Retain the shared `file/airport-knowledge-identities` publication lane.
- **Accept:** As TV-1041 (without repeating the pilot).
- **Verify:** As TV-1041.

### TV-1086 - Research airport knowledge for airports 101–200 and every Crown Jewel
**PLANNED** · Low · M · P2 · Depends: TV-1040, TV-1079, TV-1044 · Lanes: data/airport-knowledge/top-101-200, file/airport-knowledge-identities, docs/research/airport-knowledge/top-101-200
- **Run:** source-research · Needs: web-research · Why: as TV-1041.
- **Contract:** [Airport Briefing standard](../product/TRAVEL_INTELLIGENCE.md#airport-briefing-standard-detailed-records-research--ui-contract).
- **Catalogue copy:** Reuse the TV-1041 Google cache policy for architecture, signature amenities and bulk descriptions. Never translate source evidence or unavailable facts.
- **Spec:** Keep ranks 101–200 plus every Crown Jewels member outside ranks 1–200. Reuse the same standard, record format, validators and translation path. Deduplicate by physical airport, including prior shards. Retain the explicit Crown Jewel transit and rest requirement. Add location, eligibility, timing, fee and access path for the signature experience when verified. Report evidence gaps explicitly. Do not infer airside availability.
- **Accept:** As TV-1041; every Crown Jewels member has at least the transit and rest groups researched, or a note that the official site states none.
- **Verify:** As TV-1041.

### TV-1043 - Turn the airport card into an Airport Passport page
**PLANNED** · Med · M · P1 · Depends: none · Lanes: compose-ui/airport-passport
- **Run:** code · Why: fully specified slots, existing reference and measured phone/wide layout; independent vision design verdict remains mandatory.
- **Tier:** Med, not High: the [Airport Passport contract](../product/TRAVEL_INTELLIGENCE.md#airport-passport) pins the slots, their order, the hidden states, the phone and wide layout and the reusable reference, so no visual direction is left to decide. It fixes D13, so it is a release item.
- **Contract:** [Travel intelligence — Airport Passport](../product/TRAVEL_INTELLIGENCE.md#airport-passport); rarity semantics unchanged.
- **Catalogue copy:** Reuse attributed airport fact text from the catalogue. Keep codes, quantities, freshness and headings local. No on-device translation or second cache.
- **Spec:** Build slots 1, 2, 6 and 7 from data that exists today. Slots 3–5 are empty composable parameters (`score`, `crownJewel`, `knowledge`), so TV-1097, TV-1098 and TV-1049 only fill them. Hide zero-count kinds. Raw time-zone IDs and "Active" move to the details disclosure. Show the personal ordinal only when every earlier flight is dated.
- **Accept:** `airport-card-phone` and `airport-card-wide` match the layout rules: the header is ≤ 30 % of the first viewport at 390 × 844, and wide has two columns at ≥ 840 dp. No fabricated ordinal (a fixture with one undated earlier flight shows none). A visit-kind chip opens its filtered flight list (E2E). 200 % text and reduced motion are verified. An independent reviewer with vision records a design verdict.
- **Verify:** `scripts/check.sh composeApp '*Airport*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; `Screenshots: airport-card-phone, airport-card-wide`.

### TV-1049 - Show airport knowledge facts on the Airport Passport
**PLANNED** · Low · S · P2 · Depends: TV-1040, TV-1043 · Lanes: compose-ui/airport-passport/knowledge, file/travel-data-api
- **Run:** ui-lite · Why: fill the pinned Passport slot with ordered groups and hidden states, verified in the required phone screenshot.
- **Contract:** [Airport Passport](../product/TRAVEL_INTELLIGENCE.md#airport-passport) slot 5; [TV-1040 API](../product/TRAVEL_INTELLIGENCE.md#storage-and-api-contract-tv-1040).
- **Catalogue copy:** Reuse attributed airport fact text from the catalogue. Keep codes, quantities, freshness and headings local. No on-device translation or second cache.
- **Spec:** Add `suspend fun airportKnowledge(iata: String): AirportKnowledgeDto?` to `TravelDataApi` beside `entityDetail` (interface default `null`, `204` → `null` defensively). TV-1040 returns `200 {"facts":[]}` when an airport has no published facts; an empty payload or failed call hides slot 5. The Airport Passport (TV-1043) calls the endpoint after its entity detail load; there is no new cache. Render slot 5 as the six groups of the knowledge table, in that order, skipping empty groups. `YES` and `NO` show as "Yes" and "No", and numbers carry their unit. A `stale = true` fact is not shown. "Checked <month year>" and the source links sit in one collapsed disclosure per group.
- **Accept:** A synthetic DTO fixture with one supported fact in each group verifies all six groups and their order. The real Changi seed shows only its published facts, with no empty headings. Empty facts, compatibility `204`, or a failed fetch hide the slot; stale/null facts are absent, while a genuine numeric zero is shown with its unit. Preserve seven locales. Do not source, synthesize or backfill facts as part of this UI task.
- **Verify:** `scripts/check.sh composeApp '*Airport*'`; `Screenshots: airport-card-phone`.

### TV-1044 - Curate the Crown Jewels airport edition
**PLANNED** · Med · M · P2 · Depends: TV-1047 · Lanes: data/crown-jewels
- **Run:** research · Needs: web-research · Why: verify the source for each published editorial reason under fixed gates; merging the PR is the owner's approval.
- **Contract:** [Travel intelligence — Crown Jewels](../product/TRAVEL_INTELLIGENCE.md#crown-jewels). The working name is "Crown Jewels", never "Holy Grails"; the label names airports explicitly.
- **Catalogue copy:** Write each public reason once in EN for TV-1098. Keep reason_kind structured. Translate only the approved reason through the Google cache at publication.
- **Spec:** Write `ratings/crown-jewels-edition-1.tsv` with the columns `iata`, `rarity_tier`, `wow`, `total`, `reason_kind`, `reason`, `source`.
  - A member needs both gates:
    1. a pool rarity tier of RARE or rarer
    2. a `RATED` row with `wow ≥ 800` and a total ≥ 8.00 under the airport v0.4 rubric. Historical nominations do not award score points.
  - At most 40 members. If fewer than 25 pass, ship fewer; never relax a gate.
  - Add `validate_ratings.py --crown-jewels`, which re-checks both gates against the pool and the rating rows.
- **Evidence:** Pass the full web-research capability preflight before claiming. Reuse TV-1046/1047 evidence where it supports the exact airport, reason and ordinary access; open the cited page, not just its snippet. Research only gaps. If a candidate has no supported reason, omit it without changing its rating or relaxing either edition gate. Record unresolved evidence for review.
- **Hand-off:** Reasons are written in English only; TV-1098 bundles the edition and localizes the reasons.
- **Accept:** The gate check is green with tests for a rare-but-bland airport (excluded), a common-but-superb airport such as Changi (excluded) and Lukla (included); every member has a cited reason; the edition ID is immutable once merged; no rarity or TP change.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`; owner merge.

### TV-1045 - Export the airport rating pool from the canonical rarity
**PLANNED** · Low · S · P2 · Depends: none · Lanes: data/ratings/airport-pool
- **Run:** code · Needs: docker · Why: a small script over the existing airport snapshot; no rule changes.
- **Contract:** [Worldwide rating roadmap](../research/top-1000/RATING_GUIDE.md#worldwide-rating-roadmap); AirportRarity v2 stays the only rarity source.
- **Spec:** Add `docs/research/top-1000/export_airport_pool.py --snapshot <file>`. It reads a saved `GET /api/v1/airports/snapshot` response from the local stack with the catalogue imported, and writes `ratings/airport-pool.tsv` with the columns `iata`, `name`, `country`, `passengers`, `rarity_tier`, `aviation_traits`, `vaulted`.
  - A row is in the pool when `rarityTier` is RARE, EPIC, LEGENDARY or MYTHIC, the airport is not vaulted, `lifecycleStatus` is ACTIVE, and `aviationTraits` is not empty.
  - Sort by tier (rarest first), then trait count (descending), then IATA.
- **Accept:** A unit test with a small JSON fixture covers each exclusion: COMMON, vaulted, closed, no trait, no tier. The committed pool is produced from a snapshot of the tested head, with its date in the file header.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1046 - Screen the airport pool for Crown Jewels candidates
**PLANNED** · Low · M · P2 · Depends: TV-1045 · Lanes: data/ratings/airport-nominations
- **Run:** source-research · Needs: web-research · Why: find and inspect airport-specific evidence for each pool row; no scoring or reliance on search snippets.
- **Catalogue copy:** Keep nomination evidence in EN only. The public reason is curated in TV-1044 and translated once in TV-1098.
- **Spec:** For each airport in `ratings/airport-pool.tsv`, look for one official or reputable source that documents a remarkable approach, setting, architecture or history.
  - Write `ratings/airport-nominations.tsv` with the columns `iata`, `reason_kind` (`APPROACH`, `SETTING`, `ARCHITECTURE` or `HISTORY`), `reason`, `source`. List only nominated airports.
  - Add each nominated airport to the manifest as `airports-02` (`airport:<IATA>`), at most 120 rows. If there are more than 120, keep the 120 with the strongest cited reason and record the rest as a follow-up in the PR.
- **Evidence:** Pass the full web-research capability preflight before claiming. Use sources that support the airport or terminal actually being nominated. Record inaccessible or inconclusive evidence separately from factual rejection; do not turn an inaccessible page into a negative rating. Reuse an existing citation only if it supports the exact reason.
- **Accept:** Every nomination has an `https://` source that describes the reason; the validator is green; the reviewer spot-checks ten nominations and five rejections.
- **Verify:** `python3 docs/research/top-1000/validate_ratings.py`.

### TV-1047 - Rate the nominated Crown Jewels candidate airports
**PLANNED** · Med · M · P2 · Depends: TV-1046 · Lanes: data/ratings/airports-02
- **Run:** place-rating · Why: verify the nominated experience, airport identity and ordinary access for actual ratings; the nomination citation alone is not a full rating.
- **Catalogue copy:** Write only the EN research note. Never send it to Google. TV-1164 localizes the separate reviewed public explanation through the cache.
- **Spec:** Rate every `airports-02` manifest row into `ratings/airports-02.tsv` under the [airport reading](../research/top-1000/RATING_GUIDE.md#airports) and the batch rules. Compare each with Changi and Lukla. Apply the airport v0.4 Discover and Comfort criteria and the 15-minute walking rule. Keep history as context only.
- **Evidence:** Pass the full web-research capability preflight before claiming. Reuse the nomination evidence for the claim it supports, then research any unevidenced category and time/access condition. Keep unsupported ratings unresolved under the existing batch rules.
- **Accept:** Validator green; Lukla, if nominated, equals its anchor; the reviewer spot-checks five rows.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1048 - Rate the 100 busiest airports as benchmarks
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/airports-01
- **Run:** place-rating · Why: sourced ratings for the airports users meet most.
- **Catalogue copy:** Write only the EN research note. Never send it to Google. TV-1164 localizes the separate reviewed public explanation through the cache.
- **Spec:** Rate every `airports-01` manifest row (the 100 airports with the most passengers) into `ratings/airports-01.tsv`. Use the [airport v0.4 reading](../research/top-1000/RATING_GUIDE.md#airports) including the 15-minute walking rule. Changi copies its anchor (9.45).
- **Accept:** Validator green; `validate_ratings.py --rank airport` stays refused until every airport batch is complete, so no partial airport ranking is published; the reviewer spot-checks five rows.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1096 - Publish the airport ratings in one commit
**PLANNED** · Low · S · P2 · Depends: TV-1033, TV-1284 · Lanes: data/airport-scores/publish, file/publish-ratings, file/rating-judgements
- **Run:** mech · Why: extends the TV-1034 generator to airports; the rows are already validated.
- **Contract:** [Rating guide — consistent rankings](../research/top-1000/RATING_GUIDE.md#consistent-rankings-while-recalibration-is-underway); [airport scores](../product/TRAVEL_INTELLIGENCE.md#airport-scores-tv-1033).
- **Spec:**
  - Add `--subject airport` to `publish_ratings.py`. It refuses unless `validate_ratings.py --rank airport` succeeds.
  - Reconcile TV-1284 decisions and reviewed airport judgements against the generated keys. Use reviewed public English rationales for display and the TV-1164 localization path. Keep research notes separate. No batch-generated language variants.
  - It writes one `airport:<IATA>` row per `RATED` row of `airports-01` and `airports-02` into `approved-airport-score-seeds.tsv`. Preserve the current Changi seed byte for byte. Map Discover to `significance` and Comfort to `experience` without interpreting them as attraction dimensions. `UNKNOWN` rows are listed, never written.
  - Review reference `"TV-1096 rating guide v0.4 airports"`; methodology `0.4`.
  - One commit.
- **Accept:**
  - The airport ranking counts only published airports, and attraction ranks are unchanged (TV-1033 snapshot test).
  - A rerun of the generator is byte-identical.
  - An unrated airport reads "Not rated yet", never 0.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`; `scripts/check.sh backend '*AirportScore*'`.

### TV-1097 - Show airport scores on the Airport Passport, online and offline
**PLANNED** · Med · M · P2 · Depends: TV-1096, TV-1043 · Lanes: shared-domain/airport-snapshot/score, backend-airports/snapshot-score, compose-ui/airport-passport/score
- **Run:** code · Why: compatible DTO, bounded query, offline codec and existing score composable; capture review remains independent.
- **Contract:** [Airport Passport](../product/TRAVEL_INTELLIGENCE.md#airport-passport) slot 3; [airport scores](../product/TRAVEL_INTELLIGENCE.md#airport-scores-tv-1033).
- **Catalogue copy:** Reuse TV-1164 cached public explanations with attribution. Never surface screening or scoring notes. Localize the airport axes as WOW, Unique, Discover, Vibe and Comfort. Bind Discover to `significance` and Comfort to `experience` only for airports. Keep attraction labels unchanged.
- **Spec:**
  - `AirportSnapshotEntryDto` gains `score: PublishedSightScore? = null`, which old clients ignore. Airport entity cards get the same score through TV-1033's `JdbcPublishedAirportScores`.
  - The airport snapshot service fills it with one query joining `current_airport_score` (no per-row lookup). The snapshot ETag changes with the scores.
  - `AirportCatalogSync` and `AirportSnapshotCodec` keep the score offline.
  - Slot 3 reuses the shared score profile composable with the heading "Airport score" and "No. {rank} of {count} rated airports". An unrated airport shows one line, "Not rated yet".
- **Accept:**
  - Changi shows 9.45 online and in airplane mode, from the cached snapshot. Test airport labels in both modes and guard against Story or Visit leaking from the attraction profile.
  - The codec round-trips a null and a present score.
  - An old snapshot without the field decodes.
  - No zero is ever shown for a missing score.
  - Seven locales; `airport-card-phone` and `airport-card-wide` captures.
- **Verify:** `scripts/check.sh shared '*AirportSnapshot*'`; `scripts/check.sh backend '*AirportSnapshot*'`; `scripts/check.sh composeApp '*Airport*'`; `Screenshots: airport-card-phone, airport-card-wide`.

### TV-1098 - Collect the Airport Crown Jewels edition
**PLANNED** · Low · S · P2 · Depends: TV-1044, TV-1043, TV-1079 · Lanes: shared-domain/airport-sets/crown-jewels, compose-ui/aviation-shelves/crown-jewels, compose-ui/airport-passport/crown-jewel
- **Run:** mech · Why: one enum member and frozen list in existing set and Passport rendering; no visual design decision.
- **Contract:** [Crown Jewels](../product/TRAVEL_INTELLIGENCE.md#crown-jewels), product integration. The label names airports in every locale; no TP or rarity change.
- **Spec:**
  - Copy the merged `ratings/crown-jewels-edition-1.tsv` to `composeApp/src/commonMain/composeResources/files/catalogue/airport-crown-jewels-1.tsv`, with the columns `iata` and `reason_kind`.
  - Add `AirportWorldSet.CROWN_JEWELS`. `AirportWorldSets.members` takes the edition's IATA set as a parameter (an empty set means no members) and keeps the listed airports that resolve in the snapshot, ordered by IATA.
  - Add the `when` branches in `AviationShelves.kt` and `OverviewSecondaryBands.kt`, with the title key `airport_sets.crown_jewels` ("Airport Crown Jewels") and the Epic accent.
  - Reasons are `airport_crown_jewels.1.<IATA>` keys in their own translation unit, `files/catalogue/airport-crown-jewels-1-i18n/<locale>.properties`, generated using [catalogue translation](../i18n/CATALOGUE_TRANSLATION.md) from EN or EN + PL. Only the title key goes into the app's `files/i18n`.
  - Slot 4 of the Passport shows the badge and reason for a member.
- **Accept:**
  - Progress counts visited members offline.
  - An edition airport missing from the snapshot is skipped, not shown as zero.
  - Unit tests for members and progress.
  - The Tower of London "Crown Jewels" achievement is unaffected.
  - Seven locales; the aviation-shelf capture and `airport-card-phone` for a member.
- **Verify:** `scripts/check.sh shared '*AirportWorldSet*'`; `scripts/check.sh composeApp '*Aviation*'`; `python3 scripts/i18n/catalogue_i18n.py --check`.

### TV-1050 - Define the Live Moments eligibility policy in shared code
**PLANNED** · Med · M · P1 · Depends: none · Lanes: shared-domain/live-moments
- **Run:** secure-pinned · Why: pure shared policy with an owner-approved normative contract; no source discovery or new security decisions. Separate exact-head security/privacy review remains mandatory.
- **Tier:** Med, because even a pure function is a fail-closed location-sharing and consent boundary; Neon Medium may implement the pinned contract, but LOW or a web-research model is not a substitute for the security review.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md): kinds, eligibility and dedup keys.
- **Spec:** Add `shared/src/commonMain/kotlin/io/tripventory/shared/livemoments/{LiveMomentKind,LiveOrigin,LiveEvent,LiveMomentPolicy,SuppressionReason}.kt`. `LiveOrigin` has `LIVE_HERE_NOW`, `LIVE_FLIGHT_STATE`, `LIVE_LANDING_DETECTED`, `AUTO_VISIT_CONFIRMED` and the suppressed origins of the contract. `LiveMomentPolicy.decide(event, state)` returns `Eligible(dedupKey)` or `Suppressed(reason)`, applying the seven rules in order with the exact windows (30 min, 1 h, 1 h, 2 h) and keys of the contract. `consentKindOf(kind)` maps moment kinds to consent kinds.
- **Accept:** Table-driven tests for every origin and kind at each window boundary (exactly on the limit and 1 s beyond); `EDIT`, `IMPORT` and every other non-live origin is `NOT_LIVE_ORIGIN` even with a fresh timestamp; a property test that any event with `processedAt − observedAt > 15 min` or a non-live origin never passes; permanent keys for NEW_COUNTRY and milestones; no platform API in common code. Also cover exactly +2 min clock skew and 1 s beyond, missing or wrong-kind consent, duplicate keys, unknown confidence, and precedence when multiple rules fail; verify no public sharing or storage effects from the policy itself.
- **Verify:** `scripts/check.sh shared '*LiveMoment*'`.

### TV-1051 - Store sharing circles and live-sharing consent
**PLANNED** · Med · M · P1 · Depends: TV-1050 · Lanes: backend-privacy/circles
- **Run:** secure · Why: tables, consent kinds, expiry limits, endpoints and deletion are pinned; security review stays mandatory.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md) circles and consent; ONLY_ME stays the fail-closed default.
- **Spec:** Add `V1051__sharing_circles.sql` as in the contract, with these endpoints:
  - `GET` and `POST /api/v1/sharing/circles`
  - `DELETE /api/v1/sharing/circles/{id}`: soft delete
  - `PUT /api/v1/sharing/circles/{id}/consents/{kind}` with `expiresAt` (default 14 days, at most 30), for the five kinds of the contract, including `NOTIFICATION_DETAIL`
  - `DELETE .../consents/{kind}`
  - `POST /api/v1/sharing/revoke-all`
- **Accept:** No moment reaches a circle without active consent; a revoke takes effect on the next read; `UPCOMING` and `NOTIFICATION_DETAIL` are off unless set; erasure removes everything; cross-account IDs return 404.
- **Verify:** `scripts/check.sh backend '*Circle*'`.

### TV-1052 - Issue live links and serve the authorised place-level projection
**PLANNED** · Med · M · P1 · Depends: TV-1061, TV-1006, TV-1055 · Lanes: backend-privacy/live-links
- **Run:** secure · Why: anonymous public tokens.
- **Tier:** Med, because the [Live moments](../architecture/LIVE_MOMENTS.md) contract pins the token design, expiry, read-time authorisation and projection.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md) links and authorised reads; reuse the hashed share-token codec from `PrivacyService`.
- **Spec:** Add `V1052__live_links.sql` and these endpoints:
  - `POST /api/v1/sharing/circles/{id}/links` with `expiresAt` at most 30 days. It returns the token once.
  - `DELETE /api/v1/sharing/links/{id}`
  - `GET /api/v1/public/live` with the token in the `Tripventory-Live-Link` header, permitted by method in `SecurityConfiguration` like `GET /api/v1/public/snapshots/**` and allowed in `WebCorsConfiguration`'s headers, with the read-time authorisation of the contract, the 50 latest moments (or those after `since`) and the per-kind geometry. No path or query string carries a token.
  - The `notification` and `generic` fields, rendered from the TV-1055 templates as the delivery contract states, and the opaque `cursor` with `since`, ordered by the server-assigned `(visible_at, id)`, never by a device timestamp.
  - `Tripventory-Live-Link` also joins the allowed headers of `LocalWebConfiguration`, so the local web run reads live links like production.
  Send `no-store`, `noindex`, `Referrer-Policy: no-referrer` and the CSP of the contract. Rate limiting per IP and per link comes from TV-1006.
- **Accept:** The contract's [security tests](../architecture/LIVE_MOMENTS.md#security-tests) for links pass; unknown, expired and revoked tokens return the same response; no log line contains a token or prefix; a moment outside the consent window is never returned; a deleted moment disappears on the next read; no coordinates in any payload (schema test on the DTO); circle deletion stops its links; a token sent in `Authorization: Bearer` gets 401 without reaching the handler; country and milestone moments carry no point; detailed text needs both consents; a cursor whose moment was deleted still returns only later moments; a moment observed at 10:00 but uploaded at 10:12 is returned after a cursor that passed a moment observed at 10:05; a moment inside its 45-second Undo delay is not returned; a browser preflight with `Tripventory-Live-Link` succeeds.
- **Verify:** `scripts/check.sh backend '*LiveLink*'`.

### TV-1060 - Capture "I'm here now" and live flight states
**PLANNED** · Med · M · P1 · Depends: TV-1061 · Lanes: backend-places/live-check-in, backend-aviation/live-state, compose-ui/capture/live, file/visit-episode-service, file/flight-correction-service
- **Run:** secure · Needs: render · Why: live location-derived writes through existing services.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md#capture-sources) capture sources.
- **Spec:**
  - **"I'm here now".** Add `POST /api/v1/live/here-now {placeId, observedAt, deviceZone, clientMutationId}`. It creates or reuses today's EXACT_DAY visit through `VisitEpisodeService`, then calls the recorder with origin `LIVE_HERE_NOW`.
    - Show the action on the detail of an attraction or a visible city, only when a circle has `PLACES` consent; otherwise show "Set up live sharing".
    - After the tap, a snackbar names the circle and offers Undo for 30 s, which calls `DELETE /api/v1/live/moments/{id}`.
  - **Ordinary visits stay silent.** `POST /api/v1/visits` and the "Mark visited" sheet, including "Today", are unchanged and never call the recorder.
  - **Flight state.** Add `POST /api/v1/flights/{id}/live-state` with the contract's windows (`DEPARTED` around scheduled departure, `LANDED` around scheduled arrival, and only `PLANNED` or `COMPLETED` segments), the LANDED write through `FlightCorrectionService` (provenance `USER_LIVE_LANDED`) and DEPARTED with no fact change. Show "I've landed" and "Departed" on the flight detail of an own flight inside the window.
  - The server assigns origins; the client never sends one.
- **Accept:**
  - Marking a place visited with "Today" stores zero moments (regression test).
  - A past-date visit is never live.
  - A replay after 15 min is suppressed as `SYNC_REPLAY`.
  - Undo inside 30 s sends nothing and keeps the visit.
  - LANDED completes a PLANNED segment once.
  - Outside the window returns 409, and a `CANCELLED`, `DIVERTED` or `UNCONFIRMED` segment returns 409. A foreign flight returns 404.
  - A 14-hour flight's `LANDED` at arrival + 2 h is accepted.
  - Register the `place-detail-here-now-phone` and `flight-detail-live-phone` views. The independent reviewer, whose profile has vision, inspects them.
  - A double tap stores one moment.
  - Requests carry no coordinates.
  - Seven locales for the three actions.
- **Verify:** `scripts/check.sh backend '*Visit*'`, `scripts/check.sh backend '*LiveState*'`, `scripts/check.sh backend '*HereNow*'`, `scripts/check.sh composeApp '*Capture*'`.

### TV-1061 - Store live moments with dedup, suppression counts and an outbox
**PLANNED** · Med · M · P1 · Depends: TV-1050, TV-1051 · Lanes: backend-privacy/live-moments, file/visit-episode-service, file/flight-correction-service, file/activity-trash-service
- **Run:** secure · Why: tables, the recorder steps, dedup, outbox timing and erasure are pinned; security review stays mandatory.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md) storage and eligibility. The recorder reads active consent kinds from TV-1051's `circle_consent`.
- **Spec:**
  - `V1061__live_moments.sql` adds the three tables of the contract. `visible_at` = `processed_at` + 45 s, the instant the outbox row falls due; the authorised read orders and pages by `(visible_at, id)`.
  - `LiveMomentRecorder.record(event)` runs inside the caller's transaction. It re-checks the origin rule, applies `LiveMomentPolicy` with the stored dedup keys and active consent kinds, then inserts the moment with `ON CONFLICT (user_id, dedup_key) DO NOTHING` or upserts the suppression count, and adds an outbox row.
  - `LiveMomentRecorder.retract(sourceRef)` soft-deletes the moments with that `source_ref`, without any push. Call it in the same transaction from these three places: `VisitEpisodeService`, on an edit that changes a visit's place or local date and on a delete; `FlightCorrectionService`, on a change of route, date or status to `CANCELLED` or `DIVERTED`; and `ActivityTrashService`, on a soft delete.
  - Outbox rows get `due_at = created_at + 45 s`; `DELETE /api/v1/live/moments/{id}` (owner only) soft-deletes a moment and its undrained outbox row.
  - A daily `@Scheduled` job purges suppressions older than 30 days.
  - Account erasure hard-deletes everything.
- **Accept:**
  - Two concurrent writers with the same dedup key store one moment (Testcontainers).
  - Every non-live origin is stored only as a suppression count.
  - A schema test asserts that no coordinate, address or flight-number column exists.
  - Delete-and-restore of a visit never re-announces a permanent key.
  - Moving a live visit to another day soft-deletes its moment and enqueues nothing.
  - Erasure leaves no row.
- **Verify:** `scripts/check.sh backend '*LiveMoment*'`.

### TV-1062 - Announce new countries and collection milestones from live writes
**PLANNED** · Med · M · P1 · Depends: TV-1060 · Lanes: backend-privacy/live-collectibles
- **Run:** secure · Why: a pinned mapping from the implemented TV-331 diff to moment kinds, with the tests listed.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md) kinds `NEW_COUNTRY`, `UPCOMING_COUNTRY` and `COLLECTION_MILESTONE`.
- **Spec:**
  - After a live write, map its `ConfirmedChangeDiff` to collectible moments:
    - a `NEW_ENTITY` country inside the user's counting universe → `NEW_COUNTRY`, with `n` = counted countries after the change and `d` = the size of the user's counting universe
    - every `SET_COMPLETED` → `MILESTONE:SET:<setId>`
    - a counted total crossing 10, 25, 50, 75, 100, 150 or `d` → `MILESTONE:COUNTRIES:<t>`
  - On DEPARTED, an arrival country outside the counted set → `UPCOMING_COUNTRY`.
  - Only live origins reach this path; imports and recalculations never call it.
- **Accept:**
  - "Country #44 of 193" for a fixture with 43 counted countries.
  - The denominator changes when territories are counted.
  - A transit landing gives no `NEW_COUNTRY`.
  - An import that adds a country gives no moment.
  - Delete-and-re-add gives no second announcement.
  - 49 → 50 gives one milestone.
  - `UPCOMING_COUNTRY` needs its own consent.
- **Verify:** `scripts/check.sh backend '*LiveCollectible*'`.

### TV-1063 - Turn confirmed automatic visits into live moments
**PLANNED** · Med · S · P1 · Depends: TV-821, TV-1061 · Lanes: backend-places/auto-visit-live, file/visit-episode-service
- **Run:** secure · Why: three timestamps mapped onto the pinned recorder; security review stays mandatory.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md) capture sources; [Commit](../architecture/EXPLORE_ARCHITECTURE.md#commit).
- **Spec:** When the visit service accepts an AUTO-confidence `GPS_AUTOMATIC` receipt, call the recorder with origin `AUTO_VISIT_CONFIRMED`:
  - `occurredAt` = the receipt's capture end
  - `observedAt` = its device creation time
  - `processedAt` = the server time
  A suggestion produces nothing until the user confirms it, and then follows the "I'm here now" 30-minute window.
- **Accept:** A receipt observed more than 2 h after the dwell ended is suppressed; a revoked consent epoch produces no moment; a suggestion alone produces none; no coordinate reaches the moment.
- **Verify:** `scripts/check.sh backend '*AutoVisit*'`.

### TV-1066 - Detect landings on the device for opted-in landing moments
**PLANNED** · Med · M · P2 · Depends: TV-1060, TV-823, TV-1054 · Lanes: shared-domain/landing-detector, compose-ui/flights/announce-landings, backend-aviation/live-state
- **Run:** secure · Why: pinned detector, fence, window and opt-in can be implemented first; real flight field log remains mandatory for completion.
- **Contract:** [Path to automatic arrival moments](../architecture/LIVE_MOMENTS.md#path-to-automatic-arrival-moments), step 3.
- **Spec:**
  - Add a pure `LandingDetector` in `shared` with the contract's arming, fence-fix and evidence rules. Its inputs are the segment (status, airports and their points, scheduled times), location fixes, and whether "Departed" was tapped. It returns `Announce(observedAt)`, `Ask(observedAt)` or `None`, at most once per segment.
  - Platform glue reuses the TV-822 Android geofence and the TV-823 iOS region monitoring. At scheduled departure − 4 h it registers the departure fence until departure + 1 h and the arrival fence until arrival + 6 h; an initial inside report counts as a fix. Both are removed when the segment stops being `PLANNED`, is deleted or edited, or the window ends.
  - `Announce` shows the cancellable 2-minute local notification and then posts `live-state` with `detected = true`. `Ask` shows "Did you land at <airport>?" for 30 minutes after the fence fix, and "Yes, announce" posts an ordinary `LANDED` tap with `occurredAt` = the fence-fix time, which completes the segment without writing an actual arrival. The device never sends a coordinate.
  - The server re-checks status, times, distance and the arrival + 90 min limit before granting `HIGH` confidence; otherwise it returns 409. A detected landing writes no flight fact.
  - Add the opt-in "Announce my landings" (off by default) to the live-sharing settings of TV-1054.
- **Accept:**
  - Detector table tests:
    - full evidence on a 1,200 km route announces
    - a cancelled segment, an unconfirmed segment and a deleted segment never arm
    - a fix at the arrival airport before departure, as when the user lives there, asks instead of announcing
    - a 400 km route asks
    - no departure evidence asks
    - a fence fix at arrival + 91 min asks
    - a ground arrival by car 6 h late asks
    - a 52 km/h fix, a 3.1 km fix and a + 6 h 1 min fix give `None`
    - a second fix after a result gives `None`
    - a user already inside the arrival fence at arming asks
    - the question is gone 31 min after the fence fix
  - Server: `detected = true` on a cancelled segment, on a 400 km route or after arrival + 90 min returns 409 and stores no moment. A later cancellation soft-deletes the moment without a push.
  - Without the opt-in, no fence is registered.
  - A field log from one real flight is attached, or the ticket stays PARTIAL.
- **Verify:** `scripts/check.sh shared '*LandingDetector*'`; `scripts/check.sh backend '*LiveState*'`; device evidence in the status file.
### TV-1053 - Show the Live Odyssey page for link holders
**PLANNED** · Med · M · P1 · Depends: TV-1052 · Lanes: compose-ui/live-odyssey
- **Run:** ui · Needs: vision, render · Why: a public page against the pinned contract layout, judged on captures.
- **Tier:** Med, not High: the [Live Odyssey page](../architecture/LIVE_MOMENTS.md#live-odyssey-page) contract pins the sections, their order, the states and the budget. It reuses the place art miniature and the Logbook timeline card.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md#live-odyssey-page).
- **Spec:**
  - Add the route `#/live/<token>`. The fragment keeps the token out of servers and referrers, and the page sends it only in the `Tripventory-Live-Link` header.
  - It is mobile-first, with one column: the latest moment first with place art, then an empty map slot that TV-1065 fills, a compact trail, the last-updated time and the expiry notice.
  - No sign-in. At most 250 KB of initial payload beyond the shared bundle.
  - Register views `live-odyssey-phone`, `live-odyssey-expired-phone` and `live-odyssey-wide`.
- **Accept:**
  - Registered phone and wide captures, plus the expired-link state.
  - No console errors, and no request to any third-party origin (E2E network assertion).
  - 200 % text and reduced motion are verified.
  - An independent reviewer with vision records a design verdict.
- **Verify:** `scripts/check.sh composeApp '*Live*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; `Screenshots: live-odyssey-phone, live-odyssey-expired-phone, live-odyssey-wide`.

### TV-1065 - Show the shared trail on a private map for link holders
**PLANNED** · Med · M · P2 · Depends: TV-1053 · Lanes: compose-ui/live-odyssey/map
- **Run:** ui · Needs: vision, render · Why: an existing bundled map layer with pinned privacy rules, judged on captures.
- **Contract:** [Live Odyssey page — trail map](../architecture/LIVE_MOMENTS.md#live-odyssey-page).
- **Spec:**
  - Fill the map slot with the bundled ATLAS layer (`files/map/world_territories.bin`) through the existing offline map renderer. There is no tile source, font or script from another origin.
  - One pin per moment that carries a point sits at its canonical place point from the projection: attractions, cities and, for `LANDED`, the arrival airport. Flights draw a great-circle arc from the departure airport point. Country and milestone moments carry no point and appear only in the list; with no point in scope the map is hidden and the text summary stays.
  - The viewport fits the pins, with a 1 : 2,000,000 minimum scale and panning clamped to that box.
  - A text summary ("3 places in Portugal") is the accessible equivalent.
- **Accept:**
  - No request leaves the app origin (E2E network assertion).
  - The projection DTO has no field other than canonical place points (schema test).
  - A fixture with one city, one attraction and one flight renders three pins and one arc; adding a `NEW_COUNTRY` moment adds no pin; a scope with only country moments hides the map.
  - Reduced motion disables the fit animation.
  - `live-odyssey-phone` and `live-odyssey-wide` captures.
- **Verify:** `scripts/check.sh composeApp '*LiveMap*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; `Screenshots: live-odyssey-phone, live-odyssey-wide`.

### TV-1054 - Manage circles and live sharing in Settings
**PLANNED** · Med · M · P1 · Depends: TV-1021, TV-1052 · Lanes: compose-ui/settings/live-sharing
- **Run:** ui · Needs: vision, render · Why: settings rows over a finished API.
- **Spec:** Privacy & sharing group: circles list, consent and expiry per circle, active links with revoke, revoke-all.
- **Accept:** `settings-privacy-phone` capture; revoke reflected immediately; seven locales.
- **Verify:** `scripts/check.sh composeApp '*Settings*'`.

### TV-1055 - Render live moments from localized deterministic templates
**PLANNED** · Low · S · P1 · Depends: TV-1050 · Lanes: shared-domain/live-moment-text
- **Run:** code-low · Why: fixed keys, variables and plural forms in seven locales; no AI.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md) templates and kinds.
- **Spec:** Add keys `live.<kind>`, `live.digest` and `live.generic` (the privacy-first push text) in seven locales, with plural and gender-neutral forms. The variables are the place name, local time, display name, ordinal and denominator, plus the count of new moments for `live.digest`; ordinals use the locale's number format. No paid LLM.
- **Accept:** Locale parity test; every kind renders in every locale; "Country #44 of 193: Portugal" in EN and its PL equivalent; a digest of 1, 2 and 5 updates uses the right plural form.
- **Verify:** `scripts/check.sh shared '*LiveMomentText*'`.

### TV-1056 - Deliver live moments by Web Push to authorised links
**PLANNED** · Med · M · P2 · Depends: TV-1053 · Lanes: backend-notifications/delivery, compose-ui/live-odyssey/notify, web-host/service-worker
- **Run:** secure · Why: outbound requests to user-supplied endpoints, authorisation at send time and a new dependency.
- **Tier:** Med, because the [delivery contract](../architecture/LIVE_MOMENTS.md#delivery) pins payload-free push, the library rule, the SSRF guard, limits, TTL, coalescing and retries. Web Push has no provider cost, so it needs no owner decision. Email is TV-1064.
- **Contract:** [Live moments](../architecture/LIVE_MOMENTS.md#delivery) delivery and [security tests](../architecture/LIVE_MOMENTS.md#security-tests).
- **Spec:**
  - **Dependency.** Record the OD-51 evidence for `com.interaso:webpush` (licence, exact version, notices, transitive dependencies, maintenance) in the status file before adding it to the version catalog. If it does not qualify, try one other maintained MIT or Apache-2.0 library. If none qualifies, ship with push off; never hand-write VAPID or ECE cryptography.
  - **Storage.** `V1056__live_push.sql` adds the three tables of the contract.
  - **Endpoints.** `POST /api/v1/public/live/push` and `DELETE /api/v1/public/live/push` take the token in the `Tripventory-Live-Link` header and the endpoint in the body.
    - Both are permitted by method in `SecurityConfiguration`. The endpoint is validated against the scheme, host allowlist and length.
    - Limits: 10 per link, 50 per user, 10 links per endpoint (the 11th returns 409), upsert on repeat.
  - **Poller.** A `@Scheduled` outbox poller:
    - picks rows whose `due_at` has passed
    - re-checks authorisation
    - groups deliveries by endpoint and sends at most one payload-free push per endpoint per 30 minutes; a delivery due inside the window waits for its end, and one push settles every delivery due for that endpoint
    - sends `TTL: 1800`, `Urgency: normal` and `Topic` = a hash of the endpoint ID
    - advances `last_push_at` only on a 2xx answer
  - **HTTP client.** It re-resolves the host, refuses private and loopback addresses, connects to the validated address, never follows redirects and times out after 5 s. The poller runs every 15 s and drops a delivery 2 h after the moment's `observed_at`.
  - **Retries.** Three attempts (1, 5 and 30 min). A 404 or 410 deletes the endpoint and every subscription on it; removing a link's last subscription on an endpoint, by revocation, the daily job or account erasure, deletes the endpoint row too.
  - **Service worker.** Add `composeApp/src/wasmJsMain/resources/live-sw.js`, plain JavaScript with no build step, and register it from the Live Odyssey page's "Notify me" button. It keeps one IndexedDB record per followed link and, on each push, behaves exactly as the contract's Showing and Notification text rules say: one fetch per link, one notification per link with `tag` = `live-<linkId>`, the cursor stored only after showing, a link that reads 404 closed and never re-shown, one `genericText` per browser, generic text unless both detail consents hold, and a silent re-show or the stored generic text when nothing is new.
  - Push is off unless both VAPID keys are configured.
- **Accept:**
  - All contract security tests pass.
  - A revoked link receives nothing, even with a queued delivery.
  - Concurrent pollers store one delivery row per moment and subscription.
  - A WireMock push service asserts an empty body and the VAPID header.
  - An Undo inside 30 s sends nothing.
  - Historical edits never enqueue.
  - Two links followed in one browser produce two notifications with distinct tags. A push for one link also surfaces the other link's news.
  - After a push, two travellers' moments inside its 30-minute window give exactly one more push to the shared endpoint when the window ends, and two notifications; nothing is lost; a second push with nothing new raises no new alert.
  - A 5xx answer leaves `last_push_at` unchanged, so the 1-minute retry is sent; a 410 removes the endpoint and its subscriptions.
  - Generic text names no person, place or time. The four consent combinations each render the expected text in `en` and `pl`.
  - A delivery older than 2 h is dropped.
  - A Playwright test on the registered `live-odyssey-phone` view subscribes with a fake push service and asserts the notification's tag and text.
- **Verify:** `scripts/check.sh backend '*Delivery*'`; `scripts/check.sh backend '*LivePush*'`.

### TV-1057 - Generate live share cards
**PLANNED** · Low · M · P2 · Depends: TV-1053 · Lanes: compose-ui/live-share-cards
- **Run:** ui-lite · Why: the existing Wrapped card renderer with a fixed template per moment kind.
- **Spec:** Add `LiveMomentShareCard(moment)` that calls the existing Wrapped card renderer with the place art miniature, the `live.<kind>` template text and the local date. It never shows coordinates or the map. Export uses the existing PNG path at 1080 × 1350.
- **Accept:** Register and capture `live-moment-share-card-phone` using an actual moment fixture with no coordinates or map in the rendered card; verify the saved 1080 × 1350 PNG is under 500 KB.
- **Verify:** `scripts/check.sh composeApp '*ShareCard*'`.

### TV-1058 - Follow an active flight live for the traveller and their circle
**PLANNED** · High · L · P2 · Depends: TV-1052, TV-1053 · Lanes: backend-aviation/live-companion
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0; implement provider-independent fake-backed preparation only. Before live polling, require TV-720 configuration, owner cost approval, and the web recipient flow. Poll only inside the active flight window.

- **Owner follow-up (PR #802):** Implement private, expiring flight invitations and following a friend's flight only after the web recipient flow is ready; before provider approval use fake observations only. Keep observations separate from personal history and statistics. No public flight lookup. Revisit opt-in GPS recording separately after evaluating battery use and gaps. Flight mode currently uses transient foreground fixes only.
- **Spec:** Reuse the authorized live-link projection and existing live flight window. Define typed provider-independent observations and staleness/unknown states, bounded active-window scheduling and expiring recipient authorization. Implement fake-backed integration and leave real polling disabled. No public flight lookup, personal history mutation, background GPS recording or paid requests.
- **Accept:** Named tests for expiry, revocation, unauthorized recipient, stale/unknown observations, window start/end, deduplicated requests and zero provider calls while disabled. Positive TV-720 configuration and owner cost approval are required before enabling live polling.

### TV-1059 - Suggest realistic connection options during delays
**PLANNED** · High · L · P2 · Depends: TV-1058 · Lanes: backend-aviation/connections
- **Run:** arch · Why: Resolve the cross-module implementation and prove the pinned invariants.
- **Priority note:** Optional beyond R0. Develop bounded offline feasibility contracts and synthetic/manual examples; no actual route planning, live provider requests or booking without an owner decision.
- **Spec:** Define a typed, deterministic assessment of manually supplied or synthetic connection options using existing delay and connection facts, with explicit missing-data/unsafe-option outcomes. No live search, routing, booking, recommendation delivery or paid calls.
- **Accept:** Named tests for feasible, infeasible and unknown options, time-zone boundaries and duplicate observations; keep any future live feature disabled pending owner decision.

### TV-1064 - Deliver live moments by email
**PLANNED** · Med · M · P2 · Depends: TV-1056 · Lanes: backend-notifications/email
- **Run:** secure · Why: Preserve privacy, authorization and release safety with independent adversarial review.
- **Priority note:** Optional beyond R0. Prepare a disabled fake-backed delivery contract. Real provider setup, sending and costs require owner approval; Web Push (TV-1056) covers delivery meanwhile.
- **Spec:** Reuse the existing Live Moments consent and recipient contracts to define a disabled, fake-backed email outbox, deduplication, revocation and deletion; no provider credentials, real send or personal data in fixtures.
- **Accept:** Named tests for opt-in, revocation, expired recipient, duplicate delivery, retry and disabled-by-default behavior. Owner provider, cost and privacy approval required before activation.

### TV-1070 - Qualify the production release candidate
**PLANNED** · High · M · P0 · Depends: TV-1006, TV-1005, TV-1009, TV-1008, TV-1021, TV-1011, TV-1012, TV-1013, TV-1014, TV-275, TV-1007, TV-1071, TV-1072, TV-1022, TV-1026, TV-894, TV-1024, TV-1140, TV-377, TV-1092, TV-836, TV-1010, TV-1025, TV-1043, TV-354, TV-355 · Lanes: release/r0-qualification
- **Run:** review · Needs: render, vision · Why: independently review available evidence first; actual device results and owner sign-off remain hard release evidence.
- **Contract:** [Production readiness](../product/PRODUCTION_READINESS.md) release criteria R1–R12.
- **Release map:** every criterion has implementation tickets. Depends lists only the edges that are not already implied through another dependency.
  - R1 Security and abuse: TV-1006, TV-1005
  - R2 Privacy and legal: TV-1009, TV-1008, TV-1021
  - R3 Data correctness: TV-1011, TV-1012, TV-1013, TV-1014
  - R4 Operations: TV-714, TV-275, TV-1007, TV-1071
  - R5 Core flows: TV-356, TV-357, TV-332, TV-370, TV-1072, TV-354
  - R6 Premium design: TV-1002, TV-1003, TV-1021, TV-1022, TV-1023, TV-1025, TV-1026, TV-1043, TV-894
  - R7 Honest numbers: TV-1024, TV-377, TV-1092, TV-1135, TV-1141, TV-1136, TV-1137, TV-1138, TV-1139, TV-1140
  - R8 Performance: TV-836
  - R9 Mobile release: TV-1010 preparation plus signed installs on physical Android/iOS and validated store forms on the actual release revision; record positive evidence here before PASS.
  - R10 Accessibility and locales: TV-377, TV-355
  - R11 Explore release: TV-817, TV-836
  - R12 Sign-off: this ticket.
  - Optional work is listed in the readiness contract. `scripts/tests/test_release_graph.py` fails if a criterion ticket, a defect owner or an open P0 ticket is neither in this closure nor declared optional there.
- **Spec:** Check each criterion on the exact release commit. Record the evidence links and list the residual risks for the owner, including the RPO and RTO proposal from TV-1071.
- **Accept:** Every R-criterion is PASS or has an owner-accepted waiver in writing; nothing is PENDING.
- **Verify:** Evidence table in the status file.

### TV-1091 - Generate the ranked World Sights editions from complete v0.4 coverage
**PLANNED** · Low · M · P2 · Depends: TV-1095 · Lanes: data/world-sights-editions, backend-collections/world-sights
- **Run:** code-low · Why: a deterministic generator over the published ranking and the existing system-set format.
- **Contract:** [Catalogue capacity and nested collections](../research/top-1000/README.md#catalogue-capacity-and-nested-collections-owner-approved-direction); [worldwide roadmap](../research/top-1000/RATING_GUIDE.md#worldwide-rating-roadmap).
- **Catalogue copy:** Reuse one cached public explanation per attraction across every Top N edition. Do not generate or translate per-ranking variants.
- **Spec:** Add `generate_ranked_editions.py`. It calls `validate_ratings.ranking(..., "attraction")`, which refuses partial coverage, and keeps only published places that have an ACTIVE canonical attraction identity after TV-1095. Reconcile every omission with the TV-1094 exclusions and TV-1095 decisions. Reject duplicate canonical slots, unexplained omissions and unresolved identity conflicts before issuing an edition.
  - It writes `backend/src/main/resources/catalogue/sets/world-sights.tsv` in the existing set format (`slug`, `rank`, `category`, `countries`, `latitude`, `longitude`, `elevation_m`, `illustration_key`), as one edition.
  - Thresholds 10, 100, 500 and 1,000 are prefixes of that ranking. A threshold is enabled only when at least N members exist; otherwise the actual count is shown.
  - Places without an identity are counted as "awaiting identity" in the PR body and never published.
  - Ties keep the shared rank, with the stable ID as the deterministic order.
- **Accept:**
  - The generator refuses while any batch is incomplete.
  - The edition membership snapshot is persisted for reproducible achievements.
  - Visits are counted once across nested thresholds.
  - Explore set tests pass with 5,000 rows in a performance fixture.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`; `scripts/check.sh backend '*WorldSet*'`.

### TV-1101 - Rate attraction batch 01 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-01
- **Run:** place-rating · Why: sourced realistic-experience evidence per place.
- **Catalogue copy:** For all 34 attraction batches, write research notes once in EN. Never translate evidence, UNKNOWN reasons or alias notes. Only TV-1164 public explanations use the Google cache.
- **Scope:** `attractions-01`: 95 landmarks, AFG–BGD.
- **Spec:** Rate every `attractions-01` manifest row into `docs/research/top-1000/ratings/attractions-01.tsv` under the [batch rules](../research/top-1000/RATING_GUIDE.md#research-rules-for-batches):
  - Rate all five dimensions with at least one `https://` source per row, official first.
  - Name the anchors compared in `compared_with`.
  - Mark a place `SEEDED` with its `seed:<seed key>` when it is one of the TV-902 seeds under another key.
  - Mark a place `UNKNOWN` with the reason when no source describes a typical visit.
  - Never rank, publish or edit a seed or catalogue file. Ranking waits for complete coverage (TV-1091).
- **Accept:** `validate_ratings.py` is green; every manifest row of the batch has a row; the reviewer spot-checks five random rows against the anchors and their sources.
- **Verify:** `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1102 - Rate attraction batch 02 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-02
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-02`: 95 landmarks, BGD–CHN.
- **Spec:** TV-1101 rules for `attractions-02`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1103 - Rate attraction batch 03 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-03
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-03`: 95 landmarks, CHN–DOM.
- **Spec:** TV-1101 rules for `attractions-03`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1104 - Rate attraction batch 04 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-04
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-04`: 95 landmarks, DOM–FRA.
- **Spec:** TV-1101 rules for `attractions-04`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1105 - Rate attraction batch 05 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-05
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-05`: 95 landmarks, FRA–GBR.
- **Spec:** TV-1101 rules for `attractions-05`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1106 - Rate attraction batch 06 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-06
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-06`: 95 landmarks, GBR–IDN.
- **Spec:** TV-1101 rules for `attractions-06`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1107 - Rate attraction batch 07 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-07
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-07`: 95 landmarks, IDN–IRN.
- **Spec:** TV-1101 rules for `attractions-07`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1108 - Rate attraction batch 08 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-08
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-08`: 95 landmarks, IRN–JOR.
- **Spec:** TV-1101 rules for `attractions-08`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1109 - Rate attraction batch 09 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-09
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-09`: 95 landmarks, JOR–KOR.
- **Spec:** TV-1101 rules for `attractions-09`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1110 - Rate attraction batch 10 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-10
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-10`: 95 landmarks, KOR–MLT.
- **Spec:** TV-1101 rules for `attractions-10`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1111 - Rate attraction batch 11 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-11
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-11`: 95 landmarks, MLT–PAK.
- **Spec:** TV-1101 rules for `attractions-11`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1112 - Rate attraction batch 12 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-12
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-12`: 95 landmarks, PAK–ROU.
- **Spec:** TV-1101 rules for `attractions-12`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1113 - Rate attraction batch 13 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-13
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-13`: 95 landmarks, ROU–TJK.
- **Spec:** TV-1101 rules for `attractions-13`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1114 - Rate attraction batch 14 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-14
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-14`: 95 landmarks, TJK–USA.
- **Spec:** TV-1101 rules for `attractions-14`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1115 - Rate attraction batch 15 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-15
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-15`: 95 landmarks, USA–ZWE.
- **Spec:** TV-1101 rules for `attractions-15`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1116 - Rate attraction batch 16 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-16
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-16`: 98 natural sites, ABW–AUT.
- **Spec:** TV-1101 rules for `attractions-16`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1117 - Rate attraction batch 17 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-17
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-17`: 98 natural sites, AUT–CAN.
- **Spec:** TV-1101 rules for `attractions-17`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1118 - Rate attraction batch 18 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-18
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-18`: 98 natural sites, CAN–CYM.
- **Spec:** TV-1101 rules for `attractions-18`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1119 - Rate attraction batch 19 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-19
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-19`: 98 natural sites, CYP–GBR.
- **Spec:** TV-1101 rules for `attractions-19`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1120 - Rate attraction batch 20 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-20
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-20`: 98 natural sites, GBR–IDN.
- **Spec:** TV-1101 rules for `attractions-20`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1121 - Rate attraction batch 21 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-21
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-21`: 98 natural sites, IDN–JPN.
- **Spec:** TV-1101 rules for `attractions-21`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1122 - Rate attraction batch 22 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-22
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-22`: 98 natural sites, JPN–MEX.
- **Spec:** TV-1101 rules for `attractions-22`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1123 - Rate attraction batch 23 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-23
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-23`: 98 natural sites, MEX–NZL.
- **Spec:** TV-1101 rules for `attractions-23`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1124 - Rate attraction batch 24 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-24
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-24`: 98 natural sites, NZL–PRK.
- **Spec:** TV-1101 rules for `attractions-24`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1125 - Rate attraction batch 25 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-25
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-25`: 97 natural sites, PRK–SWZ.
- **Spec:** TV-1101 rules for `attractions-25`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1126 - Rate attraction batch 26 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-26
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-26`: 97 natural sites, SWZ–USA.
- **Spec:** TV-1101 rules for `attractions-26`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1127 - Rate attraction batch 27 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-27
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-27`: 97 natural sites, USA–ZWE.
- **Spec:** TV-1101 rules for `attractions-27`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1128 - Rate attraction batch 28 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-28
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-28`: 91 canyon, cave, ALB–GTM.
- **Spec:** TV-1101 rules for `attractions-28`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1129 - Rate attraction batch 29 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-29
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-29`: 91 cave, desert, island, mixed site, IDN–GRC.
- **Spec:** TV-1101 rules for `attractions-29`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1130 - Rate attraction batch 30 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-30
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-30`: 91 mixed site, park, JAM–ESP.
- **Spec:** TV-1101 rules for `attractions-30`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1131 - Rate attraction batch 31 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-31
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-31`: 90 parks, ESP–SEN.
- **Spec:** TV-1101 rules for `attractions-31`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1132 - Rate attraction batch 32 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-32
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-32`: 90 park, peak, SLV–NPL.
- **Spec:** TV-1101 rules for `attractions-32`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1133 - Rate attraction batch 33 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-33
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-33`: 90 peak, volcano, waterfall, NPL–CAN.
- **Spec:** TV-1101 rules for `attractions-33`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1134 - Rate attraction batch 34 under rating guide v0.4
**PLANNED** · Med · M · P2 · Depends: TV-1000 · Lanes: data/ratings/attractions-34
- **Run:** place-rating · Why: as TV-1101.
- **Scope:** `attractions-34`: 90 waterfalls, CAN–ZMB.
- **Spec:** TV-1101 rules for `attractions-34`.
- **Accept:** As TV-1101.
- **Verify:** As TV-1101.

### TV-1271 - Recheck attraction evidence for batch 03
**PLANNED** · Med · M · P2 · Depends: TV-1103 · Lanes: data/ratings/attractions-03
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** This correction contract applies to TV-1271 through TV-1282. For this ticket select batch 03. Flag `candidate:kourion-ancient-theatre` as held under `territory-review.json` for TV-1287 even if its research score stands. No publication or inferred territorial credit until the owner resolves the Akrotiri policy. In each assigned `ratings/attractions-NN.tsv`, select all UNKNOWN keys on merged main. Reconcile earlier UNKNOWN findings in merged status documents and public PR comments against subsequent fixes. Reuse verified evidence. Check each concrete anomaly reported for these files (including copied explanations, suspect peers, repeated vectors and source/subject mismatches). Preserve sound ratings. Use [TV-1101 and the v0.4 correction workflow](../research/top-1000/RATING_GUIDE.md#how-to-review-an-attraction-or-correct-a-batch). Start with up to three cases, then finish the selection in small groups. Verify variants and local-language sources, ordinary access and exact experience, including natural sites without tickets. Preserve aliases and anchors. Hand unresolved parent/component conflicts to TV-1285. No publication or edits outside assigned batches and ticket evidence.
- **Accept:** For TV-1094 record per-key before/after, checked URLs, dates, findings and missing facts. Every resolution has sourced dimensions, peers, total and individual reasoning. Retained UNKNOWNs document specific gaps after actual research with blank scores. Tool limits leave the work open. No target percentage. Independent review covers every correction, retained gap and anomaly plus the TV-1101 sample.
- **Verify:** From repo root run `python3 docs/research/top-1000/validate_ratings.py --batch attractions-NN` for every assigned NN, unfiltered validation and `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`. Record manifest counts, changed keys and review evidence.

### TV-1272 - Recheck attraction evidence for batches 04, 06
**PLANNED** · Med · M · P2 · Depends: TV-1104, TV-1106 · Lanes: data/ratings/attractions-04, data/ratings/attractions-06
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batches 04, 06 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1273 - Recheck attraction evidence for batches 01, 02, 05, 07
**PLANNED** · Med · M · P2 · Depends: TV-1101, TV-1102, TV-1105, TV-1107 · Lanes: data/ratings/attractions-01, data/ratings/attractions-02, data/ratings/attractions-05, data/ratings/attractions-07
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Correct `candidate:mont-saint-michel` in 05. The free circuit excludes abbey admission contrary to the guide’s optimal-visit rule. Check the ordinary self-guided abbey route and approach against `seed:sight:mont-saint-michel-abbey`. Prevent double scoring without assuming equivalence. Apply the TV-1271 correction contract to attraction batches 01, 02, 05, 07 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1274 - Recheck attraction evidence for batches 08, 09, 10
**PLANNED** · Med · M · P2 · Depends: TV-1108, TV-1109, TV-1110 · Lanes: data/ratings/attractions-08, data/ratings/attractions-09, data/ratings/attractions-10
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batches 08, 09, 10 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1275 - Recheck attraction evidence for batches 11, 12, 13, 14, 15
**PLANNED** · Med · L · P2 · Depends: TV-1111, TV-1112, TV-1113, TV-1114, TV-1115 · Lanes: data/ratings/attractions-11, data/ratings/attractions-12, data/ratings/attractions-13, data/ratings/attractions-14, data/ratings/attractions-15
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batches 11, 12, 13, 14, 15 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1276 - Recheck attraction evidence for batches 16, 17
**PLANNED** · Med · M · P2 · Depends: TV-1116, TV-1117 · Lanes: data/ratings/attractions-16, data/ratings/attractions-17
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batches 16, 17 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1277 - Recheck attraction evidence for batch 18
**PLANNED** · Med · L · P2 · Depends: TV-1118 · Lanes: data/ratings/attractions-18
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batch 18 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1278 - Recheck attraction evidence for batch 19
**PLANNED** · Med · M · P2 · Depends: TV-1119 · Lanes: data/ratings/attractions-19
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Resolve the conflicting direct scores for `candidate:durdle-door` against `seed:sight:durdle-door` and correct the duplicate if confirmed. Apply the TV-1271 correction contract to attraction batch 19 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1279 - Recheck attraction evidence for batch 20
**PLANNED** · Med · L · P2 · Depends: TV-1120 · Lanes: data/ratings/attractions-20
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batch 20 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1280 - Recheck attraction evidence for batches 21, 22, 23
**PLANNED** · Med · L · P2 · Depends: TV-1121, TV-1122, TV-1123 · Lanes: data/ratings/attractions-21, data/ratings/attractions-22, data/ratings/attractions-23
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batches 21, 22, 23 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1281 - Recheck attraction evidence for batches 24, 25, 26, 27, 28
**PLANNED** · Med · L · P2 · Depends: TV-1124, TV-1125, TV-1126, TV-1127, TV-1128 · Lanes: data/ratings/attractions-24, data/ratings/attractions-25, data/ratings/attractions-26, data/ratings/attractions-27, data/ratings/attractions-28
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Resolve the conflicting direct scores for `candidate:pamir-highway-ak-baital` against `seed:sight:pamir-highway-ak-baital` and correct the duplicate if confirmed. Apply the TV-1271 correction contract to attraction batches 24, 25, 26, 27, 28 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1282 - Recheck attraction evidence for batches 29, 30, 31, 32, 33, 34
**PLANNED** · Med · M · P2 · Depends: TV-1129, TV-1130, TV-1131, TV-1132, TV-1133, TV-1134 · Lanes: data/ratings/attractions-29, data/ratings/attractions-30, data/ratings/attractions-31, data/ratings/attractions-32, data/ratings/attractions-33, data/ratings/attractions-34
- **Run:** place-rating · Needs: web-research · Why: resolve visit evidence gaps under the existing rubric.
- **Spec:** Apply the TV-1271 correction contract to attraction batches 29, 30, 31, 32, 33, 34 after their original tickets merge. Reuse substantiated fixes from those PRs.
- **Accept:** TV-1271 per-key evidence and independent review for the entire selection. Explain every remaining gap to TV-1094.
- **Verify:** TV-1271 tests for each listed batch and the full research suite.

### TV-1283 - Recheck the Altos de Chavón church seed
**PLANNED** · Med · M · P2 · Depends: TV-1034 · Lanes: data/sight-scores/reseed-01, file/sight-score-seeds, file/official-sight-unscored, file/rating-judgements
- **Run:** place-rating · Needs: web-research · Why: verify the actual church visit independently of the village.
- **Spec:** Check only `seed:sight:st-stanislaus-church-altos-de-chavon` under TV-1271 evidence rules. Verify the exact public access, point and historical TV-1034 removal. If supported, supply reviewed EN copy and restore only the original approved key and binding through the reviewed TV-1034 seed workflow. The generator requires an input seed row. Verify an isolated regeneration before submitting any seed change. Reconcile `official-sight-unscored.tsv` atomically and retain the original point. No automatic restoration or transfer from the surrounding complex.
- **Accept:** TV-1094 receives a reviewed v0.4 result with reproducible seed output, or an evidenced UNKNOWN still absent from publication. Compare every other seed byte for byte. Independent review covers the visit and binding.
- **Verify:** `validate_ratings.py --batch reseed-01`, `publish_ratings.py --subject seed --seeds <temporary-copy>` twice, TV-1034 generator tests and `scripts/check.sh backend '*SightScore*'` for publication changes.

### TV-1284 - Resolve airport evidence gaps before publication
**PLANNED** · Med · L · P2 · Depends: TV-1047, TV-1048, TV-1034 · Lanes: data/ratings/airports-01, data/ratings/airports-02, file/rating-judgements
- **Run:** place-rating · Needs: web-research · Why: verify passenger access, facilities and walking routes.
- **Spec:** Recheck JMO, LUP, SQL, TNC and TOD in airports-02 under the airport rubric, beginning with three. Apply TV-1271 evidence rules and the legal 15-minute walk test. Verify terminal, itinerary, ordinary access, Discover, Comfort and comparisons to Changi and Lukla. Review existing EN/PL airport judgements in `ratings/judgements-{en,pl}.tsv` for both batches (airports-01 copy only) against actual passenger experiences. Replace history or network-based explanations and check access to named highlights. Reuse supported research and supply missing reviewed public EN for rated airports. Preserve TV-1164 boundaries.
- **Accept:** All five decisions have individual evidence and independent review. Reconcile every ranked airport to reviewed public EN and no UNKNOWN to a published score. Preserve the Changi anchor. TV-1096 owns publication.
- **Verify:** `validate_ratings.py --batch airports-01`, `--batch airports-02`, `--rank airport`, the full TV-1271 suite and independent review of changed copy and all reported anomalies.

### TV-1285 - Resolve retired rating scopes before worldwide publication
**PLANNED** · High · L · P2 · Depends: TV-1271, TV-1272, TV-1273, TV-1274, TV-1275, TV-1276, TV-1277, TV-1278, TV-1279, TV-1280, TV-1281, TV-1282, TV-1283 · Lanes: data/ratings, file/rating-manifest-identity
- **Run:** place-rating · Needs: web-research · Why: resolve exact visitor subjects and disputed aliases across batches.
- **Spec:** Run `python3 docs/research/top-1000/validate_ratings.py --scope-audit backend/src/main/resources/catalogue/official-sight-scope-audit.tsv` from repo root. Include all previously flagged keys even if their status changed. Start with Abu Simbel, Antigua Guatemala and Aït Benhaddou. Compare source, visited extent, point role, exact seed, current canonical ID and duplicate decisions. Correct supported rating rows only. Preserve OD-53 and the TV-902 official scope rule. Coordinate Le Morne separately with PR #1110. Never infer equivalence from a previous ID or pin.
- **Accept:** TV-1094 has one reviewed disposition per pair with evidence, publishable key or explicit exclusion and reason. No unresolved overlap or inherited parent score. Independently review every decision and obtain required owner decisions before closure. Keep canonical changes outside this ticket.
- **Verify:** Repeat the scope audit and reconcile every remaining match. Run TV-1271 tests for changed batches, `audit_duplicates.py`, `audit_coordinates.py` and `validate_ratings.py --rank attraction`.

### TV-1286 - Determine publication eligibility for the two unpreviewed deltas
**PLANNED** · Med · M · P2 · Depends: TV-1107, TV-1108 · Lanes: file/rating-manifest-identity, file/candidate-preview, data/world-sights/delta-evidence
- **Run:** source-research · Needs: web-research · Why: verify exact identity and representative point evidence for two staged visits.
- **Spec:** Verify only `candidate:varanasi-dashashwamedh-ghat` (reserve) and `candidate:matera-casa-grotta-vico-solitario` (outside the selected pool). Check primary sources, coordinates, licences, parent overlap and eligibility under the [selection rules](../research/top-1000/README.md). Preserve scores. Never auto-promote. Only for approved additions update authoritative nominations, selection and coordinate evidence, then regenerate preview. Preserve frozen ownership.
- **Accept:** TV-1094 gets two explicit decisions, each with a verified selected point and preview or a documented exclusion. Require owner approval for scope growth or any identity change. No score transfer to parents.
- **Verify:** `validate.py --shortlist --coverage`, `audit_coordinates.py`, `audit_duplicates.py`, preview regeneration parity and `validate_ratings.py --batch` for delta-01 and delta-02.

### TV-1287 - Reconcile the worldwide ranking before TV-1094
**PLANNED** · High · L · P2 · Depends: TV-1285, TV-1286 · Lanes: data/world-sights/rating-review
- **Run:** place-rating · Needs: web-research · Why: check substantive outliers, cross-batch peers and remaining publication gaps.
- **Spec:** Reconcile shortlist, manifest, seeds, all deltas, explicit aliases, preview and coordinates to proposed publication keys. Count discovery and reserve separately. Compare against TV-1285 and TV-1286 decisions and actual published seeds. Verify the Kourion territory hold remains enforced unless an owner decision supersedes it. Check changes since the reviews first, then all unresolved flags. Use v0.4 cross-batch review on high-risk comparisons, starting with three, reusing prior evidence. Record exact inputs and findings in the ticket status. Coordinate any required row fixes under the corresponding file lanes and rerun after changes.
- **Accept:** Every selected key has one owner and a reviewed decision. Report direct, alias, numeric, canonical and public counts with explicit denominators, plus per-key dispositions for all omissions. No invalid aliases, duplicate places, disputed subjects, unattempted evidence or unexplained losses. Documented UNKNOWNs remain eligible decisions. No numeric quota. Independent reviewer checks all remaining anomalies, ties, high-risk peers and publication exclusions.
- **Verify:** TV-1271 suite, all attraction batches, `validate_ratings.py --rank attraction`, scope audit, `audit_coordinates.py`, `audit_duplicates.py` and `publication_review.py`. Distinguish edition-only findings from score blockers. Reconcile ranked keys with the proposed TV-1094 output.

### TV-1288 - Open a private editable demo from the Google sign-in screen
**PLANNED** · High · L · P1 · Depends: none · Lanes: backend/identity, compose-ui/sign-in, data/demo-import
- **Run:** secure · Needs: vision · Why: separate browser access to private history and verify account isolation.
- **Spec:** On the web welcome screen keep Google primary and offer “Enter demo code” only when configured. Mask the pasteable code, allow password managers, show a generic accessible error, label demo mode and offer sign-out. Use seven locales. No change to Google identity or native login. Default off. No general password accounts.
- **Security:** Exchange a random 256-bit bearer code via same-origin HTTPS POST with CSRF protection, durable throttling coordinated with TV-1006, constant-time digest comparison and no-store. Keep only a verifier in Google Cloud Secret Manager. Never expose credentials in URLs, logs, analytics or browser storage. Issue short-lived revocable Secure HttpOnly SameSite browser sessions bound only to the isolated demo principal. Reject expired, rotated or disabled access. Allow full editing of demo history and profile through normal authorized APIs, including creation, import, updates, deletion and restore. Enforce CSRF and account scope on writes. Deny bulk export, public sharing, Google linking, credential administration and access to other accounts. Clear account caches on switching and logout.
- **Data:** Provide an idempotent operator import for private byAir JSON and TVX journeys using existing validation, passenger confirmation, timeline and projection rules. Separate UUID and display name, no Google binding. Minimize to display facts, exclude booking identifiers, notes and raw files. Reconcile accepted, duplicate and rejected counts before enabling. Only synthetic fixtures in Git and CI.
- **Accept:** Test disabled, invalid, throttled, expired, revoked and successful sessions, logout, full create-edit-delete-restore flows with persistence after re-login, cross-account API denial and Google/demo isolation in both directions. Verify phone and desktop entry, error, history and return to Google at 200% text and reduced motion. Document Cloud Run setup, rotation and rollback. Production activation and private import follow merge under owner control.
- **Verify:** Backend integration tests, import replay and overlap tests, Wasm browser sign-in tests and registered phone/desktop visual review.

### TV-1290 - Draw every aircraft in the livery of its airline
**IMPLEMENTED** · High · XL · P1 · Depends: TV-1191 · Lanes: compose-ui/aircraft, compose-ui/flight-detail/aircraft, compose-ui/fleet, compose-ui/globe/aircraft, compose-ui/film/aircraft, shared-domain/travel-film
- **Run:** ui · Needs: vision, render · Why: one offline system draws the aircraft of a flight, a fleet card, an airline card, the globe and the Travel film.
- **Contract:** [Aircraft rendering](../architecture/AIRCRAFT_RENDERING.md).
- **Spec:** Build airframes from parameters and liveries from a declarative language. Resolve types from ICAO, IATA, names and unknown variants. Choose a livery by airframe, airline and family, airline, mark colours, then neutral. Show the operating airline and the livery of the day of the flight. Never show a composed livery as the real one, nor name a model when the type is unknown.
- **Accept:** Every type and airline of the app catalogue resolves; both sides read correctly; cards are drawn once and then cost nothing; the film is deterministic; seven locales; no new dependency; package growth is measured on a production build.
- **Verify:** `./gradlew :composeApp:jvmTest --tests '*aircraft*' --tests '*Globe*' --tests '*TravelFilm*'`; `./gradlew :shared:jvmTest --tests '*TravelFilm*'`; visual review of the gallery sheets.

### TV-1155 - Copy only the dates of a saved trip
**IMPLEMENTED** · Med · S · P2 · Lanes: compose-ui/trips/date-copy
- **Run:** code · Why: pinned shared UI and platform clipboard; vision review of phone and desktop is a separate gate.
- **Contract:** [Product Vision](../product/PRODUCT_VISION.md), History is the input and single-player privacy first. A traveller can reuse recorded dates in a message without disclosing the route or copying the whole trip summary.
- **Scope:** One Copy trip dates action below the existing date in saved Trip detail. Reuse the shown localized date label and confirmed platform clipboard; no action for undated trips. The feature adds no endpoint, network write, share link, new date facts, or change to the full summary export. Depends only on the existing Trip detail and clipboard bridge.
- **Accept:** Phone and desktop press the action to copy exactly the displayed date or range (no title, notes, identifiers, times, or stops). Failure is reported without a false success; no known date means no action. Seven existing locales maintain parity.
- **Verify:** Real Chromium clipboard interaction and exact phone/wide captures from TripDateCopyWebE2ETest, then review the specific control and feedback on both widths.

### TV-1162 - Copy scheduled arrival time from flight details
**IMPLEMENTED** · Med · S · P2 · Depends: none · Lanes: compose-ui/flight-arrival-copy
- **Contract:** [Product vision — logbook](../product/PRODUCT_VISION.md#3-five-reinforcing-product-systems). Share one useful flight detail without sharing the itinerary or booking.
- **Scope:** Flight details comparison: hold the known scheduled arrival value to copy its destination-local full date and time with zone. Keep its scheduled label and keyboard/screen-reader Copy action.
- **Accept:** Short tap does not copy; long press copies only the timestamp and zone, including the next-day date when relevant. Date-only or unavailable moments do not expose a copy action. No actual or booking data is copied.
- **Verify:** Flight Chromium scheduled-arrival copy case and phone screenshot.

### TV-1163 - Show attributed catalogue translations offline
**PLANNED** · Med · M · P1 · Depends: TV-1079 · Lanes: shared-domain/catalogue-attribution, compose-ui/catalogue-attribution
- **Run:** ui · Why: existing lookup and shared renderer have a fixed provenance contract, but acceptance explicitly requires phone/wide visual attribution evidence.
- **Contract:** [Google output and publication](../i18n/CATALOGUE_TRANSLATION.md). Reuse the seven locales and existing offline resources.
- **Spec:** Carry actual locale and GOOGLE state per key through catalogue lookups, snapshots and ETags. Share a Compose renderer for automatic text with the official unaltered Google Translate badge adjacent, accessible attribution and web link. Apply Google markup on indexable HTML. Include disclosure and links in app description and help. For unsupported surfaces or missing attribution use the authored source. Never attribute human copy to Google.
- **Accept:** Show a fixture with mixed human, automatic and fallback text offline on phone and wide. Verify locale changes, text scaling, a11y, stale snapshots and no provider requests. Only enable attribution_ready per unit once every consumer is verified.
- **Verify:** Shared and Compose tests with fixture provenance, linked badge and registered phone/wide captures.

### TV-1164 - Localize public score explanations independently of research
**PLANNED** · Med · M · P1 · Depends: TV-1163, TV-902 · Lanes: backend-places/public-rationale, compose-ui/explore/public-rationale, data/public-rationale
- **Run:** code · Why: extend existing published score and explanation consumers without changing ranking arithmetic.
- **Contract:** [Public source boundaries](../i18n/CATALOGUE_TRANSLATION.md). Reuse SightScoreProfile and registered public-rationale-i18n shards.
- **Spec:** Use stable subject, place ID and field keys. Map reviewed English public rationales separately from internal research notes. Preserve optional editorial PL. Use the cache for bulk explanations. Translate short interface labels directly in all seven locales. Start with two existing approved attractions. Share the same resolver for airport scores when available. Resolve locale at display, replacing the English-only label only when localized. Exclude research instructions, source URLs and provenance from translation.
- **Accept:** Human override wins, stale or absent automatic text falls back to reviewed EN, absent public copy hides only the explanation. Keep source links, ratings and ordering unchanged. No translation request at read time or in CI.
- **Verify:** Seed and snapshot parity, offline locale switching, and independent phone/wide review of the expanded explanation.

### TV-1187 - Travel Story end-to-end reconstruction
**IN_PROGRESS** · High · XL · P1 · Depends: TV-264, TV-297, TV-298, TV-328, TV-331, TV-354, TV-378, TV-700, TV-701 · Lanes: shared-domain/story, backend-intelligence/story, backend-visits/story, backend-roadtrips/story, backend-aviation/story, backend-identity/travel-context, backend-archive/story, compose-ui/story, data/signature-places
- **Contract:** Owner decisions `OD-59`–`OD-64` (2026-12-22), `PRODUCT_PRINCIPLES.md` §3–§5, `DESIGN_SYSTEM.md`, `TRAVEL_ANALYTICS.md`.
- **Scope:** End-to-end Travel Story across shared, backend and Compose Multiplatform (Android, iOS, Web/Wasm): honest time/order/transport/journey grouping/repeat visits and atomic idempotent commit; narrative extraction with `pg_trgm` candidate resolution, flights, Story Review and Journey Detail; private Travel Context and deterministic base inference; 30+ min chunked resumable voice sessions with encrypted 7-day drafts, separated STT abstraction and benchmark harness; curated global Signature Places and OD-64 city-becomes-attraction with `WITHIN_CITY_BOUNDARY` links and "Just the town" toggle; empty-atlas entry and World Reveal evolution.
- **Accept:** Synthetic Polish/EN/DE §14 acceptance scenario, base inference and corner cases pass at unit, PostGIS Testcontainers and Compose Web Playwright layers; §3 regressions preserved; seven locales parity; docs and draft privacy policy updated; visual review of registered phone/desktop captures (device mic tests, live STT benchmark execution, legal review and production credentials recorded as PENDING if unavailable).
- **Verify:** `:shared:check`, backend PostGIS suites, `:composeApp:verifyStaticDataPolicy`, `:composeApp:jvmTest`, Android & Wasm compilation, Playwright E2E, `check-digest.sh`, `owner-decision-doctor.py --self-test`, CI checks and screenshot review.

### TV-1188 - Expand the collector trophy cabinet with aviation and continental journeys
**PLANNED** · High · L · P1 · Depends: TV-240, TV-241, TV-242, TV-290, TV-292 · Lanes: backend-achievements/collector, shared-domain/achievements-catalogue, compose-ui/achievements/collector
- **Run:** code · Why: extend the existing declarative evaluator, actual completed-flight facts and canonical country membership; visual review of original trophy art and responsive cabinet is required.
- **Scope:** Owner-requested catalogue expansion: aircraft diversity, lineages, manufacturers, propeller families and classics; airport atlas, completed flight history, distinct routes, recorded carriers, carrier countries and heritage, comparison of explicit operators, calendar months and years; six UN-member continental completions; fixed source-backed Polish and Dutch airport editions, multiple metro gateways, cumulative measured flight distance, best year for first-time UN-country discovery. Four new country-seal definitions are in the canonical proposal, to be published only under TV-349. Nine new pattern families and fifteen staged art-backed concepts are documented in [Travel Pattern Trophies](../product/TRAVEL_PATTERN_TROPHIES.md); the existing follow-on lanes own evidence and publication of staged concepts. Eleven additional journey and cabin families are specified in [Journey Collector Trophies](../product/JOURNEY_COLLECTOR_TROPHIES.md). [Contract and exclusions](../product/COLLECTOR_ACHIEVEMENTS.md).
- **Accept:** All 45 new families use the existing six-tier ladder or single completion tier, original art, seven locale labels, canonical progress and evidence; completed flights only; duplicate/import/correction parity; preserve existing identifiers, thresholds, entity TP and the disabled rank-edition gate. Domain filtering and progressive disclosure make the cabinet navigable on compact and wide.
- **Verify:** Achievement membership/evaluator/backend integration and Compose tests, pinned edition regression, artwork validator and registered current-HEAD phone/wide screenshot review; remain draft until all gates pass.

### TV-1190 - Travel Story interactive 3D globe, live speech recognition and synchronized journey reveal
**PLANNED** · High · XL · P2 · Depends: TV-1187 · Lanes: shared-domain/story-globe, backend-intelligence/story-live, compose-ui/story-globe
- **Run:** design · Needs: web-research · Why: Deliver premium visual and interaction design against the established contracts.
- **Contract:** P2 follow-on from PR #849 redesign (`TV-1187`, `OD-59`–`OD-64`); start only after the Part A UI redesign dependency is complete. Reuses existing shared map/globe engine, canonical resolver, draft sessions, idempotent commit, reveal and statistics components without introducing a second engine or changing visit semantics.
- **Scope:** Single consolidated ticket covering: (1) architecture audit comparing reuse vs minimal extension of the shared globe engine (CPU/GPU/memory/transfer/license/bundle cost matrix across Android/iOS/JVM/Web) plus session/idempotency/lifecycle flow; (2) inline interactive 3D globe replacing the static `EarthHorizonArt` slot with smooth fallback to Part A, slow idle orbit cancelled on drag, pinch/mouse/keyboard camera, antimeridian/polar/antipode/island clipping, geodesic arcs distinguished by mode (air/land/sea, schematic when track unknown) and no automatic transit-as-visit; (3) real chunked/streaming STT (provider-free fixture development first; external service use requires documented rights, privacy and cost approval) partial vs final tracking tied to session/segment/revision/source range with debounced resolver batching, negation/correction/repeat/ambiguity handling (`Georgia`, `Paris`, `Santiago`, age-without-DOB bounds), and safe late/post-pause/discarded-draft isolation; (4) single presentation reducer synchronizing transcript highlights, globe pins, camera, cards and canonical counts (`detected` vs `new`), blocker-first one-at-a-time questions, explicit confirm/commit; (5) local zero-cost ~15-second interactive example (`See how it works · 15 sec`) using the same renderer and reducer with in-memory fixture data, pause/skip/replay/exit, reduced-motion step mode and zero side effects; (6) feature-flagged fallback, background pause, zero raw audio/transcript/coords in logs, and measured perf budgets vs Part A baseline (target gesture p95 ≤ 16.7 ms at 60 Hz / ≤ 33.3 ms degraded, visual response p95 ≤ 150 ms, TTI regression p95 < 100 ms).
- **Accept:** Architecture decision + reuse list + resource licenses + per-platform matrix; deterministic late/duplicate/retracted/cancelled event tests with text-vs-voice parity; geographic edge tests (Fiji–Samoa, poles, adjacent cities, repeat city visits, missing coords, thousands of points); full Italian example, voice correction, mic denial, retry commit without duplicates, cancel without mutation and side-effect-free demo; A-vs-B benchmarks (startup, smoothness, memory, AI cost, latency, backgrounding), real interaction recording and static fallback screenshots; full a11y without 3D gestures, reduced motion, keyboard/screen-reader and large text; safe renderer detach during active story with zero data loss or double commit; honest platform gap report.
- **Verify:** Shared reducer/geography tests, backend integration tests, multiplatform Compose/Playwright/native tests, measured device/browser performance report, and independent visual/interaction review.

### TV-1198 - Integrate verified Airport Briefing in the active flight and Airport Passport
**PLANNED** · Med · L · P1 · Depends: TV-1041 · Lanes: backend-airports/knowledge, shared-domain/airport-knowledge, compose-ui/airport-passport/knowledge, compose-ui/flight-detail/briefing, file/travel-data-api
- **Run:** ui · Needs: vision, render · Why: reuse existing backend, shared, offline, flight-detail and Passport paths under the pinned Airport Briefing standard with required phone/wide visual evidence.
- **Contract:** [Airport Briefing standard](../product/TRAVEL_INTELLIGENCE.md#airport-briefing-standard-detailed-records-research--ui-contract) and [TV-1040 API](../product/TRAVEL_INTELLIGENCE.md#storage-and-api-contract-tv-1040).
- **Spec:** No web research or visual invention is required. Implement the production integration in one vertical slice with three reviewable commits:
  1. Package validated records from `docs/research/airport-knowledge/v1/<shard>/` and extend the existing read path compatibly (preserving old clients and v1 `facts`). Add shared deterministic eligibility, freshness (30/90/180-day windows), sorting and transport comparisons. Reuse the 15 TV-1041 pilot cases (`HKG`, `LHR`, `SIN`, `DXB`, `ATL`).
  2. Reuse TV-1079 language negotiation and the existing offline sync, storage and invalidation mechanisms. Inspect `AirportCatalogSync` and the airport snapshot architecture referenced in TV-1097 before choosing the existing extension point. Keep full details out of global airport lists. Avoid a second synchronization engine.
  3. Render the same data in Flight Details Briefing and Airport Passport slot 5 (`AirportKnowledgeSection.kt`). Verify existing `lounges` and `rail` checkpoints plus compact phone (390–412 dp, 360 dp), desktop split view, 200% text, reduced motion, and offline restart. Keep unrelated features unchanged.
- **Accept:** Deterministic clock/boundary tests pass (midnight, DST, weekday shift, cancelled service, wrong zone, expired fare, terminal switch, unknown gate, post-closing arrival, two levels at same gate); offline restart, locale switch during fetch, stale response guard and migration compatibility pass; registered phone and wide screenshots pass independent visual review.
- **Verify:** `scripts/check.sh backend '*AirportKnowledge*'`; `scripts/check.sh composeApp '*Airport*'`; `scripts/check.sh shared '*Airport*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; `Screenshots: airport-card-phone, airport-card-wide`.

### TV-1270 - Bind Le Morne Brabant to UNESCO 1259 as one canonical place
**PLANNED** · Med · M · P2 · Depends: TV-1123 · Lanes: backend-places/seal-catalogue, file/rating-manifest-identity, file/canonical-migrations
- **Run:** code · Why: apply the approved UNESCO 1259 survivor and existing migration plan with evidence, achievement and art checks.
- **Owner decision (2026-12-26):** UNESCO identity survives. Le Morne Brabant is represented by UNESCO property 1259 (Le Morne Cultural Landscape); the research key `candidate:le-morne-brabant` and the achievement `mauritius/le-morne-brabant` resolve to that one canonical place. Do not create a second entity.
- **Contract:** [Canonical migration plan](../research/top-1000/canonical-migration-plan.md) (execution contract, read-only preflight, pre-release direction) and the seven completed `canonical-migrations.tsv` rows.
- **Spec:** Inventory the actual `UNESCO_WHC` owner, deterministic curated UUID, achievement parent (`mauritius/le-morne-brabant`, successor `le-morne-brabant-v2`) and all visit, collection, confirmation and Want references on a representative upgraded database using `canonical_migration_preflight.py`. Add the reviewed binding to the migration roster and the research data (`candidates.tsv`, `shortlist.tsv`, `ratings/manifest.tsv` and `ratings/attractions-23.tsv`, `duplicate-decisions.tsv` with refreshed fingerprints, `coordinate-mappings.tsv`, backend `candidate-preview.tsv`), keeping one active place. Keep the achievement's UUID, texts in all seven locales and any user evidence; reconcile `unesco-1259` art ownership and reservations with the existing assignments. Record the frozen-manifest key change as a documented exception, since `manifest.tsv` never reshuffles otherwise.
- **Accept:** Exactly one active place resolves from UNESCO 1259, the research key and the achievement. No evidence, UUID or art reservation is lost. Fresh and upgraded PostgreSQL/PostGIS installs and repeated imports pass. A preflight with referenced evidence fails closed. `validate_ratings.py` and the duplicate audits stay green.
- **Verify:** Preflight output attached (counts only); `scripts/check.sh backend '*Canonical*'`; `python3 -m unittest discover -s docs/research/top-1000 -p 'test_*.py'`.

### TV-1289 - Interactive 3D Personal Hangar for collected aircraft fleet
**PLANNED** · High · XL · P2 · Depends: TV-1191 · Lanes: shared-domain/aircraft-hangar, compose-ui/aviation-hangar, compose-ui/aircraft-passport
- **Run:** design · Needs: vision, render · Why: deliver an interactive 3D inspection view of the user's collected aircraft fleet under the shared Compose/Skia 3D surface contract without adding a second graphics engine.
- **Contract:** [DESIGN_SYSTEM Interactive 3D surfaces](../architecture/DESIGN_SYSTEM.md#interactive-3d-surfaces--shared-rendering-contract), [PRODUCT_PRINCIPLES §5](../architecture/PRODUCT_PRINCIPLES.md#5-premium-coherent-ui-mandatory), and the canonical 2D Aircraft Passport (`composeApp/src/commonMain/kotlin/io/tripventory/compose/aviation/AircraftPassportScreen.kt`) and `GlobeAircraftShape` procedural mesh proportions (`composeApp/src/commonMain/kotlin/io/tripventory/compose/globe/GlobeAircraftShape.kt`).
- **Spec:**
  1. **Architecture & reuse:** Evolve `GlobeAircraftShape` / `GlobeAircraftMesh` (adding missing iconic families such as A340, Concorde/delta, Embraer E-Jet, and double-deck/hump detail refinement) and reuse the shared `rememberMotionAppLifecycle()` / `MotionForegroundState` lifecycle, `platformPrefersReducedMotion()` probe, dark palette (`#101522` / `#202A3C`), and `RarityTier.accent()` rim lighting. Do **not** introduce a second generic 3D engine, separate currency, loot box, or fake livery database; every aircraft shown in the hangar represents confirmed personal flight history from `AircraftCollectionBuilder`.
  2. **Interaction & accessibility:** Optional hangar view toggle inside Flights → Collection → Aircraft and Aircraft Passport hero slot, keeping the crisp 2D blueprint plate as the resting/default fallback on constrained or reduced-motion devices. Support pointer drag orbit, pinch/wheel zoom, keyboard arrows/`+`/`−`/`Home` reset (never capturing browser `Ctrl`/`Cmd`/`Alt` shortcuts), click-to-focus, and smooth return to 2D while preserving parent scroll ownership on inline cards.
  3. **Hangar staging:** Scale aircraft accurately relative to each other (`GlobeAircraftShape.relativeSize` or explicit true-scale toggle) inside a quiet dark architectural hangar bay with subtle blueprint floor markings, soft directional lighting, and tap-to-inspect jumping straight into the canonical `AppRoute.AircraftPassport(icao)`. Support filtering by family, rarity, or album while keeping retired legacy icons distinctly staged.
  4. **Lifecycle, invalidation & budgets:** Cancel inertia/animations immediately on background/detach; zero idle frame clocks at rest; read transient camera pose only in the drawing layer without recomposing sibling cards. Cache mesh geometry by shape key and release surface-owned resources cleanly. Report warmed `p50/p95/p99` frame times, sample counts, viewport, rendering path, and baseline comparison (target gesture `p95 ≤ 16.7 ms` at 60 Hz / `≤ 33.3 ms` degraded; zero neighboring recompositions during camera-only motion).
- **Accept:** Seamless fallback to 2D Aircraft Passport and Collection; keyboard/touch/reduced-motion parity; lifecycle pause/resume & detach safety tests; idle zero-recomposition proof; true-to-evidence fleet filtering (no unflown aircraft falsely lit as collected); multi-platform Compose compilation (Android, iOS, Wasm, JVM); measured performance report; and independent phone/wide visual & interaction review.
- **Verify:** `scripts/check.sh shared '*Aircraft*|*Aviation*'`; `scripts/check.sh composeApp '*Hangar*|*Aviation*|*GlobeAircraft*'`; `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh`; measured frame-timing report across phone (390×844) and desktop (1280×800).

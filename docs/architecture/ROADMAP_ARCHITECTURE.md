# Tripventory v2.0 — First-Principles Architecture & Roadmap Blueprint

> Deep architectural reference for humans and cross-cutting design reviews. Routine single-ticket agent runs should **not** read this file—use `AGENTS.md` (auto-loaded), `docs/agent/CONTEXT_DIGEST.md`, and `scripts/backlog-item.sh --next <low|med|high>`.

## 1. Five Reinforcing Product Systems

```mermaid
flowchart TD
    S1["1. Cold-Start Ingestion & Logbook (CSV, ICS, GPX+Dwell, DATE_ONLY Flights, Trips, 1-Tap Check-Ins)"]
    S2["2. O(U) Epistemic Travel Intelligence (Tiers A-E: Facts -> Read-Time Derived -> Inbox -> Overrides)"]
    S3["3. Curated World Catalogue & Dynamic Sets (~25k Destinations on 5-Type GeoEntity + place_detail)"]
    S4["4. Airport Collector 2.0 & Fleet Heritage (150km Hub Cap, +1 Extremity, Vaulted Icons, AircraftRarity)"]
    S5["5. Universal 6-Tier Rarity Progression & Wrapped (Trophies, Canonical TP, Vault, 9:16 Cards)"]

    S1 --> S2
    S3 --> S2
    S4 --> S2
    S2 --> S3
    S2 --> S4
    S3 --> S5
    S4 --> S5
    S5 -->|"Motivates next exploration & import"| S1
```

### The 7-Stage "Magical Reveal" First-Session Journey
1. **Drop-In Import:** User uploads 10–20 years of flights (*myFlightradar24, OpenFlights, Flighty, App in the Air*, or Calendar `.ics`) or GPX tracks. Dated historical IATA codes (`TXL`, `HKG` Kai Tak, `IST` Atatürk) resolve by flight date (`TV-223`).
2. **Deterministic Processing:** Confirmed past segments evaluate layovers in UTC (or `RV-02` same-day `DATE_ONLY` transit rules), separating `FLOWN_TRANSIT` connections from `FLOWN_GATEWAY` stays.
3. **Interactive World Reveal (`TV-255`):** World Atlas lights up with collected countries, transparently noting how many short transit hubs were excluded from country totals.
4. **Automatic Set Population:** Airport Sets (*Mega-Hubs, Polar, Extreme Approaches, Vaulted Icons*), Aircraft Fleet (`AircraftRarity`), and geographic spatial sets populate immediately.
5. **Retroactive Trophy Cascade (`TV-240..242`):** 6-tier Rarity Trophies and canonical `TP` unlock retroactively, populating the **Multi-Domain Rarity Vault**.
6. **Calm Tier C Discovery Inbox (`TV-256`):** Surfaces only high-leverage questions: `UNCONFIRMED` rows, `6h–12h` borderline layovers, open-jaw overland gaps, and `Rare..Mythic`/UNESCO wonders within `80 km` of multi-day stays.
7. **Exploration & Sharing (`TV-244, TV-270`):** User scrubs the cumulative Year/Era slider, explores `#/explore`, and exports privacy-redacted **9:16 Rarity Collector Cards**.

---

## 2. Canonical Catalogue Ontology vs. Dynamic Sets

Keep `geo_entity.entity_type` strictly at `('TERRITORIAL_UNIT', 'CITY', 'ATTRACTION', 'AIRPORT', 'TRANSPORT_HUB')` so all composite SQL foreign keys remain valid.

| Layer | Representation | Scale & Rule |
| :--- | :--- | :--- |
| **Territorial Units** | `TERRITORIAL_UNIT` + `territorial_unit_detail` | ~275 sovereigns, constituents (`England..NI`, `BQ/GG/SH/SJ`), dependencies, de facto units, Antarctica. Zero `ADMIN_REGION` rows (`FP-04`). |
| **Settlements & Capitals** | `CITY` + `city_detail` | ~235k GeoNames `cities500` backbone used only for optional trip-stop pick/search and internal propagation + ~195 national Capitals + a curated World Top Cities 250 list as the **only** city-level collectible/progress surfaces (`OD-11`); no stats, sets or rarity for other cities. |
| **Airports & Iconic Hubs** | `AIRPORT` (`airport_detail`), `TRANSPORT_HUB` | ~9,500 IATA/commercial airports (active + historic `CLOSED`) + ~300 iconic rail terminals, expedition ports, and passes. |
| **Landmarks & Nature** | `ATTRACTION` + `place_detail.category_code` | ~12,000–20,000 curated destinations subtyped as `CULTURAL_LANDMARK`, `NATIONAL_PARK`, `ISLAND`, `MOUNTAIN_PEAK`, `VOLCANO`, `WATERFALL`, `CAVE`, `GLACIER`, `DESERT`, `CANYON`, `CAPE`. Multi-point serial components live in `geo_entity_geometry` (`COMPONENT_POINT`)—never synthetic sub-attractions. |
| **Designations & Quests** | Unified `WorldSet` / `Collection` (`TV-213`) | *UNESCO World Heritage (~1,200)*, *World Capitals*, *World Icons 250*, *Legendary Approaches*, *Polar Circle (`>66.56°N`)*, and personal collections reference canonical `GeoEntity` IDs without entity duplication. |

---

## 3. Scalable `O(U)` Footprint & Attribution Matrix

Never load millions of `geo_entity` rows into memory. Query only the user's `U` touched `geo_entity_id`s (`U <= ~2,000`) + 1–2 hop ancestors in indexed SQL, then evaluate pure `:shared` `FootprintPolicy`:

| Target Type | Deterministic Qualification (Active `activity` Rows Only) | Never Qualifies From |
| :--- | :--- | :--- |
| **`AIRPORT`** | `COMPLETED`/`DIVERTED` flight origin (`flownTakeoffs`) or actual landing (`qualifyingStayLandings` vs. `transitLandings`) -> `FLOWN_GATEWAY` or `FLOWN_TRANSIT`; direct airport `VisitEpisode` -> `GROUND_VISITED`. | City/country visits, `PLANNED`/`UNCONFIRMED`/`CANCELLED` flights, overflights. |
| **`ATTRACTION` / `TRANSPORT_HUB`** | Direct `VisitEpisode` or non-transit `COMPLETED` trip stop (`is_transit = FALSE`). Qualified `GPS_AUTOMATIC` direct evidence (OD-37) applies to curated/UNESCO `ATTRACTION` only; this automatic-visit policy never creates `TRANSPORT_HUB` or airport visits. | Parent city/country visits; unqualified GPS proximity or imported GPX without confirmation. |
| **`CITY`** | Direct `CITY` `VisitEpisode`, non-transit `COMPLETED` trip stop, or **read-time propagation (`RV-01`)** from a qualified `ATTRACTION` linked via **`WITHIN_CITY_BOUNDARY`**. | Airport arrival (`Invariant #7`); sights outside municipal boundaries; transit stops; GPS tracks alone. |
| **`TERRITORIAL_UNIT`** | `qualifyingStayLandings` (`stay >= transitThresholdMinutes` or `COUNT` override; `DATE_ONLY` same-day onward same-airport departure defaults to `TRANSIT` per `RV-02`), recursive read-time propagation from qualified `CITY`/`ATTRACTION` (filtered by `visit_episode_country_scope` on transboundary sights; respecting Western Sahara, `V23` Integral Overseas, and Category Replacements), or opt-in manual mark. | Take-off airport alone (`TV-100`); short transit landings; transit trip stops; unconfirmed GPS tracks. |

---

## 4. Epic Dependency Graph (`E0`–`E7`)

```mermaid
flowchart LR
    subgraph E0["E0: Foundation (DONE)"]
        T201["TV-201..206 Shipped"]
        T207["TV-207 RarityFilterBar & Emblems"]
    end

    subgraph E1["E1: O(U) Footprint Spine"]
        T210["TV-210 FootprintPolicy"]
        T211["TV-211 O(U) Repo & Read-Time Prop"]
        T212["TV-212 Multi-Source Yearly Stats"]
        T213["TV-213 Universal Collections & Sets"]
        T214["TV-214 Visit Edit & 30d Trash"]
        T215["TV-215 First-Time (★)"]
    end

    subgraph E2["E2: Airport Collector 2.0"]
        T220["TV-220 Facets & Vault (DONE)"]
        T221["TV-221 AirportRarity v2 & TVAP3"]
        T222["TV-222 Graduated Airport UI"]
        T223["TV-223 Dated IATA Cutovers"]
        T224["TV-224 AircraftRarity Catalogue"]
        T225["TV-225 Fleet, Sets & Connection Risk"]
    end

    subgraph E3["E3: Global Explorer"]
        T230["TV-230 place_detail & PlaceRarity"]
        T231["TV-231 Capitals & Cities"]
        T232["TV-232 Scripted UNESCO 1200"]
        T233["TV-233 Nature & Icons 250"]
        T234["TV-234 #/explore & Omni-Search"]
        T235["TV-235 Entity Card & 1-Tap Check-In"]
        T236["TV-236 Map Pins & Quick Capture"]
    end

    subgraph E4["E4: Trophies, Vault & Logbook"]
        T240["TV-240 6-Tier Trophy Evaluator"]
        T241["TV-241 Achievements API"]
        T242["TV-242 #/achievements & Vault"]
        T243["TV-243 Personal Records"]
        T244["TV-244 Life Logbook"]
    end

    subgraph E5_E7["E5-E7: Ingestion, Offline, AI & Wrapped"]
        T250["TV-250..251 DATE_ONLY Flights"]
        T252["TV-252..253 Multi-CSV & .ics"]
        T254["TV-254 GPX & Dwell Stops"]
        T255["TV-255..256 World Reveal & Inbox"]
        T260["TV-260..264 Chunked Offline & AI"]
        T270["TV-270..275 Wrapped, Privacy & GCP"]
    end

    T201 --> T207 --> T234
    T201 --> T210 --> T211
    T211 --> T212 --> T215
    T211 --> T213 --> T230
    T211 --> T214 --> T235
    T220 --> T221 --> T222 --> T255
    T220 --> T223 --> T252
    T224 --> T225 --> T234
    T230 --> T231 --> T234 --> T235 --> T236
    T230 --> T232 --> T256
    T230 --> T233
    T221 --> T240 --> T241 --> T242 --> T270
    T224 --> T240
    T230 --> T240
    T221 --> T243 --> T270
    T212 --> T244
    T211 --> T250 --> T252 --> T253
    T211 --> T254
    T252 --> T255
    T242 --> T255
    T210 --> T260
```

## 5. Next Horizon implementation contracts

The sections below specify extensions. The owning ticket introduces each interface. Existing clients keep their v1 representations. The [decision register](OWNER_DECISIONS.md) and [attraction confirmation rules](ATTRACTION_ACHIEVEMENTS.md) govern domain policy.

### Pinned interfaces

Consumers must reuse these and must not add parallel versions. Single-consumer routes and DTO fields are the owning ticket's choice, under the touched controller's existing prefix; record them in its status file.

| Interface (owner) | Contract |
|---|---|
| Landing classifier (TV-371) | One pure shared function used by the footprint, country reader/count, scenarios and offline. COUNT/TRANSIT override first. Timed landing at X: onward = the user's chronologically next departure (any airport; order local date, UTC instant, ID) leaving at or after arrival; elsewhere or none → STAY; at X → stay minutes vs `transitThresholdMinutes`. If the landing or that onward has no instant (RV-02): any departure from X on the arrival's local date → TRANSIT, else STAY. Onward candidates: non-deleted flights with `flight_status` COMPLETED, DIVERTED or PLANNED (today's reader set); UNCONFIRMED and CANCELLED excluded. |
| Footprint facts (TV-325) | Eligible segment = `flight_status` COMPLETED or DIVERTED, activity not deleted; endpoint = `COALESCE(actual_destination_airport_id, destination_airport_id)`; keyed (segment ID, role DEPARTURE/ARRIVAL). PLANNED flights enter only as onward context and yield no airport, country or evidence. Stops count only when `road_trip_entry.status = 'COMPLETED'` and the stop is not transit. |
| Set editions (TV-327) | Authoritative membership = active `collection_member` rows of `SYSTEM_SET` collections. Edition token = `collection.row_version`; the sync writers (`JdbcSightCatalogRepository`, `UnescoWorldSetSync`) increment it in the same transaction only when an active member is added, removed or reactivated. Reverse partial index `(geo_entity_id, collection_id) WHERE removed_at IS NULL`. States: `AVAILABLE`, `EMPTY` (0 active members), `UNAVAILABLE` (unknown, or another user's private collection). No alias table exists: identity is the canonical `geo_entity_id`. Catalogue-defined capitals/top cities/microstates and country lenses keep their own reads; `sight_catalog_entry` stays the entity-chip read model. |
| Set reads (TV-327) | Internal `CollectionProgressReader.progress(collectedIds, collectionIds?)` (null = touched SYSTEM_SETs) → per set {collectionId, systemCode, editionToken, total, collected, state}, one grouped SQL. HTTP: `POST /api/v1/collections/progress` {collectionIds ≤ 100, optional}; `GET /api/v1/collections/{id}/members?filter=COLLECTED\|MISSING\|ALL&cursor&limit` is paged only when `filter` is present, ordered (canonical name, geo_entity_id), cursor bound to filter + edition token. |
| Achievement inputs (TV-330) | `AchievementInputs(countryIds, airportIds, aircraftTypeIds, placeIds)`; existing `resolve(userId)` becomes `resolve(load(userId))`. Where the TV-255 reveal and the cabinet differ, the cabinet wins: raw entity IDs, `CountryRarity.of(annualVisitors)`, vaulted airports without entity TP (OD-06), airports = eligible flown endpoints. |
| Confirmed change (TV-392 DTO/diff; TV-331 capture) | `ConfirmedChangeCapture` runs inside the writer's transaction after `lockUserTimeline`. It loads facts F once, evaluates F and F + T (T = only this operation's newly eligible facts) under one catalogue/rules/lens and diffs by canonical ID. Result `ConfirmedChangeDto {accepted, skipped, duplicate, pending, discoveries ≤ 100, totalDiscoveries, attribution: AVAILABLE\|UNAVAILABLE}`; `DiscoveryDto {key, kind: FIRST_ITEM\|NEW_ENTITY\|SET_COMPLETED\|TROPHY_TIER, refId, tier?}`, key = `kind:refId[:tier]`. Opt-in via `?view=result` on the existing mutation. TV-339, TV-356 and TV-370 reuse it. |
| Import rows (TV-326) | Existing CSV/ICS preview/review/reset-review/commit accept `?view=compact` (batch status, schema, passenger gate, counts by row state, no rows or originals). `GET /api/v1/imports/flights/{csv\|ics}/{batchId}/rows?state&cursor&limit` pages by row number. Committed rows expose `activityId`, `flightStatus` and `rowVersion`. |
| Scenario (TV-337) | One function over in-memory facts read once in a read-only `REPEATABLE READ` transaction: evaluate F and F with a list of selected plan IDs flown (TV-369 passes up to eight). Trip-removal (TV-367) filters stop facts and calls the same `FootprintPolicy.evaluate`. |
| Journey facts (TV-390; TV-363 consumes) | `JourneyFactsLoader.load(userId)` → `JourneyFacts(flights, presence, roadTrips)`, one bounded O(U) read. Flight = segment ID, actual endpoints (TV-371) with ident, IATA, code-at-date and today's holder, lat/lon, elevation, traits, annual passengers, `closed_on`; local dates, IANA zones and UTC offsets; actual UTC instants or null; aircraft ICAO, manufacturer, propulsion, produced, classic or null. Presence = entity ID, type, counted country ID, lat/lon, elevation (observed for visits), local date or null, source kind (LANDING, VISIT, STOP). Curiosities, Traits, Marginalia and the Mappa Mundi read only this. |
| Curiosity evaluator (TV-363) | `CuriosityEvaluator.evaluate(facts, manifest)` → unlocked ids with evidence; one implementation per manifest `kind`; the same call over F + one planned flight powers the Briefing (TV-388). New Curiosities are manifest rows. |
| Marginalia (TV-383) | `MarginaliaEngine.facts(facts, catalogueValues)` → ordered `MarginFact(id, values, evidence)`; consumers TV-374/385/388/389 never recompute a fact. |
| Profile first name (TV-378) | `UserProfileService.firstName(userId)`; only booking matching (TV-354) reads it. |
| Reduced motion (TV-333) | `rememberReducedMotion()` expect/actual (web `prefers-reduced-motion`, Android animator scale 0, iOS Reduce Motion); unknown → reduced. |
| Hot files | `App.kt` (49 KB) is over the 48 KB limit and `RoadTripPanel.kt`, `FlightCsvImportService.kt` and `CsvFlightImportCard.kt` are close to it. Put new code in new files; a ticket that must change `App.kt` first moves the touched block out so the file shrinks. |

#### Cross-reader consistency (binding)

Apply [Product Principles §4](PRODUCT_PRINCIPLES.md#4-cross-feature-consistency-and-regression-prevention-mandatory) to every consumer, including entity cards, Memory Hunt, search, Explore, missing-member prompts, imports and rewards. Current presence comes from `UserFootprintService.visitedEntityIds` over `FootprintPolicy`, once per request; historical and hypothetical measures use their pinned projections. Candidate membership is active `collection_member` in a `SYSTEM_SET`; editorial rank/category/art joins are supplementary. Use one canonical ID, preserve multiple independent category/designation/set facets, and test that different readers return consistent results for the same account, evidence, scope and edition. API eligibility and UI visibility must agree, including lifecycle and OD-11. One confirmation is one atomic writer operation under the existing lock, including dates and country sides; do not compose required writes on the client. Retry semantics and local/global invalidation are part of the contract.

### Actual evidence

| Owner on main | Gap and smallest extension | Consumers |
|---|---|---|
| `JdbcUserFootprintRepository.loadFacts/loadNodes`, `UserFootprintService`, shared `FootprintPolicy.evaluate` | Flight SQL currently filters activity status and uses the scheduled destination. Split eligible endpoints from onward-only context once. Carry actual airport IDs, segment ID/role, precision, overrides and landing classification. Filter stops through completed parent trips. Keep visits' confirmed sides. | Atlas, Sets, Almost World, scenario, receipts |
| `JdbcCountryFlightLandings`, `CountryOnwardFlights`, `CountryCatalogService` | Two classifiers exist (shared `FootprintPolicy.classifyAmong` looks only at same-airport departures; the reader's `CountryOnwardFlights` takes the next departure anywhere) and disagree on intervening departures and RV-02. The count's `FLIGHT_STAY_SQL` only unnests the reader's result. Replace both with the pinned classifier (TV-371). | Country reasons and count, footprint, preview |
| `FootprintResult` / `Because(kind,sourceId,path,occurredOn)`, `describeSources`, country reason lines | Carry a typed source reference (flight, trip/stop, visit, attraction confirmation), authority, supported precision/interval and path into bounded private details. Airport endpoint evidence keys are (segment ID, role). Choose a sufficient chain deterministically by source kind then stable ID. Group shared sources. Offer other sources on demand. A source kind identifies the originating record even when the last edge has kind PROPAGATED; resolve source IDs from the original typed facts. | Why It Counts, set detail, records, reveal |
| `collection` / active `collection_member`, `CollectionService`, sight and UNESCO catalogue sync | Reviewed edition rows own system membership. Sight editorial metadata stays with its loader. Use one supplied actual member-ID set per request, intersect in JDBC for exact counts, touched memberships, page of missing IDs. Keep private user collections owner-scoped. | Explore, cabinet, reveal, forecast, seals |
| `CompositeAchievementMembership.resolve`, `AchievementEvaluator`, `TpScoreCalculator` | Reuse the resolved families, canonical IDs and tier inputs for comparison as well as the cabinet. Replace reveal-local family/TP builders and whole airport snapshot filtering with bulk reads by touched ID. TV-292 resolved Icons and the Nature union only beyond the country/flight sources. Unsupported families stay unavailable. | Cabinet, scoped reward, optional approved preview tiers |

Feed landed `COMPLETED` and qualified `DIVERTED` segments, respecting actual destination and documented fallback/unknown semantics of the consuming measure. A diversion with no supported actual landing cannot substantiate a named *actual diversion* discovery. Use flight detail for clarification. One qualifying side per selected territorial ID (up to eight), official municipal boundaries only. Keep the existing manual-country setting and origins of credit. TV-238 confirmation supplies parent **place** credit, independent of observation geography. Removing it preserves a separate visit. A catalogue pin, GPX proximity or ordinary visit supplies no feat or physical altitude. Source data, including explicit user corrections, always wins over a cached projection.

### Sets and lenses

The personal country shelf filters the visited catalogue through category inclusion and replacements. Canonical UN/ISO/Extended Atlas calculations use their fixed unit mapping independently of UI toggles. Map evidence to member IDs before intersecting. Keep unmapped units unknown. Dedupe on canonical ID, including across sets, city lists and serial components. No airport-to-city credit. Restrict visible city progress to OD-11. A personal list may still contain any individually chosen entity.

For edition `M` and eligible actual IDs `A`, display total `|M|`, collected `|M ∩ A|`, missing `M − A`. Use active members, each canonical ID once, the same edition token throughout. EMPTY, UNAVAILABLE and zero collected are distinct. A seal requires a nonempty complete edition. Include a vaulted member in a specifically historical edition only. Generic active-completion lists exclude retired/unavailable targets. Do not silently drop members from an approved fixed edition. Withhold completion if the edition cannot resolve. Compare sets by IDs even when counts tie. Start set candidates at touched members through a reverse index on active (geo_entity_id, collection_id); use the existing collection-first unique pair for pages/totals. Group candidates and join denominators once. Scope inverse browsing to one requested edition/domain. No per-set footprint calls, all-set arrays or server-side catalogue graph traversal.

Entity TP and trophy bonuses come only from the shipped weights and resolved manifest. Deduplicate entity identity, replacement parent and award (family ID, tier). Confirmed subplace identity is (parent ID, immutable slug). Country seals (TV-349) and Curiosities (TV-363/380/381) pay the OD-05 trophy bonus of their approved tier once per award key; Lost Gateway is only a name on the vaulted first tier. A completion graphic, the First Stamp reveal itself, a Mappa Mundi drawing, a Marginalia fact, a Trait, a profile, a Briefing or a forecast adds zero TP. Equal labels or equal k/N never alias.

### Commit and reveal

CSV and ICS share `csv_import_batch/row` and `FlightCsvImportService.commit`. Reviewed historical DATE_ONLY rows can commit completed. Timed rows commit UNCONFIRMED. The ICS passenger step is additional to status review. A committed row, staged proposal, expected itinerary or successful file parse alone cannot unlock anything. Preserve individual row decisions, original source, existing commit/retry and partial-commit semantics. Route later status confirmation through the versioned flight correction service under the per-user timeline lock. Never silently change what a legacy commit means.

At commit only DATE_ONLY rows become eligible; timed rows stay UNCONFIRMED until confirmed (TV-356/357 or flight correction), so a timed-only file yields zero discoveries until the user affirms the past file times with one tick (TV-356/357, owner decision). TV-255's later GET rebuilds “before” by subtracting all batch IDs from current history and includes noncancelled committed rows. It cannot certify what a particular confirmation changed. The foreground result uses the confirmed-change capture above on the **actual accepted subset**, including untouched alternate sources and reclassified adjacent landings. ICS commit must take `lockUserTimeline` before `confirmPassenger` locks the batch row. Writers outside the lock (visits, stops, confirmations) are on neither side of F, so nothing is misattributed and no serializable retry is needed. Batch state already makes commit idempotent: a retry that transitions nothing returns zero discoveries. Never log or hash raw inputs, never guess a delta. No persisted awards, baseline ledger or client-side subtraction of independently loaded totals.

Only the initiating foreground response can trigger one display. Retries with no new transition, lost response, GET/reopen, restore, correction, edition change, reconnect and background sync return quiet current state. Keep a bounded session selection of exact reward IDs plus total for drill-down, revalidate eligibility on entry. If the selection exceeds the supported review bound, page by deterministic keys inside the operation result or fall back to current cabinet without promising an exact historical replay. Ordinary cabinet remains usable after session loss. First Stamp is the first verified transition from no eligible items; once TV-363 ships it also unlocks the FIRST_STAMP secret trophy in the same single display.

### Forecast boundary

`FlightCountryImpactService.preview` currently validates a proposed manual add through create-and-rollback. Keep that caller compatible. For a saved plan, evaluate one private, read-only scenario on request. Load own selected plan, actual facts, relevant onward context and nodes under one consistent snapshot. Evaluate actual once, then replace the selected plan's context-only occurrence with an ephemeral flown segment. Keep unselected plans context-only. Use recorded override where applicable, otherwise present distinct transit and qualifying-stay assumptions when onward/stay is unknown. Reclassify adjacent landings (including possible losses). Diff signed canonical IDs/states, support ground→flown upgrades, no-op and equal net count with different IDs. Project only supported domains. Exclude forecast TP/rank and unsupported city/landmark claims. No transactional fake inserts, staged proposals, stored predictions or grant API. Invalidate view on plan/status/override/lens/edition change. Actual confirmation uses the commit contract above. Comparing an old scenario to a later revision requires comparable facts and rules, otherwise discard it.

### Dates and historical availability

Use the event's recorded local calendar and date precision. Timed flights compare instants for overlap, DATE_ONLY uses a real day with null occupied times. Read `visit_episode.date_precision/starts_on/ends_on` and the stop's own known date from source. `Because.occurredOn` and logbook sort dates alone cannot distinguish Jan 1 from an entire year. Represent a known closed interval, exact-day flag and source of date, or unknown. A period includes an event only when its whole interval fits. Count a range spanning a boundary separately as indeterminate. Use a single defined anchor per event (flight departure local date for flight counts, landing local date for country entry); never use row insertion as travel time. A cumulative view ends on Dec 31 inclusive and has a separate undated layer. Show jointly earliest candidates for overlapping intervals, exact anniversaries only on their real local month/day (Feb 29 only in leap years). Durations require sufficient precision. Label counts as recorded history.

For archival cards compare the entire relevant experience interval with a cited commercial-service cutoff/era on its canonical ID. Pre-cutoff means end strictly before the first unavailable day; respect source precision. An interval crossing or touching an uncertain boundary stays unclassified. Dated IATA lineage identifies the airport of that era. Historical tag, point role, observed feat and current rarity are distinct. A changed catalogue may change today's interpretation, never the source event. No “then” rarity without a comparable version.

### API, presentation and cost

- New owner-scoped reads obtain identity from `CurrentUserProvider`. Inaccessible IDs follow existing not-found behavior. Add optional DTO fields with safe defaults or an opt-in paged representation alongside existing v1 shapes. Lists use stable keyset order, validated filter-bound cursors, limit 1–100 (default 30), fetch limit + 1 and localize only returned rows. Restart pages when inputs change. Never echo another user's IDs, raw imports, notes or precise private locations in summaries, logs or public DTOs.
- Compute on demand. Share one request's facts, touched ancestors, classifications and lookup maps across its consumers. Collapse duplicate presence work; keep independent evidence for explanation and deletion. Compare before/after using one fact load plus changed inputs. For large repeated histories use indexed user/activity/date and batch/row keys and aggregate repeated events in SQL when details are unnecessary. No query per row, set, year or tile. Use EXPLAIN (ANALYZE, BUFFERS) for new heavy reads. Keep `QueryBudgetPerformanceTest`'s existing p95 <50 ms gates for Overview, Footprint, Sets and Logbook on its 3,000 flights, 1,000 visits, 200k aliases workload. Measure comparable base vs changed reads on that seed, record p50/p95, SQL round trips and payload rows. For new operations enforce fixed query count w.r.t. row/set count, bounded output and no regression of existing gates; measure 100 and 5,000-row import cases separately. No inferred device/production latency promise.
- Prefer request-local reuse and one cancellable screen load per input. Store only supported account-namespaced offline reads with schema, lens, period, catalogue and rule identity. Reuse the existing snapshot ETag where applicable. When freshness cannot be established, label cached factual state or show unavailable. Outbox estimates stay pending. On commit/edit/override, side change, soft-delete, restore, edition or lens change invalidate affected results including adjacent transit, sets, receipts, era, archives and forecasts. Drop account state on logout/erasure. Avoid persistent memoization without a real revision for every input. Apply server responses only to the same current account, request and inputs.
- `AppRoutes`/existing hosts own navigation. Overview hosts the entry and personal highlights, Explore owns set/entity details, Flights owns imports and planned-flight previews, Trips/Logbook owns dated memories, Achievements owns cabinet/records/Wrapped. Use screen-scoped selection/scroll state and stable lazy keys. Derive and sort off the Compose UI thread, retain results across recomposition, cancel on exit. Reuse `WorldSetCard`, `CollectibleEmblems`, `RarityStyle`, existing reason lines and `WorldRevealModal`. Reuse the same evidence list for keyboard, touch and screen reader. All seven locale sections with plural/unknown states, 48dp targets, 200% text, dark-only UI, reduced motion and focus restoration. Follow OD-15. No new top-level route, platform-specific domain evaluator or analytics event.
- `WrappedDeckBuilder` → `CollectorCardCanvas` → existing platform PNG/share adapters owns static output. Map new templates from a private **allowlisted aggregate** input before building render lines. Preview the exact localized/redacted result; names strictly opt-in for those templates. TV-271 public links remain server-generated, revocable and restricted to their existing summary scopes. Neither a PNG nor a future private motion input widens these DTOs. Motion may later consume the same sanitized, versioned aggregates and stable award keys via TV-504/509/510 in the [Motion Engine contract](MOTION_ENGINE.md); every slice here works with static output alone.

### Living Atlas extension (OD-37)

See [Living Atlas](../product/EXPLORE_LIVING_ATLAS.md) and its [pinned contracts](EXPLORE_ARCHITECTURE.md). The curated catalogue (~1,600 places) is already synced to clients, so map filtering, clustering and counting are pure `:shared` functions over the place snapshot; the server adds only the user's bounded Been/Want evidence and intent state — no viewport or cluster endpoint. Want is private intent, never evidence. Automatic visits are detected on the device and create direct visit facts (`GPS_AUTOMATIC`) through the existing visit command with a coordinate-free receipt; read-time propagation, evidence, undo and scoring rules are unchanged. No map-camera movement, imported GPX or proximity alone creates a visit.

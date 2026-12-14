# Tripventory product and architecture principles

**Updated:** 2026-12-14 · **Canonical Vision:** [Product Vision](../product/PRODUCT_VISION.md) (Architect Vision v2.0)

## 1. Shared Epistemic & Domain Architecture

1. **Five Epistemic Tiers (`A–E`):**
   - **A (Primary Facts):** Validated user flights, trip stops, GPS tracks, and place check-ins (`activity` + subtype tables), including qualified direct automatic GPS visits under OD-37 (not proximity alone).
   - **B (Read-Time Derived Projections):** Pure deterministic projections over `(Tier A + Tier D + World Graph)`. Do not materialize derived city/country propagations as synthetic `visit_episode` rows (`RV-01`). Always expose clickable `because` provenance and recompute dynamically.
   - **C (Zero-Authority Hypotheses):** Confined to `import_staging_proposal` / Discovery Inbox. Zero effect on counts, maps, locks, or `TP` until confirmed by the user.
   - **D (User Confirmed / Overridden):** Confirmed imports, `COUNT / TRANSIT` landing overrides, confirmed GPX dwell stops, transboundary country selections, and manual edits (taking precedence over imports while retaining audit history).
   - **E (Explicitly Unknown):** Missing flight numbers, `DATE_ONLY` flight times (`occupied_* = NULL`), or unmeasured metrics. Never fabricate `12:00` timestamps, `"XX000"` codes, or guessed visitor figures.

2. **Million-Entity `O(U)` Scaling:**
   - Never load global `geo_entity` or `geo_entity_relationship` graphs into JVM/client memory. Resolve only the user's `U` distinct touched `geo_entity_id`s (`U <= ~2,000`) + 1–2 hop ancestors in indexed SQL, then evaluate pure `:shared` `FootprintPolicy` over that `O(U)` subgraph.
   - Keep `geo_entity.entity_type` fixed at `('TERRITORIAL_UNIT', 'CITY', 'ATTRACTION', 'AIRPORT', 'TRANSPORT_HUB')`; use `place_detail.category_code` for the primary attraction type, not an exhaustive taxonomy; additional evidenced categories, designations and memberships are independent (section 4).
   - Use `pg_trgm` GIN + `lower(name) text_pattern_ops` prefix-first two-stage queries for place/airport autocomplete across 10M+ GeoNames aliases.

3. **Universal 6-Tier Rarity & Canonical `TP`:**
   - Shared `RarityTier(entityTp, trophyBonusTp)`: `COMMON(10, 25)` · `UNCOMMON(25, 50)` · `RARE(60, 125)` · `EPIC(150, 300)` · `LEGENDARY(400, 750)` · `MYTHIC(1000, 2000)`.
   - **Countries:** Annual international leisure arrivals (`<10k` Mythic .. `>=3M` Common).
   - **Commercial Airports (`AirportRarity` v2):** Requires commercial service (`scheduled_service`, `>=1k` commercial pax/yr, or curated historic service; GA fields get `null`). Base passenger scale (`<10k..>=5M`), with active `<250k`-pax airports within `150 km` same-landmass of a `>=1M` hub capped at `RARE` unless holding a physical extremity trait (`runway < 1,000 m`, `elevation > 2,800 m`, beach/ice surface, or curated special approach → `+1` tier promotion, explained verbatim). Permanently `CLOSED` commercial icons carry `VAULTED` + historical tier.
   - **Aircraft (`AircraftRarity`):** Documented airframe production totals (`>=2,000` Common .. `<10` active/retired classic Mythic).
   - **Places & Cities (`PlaceRarity` / `CityRarity`):** City-level progress is limited to national capitals and the curated World Top Cities 250 (`OD-11`). Cited official visitor numbers where published, else Geographic Accessibility Tier `(country leisure rarity + hub distance + elevation/roadless island)` (`RV-03`).
   - **Anti-Inflation:** Standardized Achievements and `TP` use fixed baselines (*UN-193*, *ISO-249*, *Extended Atlas*), de-duplicating sovereign/constituent replacements (`GB` vs. `England/Scotland/Wales/NI`) and crediting entity `TP` once per canonical `GeoEntity`.

4. **Distance & Methodology Honesty:**
   - Air distance (`FlightDistanceCalculator`, Haversine `R = 6371.0088 km`, `COMPLETED` + actual-destination `DIVERTED` segments), GPS-recorded PostGIS track distance, and straight-line trip-stop distance are never mixed. Missing historical non-flight transport data is normal and never framed as zero travel. API errors never render as zero.

5. **Reversible Soft-Delete & Concurrency:**
   - Deleting any flight, trip, or visit marks `activity.status = 'SOFT_DELETED', deleted_at = now()` (30-day Trash + restore; never hard-delete child `road_trip_*` rows except on `DELETE /api/v1/account`). Every active query filters `a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'`.
   - Timed activities lock per user via `UserTimelineLock` and validate UTC intervals via `TimelineValidator`.

## 2. Platform, Storage & Codebase Discipline

- **Kotlin-First & Pinned Toolchain:** Kotlin + Gradle Kotlin DSL across `:shared`, `:composeApp` (Material 3 shared UI on Android, iOS, Web/Wasm), `:androidApp`, thin Swift `iosApp` host, `:backend` (Spring Boot + PostgreSQL/PostGIS), and `:e2eTest` (Kotlin Playwright). Never add npm/JS worker toolchains or change [libs.versions.toml](../../gradle/libs.versions.toml) without owner approval and KMP compatibility verification.
- **Offline Storage (Zero-npm):** Persist large local history and snapshots (`airports`, `places/sets`, `flights`, `trips`, `visits`) via pure-KMP checksummed chunked storage (`expect/actual` app files on Android/iOS + Kotlin/Wasm IndexedDB), keeping `Settings` strictly for small preferences. Partition causal outbox streams (`TIMELINE`, `TRIP_TRACK:<id>`, `ENTITY:<id>`, `PREFS`).
- **Static Data Storage ([STATIC_DATA_STORAGE.md](STATIC_DATA_STORAGE.md)) & File Guardrails:** Zero datasets/i18n/polygons in `.kt` or Flyway `V*__.sql`. Use `Utf8Properties.parseStrict` for `.properties` (all 7 locales updated atomically), `.tsv`/`.json` manifests (`< 512 KB`) in `backend/src/main/resources/catalogue/`, binary/vectors in `composeResources`, and reproducible scripts for large open datasets. Keep every product `.kt` file **`< 48 KB`** (`verifyStaticDataPolicy` warns at `52 KB`, fails at `64 KB`).
- **Token-Efficient Agent Execution:** Read [CONTEXT_DIGEST.md](../agent/CONTEXT_DIGEST.md) + `scripts/backlog-item.sh TV-2xx` only; 1 ticket = 1 atomic PR (`< 350` net LOC target); run focused `scripts/check.sh <module> [filter]`, `scripts/check-changed.sh`, and `TRIPVENTORY_E2E_INCLUDE_TAGS=smoke scripts/run-web-e2e.sh` (when UI changes); inspect CI failures strictly via `scripts/ci-failures.sh`.

## 3. UI Input Standards (MANDATORY, `OD-15`)

Applies to every screen on Android, iOS and Web/Wasm, present and future. A PR that adds a date input any other way is rejected.

1. **Date input = the step picker.** Dates are entered only through `explore/WhenPicker.kt` (tap-only tabs **Year → Month → Day → Until**; picking a value moves to the next step; tapping a chosen value clears it and what follows; future days disabled unless the field is explicitly forward-looking). Use the wrappers in `StepDateFields.kt`; do not hand-roll a new one:
   - `StepDateField` - one exact day (flight date, airport visit, observation date). `allowFuture = true` only for planned flights (reaches +3 years); `optional = false` hides the *clear* action.
   - `StepDateRangeField` - exact first day plus optional last day (road trips).
   - `StepWhenField` - flexible precision (year / month / day / range) where "some time in the past" (undated, Tier E, `UNKNOWN`) is the **default**, so a lazy user can confirm without picking anything. Resolve with `CheckInDates.resolve`.
   - The check-in sheet and the visit editor use `WhenPicker` directly with the same behaviour.
2. **Forbidden:** typed date text fields (`YYYY-MM-DD`, separate year/month/day boxes), Material `DatePicker` / `DatePickerDialog`, native date inputs, and any dialog or pop-up that hosts a date. Never invent a missing part of a date (`12:00`, 1 January for a year-only visit): the precision stays `YEAR` / `MONTH` / `UNKNOWN` (Tier E). Time-of-day and UTC-offset fields are separate, are not dates, and are unaffected.
3. **Inline, not pop-up (Compose Web safety).** Forms that re-render after saving (visit edit, check-in, date picking) open **in place**, not in a `Dialog`: a `Dialog` costs ~2 s to appear on Web and, when it closes while a button inside still has keyboard focus, Compose Web throws `IllegalArgumentException: layouts are not part of the same hierarchy`. Any handler that removes, hides or replaces the node that was just tapped must first call `LocalFocusManager.current.clearFocus(force = true)`; never re-create a subtree with `key(...)` in the same tick. Where a legacy `AlertDialog`/`Dialog` remains, its confirm and dismiss buttons clear focus first.
4. **Tests.** Web E2E drives dates with `Page.selectDate(tag, iso)` / `selectDay(tag, day)` in `WebE2ESupport` (locators by tag; zero typed dates); logic is covered in `CheckInPickerLogicTest` / `StepDateFieldsTest`.


## 4. Cross-feature consistency and regression prevention (MANDATORY)

Applies to all new or changed features, regardless of ticket size, platform, implementation agent or model tier. This section operationalizes the existing owner decisions; it does not change geography, scoring, privacy or collection policy. PR #217 / TV-353 is the motivating regression, not the scope of the rules.

### 4.1 Canonical identity; additive facets, not mutually exclusive labels

- One real collectible has one canonical entity ID, one Been state, one primary illustration and at most one entity TP award, irrespective of how many categories, designations, sets, countries or map components describe it. Never clone the entity to make a label or collection work.
- Separate **entity type** (fixed five types), **primary attraction kind** (`place_detail.category_code`, e.g. LANDMARK or WATERFALL), **additional verified category codes**, **designations** (e.g. UNESCO cultural/natural/mixed), **active set memberships** (e.g. World Icons 250) and **rarity**. These dimensions are additive, not alternatives. UNESCO status is not a replacement for a landmark, waterfall or historic-town category. Preserve every supported value, not just the first matching category or collection.
- Example: where the reviewed catalogue identifies the Colosseum as a landmark and a member of both UNESCO and World Icons, show all three applicable labels on its card, list, search result and hunt preview; it appears once in an unfiltered union. Where a UNESCO property is also a waterfall or national park, keep its physical kind and heritage designation. Examples are not an instruction to invent UNESCO IDs, conflate a component with a separately inscribed property or assert membership absent from the catalogue.
- Use authoritative data: primary kind from the place record; other kinds only from supported, reviewed metadata; UNESCO designation from canonical UNESCO reconciliation/metadata and relevant active membership; system sets from active `collection_member` joined to `collection_kind = 'SYSTEM_SET'`. `sight_catalog_entry` provides editorial rank, art and catalogue metadata, not sole proof of membership. Do not infer designations from names, art, category guesses or a stale removed membership. Private lists never leak into public facets.
- API/list/snapshot/search models must preserve applicable facets and stable IDs (backward-compatible additive fields and codec migration where needed). Reuse one mapping/label formatter, translate in all seven locales and dedupe by stable ID/code, not by translated text. Never silently flatten a rich result into a single category string. Distinguish compact designation badges from collection labels; a compact layout can summarize overflow with an accessible count and reveal all labels on demand, never discard them. Chips wrap on narrow screens. Show unknown as unknown; use the shared PlaceArt renderer and existing rarity calculation, no invented art, rarity or TP.
- Filters are explicit: OR within a multi-select facet, AND across independent facets unless an already approved query contract specifies otherwise. Counts use the distinct canonical-ID union; membership in two selected sets must not produce two pins, two rows, two Been awards or two entity TP awards. Each set's own progress is still independent.

### 4.2 Single authority for actual evidence, membership and derived state

- Before introducing a predicate, aggregation, reader or write path, locate its canonical owner and reuse it. "Visited", "Been", "collected", "missing", cascade previews, eligibility, rewards and counters are different views of the same qualifying evidence, not screen-local SQL or client guesses. Use `UserFootprintService.visitedEntityIds` / `FootprintPolicy` for current presence and the pinned projections for scoped/history/forecast semantics; use `CollectionProgressReader` and active SYSTEM_SET membership for sets. Load once per request and pass results down. Use the same rule for API eligibility and the UI affordance, including lifecycle and OD-11 city visibility.
- A bare `visit_episode` existence check is not a substitute for footprint: qualifying stay landings, completed non-transit trip stops, direct visits, applicable achievement confirmations and qualified automatic visits contribute according to their existing policies; cancelled/planned/unconfirmed/transit, airport-only city credit, legacy derived facts and soft-deleted evidence do not. Transboundary scope must honor explicit selected sides; never treat every catalogue country as visited. Removing one of multiple sources must not erase a surviving qualifying visit.
- Keep geographic membership and evidence distinct. The graph tells where a place belongs, not where the person has been. City geographic queries use official boundary relationships, not generic administrative containment; countries use the applicable canonical links. Use bounded indexed queries and the documented edition/ranking contract. Never introduce whole-catalogue graph loads to fix consistency.
- A read/preview/skip/search or staged suggestion never creates a visit, unlock, award or user fact. A missing/failed/unauthorized/stale read is not an empty or zero result. Account and entity scopes, lifecycle and query/edition parameters must remain consistent through pagination and cache keys.

### 4.3 One user action, one durable transaction

- One logical confirmation (e.g. place, actual date precision and all selected country sides) is one atomic server-side domain operation under the existing transaction and user lock. No client POST followed by a required PATCH to finish the same logical write. Validate all fields and permissions; invalid input or failure rolls back the entire operation, including scope and dependent writes. Reuse the canonical service and preserve its existing repeat-visit, trash and version semantics.
- Design idempotency before UI wiring: stable operation identity or an explicit first-only invariant enforced under lock; duplicate, double-tap, network response loss, retry, offline replay and simultaneous devices cannot create extra history, scope or awards. First-visit-only confirmation is not a replacement for the deliberate "mark another visit" operation. A retry must not silently overwrite an existing visit with different data; resolve incompatible edits with the existing conflict/version policy. Do not mark success on a partial response.
- Online and offline mutations use the same domain contract, validation and payload semantics; carry new fields through HTTP DTOs, sync/outbox, projection, archive/erasure and compatibility where relevant. No temporary client-only workaround that loses committed state on close, navigation or process death.

### 4.4 UI state and cross-screen invalidation

- Model loading, refreshing, pagination, submitting, error, empty, skipped and success separately. Disable incompatible actions while a write is in flight; prevent double submit synchronously. A failed operation has a visible, contextual retry that repeats the same operation/cursor, not a different action. Missing detail and failed detail must be distinguishable from success.
- Scope jobs/state by account, entity and query. Cancel obsolete requests or use generation/version checks so late responses cannot resurrect a removed/visited row, overwrite a newer selection, or leak a prior account's data. Key list rows by stable entity ID; preserve or deliberately reset form state when the target changes. Clear focus before removing a tapped node (section 3).
- On successful mutation, reconcile the originating row/list and refresh/invalidate every affected read model (entity card, cascade, sets, footprint/map, achievements/TP, history and offline cache when relevant). Use existing application refresh paths; don't invent a second truth or assume that a global refresh automatically updates local screen state. Failed writes never show saved or advance progress.
- Distinguish skip/dismiss (session-only unless a persistent intent is explicitly approved) from collected, empty and complete. Reopen/reload behavior must match the product contract. Never manufacture completion from skipped items or an API error.

### 4.5 Evidence-based merge gate

Every applicable PR must identify the canonical owners, affected read/write paths, invariants, and actual test results in its description. See [testing strategy](../testing/TEST_STRATEGY.md#cross-feature-regression-gate) and [PR template](../../.github/PULL_REQUEST_TEMPLATE.md). A green pipeline alone is insufficient if the changed behavior has no regression test. Add a test at the lowest meaningful layer and a real browser interaction test for changed end-to-end user journeys; explicitly mark unexecuted tests and blockers. Do not waive applicable tests or invent results. Existing defects outside scope need a tracked follow-up; do not broaden locked owner decisions by stealth.

# Tripventory product and architecture principles

**Updated:** 2026-12-09 · **Canonical Vision:** [Product Vision](../product/PRODUCT_VISION.md) (Architect Vision v2.0)

## 1. Shared Epistemic & Domain Architecture

1. **Five Epistemic Tiers (`A–E`):**
   - **A (Primary Facts):** Validated user flights, trip stops, GPS tracks, and place check-ins (`activity` + subtype tables), including qualified direct automatic GPS visits under OD-37 (not proximity alone).
   - **B (Read-Time Derived Projections):** Pure deterministic projections over `(Tier A + Tier D + World Graph)`. Do not materialize derived city/country propagations as synthetic `visit_episode` rows (`RV-01`). Always expose clickable `because` provenance and recompute dynamically.
   - **C (Zero-Authority Hypotheses):** Confined to `import_staging_proposal` / Discovery Inbox. Zero effect on counts, maps, locks, or `TP` until confirmed by the user.
   - **D (User Confirmed / Overridden):** Confirmed imports, `COUNT / TRANSIT` landing overrides, confirmed GPX dwell stops, transboundary country selections, and manual edits (taking precedence over imports while retaining audit history).
   - **E (Explicitly Unknown):** Missing flight numbers, `DATE_ONLY` flight times (`occupied_* = NULL`), or unmeasured metrics. Never fabricate `12:00` timestamps, `"XX000"` codes, or guessed visitor figures.

2. **Million-Entity `O(U)` Scaling:**
   - Never load global `geo_entity` or `geo_entity_relationship` graphs into JVM/client memory. Resolve only the user's `U` distinct touched `geo_entity_id`s (`U <= ~2,000`) + 1–2 hop ancestors in indexed SQL, then evaluate pure `:shared` `FootprintPolicy` over that `O(U)` subgraph.
   - Keep `geo_entity.entity_type` fixed at `('TERRITORIAL_UNIT', 'CITY', 'ATTRACTION', 'AIRPORT', 'TRANSPORT_HUB')`; model rich collectible taxonomy via `place_detail.category_code`.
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


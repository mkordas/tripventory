# Tripventory product and architecture principles

**Updated:** 2026-12-09 · **Canonical Vision:** [Product Vision](../product/PRODUCT_VISION.md) (Architect Vision v2.0)

## 1. Shared Epistemic & Domain Architecture

1. **Five Epistemic Tiers (`A–E`):**
   - **A (Primary Facts):** Validated user flights, trip stops, GPS tracks, and place check-ins (`activity` + subtype tables).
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

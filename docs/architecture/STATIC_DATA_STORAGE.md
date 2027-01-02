# Static Data Storage Policy

**Status:** Accepted architecture standard (2026-12-05)  
**Applies to:** `shared`, `composeApp` (Android, iOS, Web/Wasm, JVM), `backend` (Kotlin/Spring Boot + PostGIS) and future backlog items (TV-041, TV-044, TV-065, TV-082, TV-084, TV-085, TV-089, TV-095).

## Why this policy exists

Tripventory shares one Compose Multiplatform UI across Android, iOS and Web/Wasm while maintaining canonical `GeoEntity` identities in PostgreSQL/PostGIS and first-class offline support on mobile. Embedding large static datasets as Kotlin source literals causes four recurring problems:

1. **Web/Wasm startup and bundle bloat:** Every Kotlin literal is compiled into the `.wasm` binary and retained in heap memory even when unused (for example, loading 6 inactive UI languages or map polygons before a map is opened).
2. **JVM bytecode limits:** Large Kotlin array/map literals hit the 64 KB JVM method size limit and force artificial chunk-splitting workarounds.
3. **Poor diffability and maintenance:** Hardcoding multilingual tables, country classifications or polygon coordinates in Kotlin or numbered Flyway SQL migrations mixes code/DDL with reference data.
4. **Canonical identity drift:** Duplicating geographic reference tables on clients risks diverging from the canonical `GeoEntity` UUIDs in PostgreSQL.

## 5-Tier Storage Decision Matrix

Choose the lowest-complexity tier that fits the data shape and size:

| Tier | Data Shape & Examples | Storage Location & Format | Runtime & Offline Strategy |
| :--- | :--- | :--- | :--- |
| **1. Compiled Kotlin** | Small domain constants, enums, formulas (`FlightStatus`, transport modes, Earth radius in `FlightDistanceCalculator`, layover duration thresholds) | `shared/src/commonMain` (`.kt`) | Compiled into all targets (< 10 KB). Deterministic domain rules only. |
| **2. UTF-8 `.properties`** | Flat `1 key -> 1 value` maps: UI localization packs, simple code-to-label or ISO classification lookup tables | Client: `composeApp/src/commonMain/composeResources/files/i18n/<lang>.properties`<br>Backend: `backend/src/main/resources/catalogue/*.properties` | Parsed with `Utf8Properties` (`shared`, pure KMP, native UTF-8 without `\uXXXX` escapes). Bundled offline on mobile; lazy-loaded per active locale on Web/Wasm. |
| **3. Declarative `.tsv`/`.csv` or `.json` in git** | Multi-column or structured curated catalogues: special-territory attribution rules/polygons, curated countries/collections, UNESCO/Top 1000 manifests, achievement definitions, Airport Intelligence | `backend/src/main/resources/catalogue/` (`.tsv`/`.csv` for flat rows, `.json` for nested/typed objects) | Backend loads from classpath or upserts idempotently into PostgreSQL/PostGIS. Numbered Flyway `V*__.sql` files are for **DDL and data migrations**, not hand-edited catalogue dumps. Clients sync via versioned/ETag API into local offline cache (SQLDelight on mobile, TV-089). |
| **4. Compact binary / vector resources** | Dense coordinate arrays (Natural Earth 1:10m world territory outlines across all 270 territories) and custom UI/flag vector artwork | `composeApp/src/commonMain/composeResources/files/` (binary `.bin`) and `drawable/` (SVG / `ImageVector` XML) | Bundled offline on mobile; lazy-fetched and decoded on demand on Web/Wasm when the map/screen opens. |
| **5. Out-of-git bulk dumps + PostGIS / Object Storage (GCS + CDN)** | Multi-million-row gazetteers (GeoNames, OurAirports, airline/aircraft dumps), regional offline map tiles (`.pmtiles`, TV-089), place/country illustrations (TV-095) | Git-ignored dumps imported via streaming importers into PostGIS (`geo_entity_external_id`). Heavy binary/media packs in GCS + Cloud CDN with content-hashed immutable URLs. | Backend queries PostGIS with spatial/text indexes. Mobile offline (TV-089) downloads a compact pre-built SQLite/FTS core pack (airports + capitals + cities above population threshold) plus optional regional `.pmtiles`. |

## Concrete rules for contributors and agents

1. **No large static datasets in `.kt` files:** Do not add translation maps, country/airline/aircraft lookup tables, or polygon coordinate arrays as Kotlin source literals. Put flat 1:1 maps in UTF-8 `.properties`, structured curated catalogues in `.tsv`/`.json`, and dense map geometries in binary resource files.
2. **Use `Utf8Properties`, never `java.util.Properties`:** `java.util.Properties` is JVM-only and defaults to ISO-8859-1. Always use `io.tripventory.shared.resources.Utf8Properties` (`parseStrict` in tests/loaders to fail fast on duplicate keys).
3. **Keep compile-time key safety for UI copy:** Every UI string key remains a constant in `UiText`, `UiTextAviation` or `UiTextWorld` and is verified by `UiStringsTest` across all shipped `.properties` packs (completeness, placeholder safety, and no accidental locale overwrite).
4. **Keep PostgreSQL/PostGIS as the runtime source of truth for relational & spatial reference data:** Static catalogue files in `backend/src/main/resources/catalogue/` are seed/rule sources, not a replacement for SQL foreign keys, bounded aggregate queries or PostGIS spatial queries.
5. **Never commit bulk external dumps to git:** GeoNames, OurAirports, airline/aircraft bulk dumps and map tile archives must stay git-ignored and be loaded by deterministic, repeatable streaming importers.
6. **Keep Flyway `V*__.sql` focused on schema and data migrations:** Do not grow future curated catalogues (UNESCO, Top 1000, achievements, airlines) via hundreds of inline SQL `INSERT` statements in numbered migrations; use declarative catalogue manifests with source/review/licence metadata and deterministic UUIDs.

## Automated CI guardrails

- `./gradlew verifyStaticDataPolicy` (included in `verifyJvm`) enforces:
  - No `java.util.Properties` usage in product source code.
  - No oversized `.kt` static-data literal files (> 64 KB in `commonMain`/`main` source sets).
  - No bulk data archives (`*.zip`, `*.gz`, `*.tar`, `*.pmtiles`, `*.sqlite`, `*.db`) or static data files > 512 KB committed under `src/`.
- `UiStringsTest` validates every shipped `.properties` pack with `Utf8Properties.parseStrict` (no duplicate keys, 100% key coverage, valid `{0}` placeholders).
- `WorldMapDataTest` validates the binary `world_territories.bin` header, decoding of all 270 territories and disputed-territory/enclave hit-testing.
- `scripts/map/build-territories.py` rebuilds `world_territories.bin` from Natural Earth, simplifying common source arcs once before per-ring quantization. It uses exact source identifiers and a reviewed baseline, never spatial proximity to assign countries, rejects unrelated duplicate whole rings, and runs by hand, never in a build or CI. The source archives and pre-refresh geometry SHA-256 are pinned in the script. Reproduce this edition with the six pinned Natural Earth 1:10m cultural zips and the pre-refresh binary from `git show 7a5381d4e9b25620124ff6b4bf7ac9310b608bb3:composeApp/src/commonMain/composeResources/files/map/world_territories.bin`. The three source areas marked Indeterminate remain unattributed pending an explicit policy; a visual fix is not permission to assign them to states.
- `CountryCategoryRulesTest` validates `country-classifications.properties` and `special-territory-rules.json` loading and attribution behavior.

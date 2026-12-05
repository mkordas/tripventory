# Curated Top Sights Catalogue Architecture & API

Tripventory's Top Sights collection (`TOP_1000_SIGHTS`) separates **canonical PostgreSQL entity integrity** from **high-performance offline-first `.properties` localization**:

1. **Multilingual static catalog (`.properties` single source of truth):**
   - Structural definitions (`rank`, `category`, comma-separated `countries`, WGS84 `lat`/`lon`, `asset`) live in `shared/src/commonMain/resources/sights/sights_catalog.properties`.
   - Translations for all seven supported languages (`en`, `pl`, `de`, `es`, `fr`, `it`, `pt`) — sight names, short descriptions, and country labels — live in `shared/src/commonMain/resources/sights/sights_<lang>.properties`.
   - At build time, `GenerateTopSightsCatalogTask` (`shared/build.gradle.kts`) compiles these `.properties` files into `TopSightsCatalog` inside KMP `commonMain` with deterministic MD5 UUIDs matching PostgreSQL (`md5('TRIPVENTORY_SIGHT:' || slug)::uuid`).
   - Benefits: zero correlated SQL text subqueries on dashboard reads, instantaneous in-memory language switching, minimal mobile network payloads, and full offline catalog browsing.

2. **Canonical PostgreSQL / PostGIS persistence (`V21__curated_sight_catalogue.sql`):**
   - `CuratedSightCatalogSyncService` idempotently syncs each sight into `geo_entity` (`ATTRACTION`), `geo_entity_external_id`, `geo_entity_geometry` (`PRIMARY` WGS84 point), localized `geo_entity_name` rows (so `/api/v1/places?query=...` matches in every supported language), and `sight_catalog_entry`.
   - `GeoNamesImportService` and startup reconciliation link `geo_entity_relationship` (`LOCATED_IN`) edges across every host country (including multi-country border sights such as `ARG`+`BRA` and `ZMB`+`ZWE`), so logging a sight visit counts host countries when those countries exist in the catalogue.

## Endpoints

| Method | Path | Purpose | Response |
|---|---|---|---|
| `GET` | `/api/v1/sights/top-1000/progress` | Fast user-scoped progress payload used by the shared UI | `{ collectionCode, totalCount, visitedGeoEntityIds }` |
| `GET` | `/api/v1/sights/top-1000` | Full curated collection merged in memory from `.properties` for `Accept-Language` | `List<SightCatalogItemDto>` |

Both endpoints require authentication and exclude visits linked to soft-deleted `activity` rows.

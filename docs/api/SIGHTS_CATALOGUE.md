# Curated Sights Catalogue API

## Storage architecture

Follows [Static Data Storage Policy](../architecture/STATIC_DATA_STORAGE.md):

- **Structured catalogue manifest:** `backend/src/main/resources/catalogue/top-sights.json` stores canonical sight slugs, ranks, categories, coordinates, multi-country ISO-3 links (`ARG`+`BRA`, `ZMB`+`ZWE`), illustration keys, and review metadata.
- **Localized copy:** `backend/src/main/resources/catalogue/sights-i18n/{en,pl,de,es,fr,it,pt}.properties` stores UTF-8 localized names, country labels, and short descriptions parsed via `Utf8Properties.parseStrict`.
- **Runtime source of truth:** `CuratedSightCatalogSyncService` idempotently upserts canonical `ATTRACTION` `geo_entity` rows, PostGIS `PRIMARY` point geometries, localized `geo_entity_name` search aliases, `sight_catalog_entry` rows, localized `sight_catalog_entry_text` copy (`country_label`, `short_description`), and `LOCATED_IN` country relationships into PostgreSQL/PostGIS on startup and after `GeoNamesImportService`. All sight endpoints read exclusively from PostgreSQL at request time; no sight data is code-generated into `shared` Kotlin literals or embedded in numbered Flyway SQL migrations.

## Endpoints

### `GET /api/v1/sights/top-1000/progress`
- Requires authentication.
- Returns compact user-scoped progress (`collectionCode`, `totalCount`, `visitedGeoEntityIds`).
- Soft-delete safe: excludes visits linked to soft-deleted activities.

### `GET /api/v1/sights/top-1000`
- Requires authentication.
- Respects `Accept-Language` (falling back to English).
- Returns ranked `SightCatalogItemDto` entries with localized `name`, `countryName`, `shortDescription`, and soft-delete-safe `visited` flag.

# TV-233 coordinate provenance audit

**Audit date:** 2026-12-09  
**Audited revision:** `5d91fc1d758cddd494799946d33ed7ad42bfc703`  
**Result:** **PROVENANCE NOT VERIFIED**. The coordinates are syntactically valid and internally consistent, but their original sources cannot be reconstructed from the repository.

## Scope and reproducible checks

The five generated TSVs contain 300 rows and 297 distinct slugs:

| Set | Rows |
|---|---:|
| World Icons | 125 |
| Islands | 49 |
| National Parks | 32 |
| Peaks & Volcanoes | 48 |
| Waterfalls, Caves & Deserts | 46 |
| **Total** | **300** |

Three slugs occur in two sets: `iguazu-falls`, `victoria-falls`, and `matterhorn`. Each has matching coordinates across its set occurrences. All 297 distinct slugs have latitude and longitude values; all values pass the generator's numeric latitude/longitude range checks; the source CRS/datum is not recorded. No different slugs share an identical coordinate pair.

These checks do **not** establish that a point identifies the intended feature, is inside its boundary, or has the right point semantics.

## Findings

1. **No row-level provenance exists.** Coordinates are embedded as literals in `scripts/generate-curated-nature-sets.py` (the `ICONS`, `ISLANDS`, `PARKS`, `PEAKS` and `WCD` tables). The generated TSV schema has no source identifier, source URL, source revision, precision/uncertainty, or coordinate-role field.
2. **The manifest does not identify an upstream source.** Its `source: TRIPVENTORY_CURATED_SIGHT` value identifies this application's catalogue, not the dataset or authority from which a coordinate was obtained. `reviewedAt` is not a per-record provenance record.
3. **The generator's checks are structural only.** It checks numeric parsing and latitude/longitude ranges, and checks that repeated slugs have matching coordinate/country values. It does not geocode names, compare with source features, test point-in-polygon, or validate whether a point is a summit, entrance, viewpoint, or representative point.
4. **Decimal places are not accuracy metadata.** Values written to four or five decimal places must not be interpreted as survey-grade coordinates. The generator itself calls them rounded editorial points.
5. **Area features need explicit semantics.** Parks, islands, bays and deserts are areas, not point features. A centroid, a point-on-surface, a visitor centre, and a conventional label point are different choices. Without recording which is intended, two apparently different coordinates can both be defensible while serving different product behaviour.

## Source assessment and recommended hierarchy

Use a source appropriate to the feature type, retaining the source record identifier and the exact point interpretation. Do not assign a generic source label to the whole catalogue.

- **National mapping agencies / managing authorities (preferred):** use published feature records, survey/topographic data, official park boundaries, or official visitor/entrance points. For US features, USGS GNIS is the federal standard for geographic names and includes feature IDs and coordinates. Its documentation distinguishes areal-feature approximate centres from summit/high-point coordinates; it also notes that GNIS elevation values are generally interpolated, not surveyed. [USGS GNIS overview and coordinate definitions](https://www.usgs.gov/faqs/what-geographic-names-information-system-gnis).
- **UNESCO-listed sites:** use the UNESCO World Heritage List dataset where the matching property is present. It provides geographic exports (including GeoJSON and KML) and has a published CC BY-SA 4.0 licence. It covers only the World Heritage subset, not the whole catalogue. [UNESCO dataset and exports](https://data.unesco.org/explore/assets/whc001/export/).
- **Wikidata:** useful as a global cross-reference only when storing the QID, the selected P625 statement's precision, and its statement references. Wikidata explicitly models coordinate precision and WGS84; an unreferenced P625 value alone is not proof of correctness. [Wikidata coordinate data type](https://www.wikidata.org/wiki/Help%3AData_type/en).
- **GeoNames:** useful as a broad fallback/cross-reference when retaining the GeoNames feature ID and recording that it is a fallback. GeoNames states that its WGS84 data is assembled from multiple sources and can be manually edited, so it should not be presented as a single authoritative survey source. [GeoNames about and data description](https://www.geonames.org/about.html).
- **OpenStreetMap:** useful for detailed feature geometry and entrances/viewpoints when retaining the OSM type/ID and the intended geometry/point. Do not bulk-geocode the catalogue against the public Nominatim endpoint: its policy sets a strict request limit, requires attribution and caching, and disallows periodic/bulk geocoding. Use an appropriate extract or hosted/self-managed service for systematic work. [OSMF Nominatim usage policy](https://operations.osmfoundation.org/policies/nominatim/).

## Required provenance model before claiming verification

Keep provenance in a sidecar keyed by stable slug (so app-facing TSV columns need not change immediately). Each distinct place should record:

- `sourceSystem` and `sourceId` (for example `USGS_GNIS` + feature ID, `WIKIDATA` + QID, `GEONAMES` + feature ID, or `OSM` + type/ID);
- `sourceUrl` and, where available, source dataset/version or retrieval date;
- `sourceCrs` / datum and any transformation applied to the application's expected CRS;
- `pointRole` (at minimum `SUMMIT`, `ENTRANCE`, `VIEWPOINT`, `FEATURE_POINT`, or `REPRESENTATIVE_POINT`);
- `sourcePrecision` / `accuracyMeters` only when explicitly supplied by the source (never inferred from decimal places);
- `verifiedAt` and a short reviewer note for any editorial choice or manual adjustment.

For area features, record the source polygon/feature ID and the derivation method (for example `POINT_ON_SURFACE` or `OFFICIAL_VISITOR_POINT`). Do not use a raw polygon centroid if it falls outside the feature.

## Required follow-up validation

Before marking the coordinates verified:

1. Build the sidecar for all 297 distinct slugs; duplicates in multiple sets must reference one canonical coordinate record.
2. Check each point against the source feature geometry and expected country/territory coverage. For transboundary features, document whether the coordinate is simply a representative point or is intended to identify a specific access point.
3. Review the point role by category: summit for peaks, entrance/access point for caves, selected cascade/viewpoint for waterfalls, and documented representative point for large-area features.
4. Review outliers and ambiguous names manually; record deviations from source coordinates rather than silently replacing them.
5. Add a CI validator that rejects missing provenance, invalid coordinates, unknown source systems, missing source IDs/URLs, and conflicting canonical points.

## Decision for PR #89

**Do not describe the current coordinate set as source-verified and do not silently rewrite values.** The current repository proves only that the coordinates are present, in range, and consistent across repeated slugs. The upstream provenance and feature-level correctness remain unverified. This audit therefore records a data-quality blocker/follow-up, not a pass.

## Repository guardrail added after the initial audit

The follow-up implementation adds:

- `scripts/data/coordinate-provenance.json`: one review record for each of the 297 canonical slugs, snapshotting the exact TSV latitude/longitude strings and World Set memberships. All 297 are explicitly marked `UNVERIFIED`; no source IDs or URLs have been fabricated.
- `scripts/validate-coordinate-provenance.py`: a standard-library-only validator that checks exact slug coverage, stale coordinate snapshots, set memberships, WGS84-range numeric values, allowed verification states, and required fields for any future `VERIFIED` record. It does not make network calls.
- `python3 scripts/validate-coordinate-provenance.py --require-verified`: strict release gate; intentionally fails while any record remains unverified.
- CI invokes the default structural validator in the JVM verification job. This prevents new or changed catalogue coordinates from silently losing their review record, without falsely claiming the current records have authoritative provenance.

The PostGIS sync writes points using SRID 4326 (`ST_SetSRID(ST_Point(longitude, latitude), 4326)`). The sidecar's `targetCrs` records this storage target only; the original source CRS/datum remains unknown until each source is documented.

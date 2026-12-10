# TV-233 geographic data audit

**Audit date:** 2026-12-10  
**Audited revision:** `6415772b9460b1419fcf8bea500f589e13d72c4e`  
**Scope:** the five World Sets listed in `catalogue/sets/manifest.json`, their generator inputs, and `scripts/data/coordinate-provenance.json`.

## Executive result

The catalogue is structurally consistent, but its geographic accuracy is **not yet verified**. No broad coordinate rewrite is justified from the evidence currently retained in the repository.

| Measure | Result |
|---|---:|
| World Set rows | 299 |
| Distinct attractions | 296 |
| Distinct ISO-3 country codes used | 99 |
| Coordinate records | 296 |
| `VERIFIED` | 0 |
| `SOURCE_MATCHED` | 2 |
| `UNVERIFIED` | 294 |
| Known elevations | 69 |
| Unknown elevations | 227 |

Set counts are 125 World Icons, 49 Islands, 32 National Parks, 48 Peaks & Volcanoes, and 45 Waterfalls/Caves/Deserts. World Icons is still a 125-entry phase, not a completed 250-entry set.

## Checks passed

1. **Manifest and catalogue cardinality.** All five manifest row counts match the TSV files: 299 rows and 296 unique slugs.
2. **Cross-set identity.** The only repeated slugs are `iguazu-falls`, `victoria-falls`, and `matterhorn`. Each has identical coordinates and country membership wherever it appears.
3. **Coordinate shape.** Every unique attraction has a numeric latitude/longitude inside the legal geographic ranges. No two different slugs have an identical coordinate pair.
4. **Country-code integrity.** The 99 distinct country codes used by the sets all exist in the repository's canonical ISO-3166-1 territory catalogue. This confirms code validity, not that every geopolitical membership is semantically correct.
5. **Sidecar reconciliation.** The provenance sidecar has exactly 296 records. Its coordinate snapshot, elevation snapshot, and set membership match the TSV catalogue for every slug. There are no missing or stale sidecar records.
6. **Elevation field shape.** All populated elevations are within the validator's broad numeric bounds. 227 elevations are intentionally unknown; they must remain unknown until a source supports a value.

## Provenance and semantic gaps

The two `SOURCE_MATCHED` records are Denali and Mauna Kea, both matched to USGS GNIS high-point records. They are not yet marked `VERIFIED`. The remaining 294 records are `UNVERIFIED`; a structurally valid coordinate is not evidence that the point identifies the intended part of the attraction.

The sidecar contains four candidate-source observations across three attractions (Death Valley, Mount St. Helens, and Yosemite Falls). These are explicitly candidates, not approvals. In particular:

- **Death Valley:** the catalogue pin is near Furnace Creek / the NOAA station candidate (36.7 m separation), while the catalogue elevation is -86 m, associated in the existing NPS candidate note with Badwater Basin. The NPS candidate point is approximately 27.35 km from the catalogue pin. This is a material point/elevation semantic mismatch: a single attraction record currently combines a pin near one sub-location with the lowest-point elevation of another. Decide whether the map point should be Furnace Creek, Badwater Basin, or a documented representative point, and define what the elevation describes.
- **Mount St. Helens:** the existing GNIS high-point candidate is 96.2 m from the catalogue point, but its cited source is based on a 1981 topographic map. It is not sufficient by itself to replace the current coordinate.
- **Yosemite Falls:** the GNIS waterfall candidate is 251.6 m from the catalogue coordinate and has no explicit point role. Upper fall, lower fall, cascades, and visitor viewpoint are distinct legitimate map targets; the intended role must be selected before any coordinate change.

For elevations, 68 populated records still have `UNREVIEWED` semantics and one is marked `FEATURE_MINIMUM_CANDIDATE`. The other 227 records have no elevation value. The current model therefore does not consistently say whether a height is a summit elevation, crater rim, island high point, park minimum, or a general feature elevation.

## External source spot-checks: actionable candidates

The following comparisons are strong enough to open data-review issues, but not all are safe to apply automatically. Coordinates in global volcano profiles are often volcano reference locations rather than summit or visitor-access points.

| Attraction | Catalogue | External comparison | Audit assessment |
|---|---|---|---|
| Krakatau | 813 m; 6.1021°S, 105.4233°E | Smithsonian GVP profile: 285 m; 6.1009°S, 105.4233°E | **High-priority elevation discrepancy:** 528 m. The point is about 133 m away. Resolve whether the catalogue means the present caldera feature, the remnant Rakata high point, or another historical feature before editing. [GVP record 262000](https://volcano.si.edu/volcano.cfm?vn=262000). |
| Cotopaxi | 5,897 m; 0.6807°S, 78.4370°W | Smithsonian GVP: 5,911 m; 0.677°S, 78.436°W | **Elevation discrepancy:** 14 m; coordinate separation about 426 m. Confirm that both values refer to the same summit/crater reference before selecting one. [GVP record 352050](https://volcano.si.edu/volcano.cfm?vn=352050). |
| Hekla | 1,491 m; 63.9833°N, 19.7000°W | Smithsonian GVP: 1,490 m; 63.983°N, 19.666°W | Elevation is effectively aligned, but the points differ by about 1.66 km. The volcano is an elongated fissure system; this is likely a point-role/reference-location question, not proof of a bad summit point. [GVP record 372070](https://volcano.si.edu/volcano.cfm?vn=372070). |
| Blue Grotto | 40.5604°N, 14.2008°E | A visitor-information page publishes GPS 40.561°N, 14.2054°E | The positions differ by about 394 m. Treat this as a medium-confidence review lead only: the page is not an authoritative survey source, and the catalogue may represent a different cave/landing/access point. [Visitor GPS reference](https://bluegrotto.org/plan-your-visit/). |

These observations should be preserved as review candidates, not converted into `SOURCE_MATCHED` or `VERIFIED` records until the exact feature, point role, datum, source version, and licence are documented.

### Source licensing note

The Smithsonian GVP terms distinguish the U.S.-government-produced *Volcanoes of the World* database compilation from other website content, while also stating that commercial use of GVP website content may require prior written permission. Do not assume that every page element, image, report, or referenced third-party material has the same rights as the database compilation. Record the specific reused data product and its applicable terms; obtain clarification where the rights are not clear. See [GVP Terms of Use](https://volcano.si.edu/gvp_termsofuse.cfm) and [GVP citation guidance](https://volcano.si.edu/gvp_cite.cfm).

## Boundary-data limitation

The bundled `world_territories.bin` is a compact Natural Earth-derived representation used by the offline country picker. The application code itself states that country classification and visited-country totals come from the canonical catalogue, not this geometry. Natural Earth describes its Admin-0 product as cartographic country boundaries at 1:10m scale, with de-facto boundaries by default and separate map-unit/subunit products for other use cases. It is useful for map display and coarse visual QA, but it is not a suitable sole authority for proving a precise attraction point, cave entrance, island membership, or transboundary feature. A failed point-in-polygon hit against this simplified asset must not be interpreted automatically as a wrong country assignment. See [Natural Earth Admin-0 Countries](https://www.naturalearthdata.com/downloads/10m-cultural-vectors/10m-admin-0-countries/) and [Natural Earth 1:10m cultural vectors](https://www.naturalearthdata.com/downloads/10m-cultural-vectors/).

## Required next steps before coordinate sign-off

1. Assign an explicit point role for each feature: `SUMMIT`, `ENTRANCE`, `VIEWPOINT`, `VISITOR_CENTRE`, `REPRESENTATIVE_POINT`, or a domain-specific role. Do not treat all points as interchangeable.
2. Separate attraction membership from pin containment. For cross-border features, document the complete footprint/territorial membership independently of the single representative map point.
3. Resolve the high-priority cases above, starting with Death Valley and Krakatau, then Cotopaxi and Hekla. Keep historic or generalized source points as candidates rather than silently moving a map pin.
4. Define elevation semantics and provenance independently from horizontal coordinate provenance. Do not infer elevation accuracy from decimal places or a nearby weather station.
5. Retain source record IDs, source snapshot/version, CRS/datum and transformation, precision/uncertainty, point-selection method, attribution, and licence for each accepted source.
6. Extend automated validation so every country code is checked against the canonical ISO catalogue, and add explicit tests for point-role/elevation semantics. Keep the release gate requiring all records to reach `VERIFIED`.

## Decision for this revision

**No TSV coordinate or elevation was changed by this audit.** That is deliberate: the available discrepancies expose real review work, but several compare different feature definitions or use sources whose point role is not the catalogue's intended role. Changing them without resolving those semantics would exchange one unexplained point for another.

The catalogue is structurally reconciled, but it must continue to be labelled **geographically unverified** until the remaining 294 records have auditable sources and reviewer sign-off.

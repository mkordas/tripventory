# World Top Cities 250

**Purpose:** the closed, curated city-level progress catalogue required by owner decision [OD-11](../architecture/OWNER_DECISIONS.md). It is a destination-selection set, not a population table, visitor ranking, generic gazetteer or recommendation feed.

## Editorial rule

A place belongs here only when it has independent, broadly recognizable travel value. Selection considers one or more of:

- distinctive cultural, historical or archaeological context;
- exceptional architecture, urban form, museums, arts or food culture;
- a strong and distinctive city-scale setting, waterfront or landscape;
- sustained relevance as a destination for international travellers;
- a meaningful role in representing a region's urban and cultural variety.

A capital is not automatically included. The separate **World Capitals** set already covers national capitals; only capitals with clear independent destination value are repeated here. This is intentional and a city counts once in combined progress.

The catalogue deliberately excludes islands, provinces, broad regions, resorts used as shorthand for a whole area, and standalone attractions. Those belong in the dedicated island, nature and landmark catalogues planned under TV-233. Entries are populated-place settlements and can include historically significant towns where the settlement itself is the destination.

## Regional allocation

| Macro-region | Entries |
|---|---:|
| Europe | 66 |
| Africa | 40 |
| Asia | 68 |
| Americas | 52 |
| Oceania | 24 |
| **Total** | **250** |

The allocation guarantees meaningful coverage across all five macro-regions without pretending to be a mathematically objective ranking. Country-level counts are not quotas: a country can have several entries only where each settlement offers a distinct destination experience.

The current data contains **113 territorial codes** and **78 exact overlaps** with World Capitals. Together with the 195-capital set, this gives **367 unique city-country entries**, within the approximately 350–400 scope in OD-11.

## Identity and data quality

- The TSV contains one territorial ISO 3166-1 alpha-3 code and one English place name per row.
- The parser checks row count, duplicate city-country pairs, blank names and known territory codes. Those checks do **not** prove that a name resolves to the intended geographic entity.
- TV-234 must resolve each row against the imported GeoNames populated-place catalogue **within the supplied territory** and require exactly one result. Unresolved or ambiguous rows must fail visibly; do not silently fuzzy-match or attach a similarly named settlement.
- Persist the resolved GeoNames `geonameid` as the external identity for the canonical `GeoEntity`. A place name is a display value, not a stable key.
- GeoNames is licensed under CC BY 4.0. Preserve the existing project attribution requirements in [GEONAMES.md](GEONAMES.md).

## Maintenance

This is a fixed 250-entry set under OD-11. Adding, removing or rebalancing entries is an editorial change, not an automatic population-based refresh. Any change to the set size requires a new owner decision. Before a row is added, editors should confirm that it names a settlement, has independent destination value, is not already represented under another name in the same territory, and resolves unambiguously to the intended GeoNames place.

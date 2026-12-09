# UNESCO World Heritage catalogue sources (TV-232)

The manifest is generated from UNESCO DataHub dataset **whc001 (World Heritage List)**. The source publisher is UNESCO, and the dataset is licensed **CC BY-SA 4.0**. UNESCO remains the authority for membership and official property identifiers.

## Files

| File | Content |
|---|---|
| \`unesco-sites.tsv\` | One row for every official UNESCO property: UNESCO ID, optional Wikidata Q-ID, representative latitude/longitude, current ISO alpha-3 country codes, optional GeoNames city candidate and component-point count. |
| \`unesco-components.tsv\` | Component point references and coordinates published by the UNESCO source, with existing Wikidata component points retained only when the source has no usable component list for that property. |
| \`unesco-i18n/{en,pl,de,es,fr,it,pt}.properties\` | Names in seven locales. English, French and Spanish use DataHub labels when present. Existing Wikidata translations are retained; Italian mirror labels are used as fallback; all other gaps fall back to English. |
| \`unesco-source.properties\` | Dataset identifier, publisher, source URL, licence, attribution and exact record count for the generated snapshot. |

## Source and enrichment rules

- The generator paginates the public UNESCO DataHub Records API and fails if pagination does not retrieve every record in the API's reported \`total_count\`.
- UNESCO \`id_no\` is the canonical site key. The catalogue no longer depends on a Wikidata \`P757\` mapping to include a property.
- \`wikidata_id\` is optional enrichment. A blank value means no matching Wikidata record was present in the previous mapping; it never removes the official UNESCO property.
- Country codes come first from DataHub \`iso_codes\`. If that field is empty, the generator may use the matching \`stati_iso\` country values from Unesco.cc's CC BY-SA 4.0 mirror; existing validated Tripventory ISO codes are the final fallback. Two-letter ISO codes are converted to Tripventory's alpha-3 territory codes. Unknown codes are never guessed.
- Representative coordinates come first from DataHub's \`geo_point_2d\` or supplied GeoJSON locator. The matching Unesco.cc coordinate is a fallback only. A point is a locator, not a property boundary.
- Component points use the source's \`components_list\`. Existing Wikidata component points are retained only when no usable source component list is present. Internal component references are stable and parent-scoped.
- Missing coordinates or countries remain blank. Delisted and current properties are included according to the DataHub snapshot, rather than a Wikidata statement query.
- Existing localized names are retained where they are genuine translations. If a translation is unavailable, the English label is used.

## Reproducibility and licensing

Run:

\`\`\`bash
python3 -I scripts/generate-unesco-manifest.py
python3 -I scripts/generate-unesco-manifest.py --cache-dir /tmp/unesco-cache
./gradlew -q verifyStaticDataPolicy && scripts/check.sh backend '*Unesco*'
\`\`\`

The generated files are deterministic for the same source responses. The generator uses Python standard library only. Keep the UNESCO attribution and CC BY-SA 4.0 notice with this catalogue and with any adapted redistribution. Wikidata enrichment is CC0; Unesco.cc fallback fields are CC BY-SA 4.0.

Sources:
- UNESCO DataHub: https://data.unesco.org/explore/assets/whc001/
- UNESCO World Heritage Centre: https://whc.unesco.org/en/list/
- Unesco.cc mirror used only for fallback fields: https://www.unesco.cc/en/world-heritage-observatory.htm

The importer into \`geo_entity\` / \`place_detail\` and the Explore UI remain follow-up work.

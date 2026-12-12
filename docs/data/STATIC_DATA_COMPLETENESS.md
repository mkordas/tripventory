# Static catalogue completeness audit (2026-12-12)

This is a structural audit and documented external-source cross-check, not a blanket factual certification. The release gate intentionally remains red wherever source, measurement semantics, licensing or reviewer evidence is missing.

## Closed and editorial scopes

| Dataset | Observed coverage | Definition / verification |
|---|---:|---|
| ISO 3166-1 | 249/249 code pairs | Exact alpha-2/alpha-3 cross-check against both pycountry and ISO-3166-Countries-with-Regional-Codes; no missing or extra pairs. ISO is the authority. |
| UN members | 193/193 | Canonical ISO membership exclusion rules; observers VA and PS are separate. |
| Expanded territory names and metric keys | 270/270 | 249 ISO + 21 curated travel-log units; exact key parity is enforced. Not a claim that every disputed/constituent territory is represented. |
| National capitals | 195/195 | Exact UN-193 plus two observer-state coverage; individual city coordinates and identity need external reconciliation. |
| Top cities | 250/250 | Fixed editorial collection; not a claim about all cities worldwide. |
| World Icons | 250/250 | Existing 125 landmarks plus 125 selected canonical nature entries, no duplicate entities. |
| Nature collections | 49 islands, 32 parks, 53 peaks/volcanoes, 45 waterfalls/caves/deserts | Editorial lists; no universal denominator. |
| Classic eight-thousanders | 14/14 | Exact UIAA classic list enforced; five previously absent summits added. |
| UNESCO | 1,273 properties | Count agrees with official World Heritage List. IDs, component references, geographic overrides and seven locales are checked offline. Live exact ID-set reconciliation is performed by the separate Verify live UNESCO coverage workflow; a successful run, not the count alone, establishes exact coverage. |
| Microstates/enclaves | 16 | Editorial microstate definition; all three enclaved sovereign states are included. |
| World Sets locales | 620 keys × 7 | All descriptions populated, no fallback needed; independently reviewed linguistic quality is a separate task. |
| UI locales | 1,619 keys × 7 | Exact key parity; no duplicate keys in the audited revision. |
| Attraction-achievement locales | 640 keys × 7 | Parent/child identifiers, names, criteria and coordinate ranges checked. |
| Population and tourist arrivals | 270 keys each | Coverage is complete; per-record source/year and statistical comparability are not. |
| Travel safety | 173 explicit ratings | Remaining territories are unknown, not low-alert by default. |
| Airport passenger records | 4,358 | Nonempty, unique codes, numeric values and year validated. Global airport coverage, metric comparability, stable identity and freshness are unresolved. |
| Aircraft types / airlines | 171 / 81 | Curated subsets; do not describe them as globally complete. |
| Local demo | 128 places, 35 extra airports, 222 flights, 79 visits, 19 road trips | Synthetic fixture scope and references checked; KRK/FRA/CDG can be imported base airports. No claim of authoritative passenger statistics. |

## Source cross-checks

- ISO 3166: https://www.iso.org/iso-3166-country-codes.html
- Secondary code datasets used for exact pair comparison: https://github.com/pycountry/pycountry/blob/main/src/pycountry/databases/iso3166-1.json and https://github.com/lukes/ISO-3166-Countries-with-Regional-Codes/blob/master/all/all.json
- UNESCO World Heritage List: https://whc.unesco.org/en/list/ ; individual geographic corrections and source references are in UNESCO_SOURCES.md.
- UIAA classic peaks: https://www.theuiaa.org/uiaa-position-on-8000m-peaks/
- Five added summit locations and elevations: https://www.8000ers.com/cms/en/gasherbrum-ii-general-info-191/74.html . Datum, licensing and modern survey reconciliation are explicitly unresolved in the provenance sidecar.
- ICAO and IATA operator/type datasets are not assumed freely redistributable or interchangeable. A complete historical identity/coverage assertion requires permitted source snapshots.

Run `python3 scripts/data-doctor.py --json` for current metrics rather than relying on this dated report. `--strict` intentionally fails on unresolved evidence. Kotlin integration tests remain necessary for imported identities, geography and actual feature behavior.

For read-only online UNESCO identity reconciliation: `python3 -I scripts/generate-unesco-manifest.py --verify-only`. The GitHub workflow executes the same check. It requires network access to UNESCO DataHub; a provider failure is not a successful audit.

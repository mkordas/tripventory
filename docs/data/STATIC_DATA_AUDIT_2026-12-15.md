# Static catalogue audit follow-up (2026-12-15)

## Corrections in this change
- Split B731/B732; historical production totals 30 and 1,114 respectively, preserving the existing classic policy. Source: https://en.wikipedia.org/wiki/Boeing_737 (table derived from Boeing orders/deliveries); designators: https://www.faa.gov/documentLibrary/media/Order/FAA_Order_JO_7360.1K_Aircraft_Type_Designators.pdf .
- Add nine charter operators and twenty additional client-only airlines to the backend catalogue. The latter use a public operator directory and approximate service years, with official carrier history where available. No claim of global completeness.
- Update Naoero in English, French, Spanish and German (UN https://www.un.org/en/about-us/member-states/naoero ; WIPO https://www.wipo.int/documents/d/cws/docs-en-circulars-files-cws-217.pdf ; German official list https://www.auswaertiges-amt.de/resource/blob/215256/e13a148b838b0734f6fca63b15029c9f/laenderverzeichnis-data.pdf). Keep ISO codes and Polish exonym stable pending national naming authority guidance.
- Correct Antarctica permanent population to zero, explain selected capital targets and improve three Polish strings.
- Keep Great Wall and UNESCO 438 separate until an explicit art/identity migration or non-merging designation model is approved. CI correctly rejected the identity link because it changed pinned art ownership.
- Extend data-doctor with independent UNESCO 1567 count and airline client coverage diagnostics; regression tests cover corrected aircraft and charter identities.

## Unresolved evidence and release blockers
- UNESCO 1567: resolved the missing numeric component centre points using WHC/23/45.COM/8B pp.150–154. Attribution/distribution review of the UNESCO source remains open; no polygons or visual assets imported.
- UNESCO 303/355 Iguazu/Iguacu, 600 Notre-Dame, 1 Galapagos: existing one-to-one mapping transfers canonical identity; these are component/overlap relations, not safe identity merges. Need a typed many-to-many designation relation and explicit side-aware footprint semantics with owner review; no automatic credit or duplicate TP. Review existing representative mappings for the same issue.
- Airport passengers: 3773/4358 measurements pre-2023 in the original audit and 238 <=10; distinguish enplanements, total passenger movements, dated identity and primary-source coverage before changing rarity or deleting historical records. Keep provenance release gate open.
- Aircraft: B788 production status and all other production totals require variant-specific manufacturer evidence and snapshot date; do not infer from family production. IATA type labels and ICAO type identities need explicit mappings.
- All current client lookup codes now have backend records; historical operator dates and marketing-code aliases still require wider verification. Logo catalogue is not an operator source.
- Country tourism and population need per-record dates, comparable definitions and source links. 153/270 tourism leisure fractions use editorial default; do not silently alter rarity policy.
- 297/301 curated attraction coordinates lack matched evidence; 45/320 sub-achievements have no point (some intentionally non-point); obtain reviewed source and datum, classify non-point achievements. Boundaries for disputed/constituent units require licensed authoritative geometry and propagation tests.
- 97/270 safety ratings unknown. Do not invent safety scores; each rating requires dated advisory scope and explicit methodology, including region differences.
- Full seven-locale linguistic review, bulk GeoNames/OurAirports imports, UNESCO source licensing, runtime DB reconciliation, CI and visual validation are not established by this patch.

## Second pass
- Updated all 15 Polish commercial airports from the same official ULC calendar-2025 table (66,102,736 passengers; scheduled and charter, excluding transit and GA). WAW 24,082,472 and KRK 13,240,237 use this definition rather than the slightly broader operator totals. Other Wikidata figures remain unverified.
- Great Wall mapping reverted to preserve the pinned illustration ownership invariant; do not bypass the art guard. The UNESCO component count is independently checked. The maps page omits the individual coordinates, which are published in the 2023 Committee document.

## Third pass
- Added the final 17 client-only IATA codes (19 operator records including reused KM and D8), corrected Continental's ICAO code COA rather than CAL (China Airlines), and made the client-only labels for reused codes neutral. Annual operator boundaries remain approximate; 2021 D8 and 2024 KM are ambiguous by year alone.
- Polish airport figures share the same source and scope; a regression test pins the complete official total. The global passenger comparison and source-refresh policy remain unresolved.

## Fourth pass
- Fix CI territory client drift by synchronizing the four changed locale files byte-for-byte.
- Add all 139 official Western Front component centre points from https://whc.unesco.org/archive/2023/whc23-45com-8B-en.pdf#page=151 (printed pp. 150–154). Keep the 1,273-property catalogue and existing identities; update the art edition fingerprint without changing ownership. Add hard count/ID checks and a regression fixture. No claims that these are surveyed entrances or authoritative polygons.

- Fix deterministic nature-catalogue regeneration by updating the translation JSON source, not only its generated Polish properties. The CI generator comparison caught the drift.

## Fifth pass: merge with TV-412 (#239)
- Preserve the new canonical operator generator and all main records. Merge 41 missing ICAO/IATA pairs into backend-operator-facts.tsv and regenerate the sorted backend projection (177 records). Keep the new client name resolver and do not resurrect its deleted legacy properties resource. Original audit's 110-code lookup is not the expanded new reference catalogue; remaining legacy-name coverage gaps: 20 (OO, 9C, F3, U6, 4Y, WK, WF, D7, XJ, ID, OD, QG, FM, FX, YX, MQ, SM, BJ, FV, DP). No claim that all dates or global identities are primary-source verified.
- Fix integration assertion for corrected Polish spelling of Iguazú. Previous CI reached 616 backend tests, only that assertion failed. Art ownership, Android, web smoke and data/generator checks passed on the preceding revision.

## Sixth pass: global airport traffic
- Refresh the 20 largest airports from the [ACI World final 2025 public results (15 July 2026)](https://aci.aero/2026/07/15/worlds-busiest-airports-atlanta-holds-asia-climbs-strong-demand-while-asia-pacific-growth-reshape-the-rankings/), 1,589,139,391 total passenger movements, with individual row source URLs and a regression check. ACI counts transit once; the ULC subset excludes transit. Do not equate these definitions or claim that the remaining legacy figures are authoritative. Only public headline statistics were used, not the paid dataset.

## Seventh pass: close legacy name-source coverage
- Add the final 20 IATA code identities in the expanded TV-412 legacy name source: OO, 9C, F3, U6, 4Y, WK, WF, D7, XJ, ID, OD, QG, FM, FX, YX, MQ, SM, BJ, FV, DP. Backend now has 197 records and zero uncovered codes in that source. This does not imply full coverage of all artwork identities, marketing codes or global operators. Dates are approximate operational years, not proven designator-assignment intervals; Citilink uses its independent 2012 AOC, Rossiya its 2006 merged operator, Envoy the 1998 merged operator. FedEx is an operator reference, not a passenger airline or a change to the non-passenger artwork gate.
- Keep generator inputs and sorted backend projection synchronized. Add identity regression coverage. Merge current main without changes to the preview workflow.

- Reject orphaned components, wrong parent-scoped IDs, globally duplicate geometry IDs, invalid coordinates and inconsistent declared counts in the actual backend loader before the importer writes anything. Mirror ID constraints in the offline audit; regression fixtures cover malformed inputs.

## Eighth pass: aircraft variant data
- Add missing Airbus A220-100 (BCS1) and A220-300 (BCS3), already present in the IATA display-name lookup; designators verified against https://www.faa.gov/air_traffic/publications/atpubs/foa_html/appendix_3.html. November 2026 delivery totals 75/494 from https://en.wikipedia.org/wiki/List_of_Airbus_A220_orders_and_deliveries#By_type serve as lower-bound proxies, not literal airframes manufactured. Boeing 787 values 401/782/146 from https://en.wikipedia.org/wiki/List_of_Boeing_787_orders_and_deliveries#Orders_and_deliveries_by_type_and_year; the -8 still has outstanding orders and 2026 deliveries, so it is not classified as discontinued. Verify against original manufacturer spreadsheets in a future source review.
- MD-80 family total 1,191 was incorrectly assigned to MD-82 alone. Add MD-81 (132), correct MD-82 (569), MD-83 (265) and MD-88 (150), retain MD-87 (75), with per-row historical source https://www.md-80.com/mcdonnell-douglas-md-80/chronologie-der-md-80/1995-1999/. No double-counting between those variants. Existing type keys are preserved.
- Airport/global population/tourism evidence and other aircraft variants remain open. No schema or rarity-policy change; the underlying numbers may affect derived rarity.
- Latest airline brand workflow failed during apt update with Microsoft package repository HTTP 403 (not a catalogue assertion); do not disable the import gate. Current main merged with no overlapping files.

## Ninth pass: country metrics provenance and verified corrections
- Add a machine-readable reviewed evidence ledger (scripts/data/country-metric-provenance.tsv) with exact shipped value, observation period, scope, status, source URL and review date. The offline audit rejects duplicate/unknown/drifted values and malformed metadata and reports evidence coverage per metric. Unlisted legacy records remain explicitly unverified; this is not a completeness or official-status certification. No runtime schema or rarity-policy change.
- CBS on 1 January 2026: Bonaire 27,611, St Eustatius 3,348, Saba 2,270, aggregate BQ 33,229. Statistics Poland: 37,333,000 (31 December 2025, published in thousands). Permanent-resident definition: GS/IO/TF/UM corrected to zero, AQ prior correction now has recorded evidence. Temporary personnel are not permanent residents. No territory classification or sovereignty change.
- Spain 96,770,515 arrivals (2025 provisional INE FRONTUR publication); Maldives 2,246,516 arrivals (2025 Visit Maldives publication). Keep the existing leisure shares, which remain editorial estimates. Neither figure is a direct count of leisure-only trips. Leave other arrivals unchanged unless comparable evidence is available.

## Tenth pass: population snapshot
- Update 214 additional ISO entries with 2025 World Bank World Development Indicators, SP.POP.TOTL (CC BY 4.0, https://data.worldbank.org/indicator/SP.POP.TOTL), via the pinned processed snapshot https://github.com/datasets/population/blob/e4add90c036201a59e6d31b684386e43568c6600/data/population.csv (commit e4add90c036201a59e6d31b684386e43568c6600, 2026-12-12; blob 32f35b9041c6394e1a3630aa1c895ab98616b690). The mirror's datapackage last_updated field is stale, so pin the actual data blob and check the year and sample figures rather than trusting that field. The processed file contains 265 2025 entries including aggregates; match only positive figures on exact ISO3 identities from the existing 249-entry manifest. Do not copy aggregates, special units, zero or absent values, or replace the 10 previously reviewed national/structural population records. WDI economy coverage can differ from administrative boundaries; do not sum overlapping territories or infer sovereignty. Values are published mid-year estimates, not exact census counts. All 214 rows have per-record provenance; 224/270 population records now have reviewed evidence. Remaining 46 keep the legacy estimate and are reported by data-doctor. No change to counting or rarity rules. Full upstream archive is not added to the repository.

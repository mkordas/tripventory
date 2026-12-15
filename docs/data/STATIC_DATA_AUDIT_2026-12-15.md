# Static catalogue audit follow-up (2026-12-15)

## Corrections in this change
- Split B731/B732; historical production totals 30 and 1,114 respectively, preserving the existing classic policy. Source: https://en.wikipedia.org/wiki/Boeing_737 (table derived from Boeing orders/deliveries); designators: https://www.faa.gov/documentLibrary/media/Order/FAA_Order_JO_7360.1K_Aircraft_Type_Designators.pdf .
- Add nine sourced charter operators to canonical and client name catalogues. No claim of global completeness.
- Update Naoero in English, French, Spanish and German (UN https://www.un.org/en/about-us/member-states/naoero ; WIPO https://www.wipo.int/documents/d/cws/docs-en-circulars-files-cws-217.pdf ; German official list https://www.auswaertiges-amt.de/resource/blob/215256/e13a148b838b0734f6fca63b15029c9f/laenderverzeichnis-data.pdf). Keep ISO codes and Polish exonym stable pending national naming authority guidance.
- Correct Antarctica permanent population to zero, explain selected capital targets and improve three Polish strings.
- Link Great Wall to UNESCO 438 using the existing reviewed identity mechanism. Referenced pre-existing entities are not automatically merged.
- Extend data-doctor with independent UNESCO 1567 count and airline client coverage diagnostics; regression tests cover corrected aircraft and charter identities.

## Unresolved evidence and release blockers
- UNESCO 1567: 139 components stated by https://whc.unesco.org/en/list/1567; catalogue contains zero. Acquire licensed verified component IDs and coordinates; do not generate fake points. Current offline check reports the discrepancy as review-required.
- UNESCO 303/355 Iguazu/Iguacu, 600 Notre-Dame, 1 Galapagos: existing one-to-one mapping transfers canonical identity; these are component/overlap relations, not safe identity merges. Need a typed many-to-many designation relation and explicit side-aware footprint semantics with owner review; no automatic credit or duplicate TP. Review existing representative mappings for the same issue.
- Airport passengers: 3773/4358 measurements pre-2023 and 238 <=10; distinguish enplanements, total passenger movements, dated identity and primary-source coverage before changing rarity or deleting historical records. Keep provenance release gate open.
- Aircraft: B788 production status and all other production totals require variant-specific manufacturer evidence and snapshot date; do not infer from family production. IATA type labels and ICAO type identities need explicit mappings.
- Remaining client-only airline codes and aliases need verified operator dates, designators and legal identities. Logo catalogue is not an operator source.
- Country tourism and population need per-record dates, comparable definitions and source links. 153/270 tourism leisure fractions use editorial default; do not silently alter rarity policy.
- 297/301 curated attraction coordinates lack matched evidence; 45/320 sub-achievements have no point (some intentionally non-point); obtain reviewed source and datum, classify non-point achievements. Boundaries for disputed/constituent units require licensed authoritative geometry and propagation tests.
- 97/270 safety ratings unknown. Do not invent safety scores; each rating requires dated advisory scope and explicit methodology, including region differences.
- Full seven-locale linguistic review, bulk GeoNames/OurAirports imports, UNESCO source licensing, runtime DB reconciliation, CI and visual validation are not established by this patch.

# Traits / Cechy (Travel DNA, NH-13/14)

Users see these labels as **Traits**; the two headline Traits are engraved in the Worldmark centre (TV-360).

[Shared contract](NEXT_HORIZON.md) · [Mockups](next-horizon-art/13-travel-dna.svg) · [Rule manifest](travel-dna-proposal.json) · [30 fixtures](travel-dna-fixtures.json). Manifest `dna-v1.0` (19 proposed + 22 new labels) is owner-approved (2026-12-11); each rule's `ticket` names the slice that ships it, and labels without data stay UNKNOWN. Private to the user. No personality score, percentile, rank, trophy, TP or ML. Labels describe recorded history, not motivations or sensitive traits.

## Evidence and algorithm

Read one bounded confirmed projection, dedup stable canonical IDs per facet. Overlapping semantic categories permitted, never sum shares or compare unlike units. No unknown=zero assumption; classification coverage ≠ lifetime completeness. Planned/cancelled/deleted/unconfirmed excluded, actual diverted endpoint only.

| Manifest denominator | Definition and extra gate |
|---|---|
| C | Classified qualified fixed UN-193 country count; proposed baseline, not personal lens. Reviewed island subset, no parent/dependent double count. |
| regions | Distinct approved macroregions among C; explicit transcontinental mapping, support base C. |
| groups | Distinct completed approved group memberships (alias dedup), base C≥8, represented region families ≥2 supported / ≥3 strong. |
| Premote | Classified eligible physical places, reviewed remote set; no rarity/risk proxy or airport transit. |
| A | Unique classified eligible attractions; per-predicate reviewed nature/heritage/mountain/volcano/waterfall/park labels; unknown separate, multi-part counts once. Shares may overlap. |
| cities | OD-11 curated capitals + Top Cities union; base C≥8; qualifying cities in ≥3 countries supported / ≥5 strong. |
| airports | Distinct eligible flown airports, base completed flight segments; ground visit not flown. |
| types | Known canonical flown types; base known-type segments ≥10, aircraft classification coverage ≥60%. |
| M | Distinct completed legs with known mode, consistent granularity/dedup across flights/trips; suppress ratio if overlap cannot be reconciled. |
| modes | Known mode families each ≥3 distinct legs, base M≥9, coverage ≥70%. |
| R | Distinct eligible place IDs with comparable confirmed visit episodes; return numerator independently repeated entities, not duplicate imports. |
| polar | Actual qualifying physical locations resolving approved polar predicate; base ≥4 adequately precise distinct locations; no catalogue pin/overflight. |
| F, Ft | Completed or diverted flights (TV-371); Ft only those with actual times. Distances are great-circle between actual endpoints. |
| Fk | Flights whose aircraft type has a known body class; hidden until that data exists. |
| Lc | Landings classified by TV-371 (stay, transit or ground). |
| airports, airportsTiered | Distinct flown airports; airportsTiered only those with a Rarity v2 tier. Trait counts use shipped airport traits. |
| S, Sd | S: dated presence points (TV-363 `JourneyFacts`) with coordinates. Sd: qualifying stays with a known end; nights = local date difference. |
| microstates, altitude, trips, crossings, years | Collected members of the shipped sets; completed road trips; distinct border crossings; known calendar years. |

Manifest is source for all 41 EN/PL names, numeric minima, shares, strong thresholds, minimum bases and icon IDs. Ratios require ≥70% known classification of relevant recorded domain; show n/d and unknown count. Non-ratio rules show count/support separately, not percentage. Defer missing tag/mode/episode/spatial semantics, no inference from route, summit or GPX point.

```text
if unavailable or insufficientCoverage or base < minBase: UNKNOWN
if strongCount and strongShare (when applicable) and extraStrongGate: STRONG
else if minCount and minShare (when applicable) and extraSupportedGate: SUPPORTED
else: NOT_MATCHED
```

Validate nonnegative integral counts; for coverage-gated rules require known=base≤total and total>0; ratio d=base>0, 0≤n≤d. Missing required extra-gate evidence or inconsistent counts → UNKNOWN (e.g. distinct aircraft types > known flights, airports > 2×flight count, polar locations/macroregions > support base, mode families ×3 > known legs). Use overflow-safe integer cross multiplication (100*n ≥ percentage*d). Unknown/insufficient is not a negative preference. Internal bands are product hypotheses, not user status. Per motif evidence drawer: actual numerator, denominator if applicable, threshold, 1–3 evidence links. No raw facts exported.

## Archetypes and composition

All 41 EN/PL archetypes and axes are in the rule manifest; no duplicate table.

Per axis choose STRONG before SUPPORTED. Among equal-band matches remove broad motifs from headline candidates if a matched approved nested specialist exists; retain them in detail. Tie-break remaining candidates by manifest order. No unapproved containment inference; show all matched motifs in detail. Headline up to two different axes, prioritize strong, deterministic axis order places→geography→movement→rhythm; remaining chips and up to two supporting motifs per axis. No overall numerical ranking or fabricated generalist. Optional Atlas Mosaic / Mozaika podróży only if ≥3 axes match. User may hide/select matched presentation motif, not change algorithm; no preference storage MVP.

Example: 9/18 island states + 14/20 natural attractions + 24 airports/60 flights → Wild Atlas × Island Hopper, also Runway Nomad. 1/1 island insufficient; 9/80 below threshold; 8 aircraft types with only 10/100 known flights: factual count, no Sky Collector. Nature 10/12 known of 30 relevant: coverage 40%, no named motif.

## UI and chronology

Overview profile card and existing Achievements/Studio detail; neutral Polish phrasing, 48×48 vector motif icons, two headline motifs, independent factual rows, “Why this fits your history / Skąd taki profil?”. Real ratio bars only; unknown text, count-only facets, no fake radar. Worldmark optional decorative art. “Your DNA is taking shape / Twój profil podróżniczy nabiera kształtu” when none. First sufficient profile optional 150–250ms fade; no haptic/reward on changes. 4:5 / 9:16 aggregate share preview, optional name, no sensitive inference or raw records.

Optional year/era profile: compare same lens/rubric/classifier, actual event dates, undated/overlapping intervals separate, minimum support per period, import-date ≠ travel evolution. Catalogue drift labelled; no new snapshot store/scheduler without approval.

## Implementation and tests

NH-13a factual facets XS/S → NH-13b typed pure Kotlin evaluator S/M (static versioned reviewed manifest, no DSL/db) → NH-14a UI/evidence S → NH-14b era/export S/M → NH-14c conditional specialist expansion. Initial ISLAND/NATURE/HERITAGE/AIRPORT/FLEET only where approved evidence exists. All seven locale keys on release; EN/PL proposed names in manifest. Validate 30 synthetic threshold fixtures, boundary/invalid ratios, unknown/coverage, aliases, overlapping categories, region/city extra gates, mode granularity, corrected/diverted/deleted facts, lens stability and no TP/footprint writes. Verify catalogue IDs and actual interfaces before promotion; owner approves baseline, thresholds, mapping, editorial order and privacy.

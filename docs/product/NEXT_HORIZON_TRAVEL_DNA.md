# Travel DNA / Podróżnicze DNA (NH-13/14)

[Shared contract](NEXT_HORIZON.md) · [Mockups](next-horizon-art/13-travel-dna.svg) · [Rule manifest](travel-dna-proposal.json) · [20 fixtures](travel-dna-fixtures.json). Factual facets first; named profiles only after owner-approved rubric/data coverage. No personality score, percentile, rank, trophy, TP or ML. Labels describe recorded history, not motivations or sensitive traits.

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

Manifest is source for all 19 EN/PL names, numeric minima, shares, strong thresholds, minimum bases and icon IDs. Ratios require ≥70% known classification of relevant recorded domain; show n/d and unknown count. Non-ratio rules show count/support separately, not percentage. Defer missing tag/mode/episode/spatial semantics, no inference from route, summit or GPX point.

```text
if unavailable or insufficientCoverage or base < minBase: UNKNOWN
if strongCount and strongShare (when applicable) and extraStrongGate: STRONG
else if minCount and minShare (when applicable) and extraSupportedGate: SUPPORTED
else: NOT_MATCHED
```

Use integer cross multiplication (100*n ≥ percentage*d); require 0≤n≤d and d>0 for ratios. Unknown/insufficient is not a negative preference. Internal bands are product hypotheses, not user status. Per motif evidence drawer: actual numerator, denominator if applicable, threshold, 1–3 evidence links. No raw facts exported.

## Archetypes and composition

Names (rules/thresholds only in manifest):
- Island Hopper / Wyspiarska dusza (geography)
- World Weaver / Odkrywca kontynentów (geography)
- Region Collector / Kolekcjoner krain (geography)
- Far Corners Explorer / Odkrywca krańców świata (geography)
- Wild Atlas / Zew natury (places)
- Time Wanderer / Wędrowiec przez wieki (places)
- Mountain Soul / Górska dusza (places)
- Volcano Hunter / Łowca wulkanów (places)
- Waterfall Wanderer / Łowca wodospadów (places)
- Park Explorer / Odkrywca dzikiej przyrody (places)
- City Collector / Kolekcjoner miast (places)
- Runway Nomad / Nomada lotniczy (movement)
- Sky Collector / Kolekcjoner skrzydeł (movement)
- Road & Rail Explorer / Odkrywca lądowych szlaków (movement)
- Rail Nomad / Nomada kolejowy (movement)
- Ocean Voyager / Wędrowiec mórz (movement)
- The Returner / Dusza powrotów (rhythm)
- The Wayfinder / Odkrywca wielu szlaków (movement)
- Polar Wanderer / Wędrowiec polarny (geography)

Per axis choose STRONG before SUPPORTED, manifest order for display only. For nested specialist with equal/stronger match, prefer specialist over broad motif only when approved containment known; retain other matches. Headline up to two different axes, prioritize strong, deterministic axis order places→geography→movement→rhythm; remaining chips and up to two supporting motifs per axis. No overall numerical ranking or fabricated generalist. Optional Atlas Mosaic / Mozaika podróży only if ≥3 axes match. User may hide/select matched presentation motif, not change algorithm; no preference storage MVP.

Example: 9/18 island states + 14/20 natural attractions + 24 airports/60 flights → Wild Atlas × Island Hopper, also Runway Nomad. 1/1 island insufficient; 9/80 below threshold; 8 aircraft types with only 10/100 known flights: factual count, no Sky Collector. Nature 10/12 known of 30 relevant: coverage 40%, no named motif.

## UI and chronology

Overview profile card and existing Achievements/Studio detail; neutral Polish phrasing, 48×48 vector motif icons, two headline motifs, independent factual rows, “Why this fits your history / Skąd taki profil?”. Real ratio bars only; unknown text, count-only facets, no fake radar. Worldmark optional decorative art. “Your DNA is taking shape / Twój profil podróżniczy nabiera kształtu” when none. First sufficient profile optional 150–250ms fade; no haptic/reward on changes. 4:5 / 9:16 aggregate share preview, optional name, no sensitive inference or raw records.

Optional year/era profile: compare same lens/rubric/classifier, actual event dates, undated/overlapping intervals separate, minimum support per period, import-date ≠ travel evolution. Catalogue drift labelled; no new snapshot store/scheduler without approval.

## Implementation and tests

NH-13a factual facets XS/S → NH-13b typed pure Kotlin evaluator S/M (static versioned reviewed manifest, no DSL/db) → NH-14a UI/evidence S → NH-14b era/export S/M → NH-14c conditional specialist expansion. Initial ISLAND/NATURE/HERITAGE/AIRPORT/FLEET only where approved evidence exists. All seven locale keys on release; EN/PL proposed names in manifest. Validate 20 synthetic threshold fixtures, boundary/invalid ratios, unknown/coverage, aliases, overlapping categories, region/city extra gates, mode granularity, corrected/diverted/deleted facts, lens stability and no TP/footprint writes. Verify catalogue IDs and actual interfaces before promotion; owner approves baseline, thresholds, mapping, editorial order and privacy.

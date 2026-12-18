# Regional Voices completion trophy: proposal (TV-606)

**Status: PROPOSAL, not approved, not published.** Docs only. Approval is TV-609; publication is TV-612. This adds no code, flag, region row, entity, synthetic visit, scoring rule or award. It applies OD-44 (TP only for a completed verified fixed-criterion collection, never for an individual region) and OD-05 (trophy tiers). Evidence semantics are those of [Regional Voices](NEXT_HORIZON_REGIONAL_VOICES.md) §A/§A.1, implemented by `RegionalPresenceEvaluator` on top of `FootprintPolicy`. Example places in the candidate spec are research leads, not approved members.

## 1. Rules applying to every edition

1. **Edition header.** An edition is frozen: `editionId`, `trophyKey`, `editionVersion`, criteria roster, per-criterion source URL/date/boundary version/rights, review date. Changing a member, source or denominator creates a new edition for review, never a live edit.
2. **Completion.** OR across the typed alternatives of one criterion; AND across the whole fixed roster. One qualifying alternative collects a criterion; the same criterion counts once.
3. **Qualifying evidence only** (reuses the evaluator, no second classifier): confirmed STAY landing at an airport physically in the region (`landings[flightId] == STAY`, actual arrival airport, so diversions follow the airport actually landed at); non-transit confirmed road-trip stop; confirmed visit of an approved visible CITY or curated ATTRACTION; an independently resolved fixed-ISO territorial unit for a whole-territory criterion.
4. **Never qualifying:** takeoff-only, TRANSIT/`FLOWN_TRANSIT`, ground-airport-only, PLANNED/unconfirmed/cancelled, raw route geometry, centroid/proximity/marketing name, country-only evidence for a subregion, generic ancestor propagation, attraction-achievement parent credit, non-visible cities (OD-11).
5. **Unknown is withheld, not unvisited.** A criterion with a missing, ambiguous or unverified canonical ID, or transboundary/side-ambiguous target, goes to the withheld appendix. If any criterion of an edition is unresolved, the **whole edition is withheld**; the denominator is never silently shrunk.
6. **Award.** One-shot per approved completion key, paying the OD-05 trophy bonus of the approved tier. No individual regional TP, no regional entities, no entity TP change (FP-04 unchanged). Exact aliases share one award key.
   - **Edition transition, proposed for TV-609:** A display-name/source refresh that preserves the exact qualifying condition keeps the same award key; no second grant or reveal. A change to qualifying membership, denominator or evidence remains withheld until TV-609 approves the transition, including which edition/key is evaluated and what happens to existing eligibility and TP. Do not silently substitute v2 for v1 or add a second active key. Until approval, evaluate the old approved edition against its own current evidence; losing that evidence still revokes its award.
7. **Overlap.** An edition identical in completion to an existing seal/Curiosity is a linked progress reference or withheld, never a second award. Comparable (not identical) completions may both award only if TV-609 records it explicitly. Evidence is shared, so no second visit is required.
8. **Revocation and restore.** Recomputed at read time from current facts. Losing the last supporting source (deletion, correction, later transit override, imported onward flight, threshold change) revokes the criterion and the trophy. Restore re-qualifies the same `trophyKey`, quietly, without a duplicate award or TP. Correcting a place visit removes only evidence it actually supported.
9. **Privacy/safety.** Region status is not a claim about any individual; no ethnicity or fluency inference; no passive GPS; restricted or unsafe areas are withheld.

## 2. Proposed edition: `RV-2026-1 / regional_voices.catalan_quartet`

Fixed roster of four criteria. Denominator 4. Language: Catalan (ISO 639 `ca`); Valencian is the recognized local name of the same language (it is not a separate 5th criterion).

| Criterion ID | Region | Legal status | Source (entry point) |
|---|---|---|---|
| `rv.cat.andorra` | Andorra | OFFICIAL_REGION (sole official language of the state) | [Catalan legal framework](https://llengua.gencat.cat/en/el-catala/marc-legal/) |
| `rv.cat.catalonia` | Catalonia | OFFICIAL_REGION (co-official) | [Spain official languages](https://mptmd.gob.es/en/portal/politica-territorial/autonomica/lenguas-cooficiales) |
| `rv.cat.valencia` | Valencian-speaking area of the Valencian Community (proposed scope) | OFFICIAL_REGION for the jurisdiction; exact pilot boundary pending TV-600/609 | same (legal entry point, not boundary evidence) |
| `rv.cat.balearics` | Balearic Islands | OFFICIAL_REGION (co-official) | same |

Source date and boundary version are left `PENDING-TV-600`; they must be recorded when TV-600 resolves the catalogue. This proposal does not assert them.

### Roster of typed canonical alternatives

Resolution column: **KEY EXISTS** = a key or label is present in a repository resource, not a resolved canonical target or admission to the edition; **LOOKUP** = still needs a unique canonical ID or boundary confirmation in TV-600; **WITHHELD** = not an eligible alternative. City-name lists do not provide canonical IDs. Airports require dated identity and reviewed physical location. No proposal row is marked approved and no UUID is generated or guessed.

| Criterion | Type | Key | Resolution | Note |
|---|---|---|---|---|
| andorra | TERRITORIAL_UNIT | `AND` (fixed ISO) | KEY EXISTS (`iso-territories.json` mapKey) | Resolve its canonical ID; only independent fixed-ISO evidence, never propagation |
| andorra | CITY | Andorra la Vella | KEY EXISTS (world capitals list) | Resolve the approved visible city ID (OD-11) |
| catalonia | AIRPORT | LEBL, LEGE, LERS, LEDA | LOOKUP | BCN, GRO, REU, ILD: confirm dated identity, physical coordinates and scoped admission |
| catalonia | CITY | Barcelona; Girona, Tarragona | LOOKUP | Barcelona is listed in top cities; resolve its ID, and independently confirm visibility and IDs for the others (OD-11) |
| catalonia | ATTRACTION | Sagrada Família basilica; Montserrat Monastery | WITHHELD | `sagrada-familia` maps to UNESCO 320, a serial property, not proof of a basilica visit. Montserrat has a candidate-preview key, not an approved canonical attraction. Require an independently reviewed single-site target or the separately reviewed side-specific adapter from the evidence contract. Neither counts as proposed roster evidence today. |
| valencia | AIRPORT | LEVC, LEAL, LECH | LOOKUP | VLC, ALC, CDT; confirm actual location and language-area scope |
| valencia | CITY | Valencia, Alicante | LOOKUP | Valencia is listed in top cities. Resolve canonical ID, visibility and inclusion in the reviewed boundary for each target. |
| balearics | AIRPORT | LEPA, LEIB, LEMH | LOOKUP | PMI, IBZ, MAH |
| balearics | CITY | Palma, Ibiza | LOOKUP | Visible-city status |

Excluded by design: LEU/LESU (Seu d'Urgell) for Andorra (airport is in Spain); MAD; Murcia airport; any Spain-only evidence; Pyrenean overflights.

### Seven-locale working labels (unreviewed; native review required, no review is claimed)

| Locale | Title | andorra | catalonia | valencia | balearics |
|---|---|---|---|---|---|
| en | Catalan Quartet | Andorra | Catalonia | Valencian Community | Balearic Islands |
| pl | Katalońska czwórka | Andora | Katalonia | Wspólnota Walencka | Baleary |
| de | Katalanisches Quartett | Andorra | Katalonien | Valencianische Gemeinschaft | Balearen |
| es | Cuarteto catalán | Andorra | Cataluña | Comunidad Valenciana | Islas Baleares |
| fr | Quatuor catalan | Andorre | Catalogne | Communauté valencienne | Îles Baléares |
| it | Quartetto catalano | Andorra | Catalogna | Comunità Valenciana | Isole Baleari |
| pt | Quarteto catalão | Andorra | Catalunha | Comunidade Valenciana | Ilhas Baleares |

### Proposed tier and TP (OD-05)

- **Recommended: COMMON, trophy bonus 25 TP.** Follows the TV-349 convention (≤4 members → COMMON), and a four-region set is reachable with one confirmed STAY or visit per region.
- Alternative for owner choice: UNCOMMON, 50 TP, because Andorra needs fixed-ISO evidence and has no airport.
- Entity TP is unchanged. Region criteria pay nothing individually.

### Overlap disposition

No identical Catalan seal was found in `country-seals-proposal.json` or `curiosities.json` (checked by search, not a full audit). Andorra as a country is already collectible under existing country sets; that evidence is shared, not duplicated. TV-609 must confirm that no existing seal/Curiosity completes on the same four-member condition.

## 3. Withheld appendix

All other candidate series in the spec §B (Basque Trails, Galician Roots, Occitan Arc, Celtic Six, French Footsteps, German Trails, Italian Echoes, Dutch & Frisian, Sámi North, Nordic Island Voices, Low Countries' Caribbean Voices, Cantonese Arc, Mandarin Trails, Tamil Triangle, Bengali, Punjabi, Himalayan, Kurdish, Amazigh, Andean, Mayan, Pacific, Creole, Borderland, African Language Trails) are **withheld**: no roster, IDs, sources or tier are proposed here and TV-603 owns their curation. Known blockers carried forward, denominators intact:

| Series / criterion | Reason withheld |
|---|---|
| Catalan: Northern Catalonia, La Franja, Alghero | Traditional-language, not co-official; not part of this edition |
| Catalan: any Valencian target outside the Valencian-speaking area | Scope unverified |
| Catalan: Sagrada Família, Montserrat and other unreviewed attractions | No approved single-site canonical target or required side-specific evidence; a serial or candidate-preview key is not enough |
| Basque (Navarre zone, French side), Occitan, Sámi (Kola), Kurdish, Himalayan | Legal status mixed, transboundary/side-ambiguous, or safety review needed |
| Low Countries' Caribbean (BES) | BES is not evidence of Bonaire; Papiamento overlaps ABW/CUW, needs overlap review |
| Nordic Island Voices (ALA) | Would duplicate the existing Swedish ALA grant unless reviewed |

## 4. Rule fixtures (table-driven; for TV-609 review and TV-612 tests)

| # | Facts | Expected |
|---|---|---|
| 1 | STAY landing at LEBL | catalonia collected; Barcelona not visited, no country credit change |
| 2a | DATE_ONLY landing at LEBL then same-local-day LEBL departure, no override (RV-02) | not collected (TRANSIT) |
| 2b | Timed LEBL arrival and same-airport departure on the same local day, elapsed stay equal to or above the configured threshold, no override | catalonia collected (STAY); a shorter stay is TRANSIT |
| 2c | The same DATE_ONLY facts as 2a, explicitly overridden to COUNT | catalonia collected; explicit TRANSIT does not qualify |
| 3 | Take-off only from LEBL; PLAN-only; ground-only; cancelled | not collected |
| 4 | STAY at LEBL and confirmed Girona visit | catalonia collected once; two alternatives, one criterion |
| 5a | Confirmed direct visit to a synthetic, independently verified single-site Catalonia target | catalonia collected, no airport needed |
| 5b | Evidence names only the UNESCO 320 parent or a child achievement without an approved direct regional target | no criterion collected from that evidence |
| 6 | LESU (Spain) STAY | andorra not collected |
| 7 | Spain country visit, or MAD STAY | no criterion collected |
| 8 | An alternative actually included in the edition roster has a missing or ambiguous canonical ID | edition withheld, denominator stays 4; withheld research leads never enter the roster |
| 9 | All four criteria collected from first completion | one trophy, one bonus TP, one `trophyKey` |
| 10 | Second identical completion path or alias | linked reference; no second award |
| 11 | Last evidence for a criterion deleted, later transit override, or onward flight imported | criterion lost, trophy revoked |
| 12 | Restore of the deleted source | trophy re-qualifies, no duplicate award or TP, quiet |
| 13 | Correct a visit that supported only one criterion; a second valid fact independently supports a different criterion | only the affected criterion’s result changes |
| 14 | v1 already awarded; v2 has a corrected label but the same qualifying condition | the same key remains; no additional TP or reveal |
| 15 | v1 is approved and still qualifies; proposed v2 changes a member or the denominator without an approved transition | v2 remains withheld; v1 is evaluated against its own qualifying evidence |

**Existing evidence coverage:** `RegionalPresenceEvaluatorTest` uses synthetic IDs and covers DATE_ONLY and landing overrides, alternative evidence, disallowed evidence and one criterion's recomputation after a transit override is removed. It does not test the live roster, deleting and restoring an activity, awards, balances or reveal behavior.

**Required follow-ups:** TV-600 validates actual identity, geography, confirmed roster and withholding (5b/8). TV-601 tests repository evidence and projection, including the timed boundary and overrides (2a–2c), deletion/restore, onward imports and the independent evidence in 13. TV-612 separately tests award-key deduplication, scoring, revocation and quiet restore (9–12, 14–15): verify trophy state, the TP balance before deletion/after deletion/after restore, and that restoration emits no duplicate reveal.

## 5. TV-609 approval checklist

- [ ] Edition `RV-2026-1`, trophy key `regional_voices.catalan_quartet`, criteria `rv.cat.*`, denominator 4.
- [ ] Tier and TP: COMMON/25 (recommended) or UNCOMMON/50.
- [ ] TV-600 resolved every accepted roster target with a canonical ID, source date, boundary version and rights. Keep unresolved research leads out of the roster, and withhold the full edition if a fixed criterion remains unresolved; never reduce the denominator.
- [ ] Valencian-speaking-area scope decided per target.
- [ ] Overlap disposition confirmed against existing seals and Curiosities; record the exact v1 → v2 key/eligibility/TP policy before any changed edition is activated.
- [ ] Seven-locale labels native-reviewed.
- [ ] Unresolved evidence: KEY EXISTS and LOOKUP are not approvals. No publishing, flags or awards change under this ticket.

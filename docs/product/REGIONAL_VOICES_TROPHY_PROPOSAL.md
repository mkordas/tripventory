# Regional Voices completion trophy: proposal (TV-606)

**Status: PROPOSAL, not approved, not published.** Docs only. Approval is TV-609; publication is TV-612. This adds no code, flag, region row, entity, synthetic visit, scoring rule or award. It applies OD-44 (TP only for a completed verified fixed-criterion collection, never for an individual region) and OD-05 (trophy tiers). Evidence semantics are those of [Regional Voices](NEXT_HORIZON_REGIONAL_VOICES.md) §A/§A.1, implemented by `RegionalPresenceEvaluator` on top of `FootprintPolicy`. Example places in the candidate spec are research leads, not approved members.

## 1. Rules applying to every edition

1. **Edition header.** An edition is frozen: `editionId`, `trophyKey`, `editionVersion`, criteria roster, per-criterion source URL/date/boundary version/rights, review date. Changing a member, source or denominator is a new edition (new owner approval), never a live edit.
2. **Completion.** OR across the typed alternatives of one criterion; AND across the whole fixed roster. One qualifying alternative collects a criterion; the same criterion counts once.
3. **Qualifying evidence only** (reuses the evaluator, no second classifier): confirmed STAY landing at an airport physically in the region (`landings[flightId] == STAY`, actual arrival airport, so diversions follow the airport actually landed at); non-transit confirmed road-trip stop; confirmed visit of an approved visible CITY or curated ATTRACTION; an independently resolved fixed-ISO territorial unit for a whole-territory criterion.
4. **Never qualifying:** takeoff-only, TRANSIT/`FLOWN_TRANSIT`, ground-airport-only, PLANNED/unconfirmed/cancelled, raw route geometry, centroid/proximity/marketing name, country-only evidence for a subregion, generic ancestor propagation, attraction-achievement parent credit, non-visible cities (OD-11).
5. **Unknown is withheld, not unvisited.** A criterion with a missing, ambiguous or unverified canonical ID, or transboundary/side-ambiguous target, goes to the withheld appendix. If any criterion of an edition is unresolved, the **whole edition is withheld**; the denominator is never silently shrunk.
6. **Award.** One-shot, one `trophyKey`, paying the OD-05 trophy bonus of the approved tier. No individual regional TP, no regional entities, no entity TP change (FP-04 unchanged). Exact aliases of one completion share one award key.
7. **Overlap.** An edition identical in completion to an existing seal/Curiosity is a linked progress reference or withheld, never a second award. Comparable (not identical) completions may both award only if TV-609 records it explicitly. Evidence is shared, so no second visit is required.
8. **Revocation and restore.** Recomputed at read time from current facts. Losing the last supporting source (deletion, correction, later transit override, imported onward flight, threshold change) revokes the criterion and the trophy. Restore re-qualifies the same `trophyKey`, quietly, without a duplicate award or TP. Correcting a place visit removes only evidence it actually supported.
9. **Privacy/safety.** Region status is not a claim about any individual; no ethnicity or fluency inference; no passive GPS; restricted or unsafe areas are withheld.

## 2. Proposed edition: `RV-2026-1 / regional_voices.catalan_quartet`

Fixed roster of four criteria. Denominator 4. Language: Catalan (ISO 639 `ca`); Valencian is the recognized local name of the same language (it is not a separate 5th criterion).

| Criterion ID | Region | Legal status | Source (entry point) |
|---|---|---|---|
| `rv.cat.andorra` | Andorra | OFFICIAL_REGION (sole official language of the state) | [Catalan legal framework](https://llengua.gencat.cat/en/el-catala/marc-legal/) |
| `rv.cat.catalonia` | Catalonia | OFFICIAL_REGION (co-official) | [Spain official languages](https://mptmd.gob.es/en/portal/politica-territorial/autonomica/lenguas-cooficiales) |
| `rv.cat.valencia` | Valencian Community | OFFICIAL_REGION (co-official, Valencian-speaking area only) | same |
| `rv.cat.balearics` | Balearic Islands | OFFICIAL_REGION (co-official) | same |

Source date and boundary version are left `PENDING-TV-600`; they must be recorded when TV-600 resolves the catalogue. This proposal does not assert them.

### Roster of typed canonical alternatives

Resolution column: **VERIFIED** = key exists in this repository today; **LOOKUP** = typed key that TV-600 must resolve to exactly one existing ID (airport ident/dated lineage, visible city ID) and verify against authoritative geometry. Airport/city rows are not in repository resources, so none is claimed resolved; no UUID is generated or guessed.

| Criterion | Type | Key | Resolution | Note |
|---|---|---|---|---|
| andorra | TERRITORIAL_UNIT | `AND` (fixed ISO) | VERIFIED (`iso-territories.json` mapKey) | Only via independent fixed-ISO evidence, never propagation |
| andorra | CITY | Andorra la Vella | LOOKUP | Only if it is an approved visible city (capital) |
| catalonia | AIRPORT | LEBL, LEGE, LERS, LEDA | LOOKUP | BCN, GRO, REU, ILD; physical location verified |
| catalonia | CITY | Barcelona, Girona, Tarragona | LOOKUP | Visible-city status per OD-11 |
| catalonia | ATTRACTION | `sagrada-familia` | VERIFIED (slug in catalogue) | Montserrat: slug not found, LOOKUP |
| valencia | AIRPORT | LEVC, LEAL, LECH | LOOKUP | VLC, ALC, CDT; confirm actual location and language-area scope |
| valencia | CITY | Valencia, Alicante | LOOKUP | Valencian-speaking area scope must be reviewed per target |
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
| Catalan: Montserrat and other attractions | No catalogue slug found |
| Basque (Navarre zone, French side), Occitan, Sámi (Kola), Kurdish, Himalayan | Legal status mixed, transboundary/side-ambiguous, or safety review needed |
| Low Countries' Caribbean (BES) | BES is not evidence of Bonaire; Papiamento overlaps ABW/CUW, needs overlap review |
| Nordic Island Voices (ALA) | Would duplicate the existing Swedish ALA grant unless reviewed |

## 4. Rule fixtures (table-driven; for TV-609 review and TV-612 tests)

| # | Facts | Expected |
|---|---|---|
| 1 | STAY landing at LEBL | catalonia collected; Barcelona not visited, no country credit change |
| 2 | Same-day landing at LEBL then departure (RV-02) | not collected (TRANSIT) |
| 3 | Take-off only from LEBL; PLAN-only; ground-only; cancelled | not collected |
| 4 | STAY at LEBL and confirmed Girona visit | catalonia collected once; two alternatives, one criterion |
| 5 | Confirmed `sagrada-familia` visit only | catalonia collected, no airport needed |
| 6 | LESU (Spain) STAY | andorra not collected |
| 7 | Spain country visit, or MAD STAY | no criterion collected |
| 8 | Alternative with missing/ambiguous canonical ID | edition withheld, denominator stays 4 |
| 9 | All four criteria collected from first completion | one trophy, one bonus TP, one `trophyKey` |
| 10 | Second identical completion path or alias | linked reference; no second award |
| 11 | Last evidence for a criterion deleted, later transit override, or onward flight imported | criterion lost, trophy revoked |
| 12 | Restore of the deleted source | trophy re-qualifies, no duplicate award or TP, quiet |
| 13 | Correcting a visit that supported only one criterion | only that criterion recomputed |

Fixtures 1–7 and 11–12 mirror the existing `RegionalPresenceEvaluatorTest` semantics; 8–10 and 13 need the TV-612 award layer.

## 5. TV-609 approval checklist

- [ ] Edition `RV-2026-1`, trophy key `regional_voices.catalan_quartet`, criteria `rv.cat.*`, denominator 4.
- [ ] Tier and TP: COMMON/25 (recommended) or UNCOMMON/50.
- [ ] TV-600 resolved every LOOKUP key above with source date, boundary version and rights; any unresolved target moves to the withheld appendix before approval.
- [ ] Valencian-speaking-area scope decided per target.
- [ ] Overlap disposition confirmed against existing seals and Curiosities.
- [ ] Seven-locale labels native-reviewed.
- [ ] Unresolved evidence: none of the LOOKUP rows above may be treated as approved; no publishing, flags or awards change under this ticket.

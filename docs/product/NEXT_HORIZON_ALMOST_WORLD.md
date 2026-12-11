# The Almost World / Świat po drodze (PI-04)

[Shared contract](NEXT_HORIZON.md) · [Mockups](next-horizon-art/14-almost-world.svg) · [Fixtures](almost-world-fixtures.json). Airport contact, unresolved evidence, route proximity and future potential are distinct; never one visited/almost counter. Private, no new TP/trophy, no pressure to collect.

| ID | EN / PL | Implementation |
|---|---|---|
| AW-01 | Airport-only Atlas / Atlas przesiadek | Country shelf from actual eligible airport endpoints minus actual collected lens units. |
| AW-02 | The Familiar Hub / Znane lotnisko, niepoznany kraj | Distinct actual transit landings per airport, e.g. DOH 4. |
| AW-03 | The Other Layer / Druga warstwa świata | Optional existing map hatch/outline for same shelf IDs, legend. |
| AW-04 | Two Sides of a Stamp / Dwie strony pieczątki | Airport collected vs country outside collection. |
| AW-05 | The Missing Stamp / Brakująca pieczęć | Encountered country is last missing approved member, e.g. Iceland/KEF, Nordic Five 4/5. |
| AW-06 | Almost Complete / O krok od kolekcji | Other missing members with airport history; actual count unchanged. |
| AW-07 | Unfinished Chapters / Otwarte rozdziały | Existing same-day/borderline review prompts in context. |
| AW-08 | Route Echoes / Ślady po drodze | Existing imported GPX candidate, not visit. |
| AW-09 | Nearby, Not Visited / Blisko, niezaliczone | Existing curated near-destination proposal, not actual route. |
| AW-10 | The Almost Timeline / Historia po drodze | Earliest/latest known contacts, repeats, date precision. |
| AW-11 | From Almost to Collected / Z drogi do kolekcji | Contextual line on real confirmed transition in World Reveal. |
| AW-12 | Over the World / Nad światem | Separate deferred actual track analytics, never visits. |

## Read model

One coherent footprint and selected personal lens; actual eligible completed flown endpoints under existing policy, actual diverted airport, never planned/cancelled/deleted. Do not infer eligibility from a raw status string alone. Resolve endpoint territorial membership by existing canonical lens mapping; unknown/excluded omitted from count. Group by lens ID, subtract actual collected IDs; independent qualifying visit suppresses gap. Dedup stable endpoint IDs (segment ID + endpoint role); count distinct transit landings/arrivals/departures separately. Contradictory duplicate evidence invalidates the affected summary, never choose an arbitrary first value. Reason from existing policy: transit, departure-only, explicit unresolved or other known nonqualifying; unknown neutral, no invented layover. Mixed reasons retain per-event evidence. OD-03/RV-02 unchanged; 6–12h borderline counted stay stays counted, review separate. Detail actual gap duration only with matching reliable times. Open existing explicit correction/override if requested; “leave as transit” valid. Recompute on edits/deletion/lens/override/import; no stored almost flag. Unknown reason can show factual airport contact, not a counted transit. One bounded projection, no global scan, TV-291.

## Presentation

Explore/Countries compact 3–4-column tiles/rows, flag/airport code, reason/count, evidence link; at most 3 on Overview, hide empty. Map off by default, actual fill unchanged, hatch/outline only same resolved IDs, legend and accessible list for small territories. No new maps or straight-line tracks.
Sets: intersect approved canonical missing members with contact via approved mapping (not raw personal lens IDs); aliases dedup, 4/5 stays 4/5. LW-14 for several sets; no travel recommendation.
Timeline: dates at supported precision; year-only “2018 and 2024”, no exact elapsed duration. AW-11 comparable actual before/after user confirmation only; correction/lens/catalogue changes quiet; existing reward once, no extra trophy. Future Unlocks may link historical context separately, no count mixing.

## Proximity and tracks

TV-254/279 existing GPX candidates (dwell >20 min within 3km, landmark within 1km per documented producer; verify actual semantics); use existing proposal output, point role, defensible distance only. TV-256 near-destination Rare..Mythic/UNESCO within 80km of multi-day stay; label destination proximity separately, not traveled route. Dismissed/collected/unsupported omitted, no bulk confirm, no new radius scan; open existing proposal review and explicit side/date confirmation. No city backfill outside OD-11. No passive GPS.
AW-12 deferred: approved lawful actual track with verified flight association, position quality, coverage/rights; no great-circle/published/estimated route as actual. Indexed segment/polygon crossing, antimeridian/boundary uncertainty, partial tracks labelled. “Track crosses mapped territory” not official airspace unless geometry supports it; no landing/visit/contact credit or public raw track.

## Delivery and acceptance

AW-01/04 first XS/S; AW-02/05/06/10 S; AW-03 S/M renderer; AW-07/08/09 S/M existing prompt context; AW-11 S/M actual delta; AW-12 M/L later approval. One read model for shelf/map/set/detail; no new tab, inference engine or tables. Copy: “Places in your history, outside your collection” / “Miejsca w Twojej historii, poza kolekcją”; “Why it doesn't count” / “Dlaczego się nie liczy”; “Near a recorded route” / “Blisko zapisanej trasy”; “Not a confirmed visit” / “To nie są potwierdzone odwiedziny”. Neutral, not missed/failed.
Test grouping/dedup/independent visit/diversion/departure-only/mixed/unknown, lens/excluded/override/date-only/borderline, removal of last evidence, canonical set gap, dismissed candidates, no overflight from arc, actual transition and stale/1000+ flights; no new TP/visits.

# The Almost World — The world you've brushed past

**Polish:** Świat po drodze. Detailed PI-04 proposal for [Discovery Lab](NEXT_HORIZON_DISCOVERY_LAB.md), integrating existing footprint, Discovery Inbox, Country Seals, Memory Hunt and Future Unlocks. No new GeoEntity, visited-country definition, rarity tier, TP, passive tracking or travel planner. A private evidence-based companion to the actual atlas, not a second collection economy.

![Six conceptual screens: the almost world](next-horizon-art/14-almost-world.svg)

## 1. Product principle: contact is not collection

A traveler may have landed at an airport in a country without collecting that country, passed close to a curated landmark on a recorded road trip, or left an open question about a historical stay. Each is interesting for a different reason. They are **not equivalent evidence** and must not be merged into a single count of countries visited or almost visited.

Use the existing personal country lens for the main country shelf and show its name. Distinguish:
- **Confirmed airport contact:** an actual eligible flown landing/takeoff at a known airport, with no qualifying collected country under current policy. Reason can be transit, departure-only or other explicit policy reason.
- **Unresolved evidence:** an existing genuine Discovery Inbox proposal or explicit unsupported/ambiguous classification. Do not invent a proposal or cast doubt on an already-counted country.
- **Route proximity:** existing approved Tier C GPX/near-destination proposals, separately labeled by the kind of evidence. A nearby recorded point does not prove a visit.
- **Future potential:** existing Future Unlocks scenario for an explicit saved PLANNED flight. Never a historical encounter; optional separate link only.

Collected, uncollected, unresolved, planned, and unavailable remain separate states. A planned trip, cancelled flight, straight line between airport endpoints, representative catalogue coordinate, aircraft overflight, and editorial similarity do not establish physical presence or a country encounter. No automatic check-ins, no XP or achievement for being close, no pressure to complete the shelf.

## 2. Twelve implementation ideas

| Ref | EN / PL | What the user sees | Evidence | Relative scope |
|---|---|---|---|---|
| AW-01 | Airport-only Atlas / Atlas przesiadek | Country tiles with transit/airport-only reason and airport codes | Actual eligible endpoint and canonical uncollected state | XS/S |
| AW-02 | The Familiar Hub / Znane lotnisko, niepoznany kraj | “4 recorded transits at DOH; Qatar is outside your collection” | Distinct actual classified landing episodes, known airport identity | S |
| AW-03 | The Other Layer / Druga warstwa świata | Optional hatched country layer over existing map, with clear legend | Same shelf IDs and current lens; no new geography inference | S |
| AW-04 | Two Sides of a Stamp / Dwie strony pieczątki | Airport already collected, country outside collection | Existing airport state and corresponding territorial policy | XS/S |
| AW-05 | The Missing Stamp / Brakująca pieczęć | An encountered country is the last uncollected member of an approved group | Exact set difference and qualifying country gap | XS/S |
| AW-06 | Almost Complete / O krok od kolekcji | “3 of 5 collected; one other member appears in your airport history” | Intersection with missing members, no extra progress | XS/S |
| AW-07 | Unfinished Chapters / Otwarte rozdziały | Existing same-day/borderline stay prompts in context | TV-256 proposal IDs and authoritative review status | XS/S |
| AW-08 | Route Echoes / Ślady po drodze | A reviewed landmark candidate close to an actually recorded route/dwell cluster | Existing TV-254/279 GPX proposal with provenance | S/M |
| AW-09 | Nearby, Not Visited / Blisko, niezaliczone | Optional curated wonders near a recorded multi-day stay | Existing TV-256 near-destination proposal, not actual distance traveled | XS/S |
| AW-10 | The Almost Timeline / Historia po drodze | First/latest known airport-only contact and recorded repeats | Actual qualified endpoints, date precision | S |
| AW-11 | From Almost to Collected / Z drogi do kolekcji | Real new country unlock that previously had airport-only evidence | Comparable actual before/after state in World Reveal | S/M |
| AW-12 | Over the World / Nad światem | Optional separate flight-track geography, never visited progress | Actual licensed track geometry, not estimated great-circle path | M/L, defer |

AW-01/02/03/04/05/06/10 are alternate presentations of one read model, not seven independently persisted features. AW-07/08/09 reuse existing prompts and dismissals, not a new inference engine. AW-11 reuses actual World Reveal. AW-12 is optional research, not MVP. No requirement to add a new public map, notification queue, external API or collect real tracks.

## 3. Airport-only Atlas: the strongest MVP

One compact shelf in Explore/Countries, linked from Overview only when useful. Use 3–4 compact columns at normal mobile width, or rows if names/qualifiers do not fit. Keep distinct from visited and unvisited catalogue filters. Show at most three previews on Overview and an explicit "See all". If empty, hide the card; do not make a goal out of having zero gaps.

```text
THE ALMOST WORLD                     3 countries
Airports in your history, countries outside your collection

 Qatar          Singapore       Türkiye
 DOH            SIN             IST
 4 transits     1 transit       Departure only

[ See the evidence ]   [ View country collection ]
```

All examples are synthetic. Counts only use actual distinct eligible events; no assumed connection based on two airport codes, no count of plane changes if actual paired connection not known. Use "transit landings" rather than "layovers" unless a matching onward segment actually exists. Departure-only is not transit; show independently. If multiple endpoints at same country, one country card with expandable airport rows. Airport can be collected even when country is not. If an independent qualifying visit exists, suppress that country's gap regardless of how many transits remain. Actual transit statistics remain accessible in Flights.

**Algorithm (read-time):**
1. Read one coherent authoritative footprint and collected country IDs for the current personal lens; use actual non-cancelled completed eligible airport endpoint facts, including actual diversion endpoint, never planned scheduled arrival. Use existing canonical status and evidence.
2. Resolve each endpoint's territorial membership through approved mapping and selected lens (OD-04 and existing overseas/constituent rules). If mapping is unknown or not eligible for lens, omit from counted country shelf; optionally provide explicit existing evidence-review action, not an invented missing country. Do not treat parent state as visited or missing from territorial proximity.
3. Group by canonical lens unit ID. Subtract the actual collected IDs, preserving reasons per source event rather than collapsing all events to "transit".
4. Classify from existing policy output: TRANSIT, DEPARTURE_ONLY, EXPLICIT_UNRESOLVED (only if actual policy status exists), OTHER_KNOWN_NONQUALIFYING. These are presentation reason names, not new authoritative enums. If no reason exists, use neutral "Airport recorded; country not collected" with evidence, never guess. Do not reinterpret OD-03 threshold or RV-02 DATE_ONLY default.
5. Deduplicate stable segment/event IDs; count distinct transits, arrivals, departures separately. For multiple reasons, show most informative accurate summary plus details; no fake "all visits were transit" claim. Sort by number of recorded transit landings if desired, then by localized name with stable ID tie-break; no risk or booking recommendation.
6. Recompute from current footprint after correction, deletion, import, independent visit, override, lens or catalogue changes. No stored "almost country" flag. Use existing privacy and stale/offline behavior; fail closed if baseline not coherent.

Detail for Qatar: DOH, four actual transit landing records, local dates only at supported precision; “Why this doesn't count” opens the existing reason/evidence. For a known threshold-excluded landing, display actual recorded gap only if timings and matching departure are reliable. A 6h–12h borderline prompt may already be counted under canonical policy; expose it only in existing review context, never force it into the uncollected shelf. DATE_ONLY same-day onward uses RV-02 and next-day/no-onward defaults remain authoritative. Do not create a new threshold or infer a stay from a transfer between different airports. No manual override shortcut that rewards a tap; open existing explicit confirmation/override flow only if the user wants to correct a record. "Leave as transit" is equally valid. Dismissals follow existing Discovery Inbox behavior; no prompts to visit more countries.

## 4. A beautiful alternate map layer

"The Other Layer" is an optional state of the existing personal map, not a new route engine. Use actual collected fills unchanged; airport-only countries use a subtle neutral diagonal hatch with outline, uncollected without contact use ordinary base style. Legend:
- Collected / W kolekcji
- Airport recorded, country outside collection / Lotnisko w historii, kraj poza kolekcją
- Other / Pozostałe

Unresolved and planned states never get the historical contact hatch just because they are unresolved/planned. No official boundaries reconstructed from coordinates; use existing map keys, selected country lens and renderer. Small territories not visible in overview remain accessible in list. If renderer cannot support hatching cheaply, use a distinct outline plus textual legend. Never depend on color alone. Don't display estimated flight arcs as actual track geography; tapping hatch opens the same country detail. Layer is off by default and optional; no network map provider. Public export excluded in MVP (OD-07).

## 5. The Missing Stamp and Almost Complete

A high-value collector story rather than a booking recommendation. Reuse approved World Set/Country Seal member IDs, current actual completion, and the lens-independent canonical membership necessary for that set. Do not directly intersect personal lens IDs with canonical set membership: resolve both through the approved mapping for the set, suppress unknown mappings. Proposed Country Seals are not eligible in runtime until approved.

Example: Nordic Five (4/5 actual; Iceland is the only missing member and has an actual transit landing in history). A small greyed/outlined emblem, four actual filled stamps, one outline with airport contact dot. “One member remains. Iceland appears in your flight history, but is outside this collection.” Existing actual count stays 4/5, no extra point or partial credit. If two missing members have contact, display both, no 4.5/5. A group may complete with no airport encounter at all via existing qualifying travel; do not imply this is the only way.

```text
THE MISSING STAMP
Nordic Five                     4 / 5 collected
● ● ● ● ○
Iceland · KEF appears in your recorded transit history
[ View collection ]    [ Why it doesn't count ]
```

If one missing member belongs to several nearly complete sets, existing The Missing Link shows a single country card with related sets; deduplicate both group IDs and aliases. No suggestions to take an unnecessary flight, change threshold, or cross borders for points. Use “in your history, outside your collection” not “wasted opportunity”.

## 6. Route Echoes and Nearby, Not Visited

**Two distinct evidence types:**
- TV-254/279: actual user-imported GPX with existing approved candidate output (dwell clusters >20 min within 3 km, landmark candidates within 1 km under existing spec; verify actual current producer semantics before implementing). Reuse producer output, not new hardcoded distance rules in UI. Show “Near a recorded route” and source type, distance only if existing producer exposes a defensible estimate and point role. Distinguish proximity to a recorded point/segment from proximity to a representative catalogue point. No claim user saw, entered, climbed or visited attraction.
- TV-256: existing approved near-destination proposals for Rare..Mythic/UNESCO wonders within 80 km of multi-day destination stays. This is proximity to a recorded destination reference, **not** to the user's traveled route. Display “Near a recorded destination” separately. No numeric likelihood, no automatic visits, no repeated pressure. If existing data unavailable or proposal dismissed, omit. Existing user-confirmed eligible visit removes candidate from default uncollected shelf.

Tap a row → existing Discovery Inbox review or candidate check-in with its own date/evidence/territorial side confirmation. User may skip, dismiss or reject. No bulk confirm. If user already has an attraction collected, show no default candidate; optional new repeat visit remains existing manual flow. For non-curated cities no visible progress or forced backfill (OD-11). Do not apply a generic radius to every GeoEntity or scan all world landmarks. Use existing indexed bounded candidate queries and dismissal store. Keep private route details and GPS out of share snapshots. No new passive GPS collection.

## 7. Almost Timeline and closure

On country detail show earliest/latest known actual airport contact and count of qualifying transit landings. “Recorded in 2018 and 2024” is truthful for year-only records; do not compute exact elapsed days from partial dates. Undated facts appear with "Date unknown", never guessed. No date-based ordering of overlapping intervals as exact; use existing timeline display semantics.

On actual new country qualification, World Reveal can optionally add a small contextual line:
**EN:** From airport-only to collected. / **PL:** Z historii lotów do kolekcji.
If comparable before/after actual projections show an uncollected country with previous airport contact becoming collected, use same existing country emblem and one nonblocking batch animation; no separate trophy/TP or second popup. Reuse Collector's Moment. If a correction or changed threshold/lens caused eligibility rather than a new confirmed travel action, update state quietly with factual explanation, no celebration of a new trip. No durable transition history required; optional later historical view only if approved existing timeline can reconstruct comparable versions. No claim user visited a country for the first time in life.

Future Unlocks can optionally indicate an existing airport-only country as a conditional new country for a saved planned flight, linking the actual reason. No route suggestion, airline recommendation, conversion percentage or predicted stay from a missing onward leg. Planned preview remains separate from historical shelf and does not increase its count.

## 8. Over the World: attractive but intentionally deferred

There is a tempting visual idea: a separate map of airspace crossed during real recorded flights. Do not implement from airport pair great-circle arcs, straight lines, published nominal routes or guessed routings. They are not actual tracks. Only consider an opt-in existing imported or separately approved lawful licensed flight track whose flight association, timestamps/position quality, coverage and rights are verified. No live tracking needed.

If approved later: compare actual track segments with appropriate versioned geography polygons using indexed spatial operations, respecting antimeridian, uncertainty, missing sections, airspace versus territorial-ground distinction, altitude and boundary ambiguity. A geometry crossing is at most "recorded track crosses mapped territory", not a verified airspace claim unless official airspace geometry supports it; no landing/visit/contact credit and no combined Almost World country count. Partial tracks labelled partial; missing track means unavailable. Keep user location and exact routes private, no sensitive overflight inference or rewards. Separate route-only illustration and aggregate label; no new data provider or storage without owner decision. This is an optional aviation analytics experiment, not part of PI-04 MVP.

## 9. EN / PL copy and visual rules

| Surface | EN | PL |
|---|---|---|
| Feature | The Almost World | Świat po drodze |
| Lead | Places in your history, outside your collection. | Miejsca w Twojej historii, jeszcze poza kolekcją. |
| Country shelf | Airport-only countries | Kraje znane z historii lotów |
| Transit | Recorded transit only | W historii tylko tranzyt |
| Departure | Departure recorded; country not collected | Zapisany wylot; kraj poza kolekcją |
| Evidence | Why it doesn't count | Dlaczego się nie liczy |
| Collection | One member remains | Brakuje jednego kraju |
| GPX | Near a recorded route | Blisko zapisanej trasy |
| Stay context | Near a recorded destination | W pobliżu zapisanego celu podróży |
| Proposal | Not a confirmed visit | To nie są potwierdzone odwiedziny |
| Dismiss | Not now | Nie teraz |
| Actual transition | From airport-only to collected | Z historii lotów do kolekcji |
| No entries | No airport-only countries in your recorded history | W zapisanej historii nie ma takich krajów |

Prefer “Świat po drodze” to literal “Prawie świat” or “Niezaliczony świat”. Avoid “missed”, “failed”, “wasted”, “you were right there”, “you should have visited”. Use compact country tile, flag + known airport code, neutral status outline, count and one action. No amber urgency or grey text below contrast threshold. Distinguish real state, candidate and hypothetical with words and shape, not just color. EN/PL editorial draft; other five locales reviewed against existing packs, plural/grammar and accessible labels. Large font wrapping, reduced motion and keyboard support. No recurring animation or notification.

## 10. Delivery options and cost

| Option | Scope | Complexity hypothesis | Recommendation |
|---|---|---|---|
| A — Minimal shelf | AW-01/04: derive from existing endpoint/projection, detail link | XS/S if existing DTO carries reasons | Ship first |
| B — Collector depth | AW-02/05/06/10: aggregation + exact existing set diff + date-aware detail | S | Strong second slice |
| C — Alternate map | AW-03: existing renderer style/legend, no new geometry | S/M depending on renderer | Optional visual win |
| D — Recovery | AW-07/08/09: reuse approved prompt display and dismissals | S/M | Add when producer context is accessible |
| E — Actual reveal | AW-11: before/after actual transition context | S/M | Reuse existing reveal, only if baseline available |
| F — Track analytics | AW-12: actual tracks, licensed geometry and spatial validation | M/L+ | Defer pending owner/data review |

Implementation: one read-only projection of lens unit IDs, distinct source refs/reasons, counts, current revision and evidence links. Existing projection DTO extension only if needed. No independent table, duplicated footprint policy, recurring job or new tab; use one bounded O(U) projection and indexed membership lookups. Defer map/spatial features if current renderer/producer cannot provide semantics. TV-291 performance budgets apply; no full catalogue scans or per-country footprint recomputation. Existing TV-210/211/213/222/254/256/279/255 and NH-23 reuse; IDs are proposal-local, not active tickets. No client telemetry (OP-02), no raw history sent to AI.

## 11. Acceptance and synthetic cases

See [Almost World fixture proposal](almost-world-fixtures.json). Assertions describe actual behavior, not new policy:
- Confirmed airport transit with no independent country visit appears once, airport already collected, no country/TP increment. Multiple transit landing IDs deduplicate. Departure-only distinguished from transit. Actual diverted endpoint used; cancelled/planned excluded.
- Independent qualifying country visit suppresses shelf; correction/removal restores gap only if remaining actual airport evidence still exists. Unapproved or lens-excluded territory cannot become counted gap. Same-day DATE_ONLY and next-day/no-onward follow RV-02; explicit COUNT/TRANSIT overrides respected. Borderline counted stay remains counted.
- Mixed reasons and multiple airports show accurate summary; unknown reason stays neutral; no invented layover/duration. Actual and forecast never mix.
- Exact approved set difference, aliases deduplicated; potential seal still incomplete. No automatic grants or change to DNA/canonical rank/TP. No new achievement for transit-only or proximity.
- GPX/near-stay candidate only from existing supported producer; unknown/unsupported/dismissed omitted; no automatic check-in, no straight-line route inference; distinct labels and date precision.
- Actual transition only when comparable actual before/after states and real confirmed user action; no new claim on duplicate/retry or policy change. No second celebration.
- Isolation, deletion, stale cache, local date precision, accessibility, localization, narrow map/tile, 1000+ flights fixture; no raw itinerary or GPS in public export.

**Product decision:** ship the honest airport-only shelf, then the collector-aware Missing Stamp and route-context review. The feature makes the atlas richer without making its visited-country number less trustworthy.

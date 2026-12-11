# Future Unlocks — See what your next journey could unlock

**Polish:** Przyszłe odkrycia. Detailed NH-08/09 proposal extending [The Next Horizon](NEXT_HORIZON.md), [Country Seals](NEXT_HORIZON_COUNTRY_SEALS.md) and [The Collector's Moment](NEXT_HORIZON_COLLECTORS_MOMENT.md). The user already records planned travel; Tripventory reveals the potential collection value without asking them to plan it again. No travel planner, booking engine, live flight tracking, new scoring policy or automatic completion.

![Future Unlocks: planned flight, scenario comparison, collection completion and actual outcome](next-horizon-art/12-future-unlocks.svg)

## 1. Product promise

**EN:** Your next journey could unlock more than you think.  
**PL:** Twoja następna podróż może odkryć więcej, niż myślisz.

Immediately after saving a PLANNED flight, show one compact preview on its existing confirmation/detail surface, not a blocking popup. Keep it on the planned flight detail, and optionally expose one upcoming journey highlight in Overview when it is useful. Every projected item is visibly hypothetical. There is no celebratory animation, green completion tick, awarded TP or claimed trophy before qualifying completed travel.

The same collection becomes more exciting twice: anticipation when a flight is recorded, and real World Reveal when eligible travel facts are confirmed. If a flight is cancelled, diverted, or an intended stay does not qualify, the preview changes gracefully rather than treating the user as having failed.

## 2. Signature example: TPE → ROR

Synthetic personal baseline, not a claim about a real flight schedule or the user's history. Assume TPE already appears in the user's airport collection, ROR and Palau do not, and four other members of the proposed Micronesia Five seal are already collected. If a production Pacific Islands set exists, display its real localized name and actual membership; do not invent that set simply to make this example work. Micronesia Five here is explicitly the proposed five-state Country Seals collection (FSM, KIR, MHL, NRU, PLW), subject to approval before production.

```text
UPCOMING JOURNEY                              PLANNED
TPE · Taipei                         ROR · Palau
               ─────── ✈ ───────

FUTURE UNLOCKS
Your next journey could unlock...

  Airport           ROR                   +1
  If flown as planned

  Country           Palau                 +1
  If the landing qualifies as a stay

  [atoll seal]      Micronesia Five       4/5 → 5/5
  Could complete your collection if Palau qualifies

[ Explore potential unlocks ]   [ Flight details ]
Preview only. Nothing is collected yet.
```

The airport card is based on actual flight endpoint eligibility and the planned airport identity; “if flown as planned” is a condition, not a guarantee. A flight departure alone never grants its country. No city visit (Taipei, Koror or otherwise), attraction visit, Rock Islands visit, island experience, UNESCO site or aircraft variant is inferred from this route. Any future attraction browsing is separate from the forecast and is not included in its totals.

For a new airport with an approved rarity tier, show its existing rarity label and emblem. Do not assign ROR a rarity tier in this example. If a rare aircraft is explicitly known from supported planned data, an optional later fleet forecast can show “if this aircraft is flown”; no aircraft type or registration guessed from the route.

## 3. Two scenarios, not a probability score

Use a single clear default forecast for the recorded itinerary, with its applicable stay assumption made visible. For a single arrival with unresolved stay context, show conditional results rather than silently treating lack of an onward record as certain stay. A lightweight alternative scenario in the detail may illustrate the difference between qualifying stay and transit only where both are consistent with known constraints or explicitly labelled counterfactual assumptions. Never store this UI selection as a COUNT/TRANSIT override or a new travel record.

| Domain | Flight completed as planned, transit-only | Flight completed as planned, qualifying stay |
|---|---|---|
| New flown airport ROR | +1 if eligible and not previously flown | +1 if eligible and not previously flown |
| Country Palau (not already counted) | 0 | +1 if canonical policy qualifies it |
| Micronesia Five (illustrative) | 4/5 unchanged | 4/5 → 5/5, potential seal |
| City / attraction / UNESCO | No inference | No inference |
| Actual collection / TP | Unchanged | Unchanged |

These are scenario outputs, not guarantees, probabilities, recommended minimum connection times or advice to go landside. Respect the user's existing transit threshold (OD-03; default 360 minutes, configurable 30–1440) and supported per-landing overrides. For timed legs, use canonical timeline and stay policy, not a separate “six hours automatically means visited” formula. For DATE_ONLY history use RV-02's same-local-day onward rule and next-day/no-onward default; future preview must disclose that missing future legs may change this result. Do not fabricate times or use date arithmetic as if exact. If inputs are insufficient, present an honest unavailable/conditional state.

## 4. What is worth showing?

Keep the default card to a headline, at most three high-value rows and a link to the exact forecast details. No extra primary tab. Prioritize a potentially completed collection or approved trophy, a new country and a new airport, then other eligible progress. Rank within comparable domains using approved rarity and stable editorial order only; unknown rarity stays unknown. If there are more, show “+N more potential discoveries” with distinct identifiers, not a fake count made from overlapping categories.

| Candidate | MVP behavior |
|---|---|
| Airports | Actual planned takeoff/landing identities mapped to existing eligible collector state; distinguish newly collected airport from existing ground-visited → flown upgrade if the approved model distinguishes them. |
| Countries | Lens-specific potential qualifying entry with explicit stay assumptions and reason codes. Separate personal lens from canonical trophy baseline. |
| Country Seals / World Sets | Exact member diff and progress k/n → k'/n; only existing approved membership, no invented collections. Show “Could complete” only for not-complete → complete transition. |
| Existing approved trophies | Evaluate read-only against the scenario if supported by the real evaluator and input domains. Preview only newly qualifying stable trophy/tier transitions according to existing rules. |
| Aircraft, distance, records | Later optional when actual projection input supports it; estimated segment distance labelled, equipment conditional. Never infer airframe identity, exact flown route or user physical presence from planned data. |
| Cities and attractions | Excluded from flight-only forecast. Optional later explicit planned trip-stop scenarios only if supported by existing model and owner policy; no automatic check-ins. |
| TP and Explorer Rank | No projected TP/rank in MVP. Later optional only after approved canonical evaluator, signed hypothetical diff, feature-gate and owner review; never affect actual totals or unlock state. |
| No change | Compact “No new collection items expected from this flight” with optional reason; not a negative judgement. No guilt for returning to a familiar place. |

A partial collection is valuable too. If a user already has two of five states, a valid forecast can show 2/5 → 3/5 rather than inventing a trophy. Existing Within Reach and The Missing Link consume the same actual membership; a preview may link to the affected set but must not remove the missing member until actual completion.

## 5. More than one planned flight: Your Upcoming World

MVP evaluates a selected saved flight, including relevant existing context necessary for stay classification. Later offer a single read-only union of a user-selected group of valid planned flights, or existing explicitly linked planned trip if supported. No mandatory parent Trip. Do not infer a trip association from overlapping dates. Do not simply sum individual flight predictions: two legs can unlock the same airport/country, and a later same-airport departure can alter the classification of an earlier landing. Re-evaluate the combined hypothetical timeline using the same canonical policy, overrides, and eligibility.

```text
YOUR UPCOMING WORLD                     3 planned legs
TPE → ROR → GUM → TPE  (illustrative sequence only)

If the selected flights complete as planned...
  +2 potential new flown airports
  +1 potential new country (qualifying stay required)
  1 collection could be completed

[ See affected collections ]  [ View selected flights ]
Forecast · no changes to your actual atlas
```

The sample totals are illustrative, not calculated from the user's route or assertions about Guam's sovereign status. Territory lenses and canonical mappings govern counts. The planned sequence need not reflect real service. Never combine contradictory alternative bookings or impossible overlaps as though they all happen. If selected plans conflict or important facts are missing, show the limitation and omit the combined claim; allow selecting one flight. Existing timeline validation is authoritative; preview does not relax it. Upcoming list is optional, not an itinerary planner or booking recommender.

## 6. Truthful before/after algorithm

Reuse TV-210 FootprintPolicy and authoritative footprint / collection / achievement projections (TV-211/213/240/241/290/292), existing flight country-impact preview and TV-255 World Reveal. Backlog marks these foundations implemented; actual interfaces and budget must be verified before coding.

Conceptual flow:
1. Read a coherent confirmed baseline, current personal lens, canonical trophy baselines, existing stay threshold/overrides and catalogue/rule revision. Retrieve only user-touched entities, relevant ancestors, planned endpoint identities and affected collection memberships.
2. Validate the selected PLANNED records and context. Build ephemeral hypothetical completed segment facts (never save them or mutate status); use actual stored schedule/date precision and stated assumptions, no made-up times. Preserve real completed facts and applicable overrides.
3. Run the same footprint and eligible achievement policy against that scenario, including affected adjacent landings/onward departures; do not call production write APIs or merely add destinations.
4. Diff by stable canonical membership and trophy identity/tier, not count alone. Compute both added and removed eligible identities and collection changes. Adding a hypothetical onward flight may reclassify a previously counted landing as transit. If a scenario changes existing eligibility, report a neutral “Also changes how an earlier stay would count” and show signed differences/evidence; no silent gains-only result and no actual mutation. If the policy cannot evaluate this correctly, suppress the affected forecast instead of implementing approximate parallel rules.
5. Compose conditional rows with scenario assumptions, existing evidence/definition links and actual/forecast separation. Reuse typed DTOs and UI components; conceptual result contains baseline revision, plan revision, lens/policy version, selected plan IDs, stable item IDs, kind, before/after, condition/reason and availability. No new persisted projection or scheduled computation in MVP.
6. Recompute on demand when plans, actual facts, lens, catalogue, transit settings or overrides change; invalidate stale responses and handle offline snapshot freshness with existing cache policy. Do not block flight saving or confirmed history rendering on a forecast error. Cancel/ignore stale requests; a deleted/cancelled plan is unavailable, not a failed reward.

The preview is not Tier A or D and never writes synthetic visits, achievement rows, points or user overrides. It is an explicitly hypothetical read-only scenario, outside the authoritative footprint. Do not persist it as a Discovery Inbox fact or auto-confirm anything. Use bounded O(U) footprint inputs and indexed relevant set memberships, no full GeoEntity graph, no per-plan full recomputation for a large upcoming list. Benchmark against existing TV-291 budgets and defer batch projection if needed.

## 7. The reward loop: from possible to collected

[The Almost World](NEXT_HORIZON_ALMOST_WORLD.md) provides optional historical airport-only context for a potential new country. It must not be mixed with forecast counts; actual completion can show the contextual transition only when authoritative before/after evidence exists.

Actual completion follows the existing completed/diverted confirmation workflow. Passing the scheduled arrival time alone does not complete a flight. No silent auto-confirmation, new background task or notification. Once actual eligible facts are committed, compare the authoritative actual baseline to actual result (not forecast), and feed genuine transitions to the existing World Reveal / Collector's Moment (one non-blocking celebration per confirmation batch, capped motion target 700 ms).

If ROR and Palau qualify, the same outlined forecast emblems now appear in their actual full-color collected state, with existing evidence. The seal is complete only if the actual member set is complete. If ROR is collected but the stay is transit, celebrate only actual eligible airport or trophy changes. If diverted, use the actual landing airport and canonical stay policy, not the scheduled destination. If an independent visit already unlocked Palau in the meantime, no duplicate reward. If the flight was cancelled, show existing cancelled state, remove forecast, and do not display a sad or missed-achievement animation.

Optional later detail reconciliation can show “Collected” / “Still not collected” / “Plan changed” for previous preview IDs only if comparable prior preview data is available. Do not invent a persistent preview history just for this. Normal actual reveal is sufficient for MVP.

## 8. Visual language: anticipation without false completion

Use the existing compact Material-inspired SealTile/Atlas Card, with a dashed outline or muted tonal surface plus explicit “Potential” / “Możliwe odkrycie” state and conditional caption. The actual progress bar stays filled to the actual count; the projected increment is an outline segment or ghost fill with clear legend. Example 4/5 actual, 5/5 possible: four filled stamps and one outlined stamp, never five filled stamps. The planned country flag can appear in the detail, but no check mark, unlocked color-state or celebratory stars. Reuse the approved regional vector emblem; unknown art uses generic existing icon.

Animation on saving plan: at most subtle existing 120–180 ms fade of the card, optional, no haptics, sound or confetti. Actual unlock uses the established reward budget. Respect reduced motion, narrow screens, large text, light/dark theme, keyboard and screen reader. Do not render a future itinerary in public share cards; private ONLY_ME by default and OD-07 redaction rules still apply. No forecast-sharing feature in MVP.

### Copy and localization

| Context | EN | PL |
|---|---|---|
| Feature | Future Unlocks | Przyszłe odkrycia |
| Header | Upcoming journey | Nadchodząca podróż |
| Lead | Your next journey could unlock more than you think. | Twoja następna podróż może odkryć więcej, niż myślisz. |
| Airport | New airport, if flown as planned | Nowe lotnisko, jeśli lot odbędzie się zgodnie z planem |
| Country | New country, if the stay qualifies | Nowy kraj, jeśli pobyt spełni warunki zaliczenia |
| Collection | Could complete this collection | Możesz ukończyć tę kolekcję |
| Condition | Transit only: country not collected | Sam tranzyt: kraj poza kolekcją |
| Progress | 4 of 5 collected · 5 of 5 possible | 4 z 5 w kolekcji · możliwe 5 z 5 |
| CTA | Explore potential unlocks | Zobacz możliwe odkrycia |
| Disclaimer | Preview only. Nothing is collected yet. | Tylko podgląd. Te odkrycia nie są jeszcze zaliczone. |
| Unknown | More travel details needed | Potrzeba więcej informacji o podróży |
| No change | No new collection items expected | Na razie brak przewidywanych nowych odkryć |
| Outcome | Your atlas just grew. | Twój świat właśnie się powiększył. |

Use existing locale resources, all seven locales, localized country/airport names, full-sentence plural formatting, and established evidence terms; EN/PL proposed copy, remaining locale QA required. Don't label a familiar country as a new country. Distinguish airport newly flown from newly collected where applicable. No urgency or “book now” prompts.

## 9. Delivery slices (proposal IDs, not active TV tickets)

| Slice | Scope | Complexity hypothesis |
|---|---|---|
| NH-08a | One saved PLANNED flight, canonical ephemeral footprint, airport/conditional country, signed member diff; no new DB | S/M |
| NH-09a | Compact flight-detail/save-result card, accessible conditions and actual vs possible progress | S |
| NH-08b | Existing set memberships and approved achievement evaluator diff; Country Seals only when approved | S/M |
| NH-09b | Reuse actual World Reveal outcome, one celebration after confirmed changes; no persistent forecast needed | S |
| NH-08c | Optional selected-plan union, affected timeline reevaluation and conflicts | M, after correctness/performance |
| NH-09c | Optional upcoming Overview highlight, equipment/record forecast if inputs support it | S/M, later |

The minimum valuable release is NH-08a + NH-09a; then add exact existing set progress. No new product subsystem or independent speculative database. If the existing flight impact preview already supplies a safe subset, reuse that and omit broader claims until correct. Scope is single-player, no paid API or AI.

## 10. Acceptance scenarios

- New planned arrival/departure endpoints, one endpoint already collected, both existing, ground-visited vs flown, unknown/GA/non-collectible airport; stable identity, no duplicate entity count.
- Qualifying stay vs short transit, exact threshold boundary, configured threshold and overrides, DATE_ONLY same-day versus next-day departure, no onward flight and incomplete plans, cross-midnight/zone precision, unknown time; no city inference.
- Existing independent country visit, changed lens and constituent/overseas replacements, proposed Country Seals excluded until approved, real set 4/5 → 5/5 vs 2/5 → 3/5, already complete set, duplicate/alias awards.
- Adding hypothetical onward departure changes classification of prior landing; signed losses and equal net count with different member IDs; no actual footprint change. Two plans share country/airport, union dedup, alternative bookings and overlaps, incomplete context fails closed.
- Forecast → completed as planned, actual transit, diverted landing, changed equipment, cancelled, deleted, date passes but still PLANNED; real reward only from actual transition. Retry/recomposition/duplicate import cannot re-award or replay as new.
- Stale projection on concurrent edits, offline with stale data, API error, unavailable rule, cache invalidation; flight save succeeds independently of preview. User A cannot see user B's plans. No raw itinerary in public exports or telemetry.
- Accessibility: no color-only states, clear actual/possible labels, reduced-motion static card, keyboard/detail links, seven locales, narrow width, 200% font, no forced viewing. Test deterministic policy equivalence and zero persistent writes from preview; bounded queries and realistic performance fixture.

**Success criterion:** adding a future flight gives immediate anticipation, and the eventual real journey gives a satisfying second moment of discovery. The atlas itself remains completely honest.

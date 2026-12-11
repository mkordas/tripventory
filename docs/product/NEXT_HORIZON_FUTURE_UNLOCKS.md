# Future Unlocks / Przyszłe odkrycia (NH-08/09)

[Shared contract](NEXT_HORIZON.md) · [Mockups](next-horizon-art/12-future-unlocks.svg). After saving PLANNED flight, nonblocking preview on existing flight detail/result; optional Overview highlight. At most three high-value rows + exact detail link. No actual collection, TP, rank, check mark or reward before confirmation.

## Example and scope

Synthetic TPE → ROR: TPE already collected, ROR and Palau absent, proposed Micronesia Five 4/5. Show:
- New airport ROR +1, **if flown as planned** (eligible actual endpoint).
- New country Palau +1, **if stay qualifies**.
- Micronesia Five 4/5 actual → 5/5 possible, potential seal only if approved set and qualified country.

| Scenario | Airport | Country | Collection |
|---|---|---|---|
| Transit only | +1 if eligible | 0 | 4/5 |
| Qualifying stay | +1 if eligible | +1 | 5/5 possible |

Default uses recorded context with explicit assumptions; missing future onward segment ≠ guaranteed stay. Alternative scenarios read-only, not COUNT/TRANSIT overrides. OD-03 threshold (default 360 min, 30–1440) and RV-02 DATE_ONLY semantics authoritative. No fabricated time, city/landmark/UNESCO visit, equipment or airframe inference. Preserve the canonical distinction between non-cancelled onward context and actual eligible completed facts; do not activate unselected planned flights as completed evidence. Distinguish ground→flown upgrade from new airport. Existing approved set k/N→k'/N; existing approved trophy/tier diff only if canonical evaluator supports. Unknown rarity omitted, no guessed rarity. Later equipment/estimated distance/record if inputs support; no projected TP/rank MVP. No-change neutral. No new planner or booking suggestions.

## Algorithm

1. Coherent confirmed baseline, personal lens, canonical trophy baselines, catalogue/policy/plan revisions and overrides.
2. Validate selected plan(s); build ephemeral completed segment scenario with actual stored precision and explicit assumptions, never persist. Preserve actual facts.
3. Re-run existing FootprintPolicy/eligible projections with adjacent landings/onward departures; adding a hypothetical onward leg can remove a qualifying earlier stay; if that onward leg is already relevant under RV-02, do not report the same change again.
4. Diff canonical IDs/trophy tiers, signed gains AND losses including equal net totals with changed members. Explain changed earlier stay; suppress unsupported forecast rather than approximate. Bound user-touched entities and indexed membership.
5. Result: baseline/plan/lens/policy versions, selected IDs, stable item/kind, before/after, condition/reason/availability. On-demand invalidate on edits, actual history, lens, threshold/override/catalogue. Cancel stale response; errors never block saving actual flight. Offline freshness per existing cache. No new persisted scenario, scheduled job, mutating API or Discovery Inbox fact. If concurrent revisions cannot be compared coherently, discard the preview.

**Your Upcoming World** later: selected planned flights or explicitly associated planned trip, one union projection; no mandatory trip or date overlap inference. Dedup endpoints/countries, reevaluate transit, reject conflicting/alternative bookings. Example TPE→ROR→GUM→TPE illustrative, not real schedule; no naive sum. Territory mapping canonical.

## UI and real reward

Outlined/tonal “Potential / Możliwe odkrycie”, current filled stamps + outline projected increment, explicit legend/condition, no green check. “Preview only. Nothing is collected yet.” / “Tylko podgląd. Te odkrycia nie są jeszcze zaliczone.” “Explore potential unlocks” / “Zobacz możliwe odkrycia”. At most optional 120–180 ms fade, no haptic/confetti. Private planned itinerary; no share feature.
Actual existing confirmation, not passing schedule, triggers actual before/after World Reveal ([Collector’s Moment](NEXT_HORIZON_COLLECTORS_MOMENT.md)); full-color actual seal. Transit counts only eligible airport; diversion uses actual endpoint; independent intervening visit no duplicate; cancellation removes forecast without penalty. [Almost World](NEXT_HORIZON_ALMOST_WORLD.md) optional historical airport context, separate from forecast. Reconciliation of previous preview IDs only if comparable existing data, no new history store.

## Delivery and tests

NH-08a/09a single saved flight and conditional airport/country preview first; reuse existing country-impact preview and TV-210/211/213. NH-08b actual approved set/achievement evaluation; NH-09b actual reveal; NH-08c selected-plan union; NH-09c Overview and optional fleet/records later. Verify actual interfaces before implementation, TV-291 budget.
Fixtures: known/unknown/noneligible airports, already collected/ground upgrade, stay threshold boundary/override/date-only/no onward/zone, independent visit and territory mapping, actual 4/5→5/5 and partial, signed loss/zero net, conflicting plans/shared endpoint, actual transit/diversion/cancel/delete/status not completed, stale/cache/error, no persistent writes and no new grants.

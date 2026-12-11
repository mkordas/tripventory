# The Collector's Moment — a rewarding World Reveal

**Status:** proposed motion and interaction specification for [The Next Horizon](NEXT_HORIZON.md), [Country Seals](NEXT_HORIZON_COUNTRY_SEALS.md) and existing World Reveal (TV-255). Not new navigation, trophy rules, scoring, or a separate product subsystem. “The Collector's Moment” is a design term; the shipped surface retains World Reveal and established localized terminology.

**Principle: one celebration per confirmation batch, all discoveries available immediately.** A user who imports 100 accepted historical flights and receives 20 distinct newly completed achievements should feel a single satisfying moment, not be interrupted by 20 modal dialogs. The user should want to explore the discoveries, not be required to acknowledge them.

![Four frames of the reward interaction and the review experience](next-horizon-art/11-collectors-moment.svg)

[The First 90 Seconds](NEXT_HORIZON_FIRST_90_SECONDS.md) specifies how acquisition and confirmation lead into this moment, without treating uploads or unconfirmed proposals as achievements.

## 1. The reward hierarchy

| Situation | Default response | Motion budget |
|---|---|---|
| One newly collected entity, no trophy | Existing inline confirmation; update relevant card | 120–180 ms, no overlay |
| One genuinely new trophy/seal during explicit capture | Inline expanded seal and one small sparkle accent; use existing confirmation surface | 280–350 ms |
| Several newly unlocked achievements (e.g. 2–5) | Single compact World Reveal summary with up to 3 emblem previews and exact total | 450–550 ms total |
| Large import / bulk confirmation (e.g. 6–100+) | One summary, hero constellation with up to 5 emblems and exact total, immediate “Explore N achievements” | 600–700 ms total, independent of count |
| No new unlocks | Factual import result; show accepted, duplicate, unresolved counts where available | No celebratory motion |
| Silent sync, startup, correction, restore or rule/catalogue migration | Update current state; optionally factual change summary where supported | No unsolicited celebration |
| Reduced motion / animations disabled / unsupported | Fully visible final summary, same evidence, buttons and grid | 0 ms |

Thresholds and durations are design targets, not platform performance guarantees. Treat the first user-initiated import as a special discovery moment, but do not replay this for future screen visits. Never promote an unapproved seal into a scored trophy to make a bigger number.

## 2. Signature motion: The Constellation Bloom

A small cluster of real emblems emerges into the final arrangement. The visual identity is a miniature star chart of the user's collection, not a gambling machine, random loot box or a full-screen fireworks display. Each image is an existing approved emblem; no mystery rewards, chance or sound.

**Large batch storyboard (700 ms maximum designed duration):**

| Elapsed | Visual | Behavior |
|---|---|---|
| 0 ms | Final summary copy, exact confirmed counts, primary CTA and close/back already available. Reserve artwork space. | No artificial loading or mandatory viewing time. Show actual accepted/review counts separately. |
| 0–120 ms | A soft, local halo fades in behind the hero emblem. | Halo stays inside the illustration, no flashing whole screen. |
| 80–300 ms | Up to five existing emblems scale from 0.88 to 1.0, with 8–12 dp translation toward their final positions. Stagger starts by at most 35 ms. | One composition, no per-achievement timer; arrange final items deterministically. |
| 180–420 ms | Six small four-point vector stars move 12–24 dp away from the cluster, scale down, fade out. Optional one faint circular ring expands/fades once. | No ongoing particle emitter, no random trajectory; bounded local Canvas or vector overlay. No text covered. |
| 300–550 ms | One tiny settling ease-out on hero art (optional 1.03 → 1.0). | Do not bounce text, counters or buttons. Avoid camera zoom and screen shake. |
| 550–700 ms | All decorative effects end; static gallery preview and CTA remain. | No looping, no auto-dismiss, no delayed navigation. All interactions have been available since 0 ms. |

The large-batch hero is one featured emblem plus four small emblems, or fewer if fewer exist. Select using approved rarity when meaningful (unknown is not a low rarity); then existing editorial priority and stable ID. A user's first small collection can be the hero. Rarity only alters approved emblem/label, not animation length, sound or exclusivity. Decorative star colors use theme tokens and must not imply a rarity tier. If user opens details or dismisses midway, cancel animation immediately; no delayed animation after route exit.

**Manual single unlock:** within existing post-capture confirmation, animate one emblem from scale .9 → 1.0 in ~220 ms and two to three small stars in parallel, total <=350 ms. No separate modal or forced interruption. On long-running import, do not animate per record as rows commit; animate the final batch summary when confirmation and projection are ready.

### A tasteful sensory reward

- Optional single subtle haptic tick at the visible batch reveal on supported platform, respecting system/user haptic preference. No vibration for each trophy, no vibration on revisit, no custom sound, no permission prompt. If shared KMP abstraction does not already exist, omit haptics in MVP.
- No persistent glows, shimmer, looping sparkles, automatic carousels, countdowns, fullscreen overlays over other work, or interstitials while reviewing import errors.
- Static image and count are the reward. Motion merely directs attention. Reduced motion must not conceal content or decrease access. No brightness pulses or flashing effects.

## 3. The 100-flight, 20-achievement experience

Illustrative counts only: the import has accepted 100 new flight records and the authoritative before/after comparison contains 20 newly unlocked unique achievements. This is not a promise that 100 flights yield 20 awards.

```text
WORLD REVEAL
100 flights added                         [ Close ]

               [ five-emblem constellation ]

20 achievements unlocked
Your past has more stories to tell.

[ Explore all 20 achievements ]
[ Back to my atlas ]

Review needed: 3 records     [ Review ]   (if applicable)
```

For historical import, use “Unlocked from your history” / “Odblokowane dzięki historii podróży”, not “You achieved these today.” Distinguish accepted new records from updated/duplicate/rejected records. If 20 includes both scored trophies and visual collection seals, use a broad accurate label “20 new discoveries” / “20 nowych odkryć” and show the breakdown, e.g. 12 trophies + 8 seals. Do not double count identical/aliased achievement IDs or count entity additions as trophies. All counts visible immediately (no fake 0→20 slot-machine counter).

Primary CTA opens the exact newly unlocked set, not the general trophy cabinet where the user must find it. Secondary close returns to the appropriate import flow or atlas. If there are unresolved records, preserve existing review action and do not misrepresent import as fully complete. The user can review those independently without losing confirmed discoveries.

## 4. The Discovery Shelf — review all at the user's own pace

Reuse existing Achievements/Trophy Cabinet and compact SealTile layout. Present a filter or scoped view of the current batch, not a new primary destination.

```text
YOUR NEW DISCOVERIES                     20
Unlocked from your history
[ All 20 ]  [ Trophies 12 ]  [ Seals 8 ]

 [icon]     [icon]      [icon]      [icon]
 Baltics    Benelux     Nordic      Aviation
 ✓ 3/3     ✓ 3/3      ✓ 5/5       Legendary

 [icon]     [icon]      [icon]      [icon]
 ...
[ Show all in my collection ]
```

- Show all new items in a scrollable responsive 3–4-column grid (5–8 on wide screens), localized two-line labels or wrapping at large font scale, approved rarity/state text and art. The grid is already complete; never force reveal one by one. No “claim” button.
- Stable sorting: approved rarity where comparable, then existing editorial priority and ID. Provide normal collection category filters; avoid putting unknown rarity below all others as a claim about rarity.
- Tap any tile to open the existing detail/evidence sheet with full-size emblem, what was completed, member/evidence links and honest date precision. Optional Previous/Next controls within this batch, or swipe if existing accessible pager supports it. Always provide explicit buttons and a grid back action; no new gesture-only navigation.
- Optional quiet “New” marker identifies current batch; no flashing or notification dot that demands removal. If tracking opened details in session is useful, show a neutral “Viewed 4 of 20” only inside this scoped view, no completion reward or obligation. Opening detail is never a domain mutation and there is no “20 unread” counter on every navigation item.
- Back/close restores scroll position where existing navigation supports it. Returning to the batch never plays the automatic constellation again. Manual replay, if added later, is opt-in and does not award anything.
- MVP: scoped results exist for the current import session and existing import-result navigation; persistent later review uses existing saved reveal/import-result data only if it can represent stable IDs and account deletion semantics. If durable batch storage does not exist, do not promise a saved “new since import” list after restart; full trophy cabinet always remains available. No new inbox or notification system for MVP.

## 5. English and Polish copy

| Context | EN | PL |
|---|---|---|
| Single seal | Baltics complete. Three countries, one seal. | Kolekcja bałtycka ukończona. Trzy kraje, jedna pieczęć. |
| Batch (only trophies/achievements) | 20 achievements unlocked | 20 nowych osiągnięć |
| Mixed discoveries | 20 new discoveries | 20 nowych odkryć |
| Historical subtitle | Unlocked from your history | Odblokowane dzięki historii podróży |
| Emotional line | Your past has more stories to tell. | Twoje podróże kryją jeszcze wiele historii. |
| Primary | Explore all 20 achievements | Zobacz wszystkie 20 osiągnięć |
| Mixed primary | Explore all 20 discoveries | Zobacz wszystkie 20 odkryć |
| Secondary | Back to my atlas | Wróć do atlasu |
| Detail | Why it counts | Dlaczego się liczy |
| Navigation | Next discovery | Następne odkrycie |
| Empty delta | Your atlas is up to date. | Twój atlas jest aktualny. |
| Incomplete evidence | Some records still need review. | Część zapisów wymaga jeszcze sprawdzenia. |

Counts use existing locale-aware plurals in all seven locales; EN/PL are proposed copy, no production strings changed. No gendered claim, pressure, “only today”, “claim before it expires” or fake scarcity. The header should say “newly unlocked in this import” rather than claiming the underlying journey occurred today.

## 6. Implementation contract: batch data, not animation events

Reuse World Reveal's authoritative before/after confirmed projection. A reveal batch contains a stable confirmation/import operation reference (if available), baseline and post-confirmation revision, exact newly completed stable IDs with their kind and approved emblem/rarity references, plus existing import outcome. Only a genuine incomplete → complete transition under the same authoritative rules/catalogue counts; explicit aliases deduplicated. A first import may reconstruct many old achievements; do not invent original completion dates. If no comparable baseline exists, present a current-state summary instead of asserting an exact delta.

Batch boundaries are the existing user-initiated import or explicit bulk confirmation, not arbitrary debounce timers; do not stream a celebration per row. For asynchronous completion, present the result when authoritative projection is ready, but do not steal focus or launch a full-screen reveal if the user left; normal results entry remains available where supported. Later explicit confirmation of unresolved proposals can form a separate batch. Avoid duplicate celebrations on retry, recomposition, rotation, reconnect, concurrent request or double import. If operation identity cannot be reliably deduplicated, default to static summary rather than risk repeated motion. Catalogue/rarity rule changes, account restore and corrections update actual state without celebratory claims. If a batch item is revoked after display, recompute its current state, mark no longer complete or omit with explicit count change; never preserve stale trophy authority in presentation state.

MVP implementation:
1. Extend existing reveal presentation state with scoped list of confirmed newly completed IDs where available; no duplicate source-of-truth table or trophy grant.
2. One reusable shared Compose reward header with bounded vector star paths and scale/alpha/translation; use existing animation primitives and theme tokens. Fixed coordinates normalized to hero bounds; no Lottie, GIF/video, physics library, bitmap allocation or network asset.
3. Reuse existing achievement/seal tiles and detail route; render only visible grid items with existing lazy layout, no animation on each tile. Motion budget independent of batch size; do not compute full catalogue for animation.
4. Trigger once for the current explicit foreground result, cancel on disposal; static fallback if platform motion preference cannot be reliably honored. Haptics optional only via existing supported abstraction. Preserve focus and reading order, announce summary once (not each sparkle or trophy).
5. Test first-session 100-flight import with 20 distinct unlocks, duplicate reimport, zero unlocks, mixed visual seals/trophies, 100+ items, partial failures, pending proposals, alternate evidence, correction/revocation, catalogue drift, background/foreground, rotation, repeated opening, reduced motion, narrow mobile and large fonts. Assert buttons enabled from first frame; no delay gates, no animation event grants TP. Profile real low-end devices and Wasm; if frame budget not met, use static final state. Respect OP-02: moderated UX observation, no new analytics SDK or user data telemetry.

**Suggested acceptance:** one foreground bulk confirmation yields at most one optional celebration; total planned motion <=700 ms, user can skip from the first frame; exact all-new IDs visible with one tap; each detail accessible independently; repeat imports cannot produce new grants; no automatic replay and no obligation to view every item. The user leaves with the feeling of a new collection, not a backlog of popups.

**Implementation sequencing:** static summary + scoped review first (NH-03/04, CS-D); short emblem/stars motion second once actual UI and reduced-motion behavior are verified. No new scoring rules or new active TV items here. 

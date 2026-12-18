# Tripventory: five open product decisions

Status: **Owner answered all five questions (2026-12-18)**. This decision record is not an implementation, rollout, or gate waiver. Update each canonical rule or ticket before delivery.

| ID | Decision | Choices | Recommendation | Answer |
| --- | --- | --- | --- | --- |
| PD-1 | What is the single main goal of the next sprint? | A. Explore: map and discovery; B. Flights: imports and history; C. Wrapped: Studio and sharing. | A. Finish the core Explore loop before starting another large feature. | **A. Explore: map and discovery** (owner, 2026-12-18) |
| PD-2 | Who gets the first usable hobby build, and on which channel? | A. Owner only, private Web; B. invitees, Web first; C. invitees, Android first. | A. Get an end-to-end pass with the owner before handling more accounts, data or distribution. | **A. Owner only, private Web** (owner, 2026-12-18) |
| PD-3 | If CARTO fails qualification, can the first usable Explore release be ATLAS-only? | A. Yes, with city/street detail explicitly absent; B. wait for qualified CARTO. | A. Keep maps usable without promising unqualified layers. | **B. Explore waits for qualified CARTO** (owner, 2026-12-18) |
| PD-4 | Must original art cover 100% of the active catalogue before Explore can ship? | A. Stage coverage: original art for a named featured edition, category icons elsewhere; B. keep 100% original art as the release gate. | A. Show real progress without hiding places or misrepresenting generic icons as originals. | **A. Staged original art: featured edition, category icons elsewhere** (owner, 2026-12-18) |
| PD-5 | What ranking experience should be built first? | A. Pilot scores and reasons on 48 places; B. editorial lists first, no scores; C. defer ranking. | A. Test whether short criteria such as WOW and one-line reasons actually distinguish places before publishing scores. | **A. Pilot scores and reasons on 48 places** (owner, 2026-12-18) |

## What an answer unlocks

- **PD-1 — Delivery focus.** Reorder the next sprint only; the two non-selected areas still receive confirmed regression fixes. Keep existing acceptance criteria intact. If Explore wins, use the [Living Atlas core loop](EXPLORE_LIVING_ATLAS.md) and backlog to choose the next unblocked slice.
- **PD-2 — Audience and distribution.** Owner-only Web is private and main-only. An invited release needs the existing identity, privacy and release checks before anyone is invited. This does not authorize public signup, commercial use, spend, or dropping Android/iOS/Web from the supported target.
- **PD-3 — Map fallback.** [The existing Explore contract](EXPLORE_LIVING_ATLAS.md#release-gates) requires explicit scope approval for an ATLAS-only alternative. An answer here does not redo the main-only preview decision, change OD-38, provision production credentials, or waive CARTO rights/privacy/compatibility criteria. If the owner selects A, update the TV-836 scope explicitly before shipping.
- **PD-4 — Art rollout.** Retain approved Concept #3 and the golden-set direction (OD-39/TV-890). If A wins, prepare a named featured edition and record its coverage, keep every place/pin available and change TV-817/836 explicitly before shipping a staged release. No changes to visit credit.
- **PD-5 — Ranking method.** If A wins, test the rubric with contrasting types of attractions, check that each criterion produces a distinct explanation, and return a small approval packet before catalogue-wide scoring. No new score goes live from this answer alone; no change to identity, pins, visit credit or achievement rules. Existing Explore controls are not expanded implicitly.

## Applying decisions

Record the selected answer, date and source. For any change to an already approved gate, update the canonical [owner decision register](../architecture/OWNER_DECISIONS.md) and affected tickets only after that explicit decision. Parallel reversible work can continue under OD-51. An unanswered item retains the current rule. Read this file as an inbox of decisions, not as the source of product policy.

# Tripventory: five open product decisions

Status: **Owner answered all five questions (2026-12-18)**. This decision record is not an implementation, rollout, or gate waiver. Update each canonical rule or ticket before delivery.

| ID | Decision | Choices | Recommendation | Answer |
| --- | --- | --- | --- | --- |
| PD-1 | What is the single main goal of the next sprint? | A. Explore: map and discovery; B. Flights: imports and history; C. Wrapped: Studio and sharing. | A. Finish the core Explore loop before starting another large feature. | **A. Explore: map and discovery** (owner, 2026-12-18) |
| PD-2 | Who gets the first usable hobby build, and on which channel? | A. Owner only, private Web; B. invitees, Web first; C. invitees, Android first. | A. Get an end-to-end pass with the owner before handling more accounts, data or distribution. | **A. Owner only, private Web** (owner, 2026-12-18) |
| PD-3 | If CARTO fails qualification, can the first usable Explore release be ATLAS-only? | A. Yes, with city/street detail explicitly absent; B. wait for qualified CARTO. | A. Keep maps usable without promising unqualified layers. | **B. Explore waits for qualified CARTO** (owner, 2026-12-18) |
| PD-4 | Must original art cover 100% of the active catalogue before Explore can ship? | A. Stage coverage: original art for a named featured edition, category icons elsewhere; B. keep 100% original art as the release gate. | A. Show real progress without hiding places or misrepresenting generic icons as originals. | **A. Staged original art: featured edition, category icons elsewhere** (owner, 2026-12-18) |
| PD-5 | What ranking experience should be built first? | A. Pilot scores and reasons on 48 places; B. editorial lists first, no scores; C. defer ranking. | A. Test whether short criteria such as WOW and one-line reasons actually distinguish places before publishing scores. | **A. Pilot scores and reasons on 48 places** (owner, 2026-12-18) |

## Execution and evidence

[OD-58](../architecture/OWNER_DECISIONS.md#owner-decisions--first-explore-delivery-2026-12-18) and the [canonical backlog](../implementation/NEXT_BACKLOG.md#active-sprint--explore-first-od-58) now drive this decision. The table above is the record of selections; ticket status files are the delivery record.

- **PD-1:** The active sprint is the first dispatch priority, not a scope gate (owner clarification, 2026-12-23). `--next` falls back to eligible PLANNED work and `--wave` fills otherwise free lanes; all existing hard prerequisites remain.
- **PD-2/3:** TV-888 qualifies CARTO; TV-802/803 implement and verify the layer and style; TV-836 qualifies the existing owner-only protected-main Web environment and owns handoff; do not provision a duplicate environment. ATLAS fallback is not the first release.
- **PD-4:** TV-890 supplies the fixed featured 24; TV-817 adds a scoped gate; TV-818/881 handle labelled fallback and state. TV-901 tracks full coverage without blocking first delivery. Pins and visit credit do not change.
- **PD-5:** TV-899 retains the [private 48-place calibration](../research/top-1000/scoring-calibration-pilot.md) and its optional owner-only local preview. Separately, TV-902 ([#344](https://github.com/mkordas/tripventory/pull/344)) ships the [reviewed editorial dataset](../../backend/src/main/resources/catalogue/approved-sight-score-seeds.tsv) in the repository from day one, visible by default to every signed-in app account. Raw worksheets and personal imports stay private; this does not change the private deployment gate or scoring rubric.

No ticket is completed, no credentials or provider settings change, and no UI, scores or release go live from this PR.

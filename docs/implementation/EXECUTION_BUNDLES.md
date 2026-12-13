# Six-tier execution migration (second-pass review)

Low = Haiku Medium; Med = Sonnet Medium; High = Sol/Neon Medium; High+ = Sol/Neon High/XHigh where available; Expert = Carbon/Astra Low; Ultra = Carbon/Astra High/XHigh where available. Expert is a frontier-model execution tier, not a larger reasoning budget. Prefer the cheaper adequate model, not Astra by default. Aliases `ultra-`, `-ultra`, `minus-ultra`, `ultra-low` remain accepted for compatibility only.

Two review passes: (1) compare all 355 IDs, statuses, hard/release edges, lanes, priority and titles against the base; verify completed/status-file records and active PRs; (2) reevaluate bundle cohesion and model economics, splitting different approval phases, unrelated UI, separate platforms and release qualifications. No acceptance criterion is replaced. A bundle permits session reuse when a sibling is independently ready; it is not a single PR or a guaranteed number of sessions. Do not retain context across an owner approval or external qualification wait just to finish a bundle. Existing PRs and completed work are untouched. TV-540 alone is explicitly reopened to finish its documented missing qualification, with evidence retained.

## Reviewed bundles

| Bundle | Tier | Members | Transitive external hard gates (snapshot) | Reason |
|---|---|---|---|---|
| import-confirm | High+ | TV-392, TV-331, TV-356 | None identified | Shared confirmation DTO, atomic attribution and flown semantics. |
| import-reveal | High+ | TV-332, TV-357, TV-370, TV-355 | None identified | One reveal and first-session vertical slice, including accessibility tests. |
| motion-preview | High | TV-508, TV-511 | None identified | Frame scene registry and Wrapped preview. |
| motion-project-editor | Expert | TV-513, TV-517, TV-521 | None identified | Authorized immutable project contract and owner-only storyboard workflow. |
| desktop-encoder | Ultra | TV-540, TV-514 | None identified | Resume isolated 4K60 qualification before using adapter; high-risk process contract. |
| motion-export-controls | High+ | TV-515, TV-549 | None identified | Exact authorized revision, controls and artifact lifecycle. |
| motion-external-authoring | Ultra | TV-520, TV-523, TV-530 | None identified | Bounded owner-only authoring API and MCP; activation separately gated. |
| motion-doctor | High+ | TV-532, TV-533 | None identified | Preflight and report integration. |
| motion-vector-authoring | Expert | TV-528, TV-529 | None identified | Reusable vector components and external-script import. |
| motion-recaps | High | TV-519, TV-522 | None identified | Recap/share product surfaces, captions and packaging. |
| motion-browser | High+ | TV-543, TV-546 | TV-547 | Optional WebCodecs proof and adapter; no capability assumed. |
| flight-scenarios | High+ | TV-337, TV-338, TV-388, TV-398 | None identified | Read-only flight scenario API, brief UI and conditional curiosities. |
| airport-contact | High | TV-341, TV-342 | None identified | Airport-only evidence UI. |
| country-seals | High+ | TV-349, TV-405 | None identified | Approved seal scoring and attribution. |
| airport-detail | High | TV-347, TV-358 | None identified | Existing airport details, historic identity and frequent connections. |
| curiosities | Expert | TV-363, TV-380, TV-381 | None identified | Bounded JourneyFacts evaluation engine with successive pure feat families. |
| travel-dna | High+ | TV-360, TV-382, TV-379 | None identified | Shared traveller-trait engine and cabinet. |
| marginalia | High | TV-384, TV-385 | None identified | Additional sourced facts and Record Book/Wrapped consumers. |
| daily-margin-note | High | TV-374, TV-406 | None identified | Bounded selector/provider pipeline. |
| mappa-mundi | Expert | TV-386, TV-387, TV-399 | None identified | Geometry and rendering contract across timeline and Wrapped. |
| footprint-comparisons | High+ | TV-350, TV-367 | None identified | Bounded footprint read model and comparison semantics. |
| regional-catalogue | High+ | TV-600, TV-603 | None identified | Sourced regional catalogue curation, stage only. |
| regional-pilot | High+ | TV-601, TV-602, TV-604 | None identified | Evidence projection and publication UI. |
| collection-proposals | High+ | TV-605, TV-606, TV-607 | None identified | Catalogue proposal template, no owner approvals included. |
| collection-publication | High+ | TV-611, TV-612, TV-613 | TV-608, TV-609, TV-610 | Shared trophy integration only after each distinct approval. |
| gmail-sync | Ultra | TV-703, TV-704, TV-705 | None identified | OAuth/sync/dedup contract and UI; disabled flag. |
| gmail-expansion | Ultra | TV-721, TV-722 | None identified | Sensitive mailbox discovery limits and attachment handling. |
| boarding-pass-contract | High+ | TV-708, TV-709, TV-710 | None identified | Bounded parser contracts, fake capture and confirmation UI. |
| android-boarding-recognition | High+ | TV-730, TV-731 | TV-724 | Common Android capture; distinct rights. |
| ios-boarding-recognition | High+ | TV-732, TV-733 | TV-724 | Common iOS capture; distinct rights. |
| private-memories | Ultra | TV-712, TV-713 | None identified | Private lifecycle, deletion/erasure and controls. |
| explore-map-core | Expert | TV-801, TV-804, TV-808 | None identified | Map/index contract and synchronized shell. |
| explore-map-controls | High+ | TV-809, TV-810, TV-811 | None identified | Interactive Explore map/list and entity workflow. |
| explore-osm-style | High+ | TV-802, TV-803 | None identified | Qualified map stack and quiet style. |
| art-pilot | High+ | TV-870, TV-869 | None identified | Validator plus pilot contact sheets before owner approval. |
| art-consumers | High | TV-818, TV-881, TV-828 | None identified | Miniature consumers, postmark/album, staged release. |
| gps-core | Ultra | TV-819, TV-820, TV-821 | None identified | Profiles, detector and consent receipts share safety invariants. |
| gps-android-controls | Ultra | TV-822, TV-824 | None identified | Android engine and consent/undo controls. |
| dream-map | High | TV-826, TV-833 | None identified | Private Want map and export/share controls. |
| around-me | High+ | TV-827, TV-891, TV-830, TV-832 | None identified | Nearby/impact index; conditional semantics. |
| explore-ledger | Expert | TV-887, TV-831 | None identified | Atlas ledger and flyover share bounded geometry. |
| explore-posters | High | TV-835, TV-892 | None identified | Wrapped/Studio Explore poster family. |
| explore-motion | High+ | TV-882, TV-893 | None identified | Animated scene contributions and discovery compositions. |
| gps-followups | High | TV-884, TV-883 | None identified | Opt-in Travel Mode alerts and recording. |
| screen-states | Med | TV-402, TV-404, TV-377 | None identified | Established primitives and cross-screen consistency. |
| boarding-pass-rights | High | TV-725, TV-726, TV-727, TV-728 | None identified | Exact SDK artifacts separately reviewed using shared dossier. |
| art-non-unesco-1 | Med | TV-837, TV-838 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-non-unesco-2 | Med | TV-839, TV-840 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-non-unesco-3 | Med | TV-841, TV-842 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-non-unesco-4 | Med | TV-843, TV-844 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-1 | Med | TV-845, TV-846 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-2 | Med | TV-847, TV-848 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-3 | Med | TV-849, TV-850 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-4 | Med | TV-851, TV-852 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-5 | Med | TV-853, TV-854 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-6 | Med | TV-855, TV-856 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-7 | Med | TV-857, TV-858 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-8 | Med | TV-859, TV-860 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-9 | Med | TV-861, TV-862 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-10 | Med | TV-872, TV-873 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-11 | Med | TV-874, TV-875 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-12 | Med | TV-876, TV-877 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-cultural-13 | Med | TV-878, TV-879 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-natural-1 | Med | TV-863, TV-864 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-natural-2 | Med | TV-865, TV-866 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |
| art-unesco-natural-3 | Med | TV-867, TV-868 | TV-871 | Approved golden style; optional second shard after independent G1–G4 and contact-sheet review. |

## Independent execution decisions

- TV-354 (High): Match pasted bookings to your first name before confirming. Keep independent scope; no justified ready-sibling context savings.
- TV-518 (Ultra): Qualify local desktop 4K/60 motion export for first release. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-524 (High): Release contextual motion and external creation capabilities. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-531 (Ultra): Qualify owner prompt-to-vector-to-local-video creator workflow. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-373 (Med): Open every Logbook memory and the places inside it. Keep independent scope; no justified ready-sibling context savings.
- TV-376 (Med): Open a shared link as a beautiful read-only card. Keep independent scope; no justified ready-sibling context savings.
- TV-333 (Med): Animate one foreground collector moment. Keep independent scope; no justified ready-sibling context savings.
- TV-334 (High): Explain a collected member from its source in Explore. Keep independent scope; no justified ready-sibling context savings.
- TV-339 (High): Reveal the actual result of explicitly completing a saved flight. Keep independent scope; no justified ready-sibling context savings.
- TV-346 (Med): Make the Record Book distinguish site metadata from personal records. Keep independent scope; no justified ready-sibling context savings.
- TV-352 (Med): Review existing discovery prompts in their travel context. Keep independent scope; no justified ready-sibling context savings.
- TV-361 (Med): Count your countries by another list. Keep independent scope; no justified ready-sibling context savings.
- TV-362 (Med): Stage a pasted airport route without AI. Keep independent scope; no justified ready-sibling context savings.
- TV-364 (High): Connect existing UNESCO trophies to actual World Heritage membership. Keep independent scope; no justified ready-sibling context savings.
- TV-389 (Med): Turn Wrapped into Almanac, Chapter and Chronicle with their own titles. Keep independent scope; no justified ready-sibling context savings.
- TV-369 (High+): Preview a small selection of compatible planned flights together. Keep independent scope; no justified ready-sibling context savings.
- TV-397 (Low): Offer a journey Wrapped after an actual flight reveal. Keep independent scope; no justified ready-sibling context savings.
- TV-541 (High): Qualify initial mobile vector playback independently of video export. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-410 (High+): Calibrate the chosen twenty-stage Atlas Odyssey on real TP data. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-409 (High): Enable approved Explorer Rank progression. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-701 (Med): Review and confirm bulk country memories in onboarding. Keep independent scope; no justified ready-sibling context savings.
- TV-714 (Ultra): Prepare cost-free GCP deployment infrastructure. Keep independent scope; no justified ready-sibling context savings.
- TV-717 (Ultra): Implement allowlisted anonymous aggregate funnel metrics. Keep independent scope; no justified ready-sibling context savings.
- TV-729 (High+): Implement approved production BCBP decoder. Keep independent scope; no justified ready-sibling context savings.
- TV-550 (Ultra): Qualify and implement Android local Wrapped encoder. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-551 (Ultra): Qualify and implement iOS local Wrapped encoder. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-552 (High): Add mobile Wrapped save and share controls for Instagram. Keep independent scope; no justified ready-sibling context savings.
- TV-553 (High): Release qualified Android personal Wrapped video sharing. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-554 (High): Release qualified iOS personal Wrapped video sharing. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-800 (High+): Qualify the OSM basemap stack and tile source. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-888 (High): Record qualified zero-cost OSM stack and provider evidence. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-890 (High+): Draw the golden set and freeze the style guide. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-817 (High): Audit the finished art and gate release on full coverage. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-823 (Ultra): Add iOS Travel Mode with region monitoring. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-825 (Ultra): Qualify automatic visits in the field on Android and iOS. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-829 (Low): Show existing hunts on the map. Keep independent scope; no justified ready-sibling context savings.
- TV-834 (Expert): Download offline map regions. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-880 (High+): Raise the hundred best-known places to hero plates. Keep independent approval, field/device qualification, release or separately scoped platform work.
- TV-836 (Ultra): Release the Living Atlas after cross-platform qualification. Keep independent approval, field/device qualification, release or separately scoped platform work.

## Measurement

Record fresh input, cached input, output/reasoning, retries and review cost per completed acceptance criterion in real sessions; compare after at least 20 sessions. A pair of MED artwork shards remains MED after the golden style is approved; do not trade recognition quality for batching. Stop when G1–G4 fail or a second full shard would exceed remaining context. No fixed savings assumed. Large PR caps and all approval gates still apply.

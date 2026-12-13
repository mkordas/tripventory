# Six-tier execution migration

Low = Haiku Medium (mechanical); Med = Sonnet Medium (ordinary); High = Sol/Neon Medium (complex); High+ = Sol/Neon High or XHigh where supported; Ultra- = Carbon/Astra Low; Ultra = Carbon/Astra High or XHigh where supported. Tier is reasoning/risk, not priority or ticket size. Start with the cheaper eligible model; escalate explicitly, never fall back silently. `Bundle:` joins related tickets into one model session, not one oversized PR: retain each ID, hard dependency, lane, owner gate, status file, verification and individual PR. Use `--bundle TV-xxx` for the next eligible sibling; stop if blocked, never bypass a dependency or owner approval.

The backlog metadata is authoritative. This snapshot records the initial migration; completed, externally gated, postponed and already claimed tickets were not rewritten. Existing status-file tickets were conservatively retained, including any not yet completed. Unbundled work remains independently dispatchable at its original or explicitly promoted tier. No API price or token saving is assumed guaranteed. Compare actual fresh input, cached input, output/reasoning, retries and review cost per completed acceptance criterion across at least 20 sessions before changing routing further.

## Initial bundle map

| Bundle | Tier | Members |
|---|---|---|
| import-confirm | Ultra- | TV-331, TV-332, TV-356, TV-357 |
| first-memory | High+ | TV-370, TV-355 |
| motion-preview | High+ | TV-508, TV-511 |
| motion-project-export | Ultra- | TV-513, TV-514, TV-515 |
| motion-owner-editor | Ultra- | TV-517, TV-521, TV-529 |
| motion-authoring | Ultra | TV-520, TV-523, TV-530 |
| motion-release | Ultra | TV-518, TV-531, TV-524 |
| motion-recaps | High+ | TV-519, TV-522 |
| motion-vector-doctor | High+ | TV-528, TV-532, TV-533 |
| motion-local-qualification | Ultra- | TV-541, TV-543, TV-546, TV-549 |
| motion-android | Ultra- | TV-550, TV-553 |
| motion-ios | Ultra- | TV-551, TV-554 |
| place-evidence | High+ | TV-334, TV-341, TV-342 |
| flight-scenarios | Ultra- | TV-337, TV-338, TV-388, TV-398, TV-369 |
| flight-memories | High+ | TV-339, TV-347, TV-358 |
| logbook-sharing | High+ | TV-373, TV-376 |
| collector-reveal | High+ | TV-333, TV-346, TV-364, TV-349, TV-405 |
| curiosities | Ultra- | TV-363, TV-380, TV-381 |
| travel-dna | High+ | TV-360, TV-382, TV-379 |
| marginalia | High+ | TV-384, TV-374, TV-406 |
| mappa-mundi | Ultra- | TV-386, TV-387, TV-399 |
| wrapped-editions | High+ | TV-389, TV-350, TV-367 |
| regional-voices | Ultra- | TV-600, TV-601, TV-602, TV-603, TV-604 |
| atlas-series | High+ | TV-605, TV-607, TV-611, TV-613 |
| regional-trophies | High+ | TV-606, TV-612 |
| explorer-rank | Ultra- | TV-410, TV-409 |
| gmail-sync | Ultra | TV-703, TV-704, TV-705 |
| gmail-expansion | Ultra | TV-721, TV-722 |
| boarding-pass-contract | Ultra- | TV-708, TV-709, TV-710 |
| android-boarding-recognition | High+ | TV-730, TV-731 |
| ios-boarding-recognition | High+ | TV-732, TV-733 |
| private-memories | Ultra- | TV-712, TV-713 |
| explore-map-core | Ultra- | TV-801, TV-804, TV-808 |
| explore-map-controls | High+ | TV-809, TV-810, TV-811 |
| explore-osm | High+ | TV-802, TV-803, TV-834 |
| art-pilot | High+ | TV-870, TV-869 |
| art-consumers | High+ | TV-818, TV-881, TV-828 |
| gps-core | Ultra | TV-819, TV-820, TV-821 |
| gps-platforms | Ultra | TV-822, TV-823, TV-824 |
| gps-followups | High+ | TV-884, TV-883 |
| explore-discovery | High+ | TV-826, TV-827, TV-891, TV-830, TV-832, TV-833 |
| explore-ledger | Ultra- | TV-887, TV-831 |
| explore-motion | High+ | TV-835, TV-882, TV-892, TV-893 |
| screen-states | High+ | TV-402, TV-404, TV-377 |
| onboarding-import | High+ | TV-362, TV-701 |
| discovery-review | High+ | TV-352, TV-361 |
| art-non-unesco-1 | High+ | TV-837, TV-838 |
| art-non-unesco-2 | High+ | TV-839, TV-840 |
| art-non-unesco-3 | High+ | TV-841, TV-842 |
| art-non-unesco-4 | High+ | TV-843, TV-844 |
| art-unesco-cultural-1 | High+ | TV-845, TV-846 |
| art-unesco-cultural-2 | High+ | TV-847, TV-848 |
| art-unesco-cultural-3 | High+ | TV-849, TV-850 |
| art-unesco-cultural-4 | High+ | TV-851, TV-852 |
| art-unesco-cultural-5 | High+ | TV-853, TV-854 |
| art-unesco-cultural-6 | High+ | TV-855, TV-856 |
| art-unesco-cultural-7 | High+ | TV-857, TV-858 |
| art-unesco-cultural-8 | High+ | TV-859, TV-860 |
| art-unesco-cultural-9 | High+ | TV-861, TV-862 |
| art-unesco-cultural-10 | High+ | TV-872, TV-873 |
| art-unesco-cultural-11 | High+ | TV-874, TV-875 |
| art-unesco-cultural-12 | High+ | TV-876, TV-877 |
| art-unesco-cultural-13 | High+ | TV-878, TV-879 |
| art-unesco-natural-1 | High+ | TV-863, TV-864 |
| art-unesco-natural-2 | High+ | TV-865, TV-866 |
| art-unesco-natural-3 | High+ | TV-867, TV-868 |

For each sibling, claim separately and stop when dependencies or owner gates prevent progress. Do not mark work complete merely because a different bundle member merged.

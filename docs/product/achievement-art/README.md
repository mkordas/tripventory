# Achievement illustrations

The cabinet uses the family key from [achievements.json](../../../backend/src/main/resources/catalogue/achievements.json). All levels share the family poster. The meter communicates the tier and exact progress. Illustrations do not assert that a user visited a place.

The [attraction checklist](../../../composeApp/src/commonMain/kotlin/io/tripventory/compose/explore/AttractionAchievementChecklist.kt) uses the canonical parent UUID plus the achievement slug. Its [offline vectors](../../../composeApp/src/commonMain/composeResources/files/milestones) are grouped by the first UUID digit. Each line contains three tab-separated fields, the UUID/slug, the editorial parent slug and ordered RGB:path layers separated by pipes. Each drawing uses an 80 × 64 viewport. The client supplies rounded corners and only decodes the current parent's drawings. Unknown and archived keys without artwork retain the status badge.

## Future artwork

Each SVG group has a stable local ID and an 80 × 64 drawing. Use the paths inside the group without its sheet translation when publishing an approved edition. These sheets are outside the app bundle. They grant no TP, change no eligibility and introduce no live keys. Keep Curiosities hidden until unlocked. The Double Landlocked alias uses DOUBLY_LOCKED once.

| Preview | Source | Status |
| --- | --- | --- |
| [81 country seals](country_seals.svg) | [TV-348 catalogue](../country-seals-proposal.json) | Prepared for TV-349 |
| [65 Curiosities](curiosities.svg) | [Curiosities v1](../curiosities.json) | Future unlocks |
| [17 extra seal candidates](candidate_seals.svg) | [Atlas B](../NEXT_HORIZON_ATLAS_EXPANSION.md) | Proposal |
| [11 divided islands](divided_isles.svg) | Atlas C | Candidate sides only |
| [18 series covers](atlas_series.svg) | Atlas C and D | Includes the Divided Isles cover |
| [Catalan Quartet](regional_voices.svg) | [Regional Voices](../REGIONAL_VOICES_TROPHY_PROPOSAL.md) | Proposal |

Run `python3 -m unittest discover -s scripts/tests -p test_achievement_art.py` after catalogue or illustration changes.

[Travel patterns](travel_patterns.svg): 24 separate authored illustrations (nine runtime families, fifteen staged concepts); see [the delivery contract](../TRAVEL_PATTERN_TROPHIES.md). The live groups match the corresponding 80 × 64 app vectors.

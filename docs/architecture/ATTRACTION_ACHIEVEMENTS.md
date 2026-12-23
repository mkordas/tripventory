# Attraction achievements

Owner direction, 2026-12-10: visiting an attraction and accomplishing a specific subplace are distinct. Seeing a mountain in person may count as a visit; reaching its summit is a manually confirmed achievement.

## Implementation contract

- Stable identity: parent canonical attraction ID plus immutable achievement slug; independent of collection membership and localization.
- Manual explicit confirmation only; never infer from flight history, proximity, parent visit or elevation. Confirmed achievement implies a parent visit, but does not infer a country visit from a transboundary parent. Record actual observation territory separately.
- Preserve independently confirmed parent visits when removing an achievement. Track derived parent visit provenance; removing the last achievement removes only its derived contribution.
- Distinguish feature elevation from actual visited elevation. High-altitude progress requires actual confirmed visit elevation, not parent summit metadata.
- Localize titles and criteria in all seven supported locales before publishing. Optional coordinates must have independently reviewed provenance. No coordinates or rarity tiers guessed.
- Keep achievement counts separate from attraction counts; no duplicate canonical targets across collections. Existing Huayna Picchu should be linked, not duplicated.
- Historical lawful visits may count; never encourage restricted access. No automatic award from a viewpoint pin.

## Attraction milestone rarity

Each of the three integer ratings in `attraction-achievements.tsv` ranges from 0 to 5.
They are editorial estimates for the specific visit criterion, independent of the
traveller's home, spend and account history. They do not measure completion rates.
Use the published access route and criterion. Give no extra credit for unsafe or
restricted activity. Do not treat unknown visitor counts as evidence of isolation.

| Rating | Access and popularity (45%) | On-site effort (35%) | Timing and logistics (20%) |
| --- | --- | --- | --- |
| 0 | Mainstream urban stop | Look or enter | Ordinary visit |
| 1 | Established visitor route | Short walk or participation | Opening hours or normal ticket |
| 2 | Regional detour | Sustained outing | Timed transport or booking |
| 3 | Remote approach | Strenuous trek | Seasonal window or arranged access |
| 4 | Isolated destination | Technical or expedition effort | Annual event, limited permits or multiple constraints |
| 5 | Expedition-only access | Extreme endurance or technical ascent | Exceptional combinations of access restrictions |

Count travel to the starting point once under access. Score only the activity
after arrival under effort. Score independent timing, transport coordination and
permit conditions under constraints. The score is `9 × access + 7 × effort + 4 × constraints`.
Inclusive lower cutoffs are 0, 16, 32, 49, 68 and 88 for Common through Mythic.
The score is distinct from TP. The existing tier weights still apply.
Venice Carnival (0, 1, 4) scores 23 for costumed participation during the event.
Ahu Tongariki (4, 0, 1) scores 40 for an isolated but straightforward visit.

When available, reviewed evidence in `attraction-achievements-evidence/access.tsv`
sets lower bounds on access and constraints. Use the higher value on each axis,
never add the same barrier twice. Use an annual count for the exact attraction
with a year and source. Apply the six cited visitor bands in `PlaceRarity` as
0–5. Keep missing attendance unknown. A dated advisory documenting disruption
to ordinary transport sets a logistics floor of 2. A country's safety label
alone has no effect. Refresh evidence through catalogue review and version
any tier changes, without querying live services at startup.

The [Lebanon Reforestation Initiative report, table 6](https://api.lri-lb.org/Content/uploads/resourcepublications/Mapping_Forest_EcosystemServices.pdf#page=38)
records 62,648 visits at Cedars of God Bcharreh in 2019. This historical figure
does not cover the adjacent valley. The [Lebanon advisory](https://travel.state.gov/en/international-travel/travel-advisories/lebanon.html)
reviewed on 2026-12-22 documents possible disruption to commercial flights and
airport access. The resulting scores are 35 for the forest and 33 for the valley.

The materialized tier must match the factors. Both the loader and the validator
reject drift. The resource slug stays stable for translations, research and art.
Publication version 1 uses the resource slug. For a changed tier increment the
version and link the old published key to `<slug>-vN` in the successor file.
Mark any incoming edge to a now retired version RETIRED. Never rewrite a
confirmation. Archived records retain their original tier and TP. Published
checklists require explicit confirmation of the new version. Only one effective
confirmation contributes to history, including after revocation.

## Initial editorial shortlist (not production data)

| Parent slug | Achievement slug | Manual criterion |
|---|---|---|
| matterhorn | summit | Reach the actual summit on foot or by climbing; viewing it does not qualify. |
| death-valley | badwater-basin | Personally stand on the accessible Badwater Basin salt flat. |
| everest | south-base-camp | Reach the Nepal base camp on the ground. |
| everest | north-base-camp | Reach the designated Tibet base camp on the ground. |
| everest | summit | Reach the actual summit. |
| rysy | polish-summit | Reach the Polish border summit (2499 m). |
| rysy | main-summit | Reach the highest Slovak summit (2503 m). |
| grand-canyon | canyon-floor | Reach the Colorado River at the bottom of the canyon on the ground. |
| sossusvlei | deadvlei | Enter Deadvlei on foot. |
| sossusvlei | big-daddy-summit | Reach the crest of Big Daddy dune. |
| petra | monastery | Reach Ad Deir in person. |
| yellowstone | old-faithful | See Old Faithful in person. |
| yellowstone | grand-prismatic | See Grand Prismatic Spring in person. |
| antarctic-polar-desert | south-pole | Reach the geographic South Pole on the ground. |
| teide | summit | Reach the actual summit, not merely the cable car station. |
| vatnajokull | glacier-walk | Walk on the glacier with authorized access. |
| vatnajokull | hvannadalshnukur | Reach the summit of Hvannadalshnúkur. |
| great-wall | mutianyu | Visit the Mutianyu section on foot. |
| great-wall | jinshanling | Visit the Jinshanling section on foot. |
| great-wall | badaling | Visit the Badaling section on foot. |

| kilimanjaro | uhuru-peak | Reach Uhuru Peak, the highest summit. |
| fuji | kengamine | Reach Kengamine, the highest point of Mount Fuji. |
| denali | summit | Reach the highest summit. |
| aconcagua | summit | Reach the highest summit. |
| elbrus | west-summit | Reach the higher western summit. |
| mount-olympus | mytikas | Reach Mytikas, the highest summit. |
| table-mountain | maclear-beacon | Reach Maclear's Beacon on foot. |
| burj-khalifa | level-148 | Visit the public observation deck on level 148. |
| burj-khalifa | the-lounge | Visit The Lounge on levels 152–154. |
| uluru | base-walk | Complete the authorized base walking circuit; no climbing. |
| tongariro | alpine-crossing | Complete the authorized Tongariro Alpine Crossing. |
| yosemite | half-dome-summit | Reach Half Dome summit with required permits. |
| mauna-kea | summit | Reach the summit area only where public access is authorized. |
| antarctic-polar-desert | antarctic-circle | Cross the Antarctic Circle while physically visiting Antarctica or its surrounding waters; flight overflight alone does not count. |

## Acceptance tests

Parent visit never awards child; child awards parent once; two children share one parent; removing a child preserves independent parent visits; cross-border viewing never awards all countries; summit elevation cannot qualify a viewpoint; duplicate collection memberships share achievement identity; inaccessible sites are not promoted as public challenges.

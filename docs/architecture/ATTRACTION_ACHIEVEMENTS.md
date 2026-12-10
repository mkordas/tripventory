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

# Living Atlas art direction pilot

**Recommendation for TV-871:** Take engraved stamp forward to the owner decision. Its large areas of a single ink and open silhouettes hold up on the map, and its fine cuts give the larger plate a distinct print character. Use the golden set to strengthen the two spires at Chartres and find a secondary cue for Honghe Hani that still reads at 48 dp. Paper cut is the fallback if the owner prefers more depth in the album and is willing to specify contrast between adjacent planes.

| Direction | Blind G4 | Production SVG shapes per icon | Mean SVG size | Packed bytes per icon | Second author sample |
| --- | ---: | ---: | ---: | ---: | --- |
| Engraved stamp | 8/8 | 5.8 | 870 B | 477 B | ~14 s. The open ground and dark cuts distinguish this tile; its colonnade needed more incisions than the tower. |
| Paper-cut diorama | 8/8 | 8.5 | 1,039 B | 574 B | ~13 s. The overlapping planes translate well. The recessed edges need a stronger value step on both palettes. |
| Geometric poster | 8/8 | 7.8 | 930 B | 534 B | ~15 s. The three broad planes and accent disc match the recipe. Further simplification makes the columns read as stairs. |

Shape counts and file sizes are averages over the eight source SVGs per direction. Packed sizes are averages for the chunk payload, rounded to the nearest byte. The authoring times are approximate wall times for the second author's three sequential Giant’s Causeway sketches. They exclude the shared renderer and visual review and do not estimate a production art team's cost.

## Stamp sheet

Read each row at 24, 48, and 128 dp in ghost (G) and inked (I), with dark UI (D) and the offscreen paper palette (L). The sheet uses the same layered renderer as PlaceArt. The three styles share the subject brief and accent hues. The 24 dp glyph uses subject and accent, the 48 dp icon adds detail, and the 128 dp plate adds the backdrop.

![All 24 pilot variants at 24, 48 and 128 dp in both ink states and both palettes](stamp-sheet.png)

- **Engraved stamp.** Use a strong one-ink silhouette, real openings, sparse directional incisions, and an open backdrop with fine rules. The Eiffel Tower's arch and the Colosseum's missing outer tier survive small. Fine stone marks can wait for the plate.
- **Paper-cut diorama.** Build the glyph from joined cut planes, show an offset edge between masses, and reserve the deeper backdrop for the plate. The Matterhorn has convincing depth. The dark ghost planes in the terraces and waterfall come close in value.
- **Geometric poster.** Use large planar shapes, geometric openings, and a single accent disc or slab on the plate. The waterfall's angular rim and multiple curtains hold together. Repeated discs compete with the landmarks when several plates are viewed together.

## Explore map

These are crops from the live dark Explore map in Chromium. Each direction was supplied as a temporary compiled art pack to the unchanged demo. Ghost and inked status came from browser-local demo API fixtures. The map uses its native 36 dp glyph. Clicks on the markers used the normal detail route and the app's own artwork loading.

![Explore map markers for every pilot subject and direction, in ghost and inked states](map-sheet.png)

**Independent design verdict: pass for the pilot comparison.** The reviewer agreed with advancing engraving. The Matterhorn profile and Chartres towers separated most cleanly from the dark pin in ghost, while the paper-cut middle tones merged. All 48 browser checks opened the intended place and loaded the expected artwork state.

## Blind recognition

An independent reviewer in an isolated session saw only anonymous 48 dp inked dark and paper tiles, with five shuffled choices per tile. The prompt used names for physical landmarks and motif descriptions for the serial and landscape subjects. This was one reviewer with a repeated subject roster. The pilot measures recognition with choices, so broader testing and factual review are still needed before production.

| Subject | Primary clue | Engraved | Paper cut | Poster |
| --- | --- | --- | --- | --- |
| Eiffel Tower | Lattice taper, flared feet and the open arch | Match | Match | Match |
| Chartres Cathedral | Two unlike Gothic spires above a west rose | Match | Match | Match |
| Colosseum | Broken exterior ring with stacked arcades | Match | Match | Match |
| Historic Centre of Brugge | Stepped canal-side gables and the belfry | Match | Match | Match |
| Matterhorn | The leaning, abrupt summit and asymmetric faces | Match | Match | Match |
| Iguazú Falls | Curved rim with multiple neighboring curtains | Match | Match | Match |
| Struve Geodetic Arc | Linked survey triangles with station points, a symbolic serial-property motif | Match | Match | Match |
| Honghe Hani Rice Terraces | Stacked, contour-following flooded terraces, a landscape motif | Match | Match | Match |

The reviewer called out Chartres as the least certain group. The unequal towers were visible but the first rendering they saw appeared almost symmetric. These results cover all 24 first attempts.

The motifs are original drawings made from factual descriptions. See the [Eiffel Tower](https://www.toureiffel.paris/en/the-monument), [Chartres Cathedral](https://whc.unesco.org/en/list/81/), the [Historic Centre of Rome](https://whc.unesco.org/en/list/91/), the [Historic Centre of Brugge](https://whc.unesco.org/en/list/996/), the [Matterhorn](https://www.zermatt.ch/en/matterhorn), [Iguazú National Park](https://whc.unesco.org/en/list/303/), the [Struve Geodetic Arc](https://whc.unesco.org/en/list/1187/), and the [Honghe Hani Rice Terraces](https://whc.unesco.org/en/list/1111/).

## Second author trial

A separate author drew the same additional subject from the three short recipes above without viewing the primary sheets or SVGs. They inspected the output at all three sizes. The sheet below uses Tripventory's renderer for comparison. Engraving transferred most directly: the joined silhouette and line cuts read as the same family at 48 and 128 dp. The columns read as an ascending wedge at 24 dp, so the compact rule needs a visible seam or cutout. Paper cut transferred its layering but varied the depth of the recesses. Poster transferred its geometry and disc, with much of the distinguishing surface detail left to the source geometry.

![Giant's Causeway engraved, paper cut and poster trials by a second author](second-author-sheet.png)

## Reproduce the main sheet and checks

```sh
scripts/place-art.sh validate --shard pilot
scripts/place-art.sh sheet --shard pilot --out build/place-art/sheets/pilot.png
```

TV-871 records the owner's choice, including the option to reject all three. Pilot assets and the Giant’s Causeway trial are review material. The production catalogue requires separate factual, artistic and release evidence.

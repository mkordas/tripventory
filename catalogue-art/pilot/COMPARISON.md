# Living Atlas art direction pilot

**Production direction.** The owner confirmed Concept #3 from PR #249 for TV-871. The production Eiffel Tower, Matterhorn and Taj Mahal are the references for TV-890 and subsequent artwork. PR #291 moved those exact vectors into the canonical production directory and protected their hashes and compiled pack. [Owner decision OD-39](../../docs/architecture/OWNER_DECISIONS.md) · [Approved production artwork](../places/production) · [Approval and hashes](../places/production/owner-approved.json) · [PR #291](https://github.com/mkordas/tripventory/pull/291)

**Purpose of this comparison.** This is a record of the TV-869 experiments. The drawings, sheets and temporary demo packs are exploratory samples. Use the approved production vectors and the bundled-pack sheet when drawing, packaging or reviewing catalogue artwork.

## Experimental results

| Direction | Blind pilot recognition | SVG shapes per icon | Mean SVG size | Packed bytes per icon | Second author sample |
| --- | ---: | ---: | ---: | ---: | --- |
| Engraved stamp | 8/8 | 5.8 | 870 B | 477 B | ~14 s. The open ground and dark cuts distinguish this tile; its colonnade needed more incisions than the tower. |
| Paper-cut diorama | 8/8 | 8.5 | 1,039 B | 574 B | ~13 s. The overlapping planes translate well. The recessed edges need a stronger value step on both palettes. |
| Geometric poster | 8/8 | 7.8 | 930 B | 534 B | ~15 s. The three broad planes and accent disc match the recipe. Further simplification makes the columns read as stairs. |

Shape counts and file sizes are averages over the eight source SVGs per direction. Packed sizes are averages for the chunk payload, rounded to the nearest byte. The authoring times are approximate wall times for the second author's three sequential Giant’s Causeway sketches. They exclude the shared renderer and visual review and do not estimate a production art team's cost.

## Stamp sheet

Read each row at 24, 48, and 128 dp in ghost (G) and inked (I), with dark UI (D) and the offscreen paper palette (L). The sheet uses the same layered renderer as PlaceArt. The three styles share the subject brief and accent hues. The 24 dp glyph uses subject and accent, the 48 dp icon adds detail, and the 128 dp plate adds the backdrop.

![All 24 pilot variants at 24, 48 and 128 dp in both ink states and both palettes](stamp-sheet.png)

- **Engraved stamp.** The samples use a one-ink silhouette, real openings, sparse directional incisions, and an open backdrop with fine rules. The Eiffel Tower's arch and the Colosseum's missing outer tier survive small. Fine stone marks can wait for the plate.
- **Paper-cut diorama.** The glyphs use joined cut planes and offset edges between masses. The deeper backdrop appears on the plate. The Matterhorn has convincing depth. The dark ghost planes in the terraces and waterfall come close in value.
- **Geometric poster.** The samples use large planar shapes, geometric openings, and a single accent disc or slab on the plate. The waterfall's angular rim and multiple curtains hold together. Repeated discs compete with the landmarks when several plates are viewed together.

## Explore map

These are crops from the live dark Explore map in Chromium. Each direction was supplied as a temporary compiled art pack to the unchanged demo. Ghost and inked status came from browser-local demo API fixtures. The map uses its native 36 dp glyph. Clicks on the markers used the normal detail route and the app's own artwork loading.

![Explore map markers for every pilot subject and direction, in ghost and inked states](map-sheet.png)

**Independent design verdict for the experiment: pass.** Among the pilot samples, the engraved Matterhorn profile and Chartres towers separated most cleanly from the dark pin in ghost. The paper-cut middle tones merged. All 48 browser checks opened the intended place and loaded the expected artwork state.

## Blind recognition

An independent reviewer in an isolated session saw only anonymous 48 dp inked dark and paper tiles, with five shuffled choices per tile. The prompt used names for physical landmarks and motif descriptions for the serial and landscape subjects. This was one reviewer with a repeated subject roster. The results measure recognition of the experimental drawings among the supplied choices. The production review workflow records factual and blind recognition evidence separately.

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

## Reproduce the pilot and production sheets

```sh
scripts/place-art.sh validate --shard pilot
scripts/place-art.sh sheet --shard pilot --out build/place-art/sheets/pilot.png
scripts/place-art.sh sheet --shard production --out build/place-art/sheets/production.png
```

The production command renders the bundled artwork at 24, 36, 48 and 128 dp in ghost and inked states. The three approved miniatures are also visible in the production browser captures. [Production artwork audit and screenshots](../../docs/implementation/evidence/approved-signature-art/README.md)

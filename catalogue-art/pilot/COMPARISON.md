# Living Atlas · Concept #3 pilot

This pilot applies the owner-approved Concept #3 from PR #249 to six additional subjects. The first three rows use the exact production vectors for Eiffel Tower, Matterhorn and Taj Mahal. Those miniatures are the references for TV-890 and subsequent artwork. [Owner decision OD-39](../../docs/architecture/OWNER_DECISIONS.md) · [Approved production artwork](../places/production) · [Approval and hashes](../places/production/owner-approved.json) · [PR #291](https://github.com/mkordas/tripventory/pull/291)

The initial engraved, paper-cut and poster studies, their recognition results and the second-author sample are preserved in the [original experiment](https://github.com/mkordas/tripventory/blob/63f0af4ae7cd2a973752088355764b378799902a/catalogue-art/pilot/COMPARISON.md). Those results apply to the historical drawings.

## New pilot drawings

The glyph keeps the dominant silhouette and its broadest tonal planes. The icon adds identifying detail and the plate extends the architecture or landscape into its surroundings. Ghost and inked both use the same vectors.

| Subject | Glyph and icon | Plate |
| --- | --- | --- |
| Chartres Cathedral | Unequal Gothic spires, pointed entrance and rose window | Tapered stone approach and sparse cloud shapes |
| Colosseum | Broken outer ring, two arcade levels and curved front | Layered paving following the base of the amphitheatre |
| Historic Centre of Brugge | Tall belfry and stepped gables | Canal perspective and broken water reflections |
| Iguazú Falls | Curved rim with staggered water curtains | Forest above the lip, rock planes, spray and the plunge pool |
| Honghe Hani Rice Terraces | Flooded contours with visible risers | Layered ridges and curved terraces continuing down the slope |
| Struve Geodetic Arc | Two connected survey triangles and station points | Stylized terrain supporting the symbolic motif |

## Renderer evidence

The stamp sheet shows ghost (G) and inked (I) at 24, 48 and 128 dp in dark (D) and paper (L). The first three rows come from the approved production sources. The remaining six rows are the proposed drawings. The dark map sheet uses the app's 36 dp glyph and a temporary demo pack.

![The three approved production miniatures and six Concept #3 pilot drawings in both ink states and palettes](stamp-sheet.png)

![Ghost and inked 36 dp Explore map markers for the Concept #3 pilot](map-sheet.png)

**Independent design verdict: pass for the pilot.** At 36 dp, the paired spires at Chartres and the central belfry and stepped gables at Brugge read as distinct silhouettes. The revised Iguazú has visible descending curtains and a clearer pool, especially in inked. Honghe stays abstract at 24 dp and gains its hillside terrace context at the larger sizes. Chromium opened the intended place details for all nine markers in both states.

## Reproduce the stamp sheet

Run from the repository root. The temporary source directory lets the renderer show the signed-off originals alongside the pilot. Only the six pilot drawings are passed to the pilot validator.

```sh
scripts/place-art.sh validate --shard pilot
scratch="$(mktemp -d)"
mkdir -p "$scratch/pilot/01-approved" "$scratch/pilot/02-pilot"
cp catalogue-art/places/production/*.svg "$scratch/pilot/01-approved/"
cp catalogue-art/pilot/concept-3/*.svg "$scratch/pilot/02-pilot/"
scripts/place-art.sh sheet --shard pilot --art-root "$scratch" --out build/place-art/sheets/concept-3.png
scripts/place-art.sh sheet --shard production --out build/place-art/sheets/production.png
```

The six new drawings are pilot proposals. Catalogue release still requires factual and blind visual review for each drawing.

# Living Atlas · place miniatures

TV-890 frozen guide for Concept #3. The owner accepted the golden 24 designs on 2026-12-29. The direction, palette and technical limits are fixed. A separate guide-only control drawing is recorded beside this edition.

## Draw from the brief

1. Say what a traveller should recognise in one phrase. Sketch that contour on a 96 × 96 square. At quarter scale, four source units buy one pixel before renderer padding. Reserve roughly eight units for an important opening. Check the picture at 24 before adding windows.
2. Place the largest continuous mass first. Cut one or two distinctive gaps into it with paper. Give a steep face a broad shadow and a narrow turning plane. A roof should sit over its wall, a nearer ridge across the foot of the farther ridge. Keep some air at the sides. Aim for a longest span around 80 units.
3. At 48 add a diagnostic rhythm such as arches, weathered ribs or terraces. Group repeated marks into a few legible beats. Preserve the count when it identifies the subject. At 128 extend the scene behind it with a quieter ridge, waterline or street. Leave the contour readable through the setting.
4. Check a silhouette beside its closest sibling, then inspect both inked and ghost on dark and offscreen paper. Cover the accent with a neutral value. If identity disappears, redraw the planes. Remove any unverified ornament. Follow the brief's viewpoint, sensitivities and component scope.

## Value and colour

Use `t-ink` for the strongest edge or lit plane, `t-shade` for its return, `t-mid` to connect planes, `t-light` for recesses and distant scenery, and `t-paper` for openings. Ink is pale on the dark surface and dark on paper. Keep adjacent identity cues several tonal steps apart. The renderer converts the same geometry to ghost. Do not supply a separate grey drawing.

Choose at most two brief hues in order, declared as e.g. `data-accents="ochre,teal"`. Use `t-a1` for the material or identifying band and `t-a2` for a smaller counterpoint. The fixed twelve are **ochre, terracotta, crimson, amber, olive, forest, teal, cobalt, slate, plum, copper, ice**. Optional `t-foliage` and `t-brick` are confined to vegetation and fired brick. Preserve historical colours in protected files.

## Source and scale

Use one original SVG with `viewBox="0 0 96 96"`. Write these groups in paint order. Each group can use the tokens above. A coloured wall can belong to the subject.

| Group id | First visible | Job |
| --- | --- | --- |
| backdrop | PLATE above 72 dp | Place the subject in its setting |
| subject | GLYPH through 28 dp | Carry the contour and primary voids alone |
| detail | ICON at 29–72 dp | Separate the closest lookalike |
| accent | GLYPH | Finish with a few marks that work even without detail |

The 36 dp map sample uses GLYPH. Keep the final accent clear of openings in every layer combination. Leave ribbons, frames and postmarks to the renderer.

Use paths or basic shapes with token classes. Prefer closed fills. Allowed stroke widths are 1.5, 2 and 3. No raw colours, effects, gradients, text, fonts, images, scripts or external references. Never trace, recolour a template or add a logo. Respect the narrow [physical lettering rule](../docs/architecture/EXPLORE_ARCHITECTURE.md#asset-format).

The JVM authoring ceilings per source are **60 paths, 1,200 commands and 8 KiB**. The low-level default stays 6 KiB. Compiled chunks stay below 512 KB. Require 70–92% measured bounding-box occupancy and legibility at 24 dp. A 32 × 32 silhouette IoU above 0.85 needs independent pair review with visible ICON distinctions. Use the [quality gates](../docs/architecture/EXPLORE_ARCHITECTURE.md#quality-gates) for actual measurements and review.

## Depth and recognition

Use Dubrovnik for overlapping roofs behind walls, the Colosseum for an architectural volume and Matterhorn for uneven changes of slope. At PLATE, separate the foreground, the landmark and its setting by value and occlusion where the brief supports all three. Keep the focal silhouette clear. A solitary building can stand alone. Avoid repeating equal triangles for natural rock or evenly spaced slits for water.

Draw the 24 dp subject first with accent enabled and detail hidden. Compare it with the closest sibling in ghost before adding colour. Keep a bridge connected to both walls, stairs visibly stepped and a river narrower than the canyon. At ICON, add material cues such as carved recesses, alternating ledges or reflected water. At PLATE, check that distant scenery stays behind the silhouette. Use vegetation, boats and architectural motifs only when the brief supports them.

## Compare at size

Use the [cloud renderer](../docs/explore-art/GOLDEN_SET_EXECUTION.md#execution-order) on the exact revision under review. Compare both surfaces at all three sizes. Judge Iguazú by its curved stepped drops and Victoria by its long lip above a narrow gorge. Reject identical vertical strips or mist that erases the lip. For Škocjan, preserve the bridge against an irregular vault even in ghost.

The committed golden contact sheet is the size reference for later review. Earlier historical studies remain in the draft archive only as superseded comparison notes.

| Look at | Do | Avoid |
| --- | --- | --- |
| [Cities, rows 1–3](../docs/explore-art/golden-drafts/cities.png) | Separate pointed spires, flat towers with a rose, and four perforated spindles at 24 | Using window colour to distinguish identical tower outlines |
| [Landscape, rows 1 and 6](../docs/explore-art/golden-drafts/land.png) | Balance Fuji around a clipped summit and give Half Dome a cut face with a sweeping back | Turning both into a pointed alpine peak |
| [Stone and earth, rows 2 and 6](../docs/explore-art/golden-drafts/stone.png) | Step masonry beneath the steep peak and let rice fields curve across a low hill | Repeating one straight staircase for both landscapes |

For a control, a different author receives only this guide and one non-golden factual brief. Withhold the linked images and other artwork until submission. Compare it blind among golden renders at all three scales. Record the author, brief, guide revision, source hash, renderer, independent verdict and any visible differences. Keep it outside the 24.

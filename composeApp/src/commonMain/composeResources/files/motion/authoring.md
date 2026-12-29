# MotionScript v2 draft authoring pack

Use the [JSON Schema](motionscript-v2.schema.json), [capabilities](capabilities.json), and [editorial example](editorial.motion.json) together. The schema describes JSON structure and local field limits. The Kotlin decoder also checks timing, graph relationships, property compatibility, layout, budgets, and any supplied catalogue bindings.

The capability document reports a draft version and a null published renderer capability. The local vector renderer registers its supported nodes and tracks at runtime. TV-528 adds travel components. TV-529 adds editor import and preview.

## Travel and editorial components

MotionScript v2 draft 2 adds the typed `MAP_BACKGROUND`, `RANKED_ROUTE_MAP`, `RANK_BADGE`, `STAT_CARD`, `COUNTER`, `COMPARISON` and `FLAG_LABEL` nodes. Maps reuse the offline atlas and great-circle route model; route traces, aircraft markers and counters use deterministic scene-local frame progress. `RANKED_ROUTE_MAP` supports independent route starts and durations, completed routes (`durationFrames: 0` at or before the current frame), and explicit tie groups. The published example is a synthetic, fictional 45-second ten-route countdown with one tied pair, both output profiles and reduced-motion support.

Animated routes and counters must begin and finish while their node and its ancestors are visible (end frames are exclusive). A zero-duration route may already be finished when a map appears; use the scene’s frame count as its start to keep it hidden throughout that scene. Comparisons only accept an equality label when final amounts and units match. When units match, the two bars share one numeric scale.

## Prompt for an external assistant

> Use the attached MotionScript v2 draft pack to produce one complete JSON object for the topic and locale I provide. Copy the schema and capability versions exactly. Use only declared node, geometry, span, track and transition types. Start with short editorial copy and simple scenes. Use your own structural IDs and only the fact, claim or local asset IDs I supply. If none are available, use plain editorial copy and built-in geometry. Use integer 60 fps frames, 10–60 seconds after fades, and avoid covering essential text. Return valid JSON without comments or Markdown fences. If I supply a diagnostic, fix the indicated field and return the full JSON with its stable IDs and an incremented revision.

## Layout and timing

- FREE children get a placement with integer width, height, optional anchor and signed offsets. The root is a free canvas. Values are permille of the parent’s padded area on each axis. A placement aligns the same anchor on the parent and child. The x and y values then offset that point. An optional aspect fits the largest box of the specified physical ratio within that placement for the output format.
- STACK divides the area into vertical cells, ROW into horizontal cells, and GRID into equal cells in row-major order. Padding and gaps use parent-relative permille. Flow uses document order and supplies each child's bounds. Use an inner free group for detailed placement within a cell.
- Siblings paint by ascending z, then document order. Group clipping and transforms apply to descendants. Resting mandatory text must fit within the canvas and any clipping ancestor. Glyph fitting and visibility through animation belong to the renderer and Motion Doctor.
- Node visibility is half-open in scene-local time and intersects ancestor visibility. Omit the endpoints for the full scene. Fades overlap adjacent scenes by 1–60 frames, at most half of either scene. Cuts use zero. The first scene starts at frame zero.
- Keyframes strictly increase inside the target node interval. The first and last values hold outside that range. The destination keyframe defines easing into its value. Reduced motion uses a cut at the fade midpoint, removes spatial transforms, and holds reveals, opacity, progress, and path traces at their maximum keyed values. Highlight and color hold their final keyed values.
- Scalar opacity, reveal, highlight, progress and path trace are permille. Scale uses 1000 for normal size, rotation uses millidegrees, and translations are signed permille in the parent coordinate space. Scale and rotation pivot at the node center. Color tracks interpolate between named theme tokens. Highlight targets text, color targets shapes and progress, progress targets a set-progress slot, and path trace targets a typed path.

## Content and diagnostics

- KEY spans refer to registered localization keys. FACT spans and PROGRESS nodes refer to authorized, typed fact IDs. A draft can be shape-checked without a fact catalogue. A resolved revision needs the authoritative, redacted facts.
- EDITORIAL spans are plain text. The editor reviews claims and rights before a revision is approved. Personal scripts use localization keys and authorized facts. Claim references are opaque editorial references.
- ASSET slots accept only a supplied, approved local catalogue ID of the specified kind. The vector renderer accepts registered icon, flag, and logo vectors. Use typed shapes when no catalogue is available. Pack examples require no catalogue.
- If the validator reports INVALID_TRACK, check the property, value type, frame order, and node interval. For INVALID_LAYOUT, check group parentage, free versus flow placement, padding and clipping. For TOO_MANY, compare both local limits and cumulative limits in the capabilities document.
- Draft revisions are canonicalized and hashed. The versioned decoder returns v1 presets with their original 30 fps timing and hashes. Explicitly author a new v2 revision to use composition.

## Regenerating the pack

From the repository root, run `TRIPVENTORY_REGENERATE_MOTION_PACK=1 CHECK_RERUN=1 scripts/check.sh shared '*MotionAuthoringPackTest'` to refresh the schema and capability files. The same test checks the committed files against the generator during normal runs.

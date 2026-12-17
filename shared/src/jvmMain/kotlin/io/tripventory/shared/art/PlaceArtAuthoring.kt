package io.tripventory.shared.art

/** Shared JVM authoring policy for validation, recognition, contact sheets and pack compilation.
 * The low-level SVG parser keeps its conservative default for callers outside the authoring pipeline.
 * This policy changes no rendering, wire format, shape or path-command limits.
 */
object PlaceArtAuthoring {
    val budget = PlaceArtBudget(maxSourceBytes = 8 * 1024)

    fun parse(artKey: String, source: String): PlaceArtDrawing =
        PlaceArtSvgSubset.parse(artKey, source, budget)
}

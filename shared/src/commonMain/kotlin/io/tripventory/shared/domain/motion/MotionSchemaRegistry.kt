package io.tripventory.shared.domain.motion

/** Per-scene-type bounds the validator enforces and capability discovery (TV-503+) can publish. */
data class MotionSceneSpec(
    val type: String,
    val minFacts: Int,
    val maxFacts: Int,
    val needsHeadline: Boolean,
    val minFrames: Int = MotionLimits.MIN_SCENE_FRAMES,
    val maxFrames: Int = MotionLimits.MAX_SCENE_FRAMES,
)

/** Registry of supported schema versions and the scene vocabulary of each. Unknown versions are never reinterpreted. */
object MotionSchemaRegistry {
    val supportedVersions: Set<Int> = setOf(MotionLimits.SCHEMA_VERSION)

    private val v1: Map<String, MotionSceneSpec> = listOf(
        MotionSceneSpec("HOOK", 0, 0, needsHeadline = true),
        MotionSceneSpec("STAT", 1, 1, needsHeadline = true),
        MotionSceneSpec("MAP_SEQUENCE", 1, MotionLimits.MAX_FACT_REFS_PER_SCENE, needsHeadline = false),
        MotionSceneSpec("COLLECTION_REVEAL", 1, MotionLimits.MAX_FACT_REFS_PER_SCENE, needsHeadline = false),
        MotionSceneSpec("RANKED_LIST", 1, MotionLimits.MAX_RANKED_ROWS, needsHeadline = true),
        MotionSceneSpec("FLAG_GRID", 1, MotionLimits.MAX_FLAG_GRID, needsHeadline = false, minFrames = MotionLimits.FLAG_GRID_MIN_FRAMES, maxFrames = MotionLimits.FLAG_GRID_MAX_FRAMES),
        MotionSceneSpec("COMPARISON", 2, 2, needsHeadline = false, minFrames = MotionLimits.COMPARISON_MIN_FRAMES, maxFrames = MotionLimits.COMPARISON_MAX_FRAMES),
        MotionSceneSpec("END_CARD", 0, 0, needsHeadline = true),
    ).associateBy { it.type }

    fun scenes(version: Int): Map<String, MotionSceneSpec> = if (version == 1) v1 else emptyMap()

    fun specFor(version: Int, scene: MotionScene): MotionSceneSpec? = scenes(version)[typeName(scene)]

    fun typeName(scene: MotionScene): String = when (scene) {
        is MotionScene.Hook -> "HOOK"
        is MotionScene.Stat -> "STAT"
        is MotionScene.MapSequence -> "MAP_SEQUENCE"
        is MotionScene.CollectionReveal -> "COLLECTION_REVEAL"
        is MotionScene.RankedList -> "RANKED_LIST"
        is MotionScene.FlagGrid -> "FLAG_GRID"
        is MotionScene.Comparison -> "COMPARISON"
        is MotionScene.EndCard -> "END_CARD"
    }
}

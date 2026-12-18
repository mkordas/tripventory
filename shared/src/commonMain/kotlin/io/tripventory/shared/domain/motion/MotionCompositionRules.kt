package io.tripventory.shared.domain.motion

object MotionCompositionLimits {
    const val SCHEMA_VERSION = MotionProfileResolver.NATIVE_SCHEMA_VERSION
    const val CAPABILITY_VERSION = "motion-composition-draft-2"
    const val MAX_NODES_PER_SCENE = 64
    const val MAX_NODES = 640
    const val MAX_GROUP_DEPTH = 4
    const val MAX_TRACKS_PER_SCENE = 192
    const val MAX_KEYFRAMES_PER_TRACK = 32
    const val MAX_KEYFRAMES = 4096
    const val MAX_SPANS_PER_TEXT = 16
    const val MAX_SPANS = 1024
    const val MAX_LITERAL_CHARS_PER_SPAN = 240
    const val MAX_LITERAL_CHARS = 12_000
    const val MAX_GEOMETRY_PER_SHAPE = 64
    const val MAX_GEOMETRY = 4096
    const val MAX_ASSETS = 32
    const val MAX_COUNTRIES_PER_MAP = 12
    const val MAX_ROUTES_PER_MAP = 16
    const val MAX_CLAIMS = 32
    const val MAX_FACT_SLOTS = MotionFactLimits.MAX_FACTS
    const val MAX_DRAW_OPERATIONS = 1_000_000L
    const val MAX_TRANSITION_FRAMES = MotionOutputProfile.NATIVE_FPS
    const val MAX_SCENE_FRAMES = 30 * MotionOutputProfile.NATIVE_FPS
    const val MIN_SCENE_FRAMES = MotionOutputProfile.NATIVE_FPS
}

/** Already-approved local catalogue IDs and authorized facts. No lookup or network access occurs during decode. */
data class MotionCompositionBindings(
    val assets: Map<String, MotionAssetKind> = emptyMap(),
    val facts: Map<String, MotionFactKind>? = null,
    val claimIds: Set<String>? = null,
)

internal fun MotionTrackProperty.accepts(content: MotionNodeContent): Boolean = when (this) {
    MotionTrackProperty.OPACITY, MotionTrackProperty.TRANSLATION, MotionTrackProperty.SCALE,
    MotionTrackProperty.ROTATION, MotionTrackProperty.REVEAL -> true
    MotionTrackProperty.HIGHLIGHT -> content is MotionNodeContent.Text
    MotionTrackProperty.COLOR -> content is MotionNodeContent.Shape || content is MotionNodeContent.Progress
    MotionTrackProperty.PROGRESS -> content is MotionNodeContent.Progress
    MotionTrackProperty.PATH_TRACE -> content is MotionNodeContent.Shape && content.geometry is MotionGeometry.Path
}

internal fun MotionTrackProperty.accepts(value: MotionTrackValue): Boolean = when (this) {
    MotionTrackProperty.TRANSLATION -> value is MotionTrackValue.Point && value.offset.x in -1000..1000 && value.offset.y in -1000..1000
    MotionTrackProperty.COLOR -> value is MotionTrackValue.Color
    MotionTrackProperty.SCALE -> value is MotionTrackValue.Scalar && value.amount in 0..4000
    MotionTrackProperty.ROTATION -> value is MotionTrackValue.Scalar && value.amount in -360_000..360_000
    else -> value is MotionTrackValue.Scalar && value.amount in 0..1000
}

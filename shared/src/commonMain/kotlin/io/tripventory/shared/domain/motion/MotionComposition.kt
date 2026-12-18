package io.tripventory.shared.domain.motion

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Native 60 fps authoring document. V1 presets continue to use [MotionScript]. */
@Serializable
data class MotionComposition(
    val schemaVersion: Int,
    val capabilityVersion: String,
    val revision: Int,
    val purpose: MotionPurpose,
    val format: MotionFormat,
    val locale: String,
    val fps: Int = MotionOutputProfile.NATIVE_FPS,
    val theme: MotionTheme = MotionTheme.TRIPVENTORY,
    val seed: Long,
    val context: StoryContext,
    val privacy: MotionPrivacyPolicy,
    val claimRefs: List<String> = emptyList(),
    val scenes: List<MotionCompositionScene>,
)

@Serializable
data class MotionCompositionScene(
    val id: String,
    val frames: Int,
    val transition: MotionTransition = MotionTransition.CUT,
    val transitionFrames: Int = 0,
    val background: MotionColor? = null,
    val nodes: List<MotionNode>,
    val tracks: List<MotionTrack> = emptyList(),
)

@Serializable
data class MotionNode(
    val id: String,
    val content: MotionNodeContent,
    val parentId: String? = null,
    val placement: MotionPlacement? = null,
    val startFrame: Int = 0,
    val endFrame: Int? = null,
    val z: Int = 0,
)

@Serializable
enum class MotionColor { SURFACE, INK, ACCENT, CAUTION, SUCCESS, INFO, NEUTRAL }

@Serializable
enum class MotionAnchor(val x: Int, val y: Int) {
    TOP_START(0, 0), TOP_CENTER(500, 0), TOP_END(1000, 0),
    CENTER_START(0, 500), CENTER(500, 500), CENTER_END(1000, 500),
    BOTTOM_START(0, 1000), BOTTOM_CENTER(500, 1000), BOTTOM_END(1000, 1000),
}

/** Offsets and size in parent-relative permille, measured from matching parent and child anchors. */
@Serializable
data class MotionPlacement(
    val width: Int,
    val height: Int,
    val x: Int = 0,
    val y: Int = 0,
    val anchor: MotionAnchor = MotionAnchor.TOP_START,
    val aspect: MotionAspect? = null,
)

@Serializable
enum class MotionAspect(val width: Int, val height: Int) {
    SQUARE(1, 1), LANDSCAPE_16_9(16, 9), PORTRAIT_9_16(9, 16),
}

@Serializable
enum class MotionFlow { FREE, STACK, ROW, GRID }

@Serializable
enum class MotionAssetKind { ICON, FLAG, LOGO, IMAGE }

@Serializable
sealed interface MotionNodeContent {
    @Serializable
    @SerialName("GROUP")
    data class Group(
        val flow: MotionFlow = MotionFlow.FREE,
        val padding: Int = 0,
        val gap: Int = 0,
        val columns: Int = 1,
        val clip: Boolean = false,
    ) : MotionNodeContent

    @Serializable
    @SerialName("TEXT")
    data class Text(val spans: List<MotionTextSpan>, val mandatory: Boolean = true) : MotionNodeContent

    @Serializable
    @SerialName("SHAPE")
    data class Shape(val geometry: MotionGeometry, val color: MotionColor = MotionColor.ACCENT) : MotionNodeContent

    @Serializable
    @SerialName("ASSET")
    data class Asset(val kind: MotionAssetKind, val assetId: String) : MotionNodeContent

    @Serializable
    @SerialName("PROGRESS")
    data class Progress(val factId: String, val color: MotionColor = MotionColor.ACCENT) : MotionNodeContent

    @Serializable
    @SerialName("MAP_BACKGROUND")
    data class MapBackground(val countries: List<String>) : MotionNodeContent

    @Serializable
    @SerialName("RANKED_ROUTE_MAP")
    data class RankedRouteMap(
        val countries: List<String>,
        val routes: List<MotionRankedRoute>,
    ) : MotionNodeContent

    @Serializable
    @SerialName("RANK_BADGE")
    data class RankBadge(val rank: Int) : MotionNodeContent

    @Serializable
    @SerialName("STAT_CARD")
    data class StatCard(
        val label: String,
        val value: Int,
        val unit: String? = null,
        val method: String? = null,
    ) : MotionNodeContent

    @Serializable
    @SerialName("COUNTER")
    data class Counter(val value: MotionCounterValue) : MotionNodeContent

    @Serializable
    @SerialName("COMPARISON")
    data class Comparison(
        val left: MotionCounterValue,
        val right: MotionCounterValue,
        val equalityKey: String? = null,
    ) : MotionNodeContent

    @Serializable
    @SerialName("FLAG_LABEL")
    data class FlagLabel(val assetId: String, val label: String) : MotionNodeContent
}

@Serializable
data class MotionGeoCoordinate(val latitudeMicroDegrees: Int, val longitudeMicroDegrees: Int)

@Serializable
data class MotionRankedRoute(
    val id: String,
    val rank: Int,
    val distanceKm: Int,
    val originLabel: String,
    val destinationLabel: String,
    val origin: MotionGeoCoordinate,
    val destination: MotionGeoCoordinate,
    val startFrame: Int,
    val durationFrames: Int,
    val tieGroup: String? = null,
)

@Serializable
data class MotionCounterValue(
    val amount: Int,
    val startFrame: Int,
    val durationFrames: Int,
    val unit: String? = null,
)

@Serializable
enum class MotionTextStyle { BODY, EMPHASIS, HIGHLIGHT }

@Serializable
sealed interface MotionTextSpan {
    @Serializable
    @SerialName("KEY")
    data class Key(val key: String, val style: MotionTextStyle = MotionTextStyle.BODY) : MotionTextSpan

    @Serializable
    @SerialName("FACT")
    data class Fact(val factId: String, val kind: MotionFactKind, val style: MotionTextStyle = MotionTextStyle.BODY) : MotionTextSpan

    @Serializable
    @SerialName("EDITORIAL")
    data class Editorial(val text: String, val style: MotionTextStyle = MotionTextStyle.BODY) : MotionTextSpan
}

@Serializable
data class MotionPoint(val x: Int, val y: Int)

@Serializable
sealed interface MotionGeometry {
    @Serializable
    @SerialName("RECT")
    data class Rect(val radius: Int = 0) : MotionGeometry

    @Serializable
    @SerialName("ELLIPSE")
    data object Ellipse : MotionGeometry

    @Serializable
    @SerialName("LINE")
    data class Line(val from: MotionPoint, val to: MotionPoint) : MotionGeometry

    @Serializable
    @SerialName("POLYGON")
    data class Polygon(val points: List<MotionPoint>) : MotionGeometry

    @Serializable
    @SerialName("PATH")
    data class Path(val start: MotionPoint, val commands: List<MotionPathCommand>, val closed: Boolean = false) : MotionGeometry
}

@Serializable
sealed interface MotionPathCommand {
    @Serializable
    @SerialName("LINE_TO")
    data class LineTo(val to: MotionPoint) : MotionPathCommand

    @Serializable
    @SerialName("QUAD_TO")
    data class QuadTo(val control: MotionPoint, val to: MotionPoint) : MotionPathCommand
}

@Serializable
enum class MotionTrackProperty {
    OPACITY, TRANSLATION, SCALE, ROTATION, REVEAL, HIGHLIGHT, COLOR, PROGRESS, PATH_TRACE,
}

@Serializable
data class MotionTrack(
    val nodeId: String,
    val property: MotionTrackProperty,
    val keyframes: List<MotionKeyframe>,
)

@Serializable
data class MotionKeyframe(
    val frame: Int,
    val value: MotionTrackValue,
    val easing: MotionEasing = MotionEasing.LINEAR,
)

@Serializable
sealed interface MotionTrackValue {
    @Serializable
    @SerialName("SCALAR")
    data class Scalar(val amount: Int) : MotionTrackValue

    @Serializable
    @SerialName("POINT")
    data class Point(val offset: MotionPoint) : MotionTrackValue

    @Serializable
    @SerialName("COLOR")
    data class Color(val token: MotionColor) : MotionTrackValue
}

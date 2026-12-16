package io.tripventory.shared.domain.motion

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * MotionScript v1 (TV-502): a declarative, code-free description of a short story video.
 *
 * Pure data: no rendering, I/O, clock or AI. All numbers are integers (frames, seeds) so the canonical
 * form and the timeline never depend on floating point formatting. Decode and validate through
 * [MotionScriptDecoder]; compile with [MotionTimelineCompiler].
 */
@Serializable
data class MotionScript(
    val schemaVersion: Int,
    val purpose: MotionPurpose,
    val format: MotionFormat,
    val locale: String,
    val theme: MotionTheme = MotionTheme.TRIPVENTORY,
    val fps: Int = MotionLimits.FPS,
    val seed: Long,
    val context: StoryContext,
    val privacy: MotionPrivacyPolicy,
    val scenes: List<MotionScene>,
)

@Serializable
enum class MotionPurpose { PERSONAL_PRIVATE, EDITORIAL_PUBLIC }

/** Output format; the renderer reflows each scene per format (never crops). */
@Serializable
enum class MotionFormat(val width: Int, val height: Int) {
    STORY_9_16(1080, 1920),
    PORTRAIT_4_5(1080, 1350),
}

@Serializable
enum class MotionTheme { TRIPVENTORY }

@Serializable
enum class MotionTransition { CUT, FADE }

@Serializable
enum class MotionEasing { LINEAR, EASE_IN_OUT_CUBIC }

@Serializable
enum class MotionCamera { FIT_TARGETS, WORLD }

@Serializable
enum class MotionReveal { SEQUENTIAL, SIMULTANEOUS }

/** Typed selector resolved server-side from authorized IDs; it never carries figures and never creates records. */
@Serializable
enum class StoryContextKind(val personal: Boolean, val needsYear: Boolean, val needsRef: Boolean) {
    LIFETIME(true, false, false),
    YEAR(true, true, false),
    SELECTED_ACTIVITIES(true, false, true),
    COLLECTED_ENTITY(true, false, true),
    SET_PROGRESS(true, false, true),
    CONFIRMED_EXPERIENCE(true, false, true),
    TROPHY(true, false, true),
    RECORD(true, false, true),
    IMPORT_RESULT(true, false, true),
    EDITORIAL_TOPIC(false, false, true),
}

@Serializable
data class StoryContext(
    val kind: StoryContextKind,
    val year: Int? = null,
    /** Opaque canonical/authorized id; never a name, coordinate or free text. */
    val ref: String? = null,
)

@Serializable
enum class MotionPrivacyPreset { AGGREGATE, PRIVATE_PREVIEW }

/**
 * What identifying detail the manifest may carry. Identifiers (flight numbers, bookings, exact timestamps,
 * raw GPS) are never allowed in v1, so [showIdentifiers] must stay false.
 */
@Serializable
data class MotionPrivacyPolicy(
    val preset: MotionPrivacyPreset = MotionPrivacyPreset.AGGREGATE,
    val showNames: Boolean = false,
    val showDates: Boolean = false,
    val showIdentifiers: Boolean = false,
)

/** Scene payloads are typed; the registry (not the script) owns layout and motion. */
@Serializable
sealed class MotionScene {
    abstract val id: String
    abstract val frames: Int
    abstract val transition: MotionTransition
    abstract val transitionFrames: Int
    abstract val easing: MotionEasing

    @Serializable
    @SerialName("HOOK")
    data class Hook(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val headlineKey: String,
    ) : MotionScene()

    @Serializable
    @SerialName("STAT")
    data class Stat(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val headlineKey: String,
        val factRefs: List<String>,
    ) : MotionScene()

    @Serializable
    @SerialName("MAP_SEQUENCE")
    data class MapSequence(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val factRefs: List<String>,
        val camera: MotionCamera = MotionCamera.FIT_TARGETS,
        val reveal: MotionReveal = MotionReveal.SEQUENTIAL,
    ) : MotionScene()

    @Serializable
    @SerialName("COLLECTION_REVEAL")
    data class CollectionReveal(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val factRefs: List<String>,
        /** Seeded celebratory particles, 0 disables. */
        val particles: Int = 0,
    ) : MotionScene()

    @Serializable
    @SerialName("RANKED_LIST")
    data class RankedList(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val headlineKey: String,
        val factRefs: List<String>,
    ) : MotionScene()

    @Serializable
    @SerialName("FLAG_GRID")
    data class FlagGrid(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val factRefs: List<String>,
        /** Locale-catalogue key for the source/credit line; unresolved keys draw nothing. */
        val creditKey: String? = null,
    ) : MotionScene()

    /**
     * Two independent numeric counters on one timeline. Each side has its own start and count-up duration
     * in scene-local frames (`duration == 0` means the default hold window, 60 % of the scene).
     */
    @Serializable
    @SerialName("COMPARISON")
    data class Comparison(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val headlineKey: String? = null,
        val methodKey: String,
        val factRefs: List<String>,
        val leftStart: Int = 0,
        val leftDuration: Int = 0,
        val rightStart: Int = 0,
        val rightDuration: Int = 0,
    ) : MotionScene()

    @Serializable
    @SerialName("END_CARD")
    data class EndCard(
        override val id: String,
        override val frames: Int,
        override val transition: MotionTransition = MotionTransition.CUT,
        override val transitionFrames: Int = 0,
        override val easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC,
        val headlineKey: String,
    ) : MotionScene()

    /** Fact ids this scene references (empty for text-only scenes). */
    val factRefList: List<String>
        get() = when (this) {
            is Stat -> factRefs
            is MapSequence -> factRefs
            is CollectionReveal -> factRefs
            is RankedList -> factRefs
            is FlagGrid -> factRefs
            is Comparison -> factRefs
            is Hook, is EndCard -> emptyList()
        }

    val headlineKeyOrNull: String?
        get() = when (this) {
            is Hook -> headlineKey
            is Stat -> headlineKey
            is RankedList -> headlineKey
            is EndCard -> headlineKey
            is Comparison -> headlineKey
            is MapSequence, is CollectionReveal, is FlagGrid -> null
        }
}

/** Provisional v1 bounds (docs/architecture/MOTION_ENGINE.md §3); tuned later by TV-501/TV-518. */
object MotionLimits {
    const val FPS = 30
    const val SCHEMA_VERSION = 1
    const val MAX_SCRIPT_BYTES = 256 * 1024
    const val MAX_JSON_DEPTH = 16
    const val MAX_SCENES = 20
    const val MIN_TOTAL_FRAMES = 10 * FPS
    const val MAX_TOTAL_FRAMES = 60 * FPS
    const val MIN_SCENE_FRAMES = FPS
    const val MAX_SCENE_FRAMES = 30 * FPS
    const val MAX_TRANSITION_FRAMES = FPS
    const val MAX_FACT_REFS_PER_SCENE = 100
    const val MAX_RANKED_ROWS = 8
    const val MAX_FLAG_GRID = 12
    const val FLAG_GRID_MIN_FRAMES = 60
    const val FLAG_GRID_MAX_FRAMES = 300
    const val COMPARISON_MIN_FRAMES = 60
    const val COMPARISON_MAX_FRAMES = 300
    const val MAX_PARTICLES = 200
    const val MAX_ID_LENGTH = 64
    const val MAX_ERRORS = 50
    const val MAX_SEED = 4_294_967_295L
    val locales: Set<String> = setOf("en", "pl", "de", "es", "fr", "it", "pt")
    val sceneIdPattern = Regex("[a-z][a-z0-9_]{0,31}")
    val refPattern = Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")
    val headlineKeyPattern = Regex("motion(\\.[a-z][A-Za-z0-9_]*){1,6}")
}

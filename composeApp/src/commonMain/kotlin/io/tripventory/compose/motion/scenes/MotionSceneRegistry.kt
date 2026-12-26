package io.tripventory.compose.motion.scenes

import androidx.compose.ui.text.TextMeasurer
import io.tripventory.compose.map.WorldMapRing
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionScene

/** Resolves `motion.*` locale-catalogue keys; null means the key is unknown and nothing is drawn for it. */
internal fun interface MotionSceneText {
    fun resolve(key: String, locale: String): String?
}

/** Everything the basic scenes need from the host to measure and draw text. No clock, no global state. */
internal class MotionSceneEnvironment(
    val text: MotionSceneText,
    val measurer: TextMeasurer,
    val density: Density,
    val fonts: FontFamily?,
    val direction: LayoutDirection = LayoutDirection.Ltr,
    val studioLayout: Boolean = false,
)

/** Reasons a scene cannot be rendered by the basic scenes; stable codes for the preflight and tests. */
internal enum class MotionSceneIssue(val message: String) {
    TOO_SHORT("below the minimum frame count"), TOO_LONG("above the maximum frame count"),
    MISSING_FACT("needs exactly one fact"), TOO_MANY_FACTS("shows exactly one fact"), NOT_A_BASIC_SCENE("not a basic scene"),
}

/** Frame-duration and fact requirements per basic scene kind: one source for [issues] and [rejection]. */
internal object MotionSceneRequirements {
    private class Rule(val minFrames: Int, val maxFrames: Int, val facts: Int)

    private val rules = mapOf(
        MotionSceneKind.HOOK to Rule(30, 450, 0),
        MotionSceneKind.STAT to Rule(60, 300, 1),
        MotionSceneKind.END_CARD to Rule(45, 450, 0),
    )

    fun issues(scene: MotionScene): List<MotionSceneIssue> {
        val rule = rules[MotionSceneKind.of(scene)] ?: return listOf(MotionSceneIssue.NOT_A_BASIC_SCENE)
        val refs = scene.factRefList.distinct().size
        return buildList {
            if (scene.frames < rule.minFrames) add(MotionSceneIssue.TOO_SHORT)
            if (scene.frames > rule.maxFrames) add(MotionSceneIssue.TOO_LONG)
            if (refs < rule.facts) add(MotionSceneIssue.MISSING_FACT)
            if (refs > rule.facts) add(MotionSceneIssue.TOO_MANY_FACTS)
        }
    }

    fun rejection(scene: MotionScene): String? = issues(scene).firstOrNull()?.message
}

/**
 * Explicit leaf registration slots, one per scene family. Nothing is registered globally and a null slot is
 * never reported as supported. TV-511 [previewSlots] fills the assembled v1 set.
 */
internal class MotionSceneSlots(
    val hook: MotionSceneContribution? = null,
    val stat: MotionSceneContribution? = null,
    val mapSequence: MotionSceneContribution? = null,
    val collectionReveal: MotionSceneContribution? = null,
    val rankedList: MotionSceneContribution? = null,
    val flagGrid: MotionSceneContribution? = null,
    val comparison: MotionSceneContribution? = null,
    val endCard: MotionSceneContribution? = null,
) {
    fun registry(): MotionFrameRegistry =
        MotionFrameRegistry.of(listOfNotNull(hook, stat, mapSequence, collectionReveal, rankedList, flagGrid, comparison, endCard))

    fun with(
        hook: MotionSceneContribution? = this.hook,
        stat: MotionSceneContribution? = this.stat,
        mapSequence: MotionSceneContribution? = this.mapSequence,
        collectionReveal: MotionSceneContribution? = this.collectionReveal,
        rankedList: MotionSceneContribution? = this.rankedList,
        flagGrid: MotionSceneContribution? = this.flagGrid,
        comparison: MotionSceneContribution? = this.comparison,
        endCard: MotionSceneContribution? = this.endCard,
    ) = MotionSceneSlots(hook, stat, mapSequence, collectionReveal, rankedList, flagGrid, comparison, endCard)
}

internal object MotionSceneRegistry {
    val basicCapabilities: Set<MotionCapability> = setOf(
        MotionCapability.FORMAT_STORY_9_16, MotionCapability.FORMAT_PORTRAIT_4_5, MotionCapability.REDUCED_MOTION,
    )

    /** Hook, stat and end card only; other families stay empty until [previewSlots] or a later assembler. */
    fun basicSlots(env: MotionSceneEnvironment) = MotionSceneSlots(
        hook = HookScene(env), stat = StatScene(env), endCard = EndCardScene(env),
    )

    fun basic(env: MotionSceneEnvironment): MotionFrameRegistry = basicSlots(env).registry()

    /**
     * Assembled v1 preview registry: basic scenes plus the TV-505 map and TV-507/508/509 leaves.
     * Kinds without a contribution never appear in [MotionFrameRegistry.supportedKinds].
     */
    fun previewSlots(
        env: MotionSceneEnvironment,
        flags: MotionFlagMetaSource = MotionFlagMetaSource.None,
        reveal: MotionRevealMetaSource = MotionRevealMetaSource.None,
        maps: MotionMapSpecSource = MotionMapSpecSource.None,
        rings: () -> List<WorldMapRing> = { emptyList() },
    ) = basicSlots(env).with(
        mapSequence = MapSequenceScene(env, maps, rings),
        collectionReveal = CollectionRevealScene(env, reveal),
        rankedList = RankedListMotionScene(env),
        flagGrid = FlagGridScene(env, flags),
        comparison = ComparisonScene(env),
    )

    fun preview(
        env: MotionSceneEnvironment,
        flags: MotionFlagMetaSource = MotionFlagMetaSource.None,
        reveal: MotionRevealMetaSource = MotionRevealMetaSource.None,
        maps: MotionMapSpecSource = MotionMapSpecSource.None,
        rings: () -> List<WorldMapRing> = { emptyList() },
    ): MotionFrameRegistry = previewSlots(env, flags, reveal, maps, rings).registry()

    /** Local Studio variants occupy existing v1 slots only for this explicitly assembled preview. */
    fun miniatures(
        env: MotionSceneEnvironment,
        placeFact: MotionFact,
        drawing: PlaceArtDrawing,
        atlasFact: MotionFact,
        timeline: AtlasInkTimeline,
        rings: List<WorldMapRing>,
    ): MotionFrameRegistry = MotionSceneSlots(
        collectionReveal = PlaceInkInScene(env, placeFact, drawing),
        mapSequence = AtlasTimeLapseScene(env, atlasFact, timeline, rings),
    ).registry()

    /** Pure preflight over a whole script, usable without any canvas. */
    fun preflight(
        scenes: List<MotionScene>, snapshot: MotionFactSnapshot, format: MotionFormat, motion: CollectorMotion,
        registry: MotionFrameRegistry,
    ) = registry.firstUnsupported(scenes, format, motion, snapshot)
}

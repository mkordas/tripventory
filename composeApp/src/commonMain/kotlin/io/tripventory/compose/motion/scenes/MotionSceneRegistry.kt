package io.tripventory.compose.motion.scenes

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionCapability
import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.compose.motion.MotionSceneContribution
import io.tripventory.compose.motion.MotionSceneKind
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
)

/** Reasons a scene cannot be rendered by the basic scenes; stable codes for the preflight and tests. */
internal enum class MotionSceneIssue { TOO_SHORT, TOO_LONG, MISSING_FACT, TOO_MANY_FACTS, NOT_A_BASIC_SCENE }

/** Frame-duration and fact requirements per basic scene kind. */
internal object MotionSceneRequirements {
    private class Rule(val minFrames: Int, val maxFrames: Int, val minFacts: Int, val maxFacts: Int)

    private val rules = mapOf(
        MotionSceneKind.HOOK to Rule(30, 150, 0, 0),
        MotionSceneKind.STAT to Rule(60, 300, 1, 2),
        MotionSceneKind.END_CARD to Rule(45, 180, 0, 0),
    )

    fun issues(scene: MotionScene, snapshot: MotionFactSnapshot): List<MotionSceneIssue> {
        val rule = rules[MotionSceneKind.of(scene)] ?: return listOf(MotionSceneIssue.NOT_A_BASIC_SCENE)
        val refs = scene.factRefList.distinct()
        val ids = snapshot.factIds
        return buildList {
            if (scene.frames < rule.minFrames) add(MotionSceneIssue.TOO_SHORT)
            if (scene.frames > rule.maxFrames) add(MotionSceneIssue.TOO_LONG)
            if (refs.size < rule.minFacts || refs.any { it !in ids }) add(MotionSceneIssue.MISSING_FACT)
            if (refs.size > rule.maxFacts) add(MotionSceneIssue.TOO_MANY_FACTS)
        }
    }

    fun rejection(scene: MotionScene): String? {
        val rule = rules[MotionSceneKind.of(scene)] ?: return "not a basic scene"
        val refs = scene.factRefList.distinct().size
        return when {
            scene.frames < rule.minFrames -> "needs at least ${rule.minFrames} frames"
            scene.frames > rule.maxFrames -> "at most ${rule.maxFrames} frames"
            refs < rule.minFacts -> "needs at least ${rule.minFacts} fact"
            refs > rule.maxFacts -> "shows at most ${rule.maxFacts} facts"
            else -> null
        }
    }
}

/**
 * Explicit leaf registration slots, one per scene family. TV-507/508/509/527 fill the others; nothing is
 * registered globally and a null slot is never reported as supported.
 */
internal class MotionSceneSlots(
    val hook: MotionSceneContribution? = null,
    val stat: MotionSceneContribution? = null,
    val mapSequence: MotionSceneContribution? = null,
    val collectionReveal: MotionSceneContribution? = null,
    val rankedList: MotionSceneContribution? = null,
    val endCard: MotionSceneContribution? = null,
) {
    fun registry(): MotionFrameRegistry =
        MotionFrameRegistry.of(listOfNotNull(hook, stat, mapSequence, collectionReveal, rankedList, endCard))

    fun with(
        hook: MotionSceneContribution? = this.hook,
        stat: MotionSceneContribution? = this.stat,
        mapSequence: MotionSceneContribution? = this.mapSequence,
        collectionReveal: MotionSceneContribution? = this.collectionReveal,
        rankedList: MotionSceneContribution? = this.rankedList,
        endCard: MotionSceneContribution? = this.endCard,
    ) = MotionSceneSlots(hook, stat, mapSequence, collectionReveal, rankedList, endCard)
}

internal object MotionSceneRegistry {
    val basicCapabilities: Set<MotionCapability> = setOf(
        MotionCapability.FORMAT_STORY_9_16, MotionCapability.FORMAT_PORTRAIT_4_5, MotionCapability.REDUCED_MOTION,
    )

    /** Hook, stat and end card only; map, collection and ranked scenes stay unsupported until their tickets. */
    fun basicSlots(env: MotionSceneEnvironment) = MotionSceneSlots(
        hook = HookScene(env), stat = StatScene(env), endCard = EndCardScene(env),
    )

    fun basic(env: MotionSceneEnvironment): MotionFrameRegistry = basicSlots(env).registry()

    /** Pure preflight over a whole script, usable without any canvas. */
    fun preflight(
        scenes: List<MotionScene>, snapshot: MotionFactSnapshot, format: MotionFormat, motion: CollectorMotion,
        registry: MotionFrameRegistry,
    ) = registry.firstUnsupported(scenes, format, motion, snapshot)
}

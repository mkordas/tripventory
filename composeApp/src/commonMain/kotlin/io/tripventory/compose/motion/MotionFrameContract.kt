package io.tripventory.compose.motion

import androidx.compose.ui.graphics.drawscope.DrawScope
import io.tripventory.shared.domain.motion.ActiveScene
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionCamera
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScene

/** Scene families a contribution can render; one per [MotionScene] subtype. */
internal enum class MotionSceneKind {
    HOOK, STAT, MAP_SEQUENCE, COLLECTION_REVEAL, RANKED_LIST, FLAG_GRID, COMPARISON, END_CARD;

    companion object {
        fun of(scene: MotionScene): MotionSceneKind = when (scene) {
            is MotionScene.Hook -> HOOK
            is MotionScene.Stat -> STAT
            is MotionScene.MapSequence -> MAP_SEQUENCE
            is MotionScene.CollectionReveal -> COLLECTION_REVEAL
            is MotionScene.RankedList -> RANKED_LIST
            is MotionScene.FlagGrid -> FLAG_GRID
            is MotionScene.Comparison -> COMPARISON
            is MotionScene.EndCard -> END_CARD
        }
    }
}

/** Optional features of a scene a contribution may or may not implement. */
internal enum class MotionCapability { FORMAT_STORY_9_16, FORMAT_PORTRAIT_4_5, REDUCED_MOTION, PARTICLES, WORLD_CAMERA }

/**
 * Everything a scene draws from, for exactly one frame. Immutable and self-contained: no clock,
 * no randomness beyond [seed], and nothing carried over from another frame, so seeking is exact.
 */
internal class MotionFrameInput private constructor(
    val sceneIndex: Int,
    val scene: MotionScene,
    val localFrame: Int,
    val progressPermille: Int,
    val opacityPermille: Int,
    val format: MotionFormat,
    val locale: String,
    val seed: Long,
    val motion: CollectorMotion,
    /** Only the facts the scene references, in reference order. Unresolvable refs are in [missingFactRefs]. */
    val facts: List<MotionFact>,
    val missingFactRefs: List<String>,
    /** A local example may identify public subjects, never a personal history. */
    val publicNamesAllowed: Boolean,
) {
    val kind: MotionSceneKind get() = MotionSceneKind.of(scene)

    /** Seed for per-scene randomness; fixed per project/scene so particles never depend on other frames. */
    val sceneSeed: Long get() = mixSeed(seed, sceneIndex)

    companion object {
        /** splitmix64 finalizer over (seed, index), reduced to the 32-bit seed range. */
        internal fun mixSeed(seed: Long, index: Int): Long {
            var z = seed * -0x61c8864680b583ebL + (index + 1L) * -0x4b47_2d9f_a0ee_a3a5L
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return (z xor (z ushr 31)) and MotionLimits.MAX_SEED
        }

        const val MAX_FACTS = MotionLimits.MAX_FACT_REFS_PER_SCENE

        fun of(
            active: ActiveScene,
            format: MotionFormat,
            locale: String,
            seed: Long,
            snapshot: MotionFactSnapshot,
            motion: CollectorMotion = CollectorMotion.STANDARD,
            factIndex: Map<String, MotionFact>? = null,
        ): MotionFrameInput {
            val scene = active.timelineScene.scene
            require(active.localFrame in 0 until scene.frames) { "localFrame ${active.localFrame} outside scene" }
            require(active.progressPermille in 0..1000) { "progress out of range" }
            require(active.opacityPermille in 0..1000) { "opacity out of range" }
            require(locale in MotionLimits.locales) { "unsupported locale" }
            require(seed in 0..MotionLimits.MAX_SEED) { "seed out of range" }
            require(locale == snapshot.locale) { "locale does not match the fact snapshot" }
            val refs = scene.factRefList.distinct()
            require(refs.size <= MAX_FACTS) { "scene references more than $MAX_FACTS facts" }
            val byId = factIndex ?: HashMap<String, MotionFact>(snapshot.facts.size).also { index ->
                for (f in snapshot.facts) require(index.put(f.id, f) == null) { "duplicate fact id in snapshot" }
            }
            val found = refs.mapNotNull { byId[it] }
            return MotionFrameInput(
                active.timelineScene.index, scene, active.localFrame,
                if (motion == CollectorMotion.REDUCED) 1000 else active.progressPermille,
                active.opacityPermille, format, locale, seed, motion, found,
                refs.filter { it !in byId },
                snapshot.purpose == MotionPurpose.EDITORIAL_PUBLIC && snapshot.privacy.showNames,
            )
        }
    }
}

/** Result of asking a registry whether it can render a scene. Never optimistic. */
internal sealed interface MotionSupport {
    data object Supported : MotionSupport
    data class Unsupported(val reason: MotionUnsupportedReason, val detail: String? = null) : MotionSupport
}

internal enum class MotionUnsupportedReason { NO_CONTRIBUTION, MISSING_CAPABILITY, MISSING_FACTS, REJECTED_BY_CONTRIBUTION }

/** A leaf scene family. Pure: [draw] may only read [input] and paint into the scope. */
internal interface MotionSceneContribution {
    val kind: MotionSceneKind
    val capabilities: Set<MotionCapability>

    /** Scene-specific checks beyond kind and capabilities; null means acceptable. */
    fun reject(scene: MotionScene): String? = null

    fun draw(scope: DrawScope, input: MotionFrameInput)
}

internal fun MotionScene.requiredCapabilities(format: MotionFormat, motion: CollectorMotion): Set<MotionCapability> = buildSet {
    add(
        when (format) {
            MotionFormat.STORY_9_16 -> MotionCapability.FORMAT_STORY_9_16
            MotionFormat.PORTRAIT_4_5 -> MotionCapability.FORMAT_PORTRAIT_4_5
        }
    )
    if (motion == CollectorMotion.REDUCED) add(MotionCapability.REDUCED_MOTION)
    if (this@requiredCapabilities is MotionScene.CollectionReveal && particles > 0) add(MotionCapability.PARTICLES)
    if (this@requiredCapabilities is MotionScene.MapSequence && camera == MotionCamera.WORLD) {
        add(MotionCapability.WORLD_CAMERA)
    }
}

/**
 * Immutable set of contributions, built explicitly by the assembler (TV-511) and passed in.
 * There is no global registry: an empty registry supports nothing.
 */
internal class MotionFrameRegistry private constructor(private val byKind: Map<MotionSceneKind, MotionSceneContribution>) {
    /** Kinds that are actually implemented; capability discovery never lists anything else. */
    val supportedKinds: Set<MotionSceneKind> get() = byKind.keys

    fun capabilities(kind: MotionSceneKind): Set<MotionCapability> = byKind[kind]?.capabilities.orEmpty()

    fun support(scene: MotionScene, format: MotionFormat, motion: CollectorMotion = CollectorMotion.STANDARD): MotionSupport {
        val c = byKind[MotionSceneKind.of(scene)]
            ?: return MotionSupport.Unsupported(MotionUnsupportedReason.NO_CONTRIBUTION)
        val missing = scene.requiredCapabilities(format, motion) - c.capabilities
        if (missing.isNotEmpty()) {
            return MotionSupport.Unsupported(MotionUnsupportedReason.MISSING_CAPABILITY, missing.sorted().joinToString())
        }
        c.reject(scene)?.let { return MotionSupport.Unsupported(MotionUnsupportedReason.REJECTED_BY_CONTRIBUTION, it) }
        return MotionSupport.Supported
    }

    /** Whole-script check: first unsupported scene id with its reason, or null when every scene is renderable. */
    fun firstUnsupported(
        scenes: List<MotionScene>,
        format: MotionFormat,
        motion: CollectorMotion,
        snapshot: MotionFactSnapshot,
    ): Pair<String, MotionSupport.Unsupported>? {
        val ids = snapshot.factIds
        return scenes.firstNotNullOfOrNull { s ->
            val missing = s.factRefList.filter { it !in ids }
            when {
                missing.isNotEmpty() -> s.id to MotionSupport.Unsupported(MotionUnsupportedReason.MISSING_FACTS, missing.joinToString())
                else -> (support(s, format, motion) as? MotionSupport.Unsupported)?.let { s.id to it }
            }
        }
    }

    /**
     * Draws [input]; throws instead of painting a fake for a missing contribution, capability or fact.
     * Per-frame hot path: scene-specific [MotionSceneContribution.reject] runs in [support] / [firstUnsupported], not here.
     */
    fun draw(scope: DrawScope, input: MotionFrameInput) {
        val c = checkNotNull(byKind[input.kind]) { "Scene ${input.scene.id} unsupported: ${MotionUnsupportedReason.NO_CONTRIBUTION}" }
        val missing = input.scene.requiredCapabilities(input.format, input.motion) - c.capabilities
        check(missing.isEmpty()) { "Scene ${input.scene.id} unsupported: missing $missing" }
        check(input.missingFactRefs.isEmpty()) { "Scene ${input.scene.id} has unresolved facts ${input.missingFactRefs}" }
        c.draw(scope, input)
    }

    companion object {
        val Empty = MotionFrameRegistry(emptyMap())

        fun of(vararg contributions: MotionSceneContribution): MotionFrameRegistry = of(contributions.toList())

        fun of(contributions: List<MotionSceneContribution>): MotionFrameRegistry {
            val map = LinkedHashMap<MotionSceneKind, MotionSceneContribution>()
            for (c in contributions) {
                require(map.put(c.kind, c) == null) { "Duplicate contribution for ${c.kind}" }
            }
            return MotionFrameRegistry(map)
        }
    }
}

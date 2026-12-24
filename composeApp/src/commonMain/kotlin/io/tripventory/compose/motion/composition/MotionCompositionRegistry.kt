package io.tripventory.compose.motion.composition

import androidx.compose.ui.geometry.Rect
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import androidx.compose.ui.graphics.drawscope.DrawScope
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.shared.domain.motion.MotionAssetKind
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionTextStyle
import io.tripventory.shared.domain.motion.MotionTrackProperty
import io.tripventory.shared.domain.motion.MotionTransition
import io.tripventory.shared.domain.motion.doctor.MotionDoctorPreflightReport
import io.tripventory.shared.domain.motion.doctor.MotionDoctorRenderCapabilities

internal enum class CompositionNodeKind {
    GROUP, TEXT, SHAPE, ASSET, PROGRESS, MAP_BACKGROUND, RANKED_ROUTE_MAP,
    RANK_BADGE, STAT_CARD, COUNTER, COMPARISON, FLAG_LABEL,
}

/** An explicitly registered, preloaded vector asset. Drawing must be independent of time and seek order. */
internal class MotionVectorAsset(val kind: MotionAssetKind, val draw: DrawScope.(Rect) -> Unit)

internal sealed interface MotionCompositionPreparation {
    @OptIn(ExperimentalUuidApi::class)
    data class Ready(
        val renderer: MotionCompositionRenderer,
        val content: Map<Pair<String, String>, CompositionContent>,
        val env: MotionSceneEnvironment,
        // Per preparation, not a hash of private facts or resolved strings.
        val layoutRevision: String = Uuid.random().toString(),
    ) : MotionCompositionPreparation
    data class Unsupported(val path: String, val detail: String) : MotionCompositionPreparation
}

internal class MotionCompositionRegistry(
    assets: Map<String, MotionVectorAsset> = emptyMap(),
) {
    private val assets = assets.toMap()
    val assetBindings = this.assets.filterValues { it.kind in supportedAssetKinds }.mapValues { it.value.kind }
    val supportedNodes = setOf(
        CompositionNodeKind.GROUP, CompositionNodeKind.TEXT, CompositionNodeKind.SHAPE, CompositionNodeKind.PROGRESS,
        CompositionNodeKind.MAP_BACKGROUND, CompositionNodeKind.RANKED_ROUTE_MAP, CompositionNodeKind.RANK_BADGE,
        CompositionNodeKind.STAT_CARD, CompositionNodeKind.COUNTER, CompositionNodeKind.COMPARISON,
    ) + if (assetBindings.none { it.value == MotionAssetKind.FLAG }) {
        if (assetBindings.isEmpty()) emptySet() else setOf(CompositionNodeKind.ASSET)
    } else {
        setOf(CompositionNodeKind.ASSET, CompositionNodeKind.FLAG_LABEL)
    }
    val supportedTracks = setOf(
        MotionTrackProperty.OPACITY, MotionTrackProperty.TRANSLATION, MotionTrackProperty.SCALE,
        MotionTrackProperty.ROTATION, MotionTrackProperty.REVEAL, MotionTrackProperty.HIGHLIGHT,
        MotionTrackProperty.COLOR, MotionTrackProperty.PROGRESS, MotionTrackProperty.PATH_TRACE,
    )
    val supportedTransitions = setOf(MotionTransition.CUT, MotionTransition.FADE)
    val supportedFormats = setOf(MotionFormat.STORY_9_16, MotionFormat.PORTRAIT_4_5)

    fun prepare(
        document: MotionDocumentResult.Composition,
        env: MotionSceneEnvironment,
        snapshot: MotionFactSnapshot,
    ): MotionCompositionPreparation {
        val script = document.script
        if (script.format !in supportedFormats) {
            return MotionCompositionPreparation.Unsupported("$.format", "Output format is unavailable")
        }
        if (snapshot.locale != script.locale || snapshot.purpose != script.purpose) {
            return MotionCompositionPreparation.Unsupported("$.facts", "Snapshot locale and purpose must match the document")
        }
        MotionFactValidator.validate(snapshot).firstOrNull()?.let {
            return MotionCompositionPreparation.Unsupported("$.facts", "Invalid fact snapshot: ${it.code}")
        }
        val facts = snapshot.facts.associateBy { it.id }
        val content = mutableMapOf<Pair<String, String>, CompositionContent>()
        for ((sceneIndex, scene) in script.scenes.withIndex()) {
            val scenePath = "$.scenes[$sceneIndex]"
            if (scene.transition !in supportedTransitions) {
                return MotionCompositionPreparation.Unsupported("$scenePath.transition", "Transition is unavailable")
            }
            for ((trackIndex, track) in scene.tracks.withIndex()) {
                if (track.property !in supportedTracks) {
                    return MotionCompositionPreparation.Unsupported("$scenePath.tracks[$trackIndex]", "Track is unavailable")
                }
            }
            for ((nodeIndex, node) in scene.nodes.withIndex()) {
                val path = "$scenePath.nodes[$nodeIndex]"
                val resolved = when (val value = node.content) {
                    is MotionNodeContent.Group, is MotionNodeContent.Shape,
                    is MotionNodeContent.MapBackground, is MotionNodeContent.RankedRouteMap,
                    -> continue
                    is MotionNodeContent.Text -> {
                        val spans = value.spans.mapIndexed { index, span ->
                            when (span) {
                                is MotionTextSpan.Key -> ResolvedMotionSpan(
                                    env.text.resolve(span.key, script.locale)
                                        ?: return MotionCompositionPreparation.Unsupported(
                                            "$path.content.spans[$index]", "Localization key is unavailable",
                                        ),
                                    span.style,
                                )
                                is MotionTextSpan.Editorial -> ResolvedMotionSpan(span.text, span.style)
                                is MotionTextSpan.Fact -> {
                                    val fact = facts[span.factId]?.takeIf { it.kind == span.kind }
                                        ?: return MotionCompositionPreparation.Unsupported(
                                            "$path.content.spans[$index]", "Typed fact is unavailable",
                                        )
                                    val text = if (fact.value == MotionFactValue.Present) {
                                        fact.labelKey?.let { env.text.resolve(it, script.locale) }
                                            ?: fact.label?.takeIf { script.privacy.showNames }
                                            ?: "—"
                                    } else {
                                        MotionNumberFormat.display(fact, script.locale, 1000)
                                    }
                                    ResolvedMotionSpan(text, span.style)
                                }
                            }
                        }
                        CompositionContent.Text(spans)
                    }
                    is MotionNodeContent.Progress -> {
                        val fact = facts[value.factId]?.takeIf { it.kind == MotionFactKind.SET_PROGRESS }
                            ?: return MotionCompositionPreparation.Unsupported(path, "Set progress fact is unavailable")
                        val count = fact.value as? MotionFactValue.Count
                        val fraction = count?.of?.takeIf { it > 0 }?.let { count.n.toFloat() / it }
                        CompositionContent.Progress(fraction, MotionNumberFormat.display(fact, script.locale, 1000))
                    }
                    is MotionNodeContent.Asset -> {
                        val asset = assets[value.assetId]?.takeIf { assetBindings[value.assetId] == value.kind }
                            ?: return MotionCompositionPreparation.Unsupported(path, "Approved vector asset is unavailable")
                        CompositionContent.Asset(asset)
                    }
                    is MotionNodeContent.RankBadge -> CompositionContent.Text(
                        listOf(ResolvedMotionSpan("#${value.rank}", MotionTextStyle.EMPHASIS))
                    )
                    is MotionNodeContent.StatCard -> CompositionContent.Text(
                        listOfNotNull(
                            ResolvedMotionSpan("${value.label} · ", MotionTextStyle.BODY),
                            ResolvedMotionSpan(display(value.value, value.unit), MotionTextStyle.EMPHASIS),
                            value.method?.let { ResolvedMotionSpan(" · $it", MotionTextStyle.BODY) },
                        )
                    )
                    is MotionNodeContent.Counter -> CompositionContent.Text(
                        listOf(ResolvedMotionSpan(display(value.value.amount, value.value.unit), MotionTextStyle.EMPHASIS))
                    )
                    is MotionNodeContent.Comparison -> {
                        val equality = value.equalityKey?.let {
                            env.text.resolve(it, script.locale)
                                ?: return MotionCompositionPreparation.Unsupported(path, "Localization key is unavailable")
                        }
                        CompositionContent.Comparison(equality)
                    }
                    is MotionNodeContent.FlagLabel -> {
                        val asset = assets[value.assetId]?.takeIf { assetBindings[value.assetId] == MotionAssetKind.FLAG }
                            ?: return MotionCompositionPreparation.Unsupported(path, "Approved flag asset is unavailable")
                        CompositionContent.FlagLabel(
                            asset,
                            listOf(ResolvedMotionSpan(value.label, MotionTextStyle.EMPHASIS)),
                        )
                    }
                }
                content[scene.id to node.id] = resolved
            }
        }
        return MotionCompositionPreparation.Ready(MotionCompositionRenderer(document, env, content), content, env)
    }

    fun preflight(
        ready: MotionCompositionPreparation.Ready,
        profile: MotionOutputProfile,
        assetVersions: Map<String, String>,
        rendererVersion: String = MotionCompositionDoctor.RENDERER_VERSION,
        shouldContinue: (frame: Int, checkedFrames: Int) -> Boolean = { _, _ -> true },
    ): MotionDoctorPreflightReport {
        val doctor = MotionCompositionDoctor(ready, ready.env)
        return doctor.analyze(
            profile,
            assetVersions,
            MotionDoctorRenderCapabilities(
                supportedFormats,
                supportedTransitions,
                supportedTracks,
                supportedNodes.mapTo(linkedSetOf()) { it.name },
                rendererVersion,
                ready.layoutRevision,
            ),
            MotionCompositionBindings(assets = assetBindings),
            shouldContinue,
        )
    }

    private companion object {
        val supportedAssetKinds = setOf(MotionAssetKind.ICON, MotionAssetKind.FLAG, MotionAssetKind.LOGO)
    }

    private fun display(amount: Int, unit: String?) = buildString {
        append(amount)
        unit?.let { append(' ').append(it) }
    }
}

internal data class ResolvedMotionSpan(val text: String, val style: MotionTextStyle)

internal sealed interface CompositionContent {
    data class Text(val spans: List<ResolvedMotionSpan>) : CompositionContent {
        val transcript: String = spans.joinToString("") { it.text }
    }
    data class Comparison(val equality: String?) : CompositionContent
    data class Progress(val fraction: Float?, val transcript: String) : CompositionContent
    data class Asset(val vector: MotionVectorAsset) : CompositionContent
    data class FlagLabel(val vector: MotionVectorAsset, val spans: List<ResolvedMotionSpan>) : CompositionContent
}

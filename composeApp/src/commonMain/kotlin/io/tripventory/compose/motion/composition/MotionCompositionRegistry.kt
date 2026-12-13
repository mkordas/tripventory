package io.tripventory.compose.motion.composition

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.shared.domain.motion.MotionAssetKind
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionTextStyle
import io.tripventory.shared.domain.motion.MotionTrackProperty
import io.tripventory.shared.domain.motion.MotionTransition

internal enum class CompositionNodeKind { GROUP, TEXT, SHAPE, ASSET, PROGRESS }

/** An explicitly registered, preloaded vector asset. Drawing must be independent of time and seek order. */
internal class MotionVectorAsset(val kind: MotionAssetKind, val draw: DrawScope.(Rect) -> Unit)

internal sealed interface MotionCompositionPreparation {
    data class Ready(val renderer: MotionCompositionRenderer) : MotionCompositionPreparation
    data class Unsupported(val path: String, val detail: String) : MotionCompositionPreparation
}

internal class MotionCompositionRegistry(
    assets: Map<String, MotionVectorAsset> = emptyMap(),
) {
    private val assets = assets.toMap()
    val assetBindings = this.assets.filterValues { it.kind in supportedAssetKinds }.mapValues { it.value.kind }
    val supportedNodes = setOf(
        CompositionNodeKind.GROUP, CompositionNodeKind.TEXT, CompositionNodeKind.SHAPE, CompositionNodeKind.PROGRESS,
    ) + if (assetBindings.isEmpty()) emptySet() else setOf(CompositionNodeKind.ASSET)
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
                    is MotionNodeContent.Group, is MotionNodeContent.Shape -> continue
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
                }
                content[scene.id to node.id] = resolved
            }
        }
        return MotionCompositionPreparation.Ready(MotionCompositionRenderer(document, env, content))
    }

    private companion object {
        val supportedAssetKinds = setOf(MotionAssetKind.ICON, MotionAssetKind.FLAG, MotionAssetKind.LOGO)
    }
}

internal data class ResolvedMotionSpan(val text: String, val style: MotionTextStyle)

internal sealed interface CompositionContent {
    data class Text(val spans: List<ResolvedMotionSpan>) : CompositionContent {
        val transcript: String = spans.joinToString("") { it.text }
    }
    data class Progress(val fraction: Float?, val transcript: String) : CompositionContent
    data class Asset(val vector: MotionVectorAsset) : CompositionContent
}

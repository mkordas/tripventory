package io.tripventory.compose.motion.editorial

import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.compose.motion.MotionUnsupportedReason
import io.tripventory.compose.motion.composition.MotionCompositionPreparation
import io.tripventory.compose.motion.composition.MotionCompositionRegistry
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneRegistry
import io.tripventory.shared.api.MotionEditorialFactAttributionDto
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionColor
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionGeometry
import io.tripventory.shared.domain.motion.MotionNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionPlacement
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionTextStyle
import io.tripventory.shared.domain.motion.MotionTimeline
import io.tripventory.shared.domain.motion.MotionTimelineCompiler
import io.tripventory.shared.domain.motion.MotionTransition
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringLimits
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringTextPolicy

/**
 * Both sourced public fixtures shipped with the TV-516 catalogue (`motion-public-facts.tsv`).
 * Authored copy stays in local UI strings and user-authored fields — never sent to external translation.
 */
internal enum class EditorialFixturePreset(
    val topicRef: String,
    val subjects: Set<String>,
    val labelKey: String,
    val headlineKey: String,
    val subtitleKey: String,
    val closingKey: String,
) {
    BENELUX(
        topicRef = "benelux",
        subjects = setOf("set:benelux"),
        labelKey = UiTextMotion.EDITORIAL_PRESET_BENELUX,
        headlineKey = UiTextMotion.EDITORIAL_PRESET_BENELUX_HEADLINE,
        subtitleKey = UiTextMotion.EDITORIAL_PRESET_BENELUX_SUBTITLE,
        closingKey = UiTextMotion.EDITORIAL_PRESET_BENELUX_CLOSING,
    ),
    HIGH_ALTITUDE_AIRPORTS(
        topicRef = "high-altitude-airports",
        subjects = setOf("airport:ZUDC", "airport:SLLP"),
        labelKey = UiTextMotion.EDITORIAL_PRESET_AIRPORTS,
        headlineKey = UiTextMotion.EDITORIAL_PRESET_AIRPORTS_HEADLINE,
        subtitleKey = UiTextMotion.EDITORIAL_PRESET_AIRPORTS_SUBTITLE,
        closingKey = UiTextMotion.EDITORIAL_PRESET_AIRPORTS_CLOSING,
    );

    companion object {
        val knownPublicSubjects: List<String> = listOf("set:benelux", "airport:ZUDC", "airport:SLLP")
    }
}

internal enum class EditorialSubjectValidation { VALID, PERSONAL_FORBIDDEN, INVALID_FORMAT }

internal object EditorialMotionSubjectPolicy {
    fun validate(raw: String): EditorialSubjectValidation {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return EditorialSubjectValidation.INVALID_FORMAT
        if (MotionAuthoringTextPolicy.isPersonalSubjectPrefix(trimmed)) return EditorialSubjectValidation.PERSONAL_FORBIDDEN
        return if (MotionAuthoringTextPolicy.isAllowedPublicSubject(trimmed)) {
            EditorialSubjectValidation.VALID
        } else {
            EditorialSubjectValidation.INVALID_FORMAT
        }
    }

    fun isValidTopicRef(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.isNotEmpty() &&
            !MotionAuthoringTextPolicy.isPersonalSubjectPrefix(trimmed) &&
            MotionAuthoringLimits.topicRefPattern.matches(trimmed)
    }
}

/**
 * Deterministic MotionScript v2 (`EDITORIAL_PUBLIC`, 60 fps) builder for owner editorial reels.
 * Never reads or references personal travel history.
 */
internal object EditorialMotionScriptBuilder {
    fun buildCanonicalJson(
        topicRef: String,
        format: MotionFormat,
        locale: String,
        headline: String,
        subtitle: String,
        closing: String,
        snapshot: MotionFactSnapshot?,
        attributions: List<MotionEditorialFactAttributionDto>,
        revision: Int = 1,
        seed: Long = 1L,
    ): String {
        val composition = buildComposition(
            topicRef = topicRef,
            format = format,
            locale = locale,
            headline = headline,
            subtitle = subtitle,
            closing = closing,
            snapshot = snapshot,
            attributions = attributions,
            revision = revision,
            seed = seed,
        )
        return MotionCanonical.toCanonicalJson(composition)
    }

    fun buildComposition(
        topicRef: String,
        format: MotionFormat,
        locale: String,
        headline: String,
        subtitle: String,
        closing: String,
        snapshot: MotionFactSnapshot?,
        attributions: List<MotionEditorialFactAttributionDto>,
        revision: Int = 1,
        seed: Long = 1L,
    ): MotionComposition {
        val safeTopic = topicRef.trim().ifEmpty { EditorialFixturePreset.BENELUX.topicRef }
        val safeHeadline = MotionAuthoringTextPolicy.sanitizeInertMetadata(headline, 120).ifEmpty { safeTopic }
        val safeSubtitle = MotionAuthoringTextPolicy.sanitizeInertMetadata(subtitle, 140)
        val safeClosing = MotionAuthoringTextPolicy.sanitizeInertMetadata(closing, 120).ifEmpty { safeHeadline }
        val attributionByFact = attributions.associateBy { it.factId }
        val creditLine = attributions
            .map { MotionAuthoringTextPolicy.sanitizeInertMetadata(it.credit.ifBlank { it.sourceName }, 60) }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" · ")
            .take(140)

        val facts = snapshot?.facts.orEmpty().take(6)
        val hookFrames = if (facts.isEmpty()) 330 else 210
        val creditsFrames = if (facts.isEmpty()) 300 else 210

        val scenes = buildList {
            // Scene 1: Opening hook (authored copy, CUT transition as first scene)
            add(
                MotionCompositionScene(
                    id = "hook",
                    frames = hookFrames,
                    transition = MotionTransition.CUT,
                    transitionFrames = 0,
                    background = MotionColor.SURFACE,
                    nodes = buildList {
                        add(
                            MotionNode(
                                id = "hook_bar",
                                content = MotionNodeContent.Shape(MotionGeometry.Rect(radius = 4), MotionColor.ACCENT),
                                placement = MotionPlacement(width = 140, height = 10, x = 120, y = 240),
                            )
                        )
                        add(
                            MotionNode(
                                id = "hook_title",
                                content = MotionNodeContent.Text(
                                    spans = listOf(MotionTextSpan.Editorial(safeHeadline, MotionTextStyle.HIGHLIGHT)),
                                    mandatory = true,
                                ),
                                placement = MotionPlacement(width = 760, height = 180, x = 120, y = 280),
                            )
                        )
                        if (safeSubtitle.isNotBlank()) {
                            add(
                                MotionNode(
                                    id = "hook_sub",
                                    content = MotionNodeContent.Text(
                                        spans = listOf(MotionTextSpan.Editorial(safeSubtitle, MotionTextStyle.BODY)),
                                        mandatory = false,
                                    ),
                                    placement = MotionPlacement(width = 760, height = 110, x = 120, y = 480),
                                )
                            )
                        }
                    },
                )
            )

            // Scene 2..N: Public catalogue facts (240 frames = 4.0s each)
            facts.forEachIndexed { index, fact ->
                add(factScene(index, fact, attributionByFact[fact.id]))
            }

            // Closing scene: Authored closing + pinned public credits
            add(
                MotionCompositionScene(
                    id = "credits",
                    frames = creditsFrames,
                    transition = MotionTransition.FADE,
                    transitionFrames = 18,
                    background = MotionColor.SURFACE,
                    nodes = buildList {
                        add(
                            MotionNode(
                                id = "end_bar",
                                content = MotionNodeContent.Shape(MotionGeometry.Rect(radius = 4), MotionColor.ACCENT),
                                placement = MotionPlacement(width = 140, height = 10, x = 120, y = 300),
                            )
                        )
                        add(
                            MotionNode(
                                id = "end_title",
                                content = MotionNodeContent.Text(
                                    spans = listOf(MotionTextSpan.Editorial(safeClosing, MotionTextStyle.EMPHASIS)),
                                    mandatory = true,
                                ),
                                placement = MotionPlacement(width = 760, height = 130, x = 120, y = 340),
                            )
                        )
                        if (creditLine.isNotBlank()) {
                            add(
                                MotionNode(
                                    id = "end_credit",
                                    content = MotionNodeContent.Text(
                                        spans = listOf(MotionTextSpan.Editorial(creditLine, MotionTextStyle.BODY)),
                                        mandatory = true,
                                    ),
                                    placement = MotionPlacement(width = 760, height = 90, x = 120, y = 490),
                                )
                            )
                        }
                    },
                )
            )
        }

        return MotionComposition(
            schemaVersion = MotionCompositionLimits.SCHEMA_VERSION,
            capabilityVersion = MotionCompositionLimits.CAPABILITY_VERSION,
            revision = revision.coerceAtLeast(1),
            purpose = MotionPurpose.EDITORIAL_PUBLIC,
            format = format,
            locale = locale,
            fps = MotionOutputProfile.NATIVE_FPS,
            seed = seed,
            context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = safeTopic),
            privacy = MotionPrivacyPolicy(
                preset = MotionPrivacyPreset.AGGREGATE,
                showNames = true,
                showDates = false,
                showIdentifiers = false,
            ),
            scenes = scenes,
        )
    }

    private fun factScene(
        index: Int,
        fact: MotionFact,
        attribution: MotionEditorialFactAttributionDto?,
    ): MotionCompositionScene {
        val label = MotionAuthoringTextPolicy.sanitizeInertMetadata(fact.label.orEmpty(), 80)
        val method = MotionAuthoringTextPolicy.sanitizeInertMetadata(attribution?.methodLabel.orEmpty(), 100)
        val credit = MotionAuthoringTextPolicy.sanitizeInertMetadata(
            attribution?.let { "${it.sourceName} (${it.license})" }.orEmpty(),
            90,
        )
        return MotionCompositionScene(
            id = "fact${index + 1}",
            frames = 240,
            transition = MotionTransition.FADE,
            transitionFrames = 18,
            background = MotionColor.SURFACE,
            nodes = buildList {
                add(
                    MotionNode(
                        id = "f${index + 1}_bar",
                        content = MotionNodeContent.Shape(MotionGeometry.Rect(radius = 4), MotionColor.INFO),
                        placement = MotionPlacement(width = 140, height = 10, x = 120, y = 230),
                    )
                )
                if (label.isNotBlank()) {
                    add(
                        MotionNode(
                            id = "f${index + 1}_label",
                            content = MotionNodeContent.Text(
                                spans = listOf(MotionTextSpan.Editorial(label, MotionTextStyle.EMPHASIS)),
                                mandatory = true,
                            ),
                            placement = MotionPlacement(width = 760, height = 110, x = 120, y = 270),
                        )
                    )
                }
                add(
                    MotionNode(
                        id = "f${index + 1}_val",
                        content = MotionNodeContent.Text(
                            spans = listOf(MotionTextSpan.Fact(fact.id, fact.kind, MotionTextStyle.HIGHLIGHT)),
                            mandatory = true,
                        ),
                        placement = MotionPlacement(width = 760, height = 120, x = 120, y = 390),
                    )
                )
                val footer = listOf(method, credit).filter { it.isNotBlank() }.joinToString(" · ").take(130)
                if (footer.isNotBlank()) {
                    add(
                        MotionNode(
                            id = "f${index + 1}_meta",
                            content = MotionNodeContent.Text(
                                spans = listOf(MotionTextSpan.Editorial(footer, MotionTextStyle.BODY)),
                                mandatory = false,
                            ),
                            placement = MotionPlacement(width = 760, height = 80, x = 120, y = 520),
                        )
                    )
                }
            },
        )
    }

    fun defaultCopy(preset: EditorialFixturePreset, strings: UiStrings): Triple<String, String, String> =
        Triple(strings.text(preset.headlineKey), strings.text(preset.subtitleKey), strings.text(preset.closingKey))
}

internal sealed interface EditorialPreviewPreparation {
    data object NeedsFacts : EditorialPreviewPreparation
    data class Ready(val preparation: MotionCompositionPreparation.Ready) : EditorialPreviewPreparation
    data class LegacyReady(
        val script: MotionScript,
        val snapshot: MotionFactSnapshot,
        val registry: MotionFrameRegistry,
        val timeline: MotionTimeline,
    ) : EditorialPreviewPreparation
    data class Invalid(val detail: String) : EditorialPreviewPreparation
}

/**
 * Prepares live local vector playback from an editorial MotionScript JSON.
 * v2 uses the 60 fps composition renderer; v1 keeps the existing 30 fps reader.
 * Fact-free scripts preview from an empty public snapshot. No codec or encoder.
 */
internal object EditorialMotionPreviewBuilder {
    fun prepare(
        scriptJson: String,
        snapshot: MotionFactSnapshot?,
        env: MotionSceneEnvironment,
        registry: MotionCompositionRegistry = MotionCompositionRegistry(),
    ): EditorialPreviewPreparation {
        if (scriptJson.isBlank()) return EditorialPreviewPreparation.NeedsFacts
        val bindings = MotionCompositionBindings(
            facts = snapshot?.facts.orEmpty().associate { it.id to it.kind },
            assets = registry.assetBindings,
        )
        return when (val decoded = MotionScriptDecoder.decodeVersioned(scriptJson, bindings = bindings)) {
            is MotionDocumentResult.Failure -> EditorialPreviewPreparation.Invalid(
                decoded.errors.firstOrNull()?.let { "${it.path}: ${it.code.name}" } ?: "Invalid script",
            )
            is MotionDocumentResult.Legacy -> prepareLegacy(decoded.result.script, snapshot, env)
            is MotionDocumentResult.Composition -> {
                val script = decoded.script
                if (script.purpose != MotionPurpose.EDITORIAL_PUBLIC) {
                    return EditorialPreviewPreparation.Invalid("Editorial preview accepts EDITORIAL_PUBLIC scripts only")
                }
                val resolved = matchingSnapshot(snapshot, script.locale, script.purpose, script.privacy)
                    ?: return EditorialPreviewPreparation.NeedsFacts
                when (val prepared = registry.prepare(decoded, env, resolved)) {
                    is MotionCompositionPreparation.Ready -> EditorialPreviewPreparation.Ready(prepared)
                    is MotionCompositionPreparation.Unsupported -> {
                        if (snapshot == null && prepared.detail.contains("fact", ignoreCase = true)) {
                            EditorialPreviewPreparation.NeedsFacts
                        } else {
                            EditorialPreviewPreparation.Invalid("${prepared.path}: ${prepared.detail}")
                        }
                    }
                }
            }
        }
    }

    private fun prepareLegacy(
        script: MotionScript,
        snapshot: MotionFactSnapshot?,
        env: MotionSceneEnvironment,
    ): EditorialPreviewPreparation {
        if (script.purpose != MotionPurpose.EDITORIAL_PUBLIC) {
            return EditorialPreviewPreparation.Invalid("Editorial preview accepts EDITORIAL_PUBLIC scripts only")
        }
        val resolved = matchingSnapshot(snapshot, script.locale, script.purpose, script.privacy)
            ?: return EditorialPreviewPreparation.NeedsFacts
        val frames = MotionSceneRegistry.preview(env)
        val unsupported = frames.firstUnsupported(
            script.scenes,
            script.format,
            CollectorMotion.STANDARD,
            resolved,
        )
        if (unsupported != null) {
            return if (snapshot == null && unsupported.second.reason == MotionUnsupportedReason.MISSING_FACTS) {
                EditorialPreviewPreparation.NeedsFacts
            } else {
                EditorialPreviewPreparation.Invalid("${unsupported.first}: ${unsupported.second.reason}")
            }
        }
        return EditorialPreviewPreparation.LegacyReady(
            script = script,
            snapshot = resolved,
            registry = frames,
            timeline = MotionTimelineCompiler.compile(script),
        )
    }

    private fun matchingSnapshot(
        snapshot: MotionFactSnapshot?,
        locale: String,
        purpose: MotionPurpose,
        privacy: MotionPrivacyPolicy,
    ): MotionFactSnapshot? {
        if (snapshot != null) {
            return snapshot.takeIf { it.locale == locale && it.purpose == purpose }
        }
        return MotionFactSnapshot(
            purpose = purpose,
            locale = locale,
            privacy = privacy,
            facts = emptyList(),
        )
    }
}

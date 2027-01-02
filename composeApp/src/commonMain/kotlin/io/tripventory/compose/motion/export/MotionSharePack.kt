package io.tripventory.compose.motion.export

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.encodePng
import io.tripventory.compose.motion.*
import io.tripventory.compose.motion.scenes.*
import io.tripventory.shared.domain.motion.*

/** In-memory inputs for the native adapters. Never persist or deliver outside the authorized job. */
internal class MotionSharePack(
    val manifestHash: String,
    val coverFrame: Int,
    val coverPng: ByteArray,
    val post: String,
    val credits: List<String>,
    val srt: String?,
)

/** TV-515 personal projects only. Preview decorations and editorial assets have no export grant here. */
internal class MotionShareFrames(
    request: MotionLocalExportRequest,
    approved: MotionFactSnapshot,
    measurer: TextMeasurer,
    fonts: FontFamily,
    private val coverFrame: Int,
    private val includeSrt: Boolean,
    private val motion: CollectorMotion = CollectorMotion.STANDARD,
    private val fullFrame: Boolean = false,
) {
    private val revision = request.authorizedRevision
    private val profile = request.profile
    private val snapshot = approved.copy(facts = approved.facts.toList())
    private val script: MotionScript
    private val timeline: MotionTimeline
    private val base: MotionTimebase
    private val registry: MotionFrameRegistry
    private val captions: MotionCaptionTrack
    private val layouts: Map<String, PlacedText>
    private val credits: List<String>
    private val size = Size(profile.width.toFloat(), profile.height.toFloat())
    private val density = Density(1f)
    private val facts = snapshot.facts.associateBy { it.id }

    init {
        require(snapshot.purpose == MotionPurpose.PERSONAL_PRIVATE && snapshot.privacy == MotionPrivacyPolicy())
        require(MotionFactValidator.validate(snapshot).isEmpty() && MotionFactValidator.hash(snapshot) == revision.factsHash)
        // Freeze nested scene lists too. No mutable caller-owned list is consulted during rendering.
        val canonical = MotionCanonical.toCanonicalJson(revision.script)
        require(MotionProjectRules.check(canonical, snapshot) is MotionProjectScriptResult.Valid)
        script = (MotionScriptDecoder.decode(canonical) as MotionDecodeResult.Success).script
        require(script.format == revision.format && MotionCanonical.hash(script) == revision.scriptHash)
        with(revision) {
            require(manifestHash == MotionProjectManifest.hash(
                projectId, this.revision, scriptHash, factsHash, approvedFactsHash, timeZonePolicy,
                rulesVersion, catalogueVersion, format,
            ))
        }
        require(request.jobRevision.scriptHash == revision.scriptHash)
        require(request.localExportPin == localExportPin(revision.manifestHash, request.rendererVersion, request.acceptLegacyResample))
        val resolved = MotionProfileResolver.resolve(script, request.acceptLegacyResample)
        require(resolved is MotionProfileResolution.Resolved && resolved.profile == profile && profile.silent)
        require(request.outputFrames == resolved.outputFrames && coverFrame in 0 until request.outputFrames)
        timeline = MotionTimelineCompiler.compile(script)
        base = MotionTimebase(script.fps, profile.fps)

        val strings = UiStrings(UiLanguages.supported.single { it.code == script.locale }).ownTranslations()
        fun localized(key: String) = requireNotNull(strings[key]?.takeIf { it.isNotBlank() })
        val env = MotionSceneEnvironment(
            MotionSceneText { key, locale -> strings[key]?.takeIf { locale == script.locale } },
            measurer, density, fonts, studioLayout = fullFrame,
        )
        require(script.scenes.none { it is MotionScene.MapSequence || it is MotionScene.FlagGrid })
        registry = MotionSceneRegistry.previewSlots(env).with(hook = HookScene(env, script.context.year)).registry()
        require(registry.firstUnsupported(script.scenes, script.format, motion, snapshot) == null)
        credits = listOf(MotionSceneStyle.BRAND)
        val cues = timeline.scenes.flatMap { placed ->
            val scene = placed.scene
            // The incoming scene owns the overlap. Split multi-row scenes into readable, single-fact cues.
            val start = placed.startFrame
            val end = timeline.scenes.getOrNull(placed.index + 1)?.startFrame ?: timeline.totalFrames
            val lines = scene.factRefList.map { ref ->
                val fact = facts.getValue(ref)
                val label = localized(requireNotNull(fact.labelKey))
                if (fact.value == MotionFactValue.Present) label
                else "$label: ${MotionNumberFormat.display(fact, script.locale, 1000)}"
            }.ifEmpty {
                val title = localized(requireNotNull(scene.headlineKeyOrNull))
                val year = script.context.year?.takeIf { scene is MotionScene.Hook }
                listOf(if (year == null) title else "$year · $title")
            }
            fun boundary(index: Int) = start + (end - start) * index / lines.size
            lines.mapIndexed { i, text ->
                MotionCaptionCue("s${placed.index}_$i", boundary(i), boundary(i + 1), script.locale, text)
            }
        }
        val source = MotionCaptionTrack(script.fps, timeline.totalFrames, cues)
        require(MotionCaptionValidator.validate(source).isEmpty())
        val scaled = requireNotNull(MotionCaptionTiming.rescale(source, profile.fps))
        captions = if (motion == CollectorMotion.REDUCED) alignReducedCuts(scaled) else scaled
        require(captions.totalFrames == request.outputFrames && MotionCaptionValidator.validate(captions).isEmpty())

        val safe = MotionSafeArea.REELS_V1.bounds(size)
        val scale = size.width / 1080f
        val text = CollectorTextMeasurer(measurer, density, LayoutDirection.Ltr, fonts, scale)
        layouts = if (fullFrame) emptyMap() else captions.cues.associate { cue ->
            val placed = (44 downTo 36 step 2).firstNotNullOfOrNull { px ->
                text.place(cue.text, px.toFloat(), Color.White, FontWeight.SemiBold, 4,
                    safe.left, 0f, safe.width).takeIf {
                    !it.layout.hasVisualOverflow && !it.layout.isLineEllipsized(it.layout.lineCount - 1) &&
                        it.layout.size.height <= size.height * CAPTION_HEIGHT - 32f * scale
                }
            }
            cue.id to requireNotNull(placed) { "Caption does not fit the export safe area" }
        }
    }

    private fun layers(frame: Int): List<Pair<ActiveScene, Int>> {
        val active = MotionLegacyResampler.at(timeline, base, frame).map {
            ActiveScene(it.timelineScene, it.localSourceFrame, it.progressPermille, it.opacityPermille)
        }
        return motionPreviewLayers(active, motion == CollectorMotion.REDUCED)
    }

    // Reduced motion holds the outgoing scene until the renderer actually selects the incoming one.
    // The first visible output frame can lie between source samples, so observe it after exact rescaling.
    private fun alignReducedCuts(track: MotionCaptionTrack): MotionCaptionTrack {
        val cuts = timeline.scenes.filter { it.overlapFrames > 0 }.associate { placed ->
            val start = requireNotNull(base.exactOutputFrames(placed.startFrame))
            val end = requireNotNull(base.exactOutputFrames(placed.startFrame + placed.overlapFrames))
            start to (start..end).first { layers(it).single().first.timelineScene.index == placed.index }
        }
        return track.copy(cues = track.cues.map {
            it.copy(startFrame = cuts[it.startFrame] ?: it.startFrame, endFrame = cuts[it.endFrame] ?: it.endFrame)
        })
    }

    // Only these three painters stop moving after the reveal. Never reuse a transition.
    private var heldScene: Int? = null
    private var heldBuffer: ImageBitmap? = null

    /** Caller reuses one frame buffer. Capture PNG from that very buffer before handing it to the encoder. */
    fun render(frame: Int, buffer: ImageBitmap, captureCover: Boolean = true): MotionSharePack? {
        require(frame in 0 until captions.totalFrames && buffer.width == profile.width && buffer.height == profile.height)
        val active = layers(frame)
        val hold = if (fullFrame) active.singleOrNull()?.first?.takeIf {
            val scene = it.timelineScene.scene
            it.progressPermille >= 600 && (scene is MotionScene.Hook || scene is MotionScene.Stat || scene is MotionScene.EndCard)
        }?.timelineScene?.index else null
        val reuse = hold != null && heldScene == hold && heldBuffer === buffer
        heldBuffer = if (hold == null) null else buffer
        heldScene = hold
        if (!reuse) {
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(buffer), size) {
                drawRect(MotionSceneStyle.palette.top)
                // Centered scene bounds end at 78%. Reflow the canvas so even crossfades end above the band.
                val safe = MotionSafeArea.REELS_V1.bounds(size)
                val bandTop = safe.bottom - size.height * CAPTION_HEIGHT
                inset(0f, 0f, 0f, if (fullFrame) 0f else size.height * (1f - (bandTop - 16f) / safe.bottom)) {
                    active.forEach { (scene, opacity) ->
                        val input = MotionFrameInput.of(scene.copy(opacityPermille = 1000), script.format,
                            script.locale, script.seed, snapshot, motion, facts)
                        if (opacity == 1000) registry.draw(this, input)
                        else if (opacity > 0) drawIntoCanvas { canvas ->
                            canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = opacity / 1000f })
                            try { registry.draw(this, input) } finally { canvas.restore() }
                        }
                    }
                }
                if (fullFrame) return@draw
                val cue = captions.cues.single { frame in it.startFrame until it.endFrame }
                val layout = layouts.getValue(cue.id).layout
                drawRect(MotionSceneStyle.palette.top, Offset(0f, bandTop), Size(size.width, size.height - bandTop))
                drawText(layout, topLeft = Offset(safe.left, (bandTop + safe.bottom - layout.size.height) / 2f))
            }
        }
        if (!captureCover || frame != coverFrame) return null
        return MotionSharePack(
            revision.manifestHash, frame, requireNotNull(encodePng(buffer)),
            captions.cues.joinToString("\n") { it.text } + "\n\n" + credits.joinToString("\n"),
            credits, if (includeSrt) MotionCaptionSrt.render(captions, script.locale) else null,
        )
    }

    private companion object {
        const val CAPTION_HEIGHT = 0.18f
    }
}

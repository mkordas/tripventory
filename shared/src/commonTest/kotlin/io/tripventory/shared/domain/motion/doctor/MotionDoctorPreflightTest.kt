package io.tripventory.shared.domain.motion.doctor

import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionGeometry
import io.tripventory.shared.domain.motion.MotionKeyframe
import io.tripventory.shared.domain.motion.MotionNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionPlacement
import io.tripventory.shared.domain.motion.MotionPoint
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionTrack
import io.tripventory.shared.domain.motion.MotionTrackProperty
import io.tripventory.shared.domain.motion.MotionTrackValue
import io.tripventory.shared.domain.motion.MotionTransition
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionDoctorPreflightTest {
    private val title = MotionNode(
        "title",
        MotionNodeContent.Text(listOf(MotionTextSpan.Editorial("Scenic route secret"))),
        placement = MotionPlacement(800, 200, x = 100, y = 300),
    )
    private val script = composition()
    private val capabilities = MotionDoctorRenderCapabilities(
        setOf(MotionFormat.STORY_9_16, MotionFormat.PORTRAIT_4_5),
        setOf(MotionTransition.CUT, MotionTransition.FADE),
        MotionTrackProperty.entries.toSet(),
        setOf("GROUP", "TEXT", "SHAPE", "ASSET", "PROGRESS", "MAP_BACKGROUND", "RANKED_ROUTE_MAP", "RANK_BADGE", "STAT_CARD", "COUNTER", "COMPARISON", "FLAG_LABEL"),
        "test-renderer-1",
    )

    @Test
    fun validFramesFormatsAndReducedMotionPassWithStableCache() {
        for (format in MotionFormat.entries) {
            val source = script.copy(format = format)
            val report = preflight(source) { _, _, _ -> glyph() }
            assertEquals(MotionDoctorPreflightStatus.PASS, report.status, report.toString())
            assertEquals(1200, report.totalFrames)
            assertEquals(1200, report.checkedFrames)
            assertEquals(
                MotionDoctorPreflightCoverageState.CHECKED,
                report.coverage.single { it.check == "layout.glyphBounds" }.state,
            )
            assertEquals(
                MotionDoctorPreflightCoverageState.NOT_CHECKED,
                report.coverage.single { it.check == "data.rights" }.state,
            )
            assertEquals(report.cacheKey, preflight(source) { _, _, _ -> glyph() }.cacheKey)
        }
    }

    @Test
    fun cacheKeyChangesForManifestProfileRulesAssetsAndRenderer() {
        val base = preflight(script) { _, _, _ -> glyph() }.cacheKey
        val changedManifest = preflight(script.copy(seed = script.seed + 1)) { _, _, _ -> glyph() }.cacheKey
        val changedProfile = preflight(
            script,
            profile = MotionOutputProfile.native(MotionFormat.PORTRAIT_4_5).copy(id = "changed"),
        ) { _, _, _ -> glyph() }.cacheKey
        val changedRenderer = preflight(
            script,
            capabilities = capabilities.copy(rendererVersion = "test-renderer-2"),
        ) { _, _, _ -> glyph() }.cacheKey
        assertTrue(base != changedManifest)
        assertTrue(base != changedProfile)
        assertTrue(base != changedRenderer)
    }

    @Test
    fun cancellationAndMissingMeasurementAreExplicitlyIncomplete() {
        var calls = 0
        val cancelled = preflight(script, shouldContinue = { _, _ -> calls++ < 10 }) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.INCOMPLETE, cancelled.status)
        assertEquals(10, cancelled.checkedFrames)
        assertEquals("cancelled before all output frames were checked", cancelled.coverage.single { it.check == "layout.glyphBounds" }.reason)

        val missing = preflight(script) { _, _, _ -> null }
        assertEquals(MotionDoctorPreflightStatus.INCOMPLETE, missing.status)
        assertEquals(1200, missing.checkedFrames)
        assertEquals(
            MotionDoctorPreflightCoverageState.NOT_CHECKED,
            missing.coverage.single { it.check == "layout.glyphBounds" }.state,
        )
    }

    @Test
    fun longLocaleOverflowBlocksAndFrameRangesAreCollapsed() {
        val source = script.copy(locale = "pl")
        val report = preflight(source) { _, _, _ -> glyph(overflow = true) }
        assertEquals(MotionDoctorPreflightStatus.BLOCKED, report.status)
        val finding = report.findings.single { it.ruleCode == "MD-LAYOUT-GLYPH_OVERFLOW" }
        assertEquals(0, finding.frameStart)
        assertEquals(599, finding.frameEnd)
        assertEquals("$.scenes[0].nodes[0]", finding.path)
        assertEquals("scene", finding.sceneId)
        assertEquals("title", finding.nodeId)
        assertFalse(report.toString().contains("secret"))
    }

    @Test
    fun intentionalBackingIsLegalButSteadyOcclusionIsAdvisory() {
        val behind = MotionNode(
            "backing", MotionNodeContent.Shape(MotionGeometry.Rect(), io.tripventory.shared.domain.motion.MotionColor.ACCENT),
            placement = title.placement, z = -1,
        )
        val valid = preflight(script.copy(scenes = listOf(scene(nodes = listOf(behind, title))))) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.PASS, valid.status)

        val front = behind.copy(id = "front", z = 1)
        val occluded = preflight(script.copy(scenes = listOf(scene(nodes = listOf(title, front))))) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.WARN, occluded.status)
        val finding = occluded.findings.single { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" }
        assertEquals(0, finding.frameStart)
        assertEquals(599, finding.frameEnd)
        assertTrue(finding.parameters.getValue("occluder") == "front")
    }

    @Test
    fun midAnimationCollisionIsDetectedAndProfileMismatchesBlock() {
        val moving = MotionNode(
            "mover", MotionNodeContent.Shape(MotionGeometry.Rect(), io.tripventory.shared.domain.motion.MotionColor.ACCENT),
            placement = MotionPlacement(200, 200, x = 850, y = 300), z = 1,
        )
        val track = MotionTrack(
            "mover", MotionTrackProperty.TRANSLATION,
            listOf(
                MotionKeyframe(0, MotionTrackValue.Point(MotionPoint(0, 0))),
                MotionKeyframe(300, MotionTrackValue.Point(MotionPoint(-780, 0))),
            ),
        )
        val movingScene = scene(nodes = listOf(title, moving), tracks = listOf(track))
        val report = preflight(script.copy(scenes = listOf(movingScene))) { _, _, _ -> glyph() }
        val finding = report.findings.single { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" }
        assertTrue(finding.frameStart!! < finding.frameEnd!!)

        val mismatch = preflight(script, profile = MotionOutputProfile.native(MotionFormat.PORTRAIT_4_5)) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.BLOCKED, mismatch.status)
        assertTrue(mismatch.findings.any { it.ruleCode == "MD-CAP-PROFILE_DOCUMENT_MISMATCH" })
    }

    private fun glyph(overflow: Boolean = false) = MotionDoctorGlyphLayout(
        width = if (overflow) 900 else 800, height = 100, visualOverflow = overflow, contrastRatioPermille = 7000,
    )

    private fun composition(
        format: MotionFormat = MotionFormat.STORY_9_16,
        nodes: List<MotionNode> = listOf(title),
        tracks: List<MotionTrack> = emptyList(),
    ) = MotionComposition(
        2, MotionCompositionLimits.CAPABILITY_VERSION, 1, MotionPurpose.EDITORIAL_PUBLIC, format, "en",
        seed = 7, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "travel"), privacy = MotionPrivacyPolicy(),
        scenes = listOf(scene(nodes, tracks)),
    )

    private fun scene(nodes: List<MotionNode>, tracks: List<MotionTrack> = emptyList()) = MotionCompositionScene(
        "scene", 600, background = io.tripventory.shared.domain.motion.MotionColor.SURFACE,
        nodes = nodes, tracks = tracks,
    )

    private fun preflight(
        source: MotionComposition,
        profile: MotionOutputProfile = MotionOutputProfile.native(source.format),
        capabilities: MotionDoctorRenderCapabilities = this.capabilities,
        shouldContinue: (frame: Int, checkedFrames: Int) -> Boolean = { _, _ -> true },
        measure: (String, String, Boolean) -> MotionDoctorGlyphLayout?,
    ) = MotionDoctorPreflight.analyze(
        decode(source),
        profile,
        emptyMap(),
        capabilities,
        measureGlyph = { scene, node, reduced -> measure(scene.sceneId, node.id, reduced) },
        shouldContinue,
    )

    private fun decode(source: MotionComposition): MotionDocumentResult.Composition =
        kotlin.test.assertIs<MotionDocumentResult.Composition>(
            MotionScriptDecoder.decodeVersioned(MotionCanonical.toCanonicalJson(source), bindings = MotionCompositionBindings()),
        )
}

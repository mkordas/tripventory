package io.tripventory.shared.domain.motion.doctor

import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionAssetKind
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
            assertTrue(report.coverage.filter { it.check != "data.rights" }.all { it.checkedFrames == report.totalFrames })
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
        val asset = MotionNode(
            "icon", MotionNodeContent.Asset(MotionAssetKind.ICON, "icon"),
            placement = MotionPlacement(100, 100, x = 450, y = 300),
        )
        val assetSource = composition(nodes = listOf(asset))
        val assetBindings = MotionCompositionBindings(assets = mapOf("icon" to MotionAssetKind.ICON))
        val baseAsset = preflight(
            assetSource, bindings = assetBindings, assetVersions = mapOf("icon" to "1"),
        ) { _, _, _ -> glyph() }.cacheKey
        val changedAsset = preflight(
            assetSource, bindings = assetBindings, assetVersions = mapOf("icon" to "2"),
        ) { _, _, _ -> glyph() }.cacheKey
        assertTrue(base != changedManifest)
        assertTrue(base != changedProfile)
        assertTrue(base != changedRenderer)
        assertTrue(baseAsset != changedAsset)
    }

    @Test
    fun crossfadeMeasuresSceneScopedNodeIds() {
        val first = scene(nodes = listOf(title))
        val second = first.copy(id = "second", transition = MotionTransition.FADE, transitionFrames = 30)
        val measuredScenes = mutableSetOf<String>()
        val report = preflight(script.copy(scenes = listOf(first, second))) { sceneId, nodeId, _ ->
            assertEquals(title.id, nodeId)
            measuredScenes += sceneId
            glyph()
        }
        assertEquals(setOf(first.id, second.id), measuredScenes)
        assertEquals(2 * (first.frames + second.frames - second.transitionFrames), report.checkedFrames)
        assertFalse(report.status == MotionDoctorPreflightStatus.BLOCKED)
    }

    @Test
    fun invisibleGroupCannotMeasureOrOccludeItsChildren() {
        val group = MotionNode("hidden", MotionNodeContent.Group(), placement = title.placement, z = 1)
        val hidden = title.copy(id = "hidden_child", parentId = group.id, placement = MotionPlacement(1000, 1000))
        val track = MotionTrack(group.id, MotionTrackProperty.OPACITY, listOf(MotionKeyframe(0, MotionTrackValue.Scalar(0))))
        val report = preflight(script.copy(scenes = listOf(scene(listOf(title, group, hidden), listOf(track))))) { _, nodeId, _ ->
            assertEquals(title.id, nodeId)
            glyph()
        }
        assertFalse(report.findings.any { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" || it.nodeId == hidden.id }, report.toString())
    }

    @Test
    fun crossfadeDoesNotCompareDrawOrderAcrossScenesAndReducedMotionMeasuresOnlyPaintedScene() {
        val first = scene(listOf(title))
        val backing = MotionNode("backing", MotionNodeContent.Shape(MotionGeometry.Rect(), io.tripventory.shared.domain.motion.MotionColor.ACCENT),
            placement = title.placement, z = 1)
        val second = first.copy(id = "second", transition = MotionTransition.FADE, transitionFrames = 30,
            nodes = listOf(title.copy(placement = MotionPlacement(200, 200, x = 100, y = 600)), backing))
        var reducedMeasures = 0
        val report = preflight(script.copy(scenes = listOf(first, second))) { _, _, reduced ->
            if (reduced) reducedMeasures++
            glyph()
        }
        assertEquals(first.frames + second.frames - second.transitionFrames, reducedMeasures)
        assertFalse(report.findings.any { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" && it.sceneId == first.id }, report.toString())
    }

    @Test
    fun cancellationAndMissingMeasurementAreExplicitlyIncomplete() {
        var calls = 0
        val cancelled = preflight(script, shouldContinue = { _, _ -> calls++ < 10 }) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.INCOMPLETE, cancelled.status)
        assertEquals(20, cancelled.checkedFrames)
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
        val longTitle = title.copy(
            content = MotionNodeContent.Text(
                listOf(MotionTextSpan.Editorial("Bardzo długa zlokalizowana nazwa trasy do sprawdzenia"))
            )
        )
        val source = composition(nodes = listOf(longTitle)).copy(locale = "pl")
        val report = preflight(source) { _, _, _ -> glyph(overflow = true) }
        assertEquals(MotionDoctorPreflightStatus.BLOCKED, report.status)
        val finding = report.findings.single { it.ruleCode == "MD-LAYOUT-GLYPH_OVERFLOW" }
        assertEquals(0, finding.frameStart)
        assertEquals(599, finding.frameEnd)
        assertEquals("$.scenes[0].nodes[0]", finding.path)
        assertEquals("scene", finding.sceneId)
        assertEquals("title", finding.nodeId)
        assertEquals(
            MotionDoctorPreflightCoverageState.CHECKED,
            report.coverage.single { it.check == "layout.glyphBounds" }.state,
        )
        assertEquals("checks completed with findings", report.coverage.single { it.check == "layout.glyphBounds" }.reason)
        assertFalse(report.toString().contains("secret"))
    }

    @Test
    fun duplicateModeFindingsMergeContiguousRangesAndPreserveGaps() {
        var measurements = 0
        val report = preflight(script) { _, _, reduced ->
            val frame = measurements++ / 2
            glyph(overflow = frame in 0..2 || (frame in 5..7 && reduced))
        }
        val overflow = report.findings.filter { it.ruleCode == "MD-LAYOUT-GLYPH_OVERFLOW" }
        assertEquals(listOf(0 to 2, 5 to 7), overflow.map { it.frameStart to it.frameEnd })
        assertEquals(1200, measurements)
        assertEquals(MotionDoctorPreflightStatus.BLOCKED, report.status)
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
            placement = MotionPlacement(80, 200, x = 920, y = 300), z = 1,
        )
        val track = MotionTrack(
            "mover", MotionTrackProperty.TRANSLATION,
            listOf(
                MotionKeyframe(0, MotionTrackValue.Point(MotionPoint(0, 0))),
                MotionKeyframe(300, MotionTrackValue.Point(MotionPoint(-60, 0))),
                MotionKeyframe(599, MotionTrackValue.Point(MotionPoint(0, 0))),
            ),
        )
        val movingScene = scene(nodes = listOf(title, moving), tracks = listOf(track))
        val report = preflight(script.copy(scenes = listOf(movingScene))) { _, _, _ -> glyph() }
        val finding = report.findings.single { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" }
        assertTrue(finding.frameStart!! in 1 until finding.frameEnd!!)
        assertTrue(finding.frameEnd!! < 599)

        val mismatch = preflight(script, profile = MotionOutputProfile.native(MotionFormat.PORTRAIT_4_5)) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.BLOCKED, mismatch.status)
        assertTrue(mismatch.findings.any { it.ruleCode == "MD-CAP-PROFILE_DOCUMENT_MISMATCH" })
    }

    @Test
    fun nestedTranslationUsesParentBoundsAndNotChildSize() {
        val group = MotionNode("container", MotionNodeContent.Group(), placement = MotionPlacement(100, 200, x = 900, y = 300), z = 1)
        val mover = MotionNode(
            "nested_mover", MotionNodeContent.Shape(MotionGeometry.Rect(), io.tripventory.shared.domain.motion.MotionColor.ACCENT),
            parentId = group.id, placement = MotionPlacement(300, 1000, x = 500), z = 1,
        )
        val track = MotionTrack(mover.id, MotionTrackProperty.TRANSLATION, listOf(MotionKeyframe(0, MotionTrackValue.Point(MotionPoint(-600, 0)))))
        val report = preflight(script.copy(scenes = listOf(scene(nodes = listOf(title, group, mover), tracks = listOf(track))))) { _, _, _ -> glyph() }
        assertTrue(report.findings.any { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" && it.parameters["occluder"] == mover.id }, report.toString())
    }

    @Test
    fun rotationUsesPixelAspectRatioOfEachFormat() {
        val mover = MotionNode(
            "rotated", MotionNodeContent.Shape(MotionGeometry.Rect(), io.tripventory.shared.domain.motion.MotionColor.ACCENT),
            placement = MotionPlacement(200, 40, x = 400, y = 550), z = 1,
        )
        val track = MotionTrack(mover.id, MotionTrackProperty.ROTATION, listOf(MotionKeyframe(0, MotionTrackValue.Scalar(90_000))))
        val source = script.copy(scenes = listOf(scene(nodes = listOf(title, mover), tracks = listOf(track))))
        val narrow = preflight(source) { _, _, _ -> glyph() }
        val wider = preflight(source.copy(format = MotionFormat.PORTRAIT_4_5), profile = MotionOutputProfile.native(MotionFormat.PORTRAIT_4_5)) { _, _, _ -> glyph() }
        assertFalse(narrow.findings.any { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" }, narrow.toString())
        assertTrue(wider.findings.any { it.ruleCode == "MD-LAYOUT-POSSIBLE_OCCLUSION" }, wider.toString())
    }

    @Test
    fun transformedClipDoesNotCreateALayoutFalsePositive() {
        val clip = MotionNode(
            "clip", MotionNodeContent.Group(clip = true),
            placement = MotionPlacement(800, 200, x = 100, y = 300),
        )
        val child = title.copy(parentId = clip.id, placement = MotionPlacement(1000, 1000))
        val translation = MotionTrack(
            clip.id, MotionTrackProperty.TRANSLATION,
            listOf(MotionKeyframe(0, MotionTrackValue.Point(MotionPoint(40, 0)))),
        )
        val report = preflight(
            script.copy(scenes = listOf(scene(nodes = listOf(clip, child), tracks = listOf(translation))))
        ) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.PASS, report.status, report.toString())
        assertFalse(report.findings.any { it.ruleCode.startsWith("MD-LAYOUT-TEXT_SAFE_AREA") })
    }

    @Test
    fun legalResourceUseDoesNotTriggerTheActiveNodeBudget() {
        val nodes = (0 until MotionCompositionLimits.MAX_NODES_PER_SCENE).map { index ->
            MotionNode(
                "shape$index", MotionNodeContent.Shape(MotionGeometry.Rect(), io.tripventory.shared.domain.motion.MotionColor.ACCENT),
                placement = MotionPlacement(50, 50, x = (index % 8) * 110, y = (index / 8) * 110),
            )
        }
        val report = preflight(composition(nodes = nodes)) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.WARN, report.status)
        assertTrue(report.staticReport.findings.any { it.parameters["budget"] == "nodesPerScene" })
        assertFalse(report.findings.any { it.ruleCode.startsWith("MD-RENDER-ACTIVE_NODE_BUDGET") })
    }

    @Test
    fun unsupportedRendererFormatBlocks() {
        val report = preflight(
            script,
            capabilities = capabilities.copy(formats = setOf(MotionFormat.PORTRAIT_4_5)),
        ) { _, _, _ -> glyph() }
        assertEquals(MotionDoctorPreflightStatus.BLOCKED, report.status)
        assertTrue(report.findings.any { it.ruleCode == "MD-CAP-FORMAT" })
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
        bindings: MotionCompositionBindings = MotionCompositionBindings(),
        assetVersions: Map<String, String> = emptyMap(),
        shouldContinue: (frame: Int, checkedFrames: Int) -> Boolean = { _, _ -> true },
        measure: (String, String, Boolean) -> MotionDoctorGlyphLayout?,
    ) = MotionDoctorPreflight.analyze(
        decode(source, bindings),
        profile,
        assetVersions,
        capabilities,
        bindings,
        measureGlyph = { scene, node, reduced -> measure(scene.sceneId, node.id, reduced) },
        shouldContinue,
    )

    private fun decode(source: MotionComposition, bindings: MotionCompositionBindings): MotionDocumentResult.Composition =
        kotlin.test.assertIs<MotionDocumentResult.Composition>(
            MotionScriptDecoder.decodeVersioned(MotionCanonical.toCanonicalJson(source), bindings = bindings),
        )
}

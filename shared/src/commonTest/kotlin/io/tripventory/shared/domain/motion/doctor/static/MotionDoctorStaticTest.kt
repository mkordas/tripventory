package io.tripventory.shared.domain.motion.doctor.static

import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionLimits
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionKeyframe
import io.tripventory.shared.domain.motion.MotionNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionPlacement
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionTrack
import io.tripventory.shared.domain.motion.MotionTrackProperty
import io.tripventory.shared.domain.motion.MotionTrackValue
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MotionDoctorStaticTest {
    private val title = MotionNode("title", MotionNodeContent.Text(listOf(MotionTextSpan.Editorial("Scenic route secret"))), placement = MotionPlacement(1000, 200))
    private val scene = MotionCompositionScene("scene", 600, nodes = listOf(title))
    private val script = MotionComposition(
        2, MotionCompositionLimits.CAPABILITY_VERSION, 1, MotionPurpose.EDITORIAL_PUBLIC, MotionFormat.STORY_9_16, "en",
        seed = 7, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "travel"), privacy = MotionPrivacyPolicy(),
        scenes = listOf(scene),
    )

    private fun analyze(s: MotionComposition) = MotionDoctorStatic.analyze(MotionCanonical.toCanonicalJson(s))
    private fun codes(r: MotionDoctorReport) = r.findings.map { it.ruleCode }

    @Test
    fun validScriptIsNeverPassBecauseLayoutIsNotChecked() {
        val report = analyze(script)
        assertEquals(MotionDoctorStatus.INCOMPLETE, report.status)
        assertTrue(report.findings.isEmpty())
        assertEquals(MotionCanonical.hash(script), report.manifestHash)
        val unchecked = report.coverage.filter { it.state == MotionDoctorCoverageState.NOT_CHECKED }.map { it.check }
        assertTrue("layout.glyphBounds" in unchecked && "layout.safeZones" in unchecked)
        assertTrue(report.coverage.single { it.check == "structure" }.state == MotionDoctorCoverageState.CHECKED)
    }

    @Test
    fun malformedInputBlocksAndSkipsLaterFamilies() {
        val raw = MotionCanonical.toCanonicalJson(script)
        val report = MotionDoctorStatic.analyze(raw.replace("\"revision\":1", "\"revision\":1,\"revision\":2"))
        assertEquals(MotionDoctorStatus.BLOCKED, report.status)
        assertEquals(listOf("MD-STRUCT-DUPLICATE_KEY"), codes(report))
        assertNull(report.manifestHash)
        assertEquals(MotionDoctorCoverageState.NOT_CHECKED, report.coverage.single { it.check == "parameters" }.state)
        assertEquals(MotionDoctorStatus.BLOCKED, MotionDoctorStatic.analyze("not json").status)
    }

    @Test
    fun missingCapabilityIsAnErrorNotADowngrade() {
        val report = analyze(script.copy(capabilityVersion = "later"))
        assertEquals(MotionDoctorStatus.BLOCKED, report.status)
        val finding = report.findings.single()
        assertEquals("MD-CAP-UNSUPPORTED_CAPABILITY", finding.ruleCode)
        assertEquals(MotionDoctorFamily.CAPABILITY, finding.family)
        assertEquals("$.capabilityVersion", finding.path)
        val version = MotionDoctorStatic.analyze(MotionCanonical.toCanonicalJson(script).replace("\"schemaVersion\":2", "\"schemaVersion\":9"))
        assertEquals(listOf("MD-CAP-UNSUPPORTED_VERSION"), codes(version))
    }

    @Test
    fun budgetViolationsBlockAndNearCapWarns() {
        fun nodes(count: Int) = (1..count).map { title.copy(id = "n$it") }
        val over = analyze(script.copy(scenes = listOf(scene.copy(nodes = nodes(MotionCompositionLimits.MAX_NODES_PER_SCENE + 1)))))
        assertEquals(MotionDoctorStatus.BLOCKED, over.status)
        assertTrue(over.findings.any { it.ruleCode == "MD-BUDGET-TOO_MANY" && it.family == MotionDoctorFamily.COMPLEXITY })
        val near = analyze(script.copy(scenes = listOf(scene.copy(nodes = nodes(52)))))
        assertEquals(MotionDoctorStatus.INCOMPLETE, near.status)
        val finding = near.findings.single { it.ruleCode == "MD-BUDGET-NEAR-CAP" && it.parameters["budget"] == "nodesPerScene" }
        assertEquals(mapOf("budget" to "nodesPerScene", "used" to "52", "cap" to "64"), finding.parameters)
    }

    @Test
    fun safeParameterAdvisoriesAreWarningsOnly() {
        val brief = title.copy(id = "brief", endFrame = 10)
        val flash = MotionTrack("title", MotionTrackProperty.OPACITY, listOf(
            MotionKeyframe(0, MotionTrackValue.Scalar(0)), MotionKeyframe(3, MotionTrackValue.Scalar(1000)),
        ))
        val zoom = MotionTrack("title", MotionTrackProperty.SCALE, listOf(
            MotionKeyframe(0, MotionTrackValue.Scalar(1000)), MotionKeyframe(100, MotionTrackValue.Scalar(3000)),
        ))
        val report = analyze(script.copy(scenes = listOf(scene.copy(nodes = listOf(title, brief), tracks = listOf(flash, zoom)))))
        assertEquals(MotionDoctorStatus.INCOMPLETE, report.status)
        assertEquals(setOf("MD-PARAM-SHORT-HOLD", "MD-PARAM-FLASH", "MD-PARAM-ZOOM"), codes(report).toSet())
        assertTrue(report.findings.all { it.severity == MotionDoctorSeverity.WARN && it.sceneId == "scene" })
        assertEquals(3, report.warnCount)
    }

    @Test
    fun reportsAreDeterministicAndCarryNoAuthoredText() {
        val brief = title.copy(id = "brief", endFrame = 10)
        val s = script.copy(scenes = listOf(scene.copy(nodes = listOf(title, brief))))
        val first = analyze(s)
        assertEquals(first, analyze(s))
        assertFalse(first.toString().contains("secret"))
        val bad = MotionDoctorStatic.analyze(MotionCanonical.toCanonicalJson(s).replace("Scenic route secret", "<b>secret</b>"))
        assertEquals(MotionDoctorStatus.BLOCKED, bad.status)
        assertFalse(bad.toString().contains("secret"))
    }

    @Test
    fun legacyV1AndOverlongTimelinesAreReportedHonestly() {
        val v1 = MotionDoctorStatic.analyze(io.tripventory.shared.domain.motion.MotionFixtures.decodeOk().canonicalJson)
        assertEquals(MotionDoctorCoverageState.NOT_CHECKED, v1.coverage.single { it.check == "parameters" }.state)
        val long = analyze(script.copy(scenes = (1..8).map { scene.copy(id = "s$it", frames = 1800) }))
        assertTrue(long.findings.any { it.ruleCode == "MD-BUDGET-OUT_OF_RANGE" })
        val cap = analyze(script.copy(capabilityVersion = "later"))
        assertEquals(MotionDoctorCoverageState.CHECKED, cap.coverage.single { it.check == "capability" }.state)
    }
}

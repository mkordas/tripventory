package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.MotionFixtures.scene
import io.tripventory.shared.domain.motion.MotionFixtures.script
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MotionOutputProfileTest {
    private val base = MotionTimebase(30, 60)
    private fun legacy(vararg s: MotionScene) = script(*s)

    @Test
    fun nativeProfilesHaveSpecDimensions() {
        val a = MotionOutputProfile.NATIVE_STORY_9_16
        val b = MotionOutputProfile.NATIVE_PORTRAIT_4_5
        assertEquals(2160 to 3840, a.width to a.height)
        assertEquals(2160 to 2700, b.width to b.height)
        assertTrue(a.fps == 60 && a.silent && a.maxFrames == 3600 && a.minFrames == 600)
        assertEquals("32d99b4f38e81608157815cafab35420edfbd107dd07b6fa8957c8b0e7f59a30", a.pinHash())
        assertEquals("77f8421976b661fa19a38dcc31ca754b698694f3ee3c2fac11ed553e9f985f49", b.pinHash())
        assertNotEquals(a.pinHash(), b.pinHash())
        assertNotEquals(a.pinHash(), a.copy(version = 2).pinHash())
        assertEquals(1080, MotionOutputProfile.legacy(MotionFormat.STORY_9_16).width)
    }

    @Test
    fun timelineLongProfileDoesNotWidenOtherExports() {
        for (fps in listOf(30, 60)) {
            val timeline = MotionOutputProfile.timelineFilm(fps)
            val travel = MotionOutputProfile.travelFilm("1080p", 1080, fps)
            assertEquals(90 * fps, timeline.maxFrames)
            assertEquals(60 * fps, travel.maxFrames)
            assertEquals(1080 to 1920, timeline.width to timeline.height)
            assertNotEquals(timeline.pinHash(), travel.pinHash())
        }
        assertEquals(3600, MotionOutputProfile.NATIVE_STORY_9_16.maxFrames)
    }

    @Test
    fun timebaseHasNoRoundingDrift() {
        assertEquals(3600, base.exactOutputFrames(1800))
        assertNull(MotionTimebase(30, 45).exactOutputFrames(1))
        for (n in 0..3600) {
            val s = base.sample(n)
            assertEquals(n / 2, s.sourceFrame)
            assertEquals(if (n % 2 == 0) 0 else 500, s.fractionPermille)
            assertEquals(n % 2 == 0, s.aligned)
        }
        // 2*s output frame is exactly source frame s
        for (s in 0..1800) assertEquals(s, base.sample(2 * s).sourceFrame)
    }

    @Test
    fun cutsAreExactAndAlignedFramesMatchAuthoredFrames() {
        val t = MotionTimelineCompiler.compile(legacy(scene("a", 150), scene("b", 150)))
        fun ids(n: Int) = MotionLegacyResampler.at(t, base, n).map { it.timelineScene.scene.id }
        assertEquals(listOf("a"), ids(299)) // last output frame of a
        assertEquals(listOf("b"), ids(300)) // exact cut
        for (s in 0 until t.totalFrames) {
            val aligned = MotionLegacyResampler.at(t, base, 2 * s)
            val authored = t.activeAt(s)
            assertEquals(authored.map { it.progressPermille }, aligned.map { it.progressPermille })
            assertEquals(authored.map { it.opacityPermille }, aligned.map { it.opacityPermille })
        }
        assertTrue(MotionLegacyResampler.at(t, base, 600).isEmpty())
        assertTrue(MotionLegacyResampler.at(t, base, -1).isEmpty())
    }

    @Test
    fun midFramesInterpolateContinuousTracksOnly() {
        val t = MotionTimelineCompiler.compile(legacy(scene("a", 150), scene("b", 150, fade = 20)))
        val p0 = t.activeAt(10).single().progressPermille
        val p1 = t.activeAt(11).single().progressPermille
        val mid = MotionLegacyResampler.at(t, base, 21).single()
        assertEquals(p0 + (p1 - p0) / 2, mid.progressPermille)
        assertEquals(10, mid.localSourceFrame)
        val fadeOut = (260..299).map { MotionLegacyResampler.at(t, base, it).first { r -> r.timelineScene.scene.id == "a" }.opacityPermille }
        assertTrue(fadeOut.zipWithNext().all { (x, y) -> y <= x } && fadeOut.first() > fadeOut.last())
        // last frame of scene a ends mid-fade: held, not blended with a frame it does not occupy
        val lastOut = MotionLegacyResampler.at(t, base, 2 * 149 + 1).first { it.timelineScene.scene.id == "a" }
        assertEquals(t.activeAt(149).first { it.timelineScene.scene.id == "a" }.progressPermille, lastOut.progressPermille)
        // never a pure duplicate of the previous frame while progress changes
        val seq = (140..150).map { MotionLegacyResampler.at(t, base, it).single().progressPermille }
        assertTrue(seq.zipWithNext().all { (x, y) -> y >= x })
        assertTrue(seq.toSet().size > 6)
    }

    @Test
    fun seekOrderDoesNotMatter() {
        val t = MotionTimelineCompiler.compile(legacy(scene("a", 150), scene("b", 150, fade = 20), scene("c", 150)))
        val forward = (0 until 860).map { MotionLegacyResampler.at(t, base, it) }
        val shuffled = (0 until 860).reversed().map { MotionLegacyResampler.at(t, base, it) }.reversed()
        assertEquals(forward, shuffled)
    }

    @Test
    fun legacyScriptNeedsExplicitChoiceAndIsNeverNativeClaim() {
        val s = legacy(scene("a", 300), scene("b", 300))
        val first = MotionProfileResolver.resolve(s)
        assertIs<MotionProfileResolution.NeedsExplicitChoice>(first)
        val ok = MotionProfileResolver.resolve(s, acceptLegacyResample = true)
        assertIs<MotionProfileResolution.Resolved>(ok)
        assertEquals(MotionExportMode.LEGACY_RESAMPLED, ok.mode)
        assertEquals(1200, ok.outputFrames)
        assertFalse(ok.claimsNativeCadence)
        assertTrue(ok.disclosure!!.contains("not native 60 fps"))
        assertEquals(MotionCanonical.hash(s), ok.scriptHash) // v1 hash unchanged
    }

    @Test
    fun nativeScriptResolvesWithoutDisclosureAndPinsHash() {
        val s = legacy(scene("a", 600)).copy(fps = 60, schemaVersion = 2)
        val r = MotionProfileResolver.resolve(s)
        assertIs<MotionProfileResolution.Resolved>(r)
        assertEquals(MotionExportMode.NATIVE, r.mode)
        assertTrue(r.claimsNativeCadence)
        assertNull(r.disclosure)
        assertEquals(MotionProfileIssue.UNSUPPORTED_SCHEMA, (MotionProfileResolver.resolve(s.copy(schemaVersion = 9)) as MotionProfileResolution.Unsupported).issue)
        val other = MotionProfileResolver.resolve(s.copy(format = MotionFormat.PORTRAIT_4_5)) as MotionProfileResolution.Resolved
        assertNotEquals(r.manifestHash, other.manifestHash)
        assertEquals(2700, other.profile.height)
    }

    @Test
    fun unsupportedInputsAreRefusedNotDowngraded() {
        val s = legacy(scene("a", 300))
        assertEquals(
            MotionProfileIssue.UNSUPPORTED_LEGACY_FPS,
            (MotionProfileResolver.resolve(s.copy(fps = 24), true) as MotionProfileResolution.Unsupported).issue,
        )
        assertEquals(
            MotionProfileIssue.UNSUPPORTED_SCHEMA,
            (MotionProfileResolver.resolve(s.copy(schemaVersion = 9), true) as MotionProfileResolution.Unsupported).issue,
        )
        // 61 s legacy exceeds 3600 frames
        val long = legacy(scene("a", 900), scene("b", 931))
        assertEquals(
            MotionProfileIssue.FRAME_COUNT_OUT_OF_RANGE,
            (MotionProfileResolver.resolve(long, true) as MotionProfileResolution.Unsupported).issue,
        )
        val short = legacy(scene("a", 100))
        assertIs<MotionProfileResolution.Unsupported>(MotionProfileResolver.resolve(short, true))
    }

    @Test
    fun maxLegacyScriptIsExactly3600Frames() {
        val s = legacy(scene("a", 900), scene("b", 900))
        val r = MotionProfileResolver.resolve(s, true) as MotionProfileResolution.Resolved
        assertEquals(3600, r.outputFrames)
        val t = MotionTimelineCompiler.compile(s)
        assertEquals(r.outputFrames, base.exactOutputFrames(t.totalFrames))
        assertTrue(MotionLegacyResampler.at(t, base, 3599).isNotEmpty())
        assertTrue(MotionLegacyResampler.at(t, base, 3600).isEmpty())
    }
}

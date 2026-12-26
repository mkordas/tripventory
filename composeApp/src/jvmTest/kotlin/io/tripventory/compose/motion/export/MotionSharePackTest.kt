package io.tripventory.compose.motion.export

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.encodePng
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.shared.domain.motion.*
import kotlin.test.*

@OptIn(InternalComposeUiApi::class)
class MotionSharePackTest {
    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private val distance = MotionFact(
        MotionFactIds.derive("test", "distance"), MotionFactKind.DISTANCE,
        MotionFactScope(MotionFactScopeKind.LIFETIME), MotionFactPrecision.APPROXIMATE,
        MotionFactValue.Measure(12345, "km"), "motion.method.recordedFlightGreatCircle",
        MotionFactProvenance(MotionFactSource.SYNTHETIC, "synthetic-1"), "motion.fact.recordedFlightGreatCircle",
    )
    private val snapshot = MotionFactSnapshot(
        purpose = MotionPurpose.PERSONAL_PRIVATE, locale = "en", privacy = MotionPrivacyPolicy(),
        facts = listOf(distance, distance.copy(id = MotionFactIds.derive("test", "unused"),
            value = MotionFactValue.Measure(888, "km"))),
    )

    private fun request(
        approved: MotionFactSnapshot = snapshot,
        format: MotionFormat = MotionFormat.PORTRAIT_4_5,
        ref: String = distance.id,
        year: Int? = null,
    ): MotionLocalExportRequest {
        val script = MotionScript(
            1, approved.purpose, format, approved.locale, seed = 1, context = if (year == null) StoryContext(StoryContextKind.LIFETIME) else StoryContext(StoryContextKind.YEAR, year),
            privacy = approved.privacy, scenes = listOf(
                MotionScene.Hook("hook", 90, headlineKey = if (year == null) "motion.story.hook.lifetime" else "motion.story.hook.year"),
                MotionScene.Stat("beat1", 150, MotionTransition.FADE, 15,
                    headlineKey = requireNotNull(distance.labelKey), factRefs = listOf(ref)),
                MotionScene.EndCard("end", 75, headlineKey = "motion.story.end"),
            ),
        )
        val hash = MotionCanonical.hash(script)
        val facts = MotionFactValidator.hash(approved)
        val manifest = MotionProjectManifest.hash("test", 2, hash, facts, facts, "utc", "rules", "synthetic-1", format)
        val revision = AuthorizedMotionRevision("test", 2, script, hash, facts, facts, "utc", "rules", "synthetic-1", manifest, format)
        return MotionLocalExportRequest(revision, MotionOutputProfile.native(format), 600, true, "test",
            localExportPin(manifest, "test", true), MotionJobRevision(1, hash))
    }

    private fun frames(
        job: MotionLocalExportRequest = request(), approved: MotionFactSnapshot = snapshot,
        cover: Int = 157, srt: Boolean = true, motion: CollectorMotion = CollectorMotion.STANDARD,
    ) = MotionShareFrames(job, approved, TextMeasurer(createFontFamilyResolver(), Density(1f, 2f), LayoutDirection.Ltr),
        FontFamily.Default, cover, srt, motion)

    @Test fun exactCrossfadeCoverAndSilentSidecars() {
        for (format in MotionFormat.entries) {
            val job = request(format = format)
            val source = frames(job)
            val buffer = ImageBitmap(job.profile.width, job.profile.height)
            assertNull(source.render(149, buffer))
            val pack = assertNotNull(source.render(157, buffer))
            assertEquals(157, pack.coverFrame)
            assertContentEquals(encodePng(buffer), pack.coverPng)
            val top = (buffer.height * 0.60f).toInt() + 1
            val pixels = IntArray(buffer.width * (buffer.height - top))
            buffer.readPixels(pixels, startY = top, height = buffer.height - top)
            val ink = pixels.indices.filter { pixels[it] == -1 }
            assertTrue(ink.isNotEmpty(), "Expected solid white caption strokes")
            assertTrue(ink.all {
                it % buffer.width in (buffer.width * 0.08f).toInt()..(buffer.width * 0.85f).toInt() &&
                    top + it / buffer.width < buffer.height * 0.78f
            })
            assertEquals(job.authorizedRevision.manifestHash, pack.manifestHash)
            assertEquals(listOf("Tripventory"), pack.credits)
            assertTrue(pack.post.endsWith("\n\nTripventory"))
            assertTrue("Estimated great-circle distance of recorded flights" in pack.post)
            val srt = assertNotNull(pack.srt)
            assertTrue("00:00:00,000 --> 00:00:02,500" in srt)
            assertTrue("00:00:02,500 --> 00:00:07,500" in srt)
            assertTrue("00:00:07,500 --> 00:00:10,000" in srt)
            for (privateText in listOf("888", distance.id, "synthetic-1", "motion.", pack.manifestHash)) {
                assertFalse(privateText in pack.post || privateText in srt)
            }
            assertNull(source.render(599, buffer))
            assertFailsWith<IllegalArgumentException> { source.render(600, buffer) }
        }
    }

    @Test fun allLocalesFitAndSubtitleFileIsOptional() {
        for (language in UiLanguages.supported) {
            val approved = snapshot.copy(locale = language.code)
            val job = request(approved)
            val source = frames(job, approved, 200, false, CollectorMotion.REDUCED)
            val pack = assertNotNull(source.render(200, ImageBitmap(job.profile.width, job.profile.height)))
            assertNull(pack.srt)
            assertTrue(UiStrings(language).text(requireNotNull(distance.labelKey)) in pack.post)
        }
    }

    @Test fun reducedCutFollowsVisibleSceneAndAnnualHookKeepsItsYear() {
        for (year in listOf(2023, 2024)) {
            val annual = snapshot.copy(facts = listOf(distance.copy(scope = MotionFactScope(MotionFactScopeKind.YEAR, year))))
            val job = request(annual, year = year)
            val source = frames(job, annual, motion = CollectorMotion.REDUCED)
            val buffer = ImageBitmap(job.profile.width, job.profile.height)
            val pack = assertNotNull(source.render(157, buffer))
            assertTrue(pack.post.startsWith("$year · Your year in motion"))
            val srt = assertNotNull(pack.srt)
            assertTrue("00:00:00,000 --> 00:00:02,750\n$year · Your year in motion" in srt)
            assertTrue("00:00:02,750 --> 00:00:07,500" in srt)
            source.render(164, buffer)
            assertContentEquals(pack.coverPng, encodePng(buffer))
            source.render(165, buffer)
            assertFalse(pack.coverPng.contentEquals(encodePng(buffer)))
        }
    }

    @Test fun rejectsStaleOrUnapprovedInputsBeforeDrawing() {
        val job = request()
        assertFailsWith<IllegalArgumentException> { frames(cover = -1) }
        assertFailsWith<IllegalArgumentException> { frames(cover = 600) }
        assertFailsWith<IllegalArgumentException> { frames(job.copy(acceptLegacyResample = false)) }
        assertFailsWith<IllegalArgumentException> { frames(job.copy(profile = job.profile.copy(silent = false))) }
        assertFailsWith<IllegalArgumentException> { frames(job.copy(outputFrames = 601)) }
        assertFailsWith<IllegalArgumentException> { frames(job.copy(localExportPin = "stale")) }
        assertFailsWith<IllegalArgumentException> { frames(job.copy(authorizedRevision = job.authorizedRevision.copy(revision = 3))) }
        assertFailsWith<IllegalArgumentException> { frames(request(ref = MotionFactIds.derive("test", "missing"))) }
        assertFailsWith<IllegalArgumentException> { frames(job, snapshot.copy(facts = emptyList())) }
        val privateFacts = snapshot.copy(facts = listOf(distance.copy(label = "SYNTH private")))
        assertFailsWith<IllegalArgumentException> { frames(request(privateFacts), privateFacts) }
    }
}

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
    @Test fun phoneSampleMatchesBothNativeProfilesWithoutProducingAnUnusedPoster() {
        for (profile in MotionOutputProfile.allNative) {
            val request = MotionSample.request(profile)
            assertEquals(600, request.outputFrames)
            assertEquals(60, profile.fps)
            val source = MotionShareFrames(request, MotionSample.snapshot,
                TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr),
                FontFamily.Default, 300, false, fullFrame = true)
            val bitmap = ImageBitmap(profile.width, profile.height)
            val pixels = IntArray(profile.width)
            for (index in listOf(0, 157, 300, 599)) {
                assertNull(source.render(index, bitmap, captureCover = false))
                bitmap.readPixels(pixels, startY = profile.height / 2, height = 1)
                assertTrue(pixels.all { it ushr 24 == 255 })
            }
            assertFailsWith<IllegalArgumentException> { source.render(600, bitmap) }
            assertFailsWith<IllegalArgumentException> { MotionSample.request(profile.copy(fps = 30)) }
        }
    }

    @Test fun fullFramePolishPreviewFillsTheCanvasAndHeldFramesMatchRandomAccess() {
        for (format in MotionFormat.entries) {
            val facts = snapshot.copy(locale = "pl", facts = listOf(distance))
            val job = request(approved = facts, format = format)
            val p = job.profile
            val bitmap = ImageBitmap(p.width, p.height)
            fun renderer() = MotionShareFrames(job, facts,
                TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr),
                FontFamily.Default, 300, false, fullFrame = true)
            val source = renderer()
            val column = IntArray(p.height)
            for (frame in listOf(60, 157, 300, 410, 411, 550)) {
                source.render(frame, bitmap)
                bitmap.readPixels(column, startX = 0, width = 1, height = p.height, stride = 1)
                assertNotEquals(column[p.height * 3 / 4], column[p.height * 95 / 100], "flat caption band")
                System.getenv("TV_MP4_FRAME_DIR")?.let { dir ->
                    java.io.File(dir, "${p.height}-$frame.png").writeBytes(requireNotNull(encodePng(bitmap)))
                }
                if (frame == 411) {
                    val fresh = ImageBitmap(p.width, p.height)
                    renderer().render(frame, fresh)
                    assertContentEquals(encodePng(fresh), encodePng(bitmap))
                }
            }
        }
    }

    @Test fun nativeAdapterRejectsUnboundFactsAndAlteredProfilesBeforeStartingDocker() = kotlinx.coroutines.runBlocking {
        val encoder = DesktopMotionEncoder("sha256:" + "0".repeat(64), java.io.File("."))
        val job = request()
        val invalid = listOf(job, job.copy(profile = job.profile.copy(fps = 30)),
            job.copy(authorizedRevision = job.authorizedRevision.copy(
                canonicalFacts = MotionFactValidator.canonicalJson(snapshot.copy(facts = emptyList())))))
        for (bad in invalid) {
            val result = encoder.encode(bad, { fail() }, { fail() }, { fail() })
            assertFalse(assertIs<MotionLocalEncodeOutcome.Failed>(result).retryable)
        }
    }

    @Test fun liveIsolatedWrappedExport() {
        val image = System.getenv("TRIPVENTORY_WRAPPED_TEST_IMAGE_ID") ?: return
        val scratch = java.nio.file.Files.createTempDirectory("wrapped-test").toFile()
        try {
            val encoder = DesktopMotionEncoder(image, scratch)
            kotlinx.coroutines.runBlocking {
                for (format in MotionFormat.entries) {
                    val raw = request(format = format)
                    val job = raw.copy(authorizedRevision = raw.authorizedRevision.copy(
                        canonicalFacts = MotionFactValidator.canonicalJson(snapshot)))
                    var bytes = 0L
                    var poster = false
                    var progress = -1
                    val result = encoder.encode(job, {
                        assertTrue(it.encodedFrames > progress)
                        progress = it.encodedFrames
                    }, {
                        if (bytes == 0L) assertEquals("ftyp", it.decodeToString(4, 8))
                        bytes += it.size
                    }, {
                        assertEquals("PNG", it.decodeToString(1, 4))
                        poster = true
                    })
                    assertEquals(MotionLocalEncodeOutcome.Succeeded(job.jobRevision), result)
                    assertTrue(bytes > 0 && poster && progress == job.outputFrames)
                    assertTrue(scratch.listFiles()!!.isEmpty())
                    println("Wrapped ${job.profile.id} ${job.outputFrames} frames, $bytes bytes")
                }
                val raw = request()
                val job = raw.copy(authorizedRevision = raw.authorizedRevision.copy(
                    canonicalFacts = MotionFactValidator.canonicalJson(snapshot)))
                assertFailsWith<kotlinx.coroutines.CancellationException> {
                    encoder.encode(job, { if (it.encodedFrames >= 15) throw kotlinx.coroutines.CancellationException() },
                        { fail() }, { fail() })
                }
                assertTrue(scratch.listFiles()!!.isEmpty())
            }
        } finally { scratch.deleteRecursively() }
    }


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
                    headlineKey = if (approved.locale == "pl") "motion.story.lifetime.recordedFlightGreatCircle" else requireNotNull(distance.labelKey), factRefs = listOf(ref)),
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

package io.tripventory.shared.domain.motion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MotionCaptionTimelineTest {
    private fun cue(id: String, start: Int, end: Int, locale: String = "en", text: String = "Hello") =
        MotionCaptionCue(id, start, end, locale, text)

    private fun track(vararg cues: MotionCaptionCue, fps: Int = 30, totalFrames: Int = 300) =
        MotionCaptionTrack(fps, totalFrames, cues.toList())

    private fun codes(errors: List<MotionError>) = errors.map { it.code }

    @Test
    fun validTrackHasNoErrors() {
        val t = track(cue("a", 0, 60), cue("b", 60, 150, locale = "pl", text = "Witaj"))
        assertTrue(MotionCaptionValidator.validate(t).isEmpty())
    }

    @Test
    fun unsupportedFpsIsRejectedWithoutFurtherChecks() {
        val errors = MotionCaptionValidator.validate(track(fps = 24))
        assertEquals(listOf(MotionErrorCode.UNSUPPORTED_FPS), codes(errors))
    }

    @Test
    fun spanBoundsAreHalfOpenAndInsideTheTrack() {
        assertTrue(MotionCaptionValidator.validate(track(cue("end", 240, 300))).isEmpty(), "end frame equal to total is allowed")
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(cue("past", 240, 301)))))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(cue("neg", -1, 60)))))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(cue("empty", 60, 60)))))
    }

    @Test
    fun cueShorterThanHalfASecondIsRejected() {
        val errors = MotionCaptionValidator.validate(track(cue("blink", 0, 14)))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(errors))
        assertTrue(MotionCaptionValidator.validate(track(cue("ok", 0, 15))).isEmpty())
    }

    @Test
    fun trackLengthIsBoundedPerFps() {
        assertTrue(MotionCaptionValidator.validate(track(totalFrames = 60 * 60, fps = 60)).isEmpty())
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(totalFrames = 60 * 60 + 1, fps = 60))))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(totalFrames = 0))))
    }

    @Test
    fun overlappingCuesAreRejectedRegardlessOfInputOrder() {
        val errors = MotionCaptionValidator.validate(track(cue("late", 100, 200), cue("early", 0, 120)))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(errors))
        assertTrue(errors.single().detail.contains("early"))
    }

    @Test
    fun touchingCuesDoNotOverlap() {
        assertTrue(MotionCaptionValidator.validate(track(cue("a", 0, 100), cue("b", 100, 200))).isEmpty())
    }

    @Test
    fun localeMustBeSupportedAndTextBoundedAndPrintable() {
        assertEquals(listOf(MotionErrorCode.UNSUPPORTED_LOCALE), codes(MotionCaptionValidator.validate(track(cue("x", 0, 60, locale = "ja")))))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(cue("x", 0, 60, text = "   ")))))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(cue("x", 0, 60, text = "a".repeat(161))))))
        assertEquals(listOf(MotionErrorCode.OUT_OF_RANGE), codes(MotionCaptionValidator.validate(track(cue("x", 0, 60, text = "line\nbreak")))))
    }

    @Test
    fun idsAreSafeAndUnique() {
        assertEquals(listOf(MotionErrorCode.INVALID_ID), codes(MotionCaptionValidator.validate(track(cue("Bad Id", 0, 60)))))
        assertEquals(listOf(MotionErrorCode.DUPLICATE_ID), codes(MotionCaptionValidator.validate(track(cue("dup", 0, 60), cue("dup", 60, 120)))))
    }

    @Test
    fun cueCountIsCapped() {
        val many = (0 until MotionCaptionPolicy.MAX_CUES + 1).map { cue("c$it", it * 15, it * 15 + 15) }
        val errors = MotionCaptionValidator.validate(MotionCaptionTrack(30, 300 * 30, many))
        assertTrue(MotionErrorCode.TOO_MANY in codes(errors))
    }

    @Test
    fun audioAndUnknownKeysAreRejectedBeforeAnyCueIsBuilt() {
        val errors = MotionCaptionValidator.checkCueKeys("$.cues[0]", setOf("id", "startFrame", "endFrame", "locale", "text", "music", "beatMarkers", "volume"))
        assertEquals(3, errors.size)
        assertTrue(errors.all { it.code == MotionErrorCode.UNKNOWN_KEY })
        assertTrue(errors.any { it.path == "$.cues[0].music" && it.detail.contains("silent-only") })
        assertTrue(MotionCaptionValidator.checkCueKeys("$.cues[0]", MotionCaptionPolicy.allowedCueKeys).isEmpty())
    }

    @Test
    fun rationalConversionIsExactBetween30And60Only() {
        assertEquals(120, MotionCaptionTiming.convertFrame(60, 30, 60))
        assertEquals(30, MotionCaptionTiming.convertFrame(60, 60, 30))
        assertNull(MotionCaptionTiming.convertFrame(61, 60, 30), "odd 60 fps frame has no exact 30 fps frame")
        assertNull(MotionCaptionTiming.convertFrame(-1, 30, 60))
        assertNull(MotionCaptionTiming.convertFrame(10, 30, 24))
    }

    @Test
    fun rescaleDoublesEveryBoundaryOrReturnsNull() {
        val t = track(cue("a", 0, 150), cue("b", 150, 300), totalFrames = 300)
        val up = MotionCaptionTiming.rescale(t, 60)!!
        assertEquals(60, up.fps)
        assertEquals(600, up.totalFrames)
        assertEquals(listOf(0 to 300, 300 to 600), up.cues.map { it.startFrame to it.endFrame })
        assertTrue(MotionCaptionValidator.validate(up).isEmpty())

        val oddTotal = MotionCaptionTrack(60, 61, listOf(cue("a", 0, 60)))
        assertNull(MotionCaptionTiming.rescale(oddTotal, 30), "a total with no exact 30 fps length is refused")
        val oddCue = MotionCaptionTrack(60, 60, listOf(cue("a", 0, 61)))
        assertNull(MotionCaptionTiming.rescale(oddCue, 30), "a cue boundary with no exact 30 fps frame is refused")
    }

    @Test
    fun srtIsDeterministicAndFilteredByLocale() {
        val t = track(
            cue("b", 90, 180, locale = "en", text = "Second"),
            cue("a", 0, 90, locale = "en", text = "First"),
            cue("p", 0, 90, locale = "pl", text = "Pierwszy"),
        )
        val expected = "1\n00:00:00,000 --> 00:00:03,000\nFirst\n\n2\n00:00:03,000 --> 00:00:06,000\nSecond\n\n"
        assertEquals(expected, MotionCaptionSrt.render(t, "en"))
        assertEquals(MotionCaptionSrt.render(t, "en"), MotionCaptionSrt.render(t, "en"))
        assertEquals("1\n00:00:00,000 --> 00:00:03,000\nPierwszy\n\n", MotionCaptionSrt.render(t, "pl"))
    }

    @Test
    fun srtTimestampsCrossHoursAndFloorMilliseconds() {
        assertEquals("01:00:00,000", MotionCaptionSrt.timestamp(60 * 60 * 30, 30))
        assertEquals("00:00:00,033", MotionCaptionSrt.timestamp(1, 30))
        assertEquals("00:00:00,016", MotionCaptionSrt.timestamp(1, 60))
    }
}

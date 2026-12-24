package io.tripventory.shared.domain.story

import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptStitcherTest {
    @Test
    fun stitchesEmptyAndSingleChunks() {
        assertEquals("hello world", TranscriptStitcher.stitch("", "hello world"))
        assertEquals("hello world", TranscriptStitcher.stitch("hello world", ""))
        assertEquals("", TranscriptStitcher.stitch("   ", "  "))
    }

    @Test
    fun removesBoundaryOverlapIgnoringCaseAndPunctuation() {
        val stitched = TranscriptStitcher.stitch(
            "In 1994 I visited Siena, Assisi, and Florence.",
            "and Florence, then took a bus to Pisa."
        )
        assertEquals("In 1994 I visited Siena, Assisi, and Florence. then took a bus to Pisa.", stitched)
    }

    @Test
    fun preservesPolishDiacriticsWhileDeduplicatingOverlap() {
        val stitched = TranscriptStitcher.stitch(
            "Pojechałem do Sieny, Asyżu i potem jeszcze do Wenecji",
            "jeszcze do Wenecji, a później do Rzymu autokarem."
        )
        assertEquals("Pojechałem do Sieny, Asyżu i potem jeszcze do Wenecji a później do Rzymu autokarem.", stitched)
        assertEquals(1, stitched.split("jeszcze do Wenecji").size - 1)
    }

    @Test
    fun preservesSelfCorrectionAndDeliberateRepeats() {
        val stitched = TranscriptStitcher.stitch(
            "I visited Assisi in 1994. And then years later",
            "years later I went back to Assisi again, no wait, Siena first."
        )
        assertEquals("I visited Assisi in 1994. And then years later I went back to Assisi again, no wait, Siena first.", stitched)
    }

    @Test
    fun ignoresCompletelyContainedIncomingChunk() {
        val stitched = TranscriptStitcher.stitch(
            "We cycled through Mariacel to Venice",
            "to Venice"
        )
        assertEquals("We cycled through Mariacel to Venice", stitched)
    }

    @Test
    fun joinsNonOverlappingChunksWithSingleSpace() {
        val stitched = TranscriptStitcher.stitch("First part of story.", "Second part of story.")
        assertEquals("First part of story. Second part of story.", stitched)
    }
}

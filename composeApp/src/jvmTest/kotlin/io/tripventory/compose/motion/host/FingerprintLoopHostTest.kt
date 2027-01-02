package io.tripventory.compose.motion.host

import io.tripventory.shared.domain.fingerprint.FingerprintLoopFile
import java.io.OutputStream
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FingerprintLoopHostTest {
    private val out = Files.createTempDirectory("fingerprint-loop").toFile()
    private val file = FingerprintLoopFile(locale = "pl", countries = listOf("POL", "CZE"), continents = 1, material = "champagne", fps = 30)

    @AfterTest fun clean() { out.deleteRecursively() }

    /** Keeps the two ends of the loop and the title. */
    private class Ends : MotionLocalEncoder {
        override val synthetic = true
        val kept = mutableMapOf<Int, ByteArray>()
        var count = 0
        override fun encode(width: Int, height: Int, fps: Int, frameCount: Int, frames: (Int, ByteArray) -> Unit, out: OutputStream) {
            assertEquals(listOf(1080, 1920, 30), listOf(width, height, fps))
            count = frameCount
            for (n in listOf(0, 1, frameCount - 1, frameCount - 45)) kept[n] = ByteArray(width * height * 4).also { frames(n, it) }
            out.write(1)
        }
    }

    @Test fun theLoopHasNoCutAndNothingIsOverwritten() {
        val encoder = Ends()
        val saved = assertIs<MotionHostResult.Saved>(FingerprintLoopHost(encoder).export(FingerprintLoopFile.encode(file), out, true))
        assertEquals(300, saved.frames)
        assertEquals("tripventory-fingerprint-loop-2.mp4", saved.file.name)
        fun difference(a: Int, b: Int) = encoder.kept.getValue(a).let { one -> encoder.kept.getValue(b).let { two -> one.indices.sumOf { abs((one[it].toInt() and 255) - (two[it].toInt() and 255)).toLong() } / one.size.toDouble() } }
        val seam = difference(0, encoder.count - 1)
        assertTrue(seam < 1.0, "average step over the seam is $seam")
        assertTrue(difference(0, encoder.count - 45) > seam, "the middle is another picture")
        assertEquals("tripventory-fingerprint-loop-2-2.mp4", assertIs<MotionHostResult.Saved>(FingerprintLoopHost(encoder).export(FingerprintLoopFile.encode(file), out, true)).file.name)
    }

    @Test fun cancelledLoopLeavesNoIncompleteOrPublishedFile() {
        val host = FingerprintLoopHost(Ends())
        val result = host.export(FingerprintLoopFile.encode(file), out, true, cancelled = { true })
        assertEquals(MotionHostRefusal.CANCELLED, assertIs<MotionHostResult.Refused>(result).reason)
        assertTrue(out.list().isNullOrEmpty())
    }

    @Test fun nothingStartsWithoutAGoAheadOrAValidFile() {
        val host = FingerprintLoopHost(Ends())
        assertEquals(MotionHostRefusal.NOT_AUTHORIZED, assertIs<MotionHostResult.Refused>(host.export(FingerprintLoopFile.encode(file), out, false)).reason)
        for (bad in listOf("{}", FingerprintLoopFile.encode(file.copy(material = "plastic")))) {
            assertEquals(MotionHostRefusal.INVALID_SCRIPT, assertIs<MotionHostResult.Refused>(host.export(bad, out, true)).reason)
        }
        assertTrue(out.list().isNullOrEmpty())
    }
}

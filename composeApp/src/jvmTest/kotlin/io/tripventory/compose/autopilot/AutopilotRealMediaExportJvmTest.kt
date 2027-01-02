package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.FactProvenance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Real media export verification on JVM (F12, AP14):
 * - Decodes real PNG posters via ImageIO (exact size, non-uniform pixels, zero EXIF/GPS chunks).
 * - Encodes real H.264 MP4 reels (15s/30s/60s, 9:16/1:1/16:9) via `ffmpeg`, verifies codec/dimensions/duration
 *   and zero location metadata via `ffprobe`, extracts start/mid/end frames and asserts pixel motion.
 * - Verifies cancellation removes temp files and insufficient storage fails cleanly without partial output.
 */
class AutopilotRealMediaExportJvmTest {
    private val sampleTrip = listOf(
        AutopilotSample("s0", "t1", "a1", 0, 1_000_000L, "UTC", "2026-07-10", 45.58, 10.71, 5.0),
        AutopilotSample("s1", "t1", "a1", 1, 1_030_000L, "UTC", "2026-07-10", 45.60, 10.69, 5.0),
        AutopilotSample("s2", "t1", "a1", 2, 1_060_000L, "UTC", "2026-07-10", 45.62, 10.66, 5.0),
        AutopilotSample("s3", "t1", "a1", 3, 1_090_000L, "UTC", "2026-07-10", 45.64, 10.62, 5.0),
        AutopilotSample("s4", "t1", "a1", 4, 1_120_000L, "UTC", "2026-07-10", 45.66, 10.59, 5.0)
    )
    private val segments = listOf(
        AutopilotSegment("seg-1", "t1", AutopilotMode.CAR, 0.9, "ROAD", "v1", FactProvenance.OBSERVED, null, 1_000_000L, 1_030_000L, "UTC", "UTC", "2026-07-10", "2026-07-10", 0, 1, 2_800.0),
        AutopilotSegment("seg-2", "t1", AutopilotMode.FERRY, 0.95, "FERRY", "v1", FactProvenance.OBSERVED, null, 1_030_000L, 1_120_000L, "UTC", "UTC", "2026-07-10", "2026-07-10", 2, 4, 7_200.0)
    )
    private val discoveries = listOf(
        ConfirmedDiscoveryFact("d1", "Torri Castle", "CASTLE", "IT", 8.8, true, true, latitude = 45.6095, longitude = 10.6865)
    )

    @Test
    fun pngPostersHaveValidDimensionsNonUniformPixelsAndZeroMetadata() = runTest {
        val dir = Files.createTempDirectory("tv-poster-test").toFile()
        try {
            for ((ratio, expected) in listOf("9:16" to (360 to 640), "1:1" to (480 to 480), "16:9" to (640 to 360))) {
                val artifact = AutopilotMediaExporter.exportToDirectory(
                    outputDir = dir,
                    title = "Garda Poster",
                    segments = segments,
                    samples = sampleTrip,
                    discoveries = discoveries,
                    aspectRatio = ratio,
                    durationSeconds = 0,
                    style = "3D"
                )
                assertEquals("PNG", artifact.format)
                val file = File(artifact.pathOrLabel)
                assertTrue(file.exists() && file.length() > 10_000L)
                val img = ImageIO.read(file)
                assertEquals(expected.first, img.width)
                assertEquals(expected.second, img.height)
                val colors = mutableSetOf<Int>()
                for (y in 0 until img.height step 16) for (x in 0 until img.width step 16) colors += img.getRGB(x, y)
                assertTrue(colors.size >= 4, "Poster $ratio must not be a flat solid frame")
                val raw = file.readBytes().toString(Charsets.ISO_8859_1)
                assertFalse(raw.contains("eXIf") || raw.contains("EXIF") || raw.contains("GPS"))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun realMp4ReelsDecodeWithFfmpegAndShowActualFrameMotion() = runTest {
        assertTrue(AutopilotMediaExporter.hasFfmpeg(), "ffmpeg must be installed on devbox to verify real MP4 export")
        val dir = Files.createTempDirectory("tv-mp4-test").toFile()
        try {
            val matrix = listOf(
                Triple("9:16", 15, 360 to 640),
                Triple("9:16", 30, 360 to 640),
                Triple("9:16", 60, 360 to 640),
                Triple("1:1", 15, 480 to 480),
                Triple("1:1", 30, 480 to 480),
                Triple("1:1", 60, 480 to 480),
                Triple("16:9", 15, 640 to 360),
                Triple("16:9", 30, 640 to 360),
                Triple("16:9", 60, 640 to 360)
            )
            for ((ratio, durationSec, dims) in matrix) {
                val artifact = AutopilotMediaExporter.exportToDirectory(
                    outputDir = dir,
                    title = "Garda Reel",
                    segments = segments,
                    samples = sampleTrip,
                    discoveries = discoveries,
                    aspectRatio = ratio,
                    durationSeconds = durationSec,
                    style = "3D",
                    fps = 5 // Keep test runtime fast while preserving real full-duration H.264 stream
                )
                assertEquals("MP4", artifact.format)
                val mp4 = File(artifact.pathOrLabel)
                assertTrue(mp4.exists() && mp4.length() > 4_000L, "MP4 $ratio/${durationSec}s must be non-empty")

                // Probe codec, dimensions, duration & metadata via ffprobe.
                val probe = ProcessBuilder(
                    "ffprobe", "-v", "error", "-show_entries", "stream=codec_name,width,height:format=duration:format_tags",
                    "-of", "default=noprint_wrappers=1", mp4.absolutePath
                ).redirectErrorStream(true).start()
                val probeOut = probe.inputStream.bufferedReader().readText()
                assertEquals(0, probe.waitFor(), "ffprobe failed: $probeOut")
                assertTrue(probeOut.contains("codec_name=h264"), "Expected H.264 video stream: $probeOut")
                assertTrue(probeOut.contains("width=${dims.first}"), probeOut)
                assertTrue(probeOut.contains("height=${dims.second}"), probeOut)
                val durVal = Regex("duration=([0-9.]+)").find(probeOut)?.groupValues?.get(1)?.toDoubleOrNull()
                assertTrue(durVal != null && kotlin.math.abs(durVal - durationSec) <= 1.0, "Expected duration ~${durationSec}s, got $durVal: $probeOut")
                assertFalse(probeOut.lowercase().contains("location") || probeOut.lowercase().contains("gps"), "MP4 must strip GPS tags: $probeOut")

                // Verify distinct frames at start, mid, and end for the 9:16/15s primary clip.
                if (ratio == "9:16" && durationSec == 15) {
                    val startPng = File(dir, "f_start.png")
                    val midPng = File(dir, "f_mid.png")
                    val endPng = File(dir, "f_end.png")
                    extractFrame(mp4, "0.0", startPng)
                    extractFrame(mp4, "7.5", midPng)
                    extractFrame(mp4, "14.5", endPng)
                    val sBytes = startPng.readBytes()
                    val mBytes = midPng.readBytes()
                    val eBytes = endPng.readBytes()
                    assertNotEquals(sBytes.contentHashCode(), mBytes.contentHashCode(), "Mid frame must differ from start frame")
                    assertNotEquals(mBytes.contentHashCode(), eBytes.contentHashCode(), "End frame must differ from mid frame")
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancelAndInsufficientStorageCleanUpAllTempFiles() = runTest {
        val dir = Files.createTempDirectory("tv-cancel-test").toFile()
        try {
            assertFailsWith<IllegalStateException> {
                AutopilotMediaExporter.exportToDirectory(
                    outputDir = dir, title = "LowDisk", segments = segments, samples = sampleTrip,
                    discoveries = discoveries, aspectRatio = "9:16", durationSeconds = 15, style = "2D",
                    simulatedFreeBytes = 1024L
                )
            }
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

            if (AutopilotMediaExporter.hasFfmpeg()) {
                assertFailsWith<CancellationException> {
                    AutopilotMediaExporter.exportToDirectory(
                        outputDir = dir, title = "CancelTest", segments = segments, samples = sampleTrip,
                        discoveries = discoveries, aspectRatio = "9:16", durationSeconds = 15, style = "3D",
                        fps = 5,
                        onFrameRendered = { idx, _ -> if (idx == 3) AutopilotMediaExporter.cancel() }
                    )
                }
                assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") || it.name.endsWith(".tmp.mp4") })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun extractFrame(mp4: File, timestampSec: String, outPng: File) {
        val p = ProcessBuilder(
            "ffmpeg", "-y", "-v", "error", "-ss", timestampSec, "-i", mp4.absolutePath, "-frames:v", "1", outPng.absolutePath
        ).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(0, p.waitFor(), "Frame extraction failed at $timestampSec: $out")
        assertTrue(outPng.exists() && outPng.length() > 100L)
    }
}

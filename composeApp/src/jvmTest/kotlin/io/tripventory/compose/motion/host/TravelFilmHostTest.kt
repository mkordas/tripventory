package io.tripventory.compose.motion.host

import io.tripventory.compose.motion.QualArgs
import io.tripventory.compose.motion.parseProbe
import io.tripventory.compose.motion.psnr
import io.tripventory.compose.motion.rgbaToRgb
import io.tripventory.compose.wrapped.film.TravelFilmFixture
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmTimeline
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TravelFilmHostTest {
    private val out = Files.createTempDirectory("travel-film-host").toFile()
    private val film = TravelFilmData(2026, listOf(TravelFilmFixture.flight(TravelFilmFixture.KRK, TravelFilmFixture.FRA)))
    private val text = TravelFilmFile.encode("pl", film, TravelFilmOutput(fps = 30))

    @AfterTest fun clean() { out.deleteRecursively() }

    /** The real profile at a tenth of the size, so that whole films stay quick to draw. */
    private fun host(encoder: MotionLocalEncoder) = TravelFilmHost(encoder) { it.output.profile.copy(width = 108, height = 192) }

    private class Recorder(private val failAt: Int = -1) : MotionLocalEncoder {
        override val synthetic = true
        val seen = mutableListOf<Int>()
        override fun encode(width: Int, height: Int, fps: Int, frameCount: Int, frames: (Int, ByteArray) -> Unit, out: OutputStream) {
            val pixels = ByteArray(width * height * 4)
            for (n in 0 until frameCount) {
                if (n == failAt) throw IOException("disk full")
                frames(n, pixels)
                seen += n
            }
            out.write("$width x $height @ $fps".encodeToByteArray())
        }
    }

    @Test fun nothingStartsWithoutAGoAheadOrAValidFile() {
        val encoder = Recorder()
        assertEquals(MotionHostRefusal.NOT_AUTHORIZED, assertIs<MotionHostResult.Refused>(host(encoder).export(text, out, false)).reason)
        assertEquals(MotionHostRefusal.INVALID_SCRIPT, assertIs<MotionHostResult.Refused>(host(encoder).export("{}", out, true)).reason)
        assertTrue(encoder.seen.isEmpty() && out.list().isNullOrEmpty())
    }

    @Test fun everyFrameIsDrawnOnceInOrderAndFilesAreNeverOverwritten() {
        val encoder = Recorder()
        val progress = mutableListOf<Int>()
        val saved = assertIs<MotionHostResult.Saved>(host(encoder).export(text, out, true) { done, total -> assertEquals(179, total); progress += done })
        assertEquals((0 until saved.frames).toList(), encoder.seen)
        assertEquals((1..saved.frames).toList(), progress)
        assertEquals("tripventory-travel-film-2026-1080p30.mp4", saved.file.name)
        val again = assertIs<MotionHostResult.Saved>(host(Recorder()).export(text, out, true))
        assertEquals("tripventory-travel-film-2026-1080p30-2.mp4", again.file.name)
        assertEquals(saved.manifestHash, again.manifestHash)
        assertEquals(2, out.list()!!.size)
    }

    @Test fun aHighlightIsNamedAfterItsStory() {
        val highlight = TravelFilmFixture.highlights.getValue(TravelFilmHighlightKind.LONGEST_FLIGHT)
        val saved = assertIs<MotionHostResult.Saved>(host(Recorder()).export(TravelFilmFile.encode("en", highlight, TravelFilmOutput(fps = 30)), out, true))
        assertEquals("tripventory-longest-flight-jfk-hkg-2026-1080p30.mp4", saved.file.name)
        assertEquals(TravelFilmTimeline(highlight).frames(30), saved.frames)
    }

    @Test fun simultaneousExportsPreserveBothOutputs() {
        val workers = java.util.concurrent.Executors.newFixedThreadPool(2)
        val ready = java.util.concurrent.CyclicBarrier(2)
        try {
            val exports = List(2) {
                workers.submit<File> {
                    val renderer = host(Recorder())
                    val result = renderer.export(text, out, true) { done, total ->
                        if (done == total) ready.await(30, java.util.concurrent.TimeUnit.SECONDS)
                    }
                    assertIs<MotionHostResult.Saved>(result).file
                }
            }
            val files = exports.map { it.get(60, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(2, files.distinct().size)
            assertTrue(files.all { it.isFile && it.length() > 0 })
            assertEquals(2, out.list()!!.size)
        } finally {
            workers.shutdownNow()
        }
    }

    @Test fun cancelledAndFailedExportsLeaveNothingBehind() {
        var frames = 0
        val cancelled = host(Recorder()).export(text, out, true, cancelled = { frames >= 20 }) { done, _ -> frames = done }
        assertEquals(MotionHostRefusal.CANCELLED, assertIs<MotionHostResult.Refused>(cancelled).reason)
        assertEquals(20, frames)
        val failed = assertIs<MotionHostResult.Refused>(host(Recorder(failAt = 5)).export(text, out, true))
        assertEquals(MotionHostRefusal.ENCODE_FAILED to "disk full", failed.reason to failed.detail)
        assertTrue(out.list().isNullOrEmpty())
    }

    @Test fun theEncoderGetsNoNetworkAndNoAudio() {
        val args = FfmpegMotionEncoder(File("/opt/ffmpeg")).arguments(1080, 1920, 60, 100, "film.mp4")
        assertEquals("pipe,file", args[args.indexOf("-protocol_whitelist") + 1])
        assertEquals("100", args[args.indexOf("-frames:v") + 1])
        assertTrue("-an" in args && "libx264" in args)
        val missing = host(FfmpegMotionEncoder(File(out, "no-such-program"))).export(text, out, true)
        assertEquals(MotionHostRefusal.ENCODE_FAILED, assertIs<MotionHostResult.Refused>(missing).reason)
        assertTrue(out.list().isNullOrEmpty())
    }

    /** Runs only where FFmpeg is installed; it is never a dependency of the build. */
    @Test fun aRealMp4ShowsTheFramesOfThePreview() {
        val path = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        fun program(name: String) = path.map { File(it, name) }.firstOrNull { it.canExecute() }
        val ffmpeg = program("ffmpeg")
        val ffprobe = program("ffprobe")
        assumeTrue(ffmpeg != null && ffprobe != null, "FFmpeg is not installed")
        val saved = assertIs<MotionHostResult.Saved>(host(FfmpegMotionEncoder(ffmpeg!!)).export(text, out, true))
        fun run(program: File, args: List<String>): ByteArray {
            val process = ProcessBuilder(listOf(program.path) + args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            return process.inputStream.readBytes().also { assertEquals(0, process.waitFor()) }
        }
        val probe = parseProbe(run(ffprobe!!, QualArgs.probe(saved.file.path).drop(1)).decodeToString())
        assertEquals(1, probe.streams, "The film is silent.")
        for ((key, value) in mapOf("codec_name" to "h264", "width" to "108", "height" to "192", "pix_fmt" to "yuv420p", "r_frame_rate" to "30/1", "nb_read_frames" to "179")) {
            assertEquals(value, probe.fields[key], "$key in ${probe.fields}")
        }
        TravelFilmFrameSource(checkNotNull(TravelFilmFile.decode(text)), 108, 192).use { source ->
            val drawn = ByteArray(108 * 192 * 4)
            for (n in listOf(20, 60, 130, 178)) {
                source.frame(n, drawn)
                val decoded = run(ffmpeg, QualArgs.decodeFrame(saved.file.path, n).drop(1))
                val quality = psnr(rgbaToRgb(drawn), decoded)
                assertTrue(quality > 27, "Frame $n: $quality dB")
            }
        }
        assertFalse(saved.file.length() == 0L)
    }
}

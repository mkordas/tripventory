package io.tripventory.compose.motion

import io.tripventory.shared.domain.motion.MotionOutputProfile
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TV-540. Pure checks always run. The live benchmark is opt-in:
 *  - `TRIPVENTORY_MOTION_4K_IMAGE=<image>`: isolated Docker encoder (the candidate under qualification);
 *  - `TRIPVENTORY_MOTION_4K_HOST=1`: host ffmpeg, measurement only (not isolation evidence);
 *  - `TRIPVENTORY_MOTION_4K_SECONDS` (default 30, max 60) sets the clip length.
 */
class MotionDesktopQualificationTest {
    private val valid = """
        index=0
        codec_name=h264
        codec_type=video
        width=2160
        height=3840
        pix_fmt=yuv420p
        r_frame_rate=60/1
        color_range=tv
        color_space=bt709
        color_transfer=iec61966-2-1
        color_primaries=bt709
        nb_read_frames=1800
        format_name=mov,mp4,m4a,3gp,3g2,mj2
        duration=30.000000
    """.trimIndent()

    @Test
    fun profilesMatchTheTv539NativeOutputContract() {
        assertEquals(MotionOutputProfile.NATIVE_STORY_9_16.width to MotionOutputProfile.NATIVE_STORY_9_16.height, QUAL_STORY.width to QUAL_STORY.height)
        assertEquals(MotionOutputProfile.NATIVE_PORTRAIT_4_5.width to MotionOutputProfile.NATIVE_PORTRAIT_4_5.height, QUAL_PORTRAIT.width to QUAL_PORTRAIT.height)
        assertEquals(MotionOutputProfile.NATIVE_FPS, QUAL_STORY.fps)
        assertEquals(MotionOutputProfile.NATIVE_MAX_FRAMES, QUAL_STORY.frames(60))
        assertTrue(QUAL_STORY.frameBytes > 33_000_000, "a 4K RGBA frame cannot be buffered x3600")
    }

    @Test
    fun probeAcceptsExactNativeClipAndRejectsEveryDeviation() {
        assertEquals(emptyList(), probeViolations(parseProbe(valid), QUAL_STORY, 1800))
        fun bad(from: String, to: String) = probeViolations(parseProbe(valid.replace(from, to)), QUAL_STORY, 1800)
        assertTrue(bad("60/1", "30/1").isNotEmpty())
        assertTrue(bad("nb_read_frames=1800", "nb_read_frames=1799").isNotEmpty())
        assertTrue(bad("width=2160", "width=2158").isNotEmpty())
        assertTrue(bad("yuv420p", "yuv444p").isNotEmpty())
        assertTrue(bad("duration=30.000000", "duration=29.5").isNotEmpty())
        assertTrue(bad("duration=30.000000", "duration=NaN").isNotEmpty())
        assertTrue(probeViolations(parseProbe("$valid\nindex=1\ncodec_type=audio"), QUAL_STORY, 1800).any { "audio" in it })
    }

    @Test
    fun encoderArgvIsFixedSilentAndNeverOpensNetworkProtocols() {
        val argv = QualArgs.encode(QUAL_STORY, 1800, "/tmp/clip.mp4")
        assertTrue("-an" in argv)
        assertEquals("pipe,file", argv[argv.indexOf("-protocol_whitelist") + 1])
        assertEquals("2160x3840", argv[argv.indexOf("-video_size") + 1])
        assertEquals("60", argv[argv.indexOf("-framerate") + 1])
        assertTrue(argv.none { "://" in it }, "no URL schemes")
        val docker = QualArgs.dockerPrefix(QualRunner.Docker("img"))
        listOf("--network=none", "--read-only", "--cap-drop=ALL", "--security-opt=no-new-privileges").forEach { assertTrue(it in docker, it) }
    }

    @Test
    fun psnrIsHighForSmallNoiseAndLowForCorruption() {
        val a = ByteArray(3000) { (it % 251).toByte() }
        assertEquals(99.0, psnr(a, a.copyOf()))
        val noisy = a.copyOf().also { it[10] = (it[10] + 3).toByte() }
        assertTrue(psnr(a, noisy) > 60)
        assertTrue(psnr(a, ByteArray(3000)) < 20)
    }

    @Test
    fun nativeQualificationLiveBenchmark() {
        val runner = System.getenv("TRIPVENTORY_MOTION_4K_IMAGE")?.let { QualRunner.Docker(it) }
            ?: QualRunner.Host.takeIf { System.getenv("TRIPVENTORY_MOTION_4K_HOST") == "1" }
            ?: return
        val seconds = (System.getenv("TRIPVENTORY_MOTION_4K_SECONDS")?.toIntOrNull() ?: 30).coerceIn(1, 60)
        val scratch = newQualScratch()
        val report = StringBuilder("# TV-540 run\n- runner: ${runner.label}\n- JVM ${System.getProperty("java.version")} on ${System.getProperty("os.name")} ${System.getProperty("os.arch")}, ${Runtime.getRuntime().availableProcessors()} cpus\n")
        try {
            val h = QualHarness(runner, scratch)
            report.append("- encoder build: ${h.run(listOf("ffmpeg", "-version"), isolated = true).lineSequence().first()}\n- probe/decode analysis uses host ffmpeg/ffprobe: ${h.run(listOf("ffmpeg", "-version")).lineSequence().first()}\n")
            listOf(QUAL_STORY, QUAL_PORTRAIT).forEach { p ->
                val frames = p.frames(seconds)
                val video = File(scratch, "${p.width}x${p.height}.mp4")
                val run = h.encode(p, frames, video)
                assertEquals(0, run.exitCode, "encoder exit")
                val violations = probeViolations(parseProbe(h.run(QualArgs.probe(video.path))), p, frames)
                assertEquals(emptyList(), violations)
                val mismatches = listOf(0, frames / 2, frames - 1).mapNotNull { n ->
                    val decoded = h.decodeFrame(video, n)
                    assertEquals(p.width * p.height * 3, decoded.size)
                    val source = MotionFrameRaster(MotionFixture(p.width, p.height)).use { rgbaToRgb(it.frame(n, frames)) }
                    val db = psnr(source, decoded)
                    report.append("  - ${p.name} frame $n PSNR %.1f dB\n".format(db))
                    if (db < 30) "frame $n PSNR $db" else null
                }
                assertEquals(emptyList(), mismatches)
                val first = h.decodeFrame(video, 0)
                motionFixtureSwatches.forEachIndexed { index, expected ->
                    val rgb = first
                    val x = ((.26 + index * .12) * p.width).toInt()
                    val offset = ((.80 * p.height).toInt() * p.width + x) * 3
                    listOf(16, 8, 0).forEachIndexed { c, shift ->
                        assertTrue(abs((rgb[offset + c].toInt() and 0xFF) - ((expected shr shift) and 0xFF)) <= 8, "swatch $index")
                    }
                }
                val budgetKiB = 4L * 1024 * 1024
                if (run.encoderPeakKiB >= 0) assertTrue(run.jvmPeakKiB + run.encoderPeakKiB < budgetKiB, "bounded memory: ${run.jvmPeakKiB + run.encoderPeakKiB} KiB")
                report.append("- ${p.name} ${p.width}x${p.height}@60 ${seconds}s: ${frames} frames, wall ${run.renderEncodeWall}, JVM RSS peak ${run.jvmPeakKiB / 1024} MiB, " +
                    "encoder peak ${if (run.encoderPeakKiB < 0) "n/a (container-limited)" else "${run.encoderPeakKiB / 1024} MiB"}, MP4 ${run.fileBytes} bytes (${run.fileBytes / 1024 / 1024} MiB scratch), thermal: ${thermalSummary()}\n")
            }
            // Cancellation: abort mid-stream; encoder must exit promptly and leave no partial artifact accepted.
            val cancelled = File(scratch, "cancel.mp4")
            val c = h.encode(QUAL_STORY, QUAL_STORY.frames(seconds), cancelled, cancelAfter = 30)
            assertTrue(c.renderEncodeWall.inWholeSeconds < 60, "cancellation prompt")
            val partial = !cancelled.exists() || runCatching {
                probeViolations(parseProbe(h.run(QualArgs.probe(cancelled.path))), QUAL_STORY, QUAL_STORY.frames(seconds))
            }.map { it.isNotEmpty() }.getOrDefault(true)
            assertTrue(partial, "cancelled output must be absent or rejected by the probe")
            report.append("- cancellation after 30 frames: exit ${c.exitCode}, ${c.renderEncodeWall} total\n")
        } finally {
            println(report)
            File(System.getProperty("java.io.tmpdir"), "tv540-report.md").writeText(report.toString())
            scratch.deleteRecursively()
        }
        assertTrue(!scratch.exists(), "scratch removed")
    }
}

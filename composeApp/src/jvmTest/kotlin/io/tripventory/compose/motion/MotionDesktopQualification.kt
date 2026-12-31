package io.tripventory.compose.motion

import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.math.log10
import kotlin.time.Duration
import kotlin.time.TimeSource

/** PSNR in dB between two equally sized RGB buffers (>= 99 for identical). */
internal fun psnr(a: ByteArray, b: ByteArray): Double {
    require(a.size == b.size)
    var sum = 0.0
    for (i in a.indices) { val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF); sum += d * d }
    val mse = sum / a.size
    return if (mse == 0.0) 99.0 else 10 * log10(255.0 * 255.0 / mse)
}

internal fun rgbaToRgb(rgba: ByteArray): ByteArray {
    val rgb = ByteArray(rgba.size / 4 * 3)
    var j = 0
    for (i in rgba.indices step 4) { rgb[j++] = rgba[i]; rgb[j++] = rgba[i + 1]; rgb[j++] = rgba[i + 2] }
    return rgb
}

/** Polls one /proc status field (VmHWM for children, VmRSS for this JVM); peak KiB observed, 0 when unobservable. */
internal class PeakRss(private val pid: Long, private val key: String = "VmHWM:") {
    @Volatile var peakKiB = 0L
        private set
    private val thread = Thread {
        val status = File("/proc/$pid/status")
        while (!Thread.currentThread().isInterrupted) {
            runCatching {
                status.useLines { l -> l.firstOrNull { it.startsWith(key) } }
                    ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()?.let { if (it > peakKiB) peakKiB = it }
            }
            try { Thread.sleep(100) } catch (_: InterruptedException) { break }
        }
    }.apply { isDaemon = true; start() }

    fun stop(): Long { thread.interrupt(); thread.join(500); return peakKiB }
}

internal fun thermalSummary(): String {
    val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty()
    val temps = zones.mapNotNull { runCatching { File(it, "temp").readText().trim().toLong() / 1000 }.getOrNull() }
    return if (temps.isEmpty()) "unobservable on this host" else "max zone ${temps.max()} C at report time"
}

internal data class EncodeRun(
    val frames: Int, val renderEncodeWall: Duration, val jvmPeakKiB: Long, /** -1 = unavailable on interrupted runs */ val encoderPeakKiB: Long,
    val fileBytes: Long, val exitCode: Int
)

internal class QualHarness(val runner: QualRunner, val scratch: File) {
    private fun launch(args: List<String>, redirectOut: File? = null, redirectErr: File? = null, isolated: Boolean = true): Process {
        val argv = when {
            !isolated -> args
            runner is QualRunner.Docker -> QualArgs.dockerPrefix(runner) + listOf("-c", "exec \"\$@\"", "sh") + args
            else -> args
        }
        val b = ProcessBuilder(argv)
        redirectOut?.let { b.redirectOutput(it) }
        b.redirectError(redirectErr ?: File(scratch, "err.log"))
        return b.start()
    }

    /** Streams frames one at a time (bounded: one reusable raster buffer). Docker mode returns the MP4 on stdout. */
    fun encode(p: QualProfile, frames: Int, out: File, cancelAfter: Int? = null): EncodeRun {
        val fixture = MotionFixture(p.width, p.height)
        val start = TimeSource.Monotonic.markNow()
        val target = if (runner is QualRunner.Docker) "/tmp/clip.mp4" else out.path
        val inner = QualArgs.encode(p, frames, target)
        val args = if (runner is QualRunner.Docker) listOf("/bin/sh", "-c", "/usr/bin/time -f TV540_RSS=%M ${inner.joinToString(" ") { sh(it) }} && cat /tmp/clip.mp4") else inner
        val process = launch(if (runner is QualRunner.Docker) args else inner, if (runner is QualRunner.Docker) out else null)
        // Docker: process.pid() is the docker client, so the container is bounded by --memory and an OOM kill shows as a non-zero exit.
        val rss = PeakRss(process.pid()).takeIf { runner == QualRunner.Host }
        val jvmRss = PeakRss(ProcessHandle.current().pid(), "VmRSS:")
        val watchdog = Thread {
            try { Thread.sleep(1_800_000); process.destroyForcibly() } catch (_: InterruptedException) { }
        }.apply { isDaemon = true; start() }
        var cancelled = false
        try {
            MotionFrameRaster(fixture).use { raster ->
                val sink: OutputStream = process.outputStream.buffered(1 shl 16)
                try {
                    for (i in 0 until frames) {
                        if (cancelAfter != null && i == cancelAfter) { cancelled = true; process.destroy(); break }
                        sink.write(raster.frame(i, frames))
                    }
                    if (!cancelled) sink.close()
                } catch (e: java.io.IOException) {
                    if (!cancelled) throw java.io.IOException("encoder died: ${File(scratch, "err.log").readText()}", e)
                }
            }
            val done = process.waitFor(if (cancelled) 10 else 1800, TimeUnit.SECONDS)
            check(done) { "encoder did not exit" }
        } finally {
            watchdog.interrupt()
            process.destroyForcibly()
        }
        val encoderPeak = rss?.stop() ?: if (cancelled || process.exitValue() != 0) -1L else {
            // The client PID is outside the container. Measure the actual FFmpeg child in KiB.
            File(scratch, "err.log").readLines().single { it.startsWith("TV540_RSS=") }
                .substringAfter('=').toLong().also { check(it > 0) }
        }
        return EncodeRun(frames, start.elapsedNow(), jvmRss.stop(), encoderPeak, out.length(), process.exitValue())
    }

    /** Analysis of our own inert output (probe/decode) runs on the host; only the encoder is the isolation subject. */
    fun run(args: List<String>, isolated: Boolean = false): String {
        val outFile = File.createTempFile("qual", ".out", scratch)
        val p = launch(args, outFile, isolated = isolated)
        check(p.waitFor(300, TimeUnit.SECONDS)) { "tool timeout" }
        check(p.exitValue() == 0) { File(scratch, "err.log").readText() }
        return outFile.readText()
    }

    fun decodeFrame(video: File, n: Int): ByteArray {
        val outFile = File.createTempFile("frame", ".rgb", scratch)
        val p = launch(QualArgs.decodeFrame(video.path, n), outFile, isolated = false)
        check(p.waitFor(300, TimeUnit.SECONDS)) { "decode timeout" }
        check(p.exitValue() == 0) { File(scratch, "err.log").readText() }
        return outFile.readBytes().also { outFile.delete() }
    }

    private fun sh(s: String) = "'" + s.replace("'", "'\\''") + "'"
}

internal fun newQualScratch(): File = Files.createTempDirectory("tripventory-qual-").toFile()

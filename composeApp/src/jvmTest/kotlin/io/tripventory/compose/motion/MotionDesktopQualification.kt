package io.tripventory.compose.motion

import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.log10
import kotlin.time.Duration
import kotlin.time.TimeSource

/** TV-540: desktop FFmpeg/libx264 native 4K/60 qualification harness (test-only, synthetic frames, no upload). */
internal data class QualProfile(val name: String, val width: Int, val height: Int, val fps: Int = 60) {
    fun frames(seconds: Int) = seconds * fps
    val frameBytes get() = width.toLong() * height * 4
}

internal val QUAL_STORY = QualProfile("9:16", 2160, 3840)
internal val QUAL_PORTRAIT = QualProfile("4:5", 2160, 2700)

/** Where the encoder runs. Docker is the isolated candidate; Host is for measuring on machines without a daemon. */
internal sealed interface QualRunner {
    data class Docker(val image: String, val memoryMiB: Int = 3072, val scratchMiB: Int = 1024) : QualRunner
    data object Host : QualRunner

    val label: String get() = when (this) { is Docker -> "docker:$image (isolated)"; Host -> "host ffmpeg (NOT isolated)" }
}

internal object QualArgs {
    /** Fixed argv; no network protocols, no audio, no user-controlled values besides integer geometry. */
    fun encode(p: QualProfile, frames: Int, out: String, threads: Int = 4): List<String> = listOf(
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin", "-protocol_whitelist", "pipe,file",
        "-f", "rawvideo", "-pixel_format", "rgba", "-video_size", "${p.width}x${p.height}", "-framerate", "${p.fps}", "-i", "pipe:0",
        "-frames:v", "$frames", "-map_metadata", "-1", "-an", "-filter_threads", "1",
        "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p",
        "-c:v", "libx264", "-threads", "$threads", "-preset", "veryfast", "-crf", "20", "-movflags", "+faststart+write_colr",
        "-x264-params", "colorprim=bt709:transfer=iec61966-2-1:colormatrix=bt709",
        "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "iec61966-2-1", "-color_range", "tv", "-y", out
    )

    fun probe(file: String): List<String> = listOf(
        "ffprobe", "-v", "error", "-count_frames", "-protocol_whitelist", "file", "-show_entries",
        "stream=index,codec_type,codec_name,width,height,pix_fmt,r_frame_rate,nb_read_frames,color_space,color_range,color_transfer,color_primaries:" +
            "format=duration,format_name", "-of", "default=noprint_wrappers=1", "-i", file
    )

    fun decodeFrame(file: String, n: Int): List<String> = listOf(
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin", "-protocol_whitelist", "file", "-i", file,
        "-vf", "select=eq(n\\,$n),scale=in_color_matrix=bt709:in_range=tv:out_range=pc,format=rgb24",
        "-fps_mode", "passthrough", "-frames:v", "1", "-f", "rawvideo", "pipe:1"
    )

    fun dockerPrefix(r: QualRunner.Docker): List<String> = listOf(
        "docker", "run", "--rm", "--pull=never", "-i", "--network=none", "--read-only", "--cap-drop=ALL",
        "--security-opt=no-new-privileges", "--user=65532:65532", "--memory=${r.memoryMiB}m", "--memory-swap=${r.memoryMiB}m",
        "--cpus=4", "--pids-limit=64", "--tmpfs=/tmp:rw,noexec,nosuid,nodev,size=${r.scratchMiB}m", "--entrypoint=/bin/sh", "--", r.image
    )
}

internal data class ProbeResult(val fields: Map<String, String>, val streams: Int)

internal fun parseProbe(text: String): ProbeResult {
    val fields = mutableMapOf<String, String>()
    var streams = 0
    text.lineSequence().filter { '=' in it }.forEach { line ->
        val key = line.substringBefore('=')
        if (key == "index") streams++
        fields[key] = line.substringAfter('=')
    }
    return ProbeResult(fields, streams)
}

/** Returns a list of violations of the exact 4K/60 silent H.264 contract; empty means conformant. */
internal fun probeViolations(r: ProbeResult, p: QualProfile, frames: Int): List<String> {
    val f = r.fields
    val out = mutableListOf<String>()
    fun expect(key: String, want: String) { if (f[key] != want) out += "$key: expected $want, got ${f[key]}" }
    if (r.streams != 1) out += "streams: expected exactly 1 (no audio), got ${r.streams}"
    expect("codec_type", "video"); expect("codec_name", "h264"); expect("width", "${p.width}"); expect("height", "${p.height}")
    expect("pix_fmt", "yuv420p"); expect("r_frame_rate", "${p.fps}/1"); expect("nb_read_frames", "$frames")
    expect("color_transfer", "iec61966-2-1"); expect("color_space", "bt709"); expect("color_range", "tv"); expect("color_primaries", "bt709")
    val duration = f["duration"]?.toDoubleOrNull()
    val want = frames.toDouble() / p.fps
    if (duration == null || abs(duration - want) > .001) out += "duration: expected $want, got $duration"
    if (f["format_name"]?.split(',')?.contains("mp4") != true) out += "format_name: expected mp4, got ${f["format_name"]}"
    return out
}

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
    val frames: Int, val renderEncodeWall: Duration, val jvmPeakKiB: Long, /** -1 = unobservable (containerised) */ val encoderPeakKiB: Long,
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
        val args = if (runner is QualRunner.Docker) listOf("/bin/sh", "-c", "${inner.joinToString(" ") { sh(it) }} && cat /tmp/clip.mp4") else inner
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
        return EncodeRun(frames, start.elapsedNow(), jvmRss.stop(), rss?.stop() ?: -1L, out.length(), process.exitValue())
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

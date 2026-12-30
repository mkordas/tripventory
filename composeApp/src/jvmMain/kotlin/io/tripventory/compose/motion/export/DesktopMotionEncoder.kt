package io.tripventory.compose.motion.export

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.*
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.coroutines.*
import org.jetbrains.skia.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

private val dockerPath = listOf("/usr/bin/docker", "/usr/local/bin/docker").firstOrNull { File(it).canExecute() } ?: "/usr/bin/docker"

/** Only an independently cleared image ID may be pinned here. No tag resolution or pulls at runtime. */
internal fun desktopMotionEncoder(): MotionLocalEncoderPort {
    val releasedImage: String? = null // TV-540 qualification and TV-547 distribution clearance
    return if (releasedImage != null && System.getProperty("os.name") == "Linux" &&
        System.getProperty("os.arch") == "amd64" && File(dockerPath).canExecute()
    ) DesktopMotionEncoder(releasedImage, File(System.getProperty("java.io.tmpdir")))
    else UnsupportedLocalMotionEncoder(MotionExportPlatformTarget.DESKTOP, MotionExportUnavailableReason.CLEARANCE_PENDING)
}

internal class DesktopMotionEncoder(private val image: String, scratch: File) : NativeMotionEncoder(
    MotionLocalEncoderCapability(MotionExportPlatformTarget.DESKTOP, true, true, true, MotionOutputProfile.allNative),
    scratch,
) {
    init { require(Regex("sha256:[0-9a-f]{64}").matches(image)) }

    override fun measurer() = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr)

    override suspend fun encodeFile(
        profile: MotionOutputProfile, count: Int, target: File, render: suspend (Int) -> ImageBitmap,
    ) = coroutineScope {
        val p = QualProfile(profile.id, profile.width, profile.height, profile.fps)
        val path = "/tmp/out.mp4"
        val name = "tripventory-" + UUID.randomUUID()
        val prefix = QualArgs.dockerPrefix(QualRunner.Docker(image, scratchMiB = 480))
        // Only constant arguments and validated numeric geometry enter the container shell.
        fun command(argv: List<String>) = argv.joinToString(" ") { "'$it'" }
        val script = """
            set -eu
            sha256sum -c --status <<'CHECK'
            51ed6e2755d9e0a99607670e0783784be02bde417c933e7fc41ec5693b450983  /usr/bin/ffmpeg
            026397cbb06826b42acfaf121526b77b4b08645ef4dd394a43ac0d0b8233f5b1  /usr/bin/ffprobe
            2965dc6471b4f72884fa17fc9c9ff8f43b604a0c6d7a2364ff40040e7181d9f6  /usr/lib/x86_64-linux-gnu/libx264.so.164
            CHECK
            ${command(QualArgs.encode(p, count, path))}
            ${command(QualArgs.probe(path))} >&2
            sha256sum $path >&2
            cat $path
        """.trimIndent()
        val args = listOf(dockerPath, "--host=unix:///var/run/docker.sock", "run", "--name", name) + prefix.drop(2) + listOf("-c", script)
        val process = ProcessBuilder(args).redirectOutput(target).start()
        // A pipe write can block in the kernel. A separate worker terminates it on cancellation or timeout.
        val watchdog = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { delay(30 * 60_000L) } finally { if (process.isAlive) process.destroyForcibly() }
        }
        try {
            val info = ImageInfo(p.width, p.height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB)
            process.outputStream.use { pipe ->
                repeat(count) { n ->
                    val pixels = render(n).asSkiaBitmap()
                    pipe.write(checkNotNull(pixels.readPixels(info)))
                }
            }
            check(process.waitFor(120, TimeUnit.SECONDS) && process.exitValue() == 0)
            val report = process.errorStream.bufferedReader().use { it.readText() }
            check(probeViolations(parseProbe(report), p, count).isEmpty())
            val digest = MessageDigest.getInstance("SHA-256")
            target.inputStream().use { stream ->
                val buffer = ByteArray(65536)
                while (true) {
                    ensureActive()
                    val length = stream.read(buffer)
                    if (length < 0) break
                    digest.update(buffer, 0, length)
                }
            }
            val checksum = java.util.HexFormat.of().formatHex(digest.digest())
            check(report.lineSequence().any { it == "$checksum  $path" })
        } finally {
            watchdog.cancel()
            if (process.isAlive) process.destroyForcibly()
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) {
                val cleanup = ProcessBuilder(dockerPath, "--host=unix:///var/run/docker.sock", "rm", "-f", name).start()
                if (!cleanup.waitFor(10, TimeUnit.SECONDS)) cleanup.destroyForcibly()
            }
        }
    }
}

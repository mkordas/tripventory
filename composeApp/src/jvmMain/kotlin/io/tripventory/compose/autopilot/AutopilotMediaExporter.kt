package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

actual object AutopilotMediaExporter {
    private val cancelled = AtomicBoolean(false)
    private val activeProcess = AtomicReference<Process?>(null)

    actual suspend fun export(
        title: String,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        discoveries: List<ConfirmedDiscoveryFact>,
        aspectRatio: String,
        durationSeconds: Int,
        style: String,
        privacyZones: List<io.tripventory.shared.autopilot.LocalPrivacyZone>
    ): String {
        val dir = Files.createTempDirectory("tripventory-autopilot-export").toFile()
        val artifact = exportToDirectory(
            outputDir = dir,
            title = title,
            segments = segments,
            samples = samples,
            discoveries = discoveries,
            aspectRatio = aspectRatio,
            durationSeconds = durationSeconds,
            style = style,
            privacyZones = privacyZones
        )
        return "Exported ${artifact.format} (${artifact.width}x${artifact.height}, ${artifact.bytesWritten / 1024L} KB) -> ${artifact.pathOrLabel}"
    }

    actual fun cancel() {
        cancelled.set(true)
        activeProcess.getAndSet(null)?.destroyForcibly()
    }

    /**
     * Real JVM export supporting both PNG poster and H.264 MP4 video encoding via `ffmpeg`.
     * Enforces disk space check, strips all metadata (`-map_metadata -1 -an`), and cleans up
     * partial temp files on cancellation or error.
     */
    suspend fun exportToDirectory(
        outputDir: File,
        title: String,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        discoveries: List<ConfirmedDiscoveryFact>,
        aspectRatio: String,
        durationSeconds: Int,
        style: String,
        fps: Int = 10,
        minFreeBytes: Long = 8L * 1024L * 1024L,
        simulatedFreeBytes: Long? = null,
        privacyZones: List<io.tripventory.shared.autopilot.LocalPrivacyZone> = emptyList(),
        onFrameRendered: ((Int, Int) -> Unit)? = null
    ): AutopilotExportArtifact = withContext(Dispatchers.IO) {
        cancelled.set(false)
        require(durationSeconds in setOf(0, 15, 30, 60)) { "Supported durations are 0 (poster), 15, 30, or 60 seconds" }
        outputDir.mkdirs()
        val freeBytes = simulatedFreeBytes ?: outputDir.usableSpace
        if (freeBytes < minFreeBytes) {
            error("Insufficient storage for media export (available=$freeBytes, required=$minFreeBytes)")
        }

        // Compute the single safe public projection from ALL unfiltered segments BEFORE rendering.
        val projection = io.tripventory.shared.autopilot.AutopilotPublicProjection.build(
            title = title,
            segments = segments,
            samples = samples,
            discoveries = discoveries,
            privacyZones = privacyZones
        )
        val (width, height) = AutopilotFrameRenderer.dimensionsFor(aspectRatio)
        val safeName = projection.title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "trip" }.take(32)
        val ratioSlug = aspectRatio.replace(':', 'x')

        // Always produce the clean zero-metadata PNG poster first.
        val posterFile = File(outputDir, "$safeName-$ratioSlug-poster.png")
        val posterTemp = File(outputDir, ".${posterFile.name}.tmp")
        try {
            val posterPixels = AutopilotFrameRenderer.renderProjection(
                width = width,
                height = height,
                progress = 1f,
                projection = projection,
                style = style
            )
            val pngBytes = AutopilotPngEncoder.encodeArgb(width, height, posterPixels)
            posterTemp.writeBytes(pngBytes)
            checkCancelled(posterTemp)
            java.nio.file.Files.move(posterTemp.toPath(), posterFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)

            if (durationSeconds > 0 && !hasFfmpeg()) error("ffmpeg is required for MP4 encoding on JVM")
            if (durationSeconds == 0) {
                return@withContext AutopilotExportArtifact(
                    format = "PNG",
                    pathOrLabel = posterFile.absolutePath,
                    bytesWritten = posterFile.length(),
                    width = width,
                    height = height,
                    durationSeconds = 0,
                    frameCount = 1,
                    metadataStripped = true
                )
            }

            // Encode real H.264 MP4 via ffmpeg rawvideo stdin pipe (zero external deps, zero GPS metadata).
            val mp4File = File(outputDir, "$safeName-$ratioSlug-${durationSeconds}s.mp4")
            val mp4Temp = File(outputDir, ".${mp4File.name}.tmp.mp4")
            val totalFrames = (durationSeconds * fps).coerceAtLeast(2)
            val pb = ProcessBuilder(
                "ffmpeg", "-y",
                "-protocol_whitelist", "pipe,file",
                "-f", "rawvideo",
                "-pix_fmt", "rgb24",
                "-s", "${width}x${height}",
                "-r", "$fps",
                "-i", "pipe:0",
                "-an",
                "-map_metadata", "-1",
                "-c:v", "libx264",
                "-preset", "ultrafast",
                "-pix_fmt", "yuv420p",
                "-movflags", "+faststart+write_colr",
                mp4Temp.absolutePath
            )
            pb.redirectErrorStream(true)
            val process = pb.start()
            activeProcess.set(process)
            try {
                // Drain ffmpeg stdout/stderr in a background reader so pipe never blocks.
                val logBuffer = StringBuilder()
                val readerThread = Thread {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { if (logBuffer.length < 4096) logBuffer.appendLine(it) }
                    }
                }.apply { isDaemon = true; start() }

                process.outputStream.buffered().use { stdin ->
                    // Render keyframe progression smoothly; sample at actual progress ratios.
                    val stepStride = if (totalFrames > 150) 3 else 1
                    var lastRgb: ByteArray? = null
                    for (frame in 0 until totalFrames) {
                        coroutineContext.ensureActive()
                        checkCancelled(mp4Temp)
                        val rgb = if (frame % stepStride == 0 || lastRgb == null) {
                            val progress = frame.toFloat() / (totalFrames - 1).toFloat()
                            val px = AutopilotFrameRenderer.renderProjection(
                                width = width,
                                height = height,
                                progress = progress,
                                projection = projection,
                                style = style
                            )
                            AutopilotPngEncoder.argbToRgb24(px).also { lastRgb = it }
                        } else {
                            lastRgb!!
                        }
                        stdin.write(rgb)
                        onFrameRendered?.invoke(frame + 1, totalFrames)
                    }
                    stdin.flush()
                }
                val exit = process.waitFor()
                readerThread.join(2_000L)
                if (cancelled.get()) {
                    mp4Temp.delete()
                    throw CancellationException("Autopilot export cancelled")
                }
                if (exit != 0 || !mp4Temp.exists() || mp4Temp.length() == 0L) {
                    mp4Temp.delete()
                    error("ffmpeg failed with exit=$exit: ${logBuffer.toString().take(400)}")
                }
                java.nio.file.Files.move(mp4Temp.toPath(), mp4File.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                return@withContext AutopilotExportArtifact(
                    format = "MP4",
                    pathOrLabel = mp4File.absolutePath,
                    bytesWritten = mp4File.length(),
                    width = width,
                    height = height,
                    durationSeconds = durationSeconds,
                    frameCount = totalFrames,
                    metadataStripped = true
                )
            } catch (t: Throwable) {
                process.destroyForcibly()
                mp4Temp.delete()
                throw t
            } finally {
                activeProcess.compareAndSet(process, null)
            }
        } catch (t: Throwable) {
            posterTemp.delete()
            throw t
        }
    }

    fun hasFfmpeg(): Boolean = runCatching {
        val p = ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start()
        p.inputStream.readBytes()
        p.waitFor() == 0
    }.getOrDefault(false)

    private fun checkCancelled(vararg tempFiles: File) {
        if (cancelled.get()) {
            tempFiles.forEach { it.delete() }
            throw CancellationException("Autopilot export cancelled")
        }
    }
}

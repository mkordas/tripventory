package io.tripventory.compose.motion.host

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Real H.264/MP4 encoder: an FFmpeg program that the person installed and named themselves. Tripventory ships no encoder. The
 * argument list is fixed, the process gets no network protocol and no audio, and frames arrive as raw RGBA through a pipe.
 */
class FfmpegMotionEncoder(private val program: File, private val threads: Int = 0) : MotionLocalEncoder {
    override val synthetic = false

    internal fun arguments(width: Int, height: Int, fps: Int, frameCount: Int, target: String): List<String> = listOf(
        program.path, "-hide_banner", "-loglevel", "error", "-nostdin", "-protocol_whitelist", "pipe,file",
        "-f", "rawvideo", "-pixel_format", "rgba", "-video_size", "${width}x$height", "-framerate", "$fps", "-i", "pipe:0",
        "-frames:v", "$frameCount", "-map_metadata", "-1", "-an",
        "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p",
        "-c:v", "libx264", "-threads", "$threads", "-profile:v", "high", "-preset", "veryfast", "-crf", "18", "-movflags", "+faststart+write_colr",
        "-x264-params", "colorprim=bt709:transfer=iec61966-2-1:colormatrix=bt709",
        "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "iec61966-2-1", "-color_range", "tv", "-f", "mp4", "-y", target,
    )

    override fun encode(width: Int, height: Int, fps: Int, frameCount: Int, frames: (Int, ByteArray) -> Unit, out: OutputStream) {
        require(width % 2 == 0 && height % 2 == 0 && frameCount > 0)
        val scratch = Files.createTempDirectory("tripventory-film-").toFile()
        val video = File(scratch, "film.mp4")
        val errors = File(scratch, "errors.log")
        try {
            val process = ProcessBuilder(arguments(width, height, fps, frameCount, video.path)).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(errors).start()
            try {
                val frame = ByteArray(width * height * 4)
                try {
                    process.outputStream.use { pipe -> for (n in 0 until frameCount) { frames(n, frame); pipe.write(frame) } }
                } catch (broken: IOException) {
                    throw IOException("encoder stopped: ${reason(errors)}", broken)
                }
                if (!process.waitFor(10, TimeUnit.MINUTES)) throw IOException("encoder did not finish")
                if (process.exitValue() != 0 || video.length() == 0L) throw IOException("encoder failed: ${reason(errors)}")
            } finally {
                process.destroyForcibly()
            }
            video.inputStream().use { it.copyTo(out) }
        } finally {
            scratch.deleteRecursively()
        }
    }

    private fun reason(log: File) = runCatching { log.readText().trim().take(400) }.getOrNull().orEmpty().ifEmpty { "no details" }
}

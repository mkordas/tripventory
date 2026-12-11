package io.tripventory.compose.motion

import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

internal fun verifyMotionMp4(image: String) {
    val scratch = Files.createTempDirectory("tripventory-motion-").toFile()
    try {
        verifyClip(image, scratch, width = 360, height = 640, frameCount = 90)
        verifyClip(image, scratch, width = 1080, height = 1920, frameCount = 900)
    } finally {
        scratch.deleteRecursively()
    }
}

private fun verifyClip(image: String, scratch: File, width: Int, height: Int, frameCount: Int) {
    val video = scratch.resolve("$frameCount.mp4")
    val log = scratch.resolve("$frameCount.log")
    val start = TimeSource.Monotonic.markNow()
    val fixture = MotionFixture(width, height)
    runMedia(image, video, log, listOf("-c", ENCODE, "encode", "${width}x$height", "$MOTION_FIXTURE_FPS", "$frameCount")) { output ->
        MotionFrameRaster(fixture).use { raster ->
            repeat(frameCount) { index -> output.write(raster.frame(index, frameCount)) }
        }
    }
    val wallTime = start.elapsedNow()
    val rendererPeak = File("/proc/self/status").useLines { lines -> lines.first { it.startsWith("VmHWM:") }.substringAfter(':').trim() }
    val encoderPeak = log.readLines().single { it.startsWith("encoder_peak_rss_kib=") }.substringAfter('=')
    println("Motion renderer: ${width}x$height, frames=$frameCount, render+encode wall=$wallTime, " +
        "test JVM peak RSS=$rendererPeak, FFmpeg peak RSS=$encoderPeak KiB, MP4=${video.length()} bytes")

    val metadata = scratch.resolve("$frameCount.ffprobe")
    runMedia(image, metadata, log, listOf(
        "-c", "exec timeout -k 5s 90s ffprobe \"\$@\"", "probe", "-v", "error", "-count_frames", "-show_entries",
        "stream=codec_name,width,height,pix_fmt,r_frame_rate,nb_read_frames,color_space,color_range,color_transfer,color_primaries:" +
            "format=duration,format_name", "-of", "default=noprint_wrappers=1", "-i", "pipe:0"
    )) { output -> video.inputStream().use { it.copyTo(output) } }
    val fields = metadata.readLines().associate { it.substringBefore('=') to it.substringAfter('=') }
    mapOf(
        "codec_name" to "h264", "width" to "$width", "height" to "$height", "pix_fmt" to "yuv420p",
        "r_frame_rate" to "$MOTION_FIXTURE_FPS/1", "nb_read_frames" to "$frameCount", "color_space" to "bt709",
        "color_range" to "tv", "color_transfer" to "iec61966-2-1", "color_primaries" to "bt709"
    ).forEach { (key, value) -> assertEquals(value, fields[key], key) }
    assertTrue("mp4" in fields.getValue("format_name").split(','))
    assertEquals(frameCount.toDouble() / MOTION_FIXTURE_FPS, fields.getValue("duration").toDouble(), .001)

    val firstFrame = scratch.resolve("$frameCount.rgb")
    runMedia(image, firstFrame, log, listOf("-c", DECODE_FIRST_FRAME, "decode")) { output ->
        video.inputStream().use { it.copyTo(output) }
    }
    val rgb = firstFrame.readBytes()
    assertEquals(width * height * 3, rgb.size)
    motionFixtureSwatches.forEachIndexed { index, expected ->
        val x = ((.26 + index * .12) * width).toInt()
        val y = (.80 * height).toInt()
        val offset = (y * width + x) * 3
        listOf(16, 8, 0).forEachIndexed { channel, shift ->
            val actual = rgb[offset + channel].toInt() and 0xFF
            val target = (expected shr shift) and 0xFF
            assertTrue(abs(actual - target) <= 8, "Swatch $index channel $channel: expected $target, got $actual")
        }
    }
}

private fun runMedia(image: String, result: File, log: File, args: List<String>, input: (OutputStream) -> Unit) {
    val process = ProcessBuilder(listOf(
        "timeout", "-k", "5s", "110s", "docker", "run", "--rm", "--pull=never", "-i", "--network=none", "--read-only", "--cap-drop=ALL",
        "--security-opt=no-new-privileges", "--user=65532:65532", "--memory=448m", "--memory-swap=448m",
        "--cpus=2", "--pids-limit=64", "--tmpfs=/tmp:rw,noexec,nosuid,nodev,size=48m", "--entrypoint=/bin/sh", "--", image
    ) + args).redirectOutput(result).redirectError(log).start()
    try {
        val write = runCatching { process.outputStream.use(input) }
        check(process.waitFor(115, TimeUnit.SECONDS)) { "Media container did not exit" }
        check(process.exitValue() == 0) { log.readText() }
        write.getOrThrow()
    } finally {
        process.destroyForcibly()
    }
}

private val ENCODE = """
    set -eu
    timeout -k 5s 90s /usr/bin/time -f 'encoder_peak_rss_kib=%M' \
        ffmpeg -hide_banner -loglevel error -nostdin -protocol_whitelist pipe,file \
        -f rawvideo -pixel_format rgba -video_size "${'$'}1" -framerate "${'$'}2" -i pipe:0 \
        -frames:v "${'$'}3" -map_metadata -1 -an -filter_threads 1 \
        -vf 'scale=out_color_matrix=bt709:out_range=tv,format=yuv420p' \
        -c:v libx264 -threads 2 -preset veryfast -crf 20 -movflags +faststart+write_colr \
        -x264-params colorprim=bt709:transfer=iec61966-2-1:colormatrix=bt709 \
        -colorspace bt709 -color_primaries bt709 -color_trc iec61966-2-1 -color_range tv /tmp/clip.mp4
    cat /tmp/clip.mp4
""".trimIndent()

private val DECODE_FIRST_FRAME = """
    exec timeout -k 5s 90s ffmpeg -hide_banner -loglevel error -nostdin -protocol_whitelist pipe \
        -threads 2 -i pipe:0 -filter_threads 1 \
        -vf 'select=not(n),scale=in_color_matrix=bt709:in_range=tv:out_range=pc,format=rgb24' \
        -fps_mode passthrough -threads 1 -f rawvideo pipe:1
""".trimIndent()

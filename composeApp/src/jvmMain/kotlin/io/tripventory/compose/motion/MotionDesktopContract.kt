package io.tripventory.compose.motion

import kotlin.math.abs

/** TV-540: desktop FFmpeg/libx264 native 4K/60 shared qualification and encoding contract. */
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
    if (duration == null || !duration.isFinite() || abs(duration - want) > .001) out += "duration: expected $want, got $duration"
    if (f["format_name"]?.split(',')?.contains("mp4") != true) out += "format_name: expected mp4, got ${f["format_name"]}"
    return out
}

package io.tripventory.shared.domain.motion

/**
 * Silent-only caption timing for the local motion export (TV-537).
 *
 * A cue is a locale text shown on a half-open frame span `[startFrame, endFrame)` of a track's [MotionCaptionTrack.fps].
 * Pure data and pure functions: no audio, no encoder, no platform time APIs. TV-522 integrates the output.
 */
data class MotionCaptionCue(
    val id: String,
    val startFrame: Int,
    val endFrame: Int,
    val locale: String,
    val text: String,
)

data class MotionCaptionTrack(val fps: Int, val totalFrames: Int, val cues: List<MotionCaptionCue>)

object MotionCaptionPolicy {
    val supportedFps: Set<Int> = setOf(30, 60)
    const val MAX_TRACK_SECONDS = 60
    const val MIN_CUE_SECONDS_NUMERATOR = 1
    const val MIN_CUE_SECONDS_DENOMINATOR = 2
    const val MAX_CUES = 200
    const val MAX_TEXT_CHARS = 160

    /** The only keys a cue may carry. Anything else is rejected, which keeps audio out by construction. */
    val allowedCueKeys: Set<String> = setOf("id", "startFrame", "endFrame", "locale", "text")

    /** Named audio concepts rejected with a specific detail; the silent-only policy also rejects every unknown key. */
    val audioKeys: Set<String> = setOf(
        "audio", "music", "sfx", "voice", "narration", "soundtrack", "beat", "beats", "beatmarkers",
        "volume", "mix", "gain", "track", "aac", "mp3", "wav",
    )

    internal val idPattern = Regex("[a-z0-9_-]{1,64}")
}

object MotionCaptionValidator {
    /** Returns every violation (capped by [MotionLimits.MAX_ERRORS]); an empty list means the track is valid. */
    fun validate(track: MotionCaptionTrack): List<MotionError> {
        val errors = ArrayList<MotionError>()
        fun err(path: String, code: MotionErrorCode, detail: String = "") {
            if (errors.size < MotionLimits.MAX_ERRORS) errors += MotionError(path, code, detail)
        }

        if (track.fps !in MotionCaptionPolicy.supportedFps) {
            err("$.fps", MotionErrorCode.UNSUPPORTED_FPS, "${track.fps}")
            return errors
        }
        val maxFrames = MotionCaptionPolicy.MAX_TRACK_SECONDS * track.fps
        if (track.totalFrames !in 1..maxFrames) {
            err("$.totalFrames", MotionErrorCode.OUT_OF_RANGE, "1..$maxFrames")
        }
        if (track.cues.size > MotionCaptionPolicy.MAX_CUES) {
            err("$.cues", MotionErrorCode.TOO_MANY, "0..${MotionCaptionPolicy.MAX_CUES}")
        }

        // Minimum on-screen time is half a second, expressed exactly in frames of this track's fps.
        val minFrames = track.fps * MotionCaptionPolicy.MIN_CUE_SECONDS_NUMERATOR / MotionCaptionPolicy.MIN_CUE_SECONDS_DENOMINATOR
        val seenIds = HashSet<String>()
        track.cues.take(MotionCaptionPolicy.MAX_CUES).forEachIndexed { i, cue ->
            val base = "$.cues[$i]"
            if (!MotionCaptionPolicy.idPattern.matches(cue.id)) err("$base.id", MotionErrorCode.INVALID_ID, cue.id)
            else if (!seenIds.add(cue.id)) err("$base.id", MotionErrorCode.DUPLICATE_ID, cue.id)
            if (cue.locale !in MotionLimits.locales) err("$base.locale", MotionErrorCode.UNSUPPORTED_LOCALE, cue.locale)
            if (cue.text.isBlank()) err("$base.text", MotionErrorCode.OUT_OF_RANGE, "blank text")
            if (cue.text.length > MotionCaptionPolicy.MAX_TEXT_CHARS) {
                err("$base.text", MotionErrorCode.OUT_OF_RANGE, "at most ${MotionCaptionPolicy.MAX_TEXT_CHARS} characters")
            }
            if (cue.text.any { it.isISOControl() }) err("$base.text", MotionErrorCode.OUT_OF_RANGE, "control character")
            if (cue.startFrame < 0 || cue.endFrame > track.totalFrames || cue.startFrame >= cue.endFrame) {
                err("$base", MotionErrorCode.OUT_OF_RANGE, "span [${cue.startFrame}, ${cue.endFrame}) in 0..${track.totalFrames}")
            } else if (cue.endFrame - cue.startFrame < minFrames) {
                err("$base", MotionErrorCode.OUT_OF_RANGE, "shorter than $minFrames frames")
            }
        }

        // Overlap policy: captions never stack. Checked on a start-sorted copy so input order does not matter.
        val valid = track.cues.filter { it.startFrame >= 0 && it.endFrame <= track.totalFrames && it.startFrame < it.endFrame }
            .sortedWith(compareBy({ it.startFrame }, { it.endFrame }))
        valid.zipWithNext().forEach { (prev, next) ->
            if (next.startFrame < prev.endFrame) {
                err("$.cues", MotionErrorCode.OUT_OF_RANGE, "cue ${next.id} overlaps ${prev.id}")
            }
        }
        return errors
    }

    /**
     * Rejects any raw key outside [MotionCaptionPolicy.allowedCueKeys]. Call on the parsed key set of each cue object
     * before building a [MotionCaptionCue]; audio-named keys get a specific detail.
     */
    fun checkCueKeys(path: String, keys: Set<String>): List<MotionError> = keys.sorted().mapNotNull { key ->
        when {
            key in MotionCaptionPolicy.allowedCueKeys -> null
            key.lowercase() in MotionCaptionPolicy.audioKeys -> MotionError("$path.$key", MotionErrorCode.UNKNOWN_KEY, "audio field rejected: silent-only")
            else -> MotionError("$path.$key", MotionErrorCode.UNKNOWN_KEY, "")
        }
    }
}

object MotionCaptionTiming {
    /**
     * Exact frame conversion between 30 and 60 fps. Returns null when the frame does not land on a whole output frame,
     * so no boundary is ever silently rounded.
     */
    fun convertFrame(frame: Int, fromFps: Int, toFps: Int): Int? {
        if (frame < 0 || fromFps !in MotionCaptionPolicy.supportedFps || toFps !in MotionCaptionPolicy.supportedFps) return null
        return MotionTimebase(fromFps, toFps).exactOutputFrames(frame)
    }

    /** Re-times a whole track to [toFps], or null if any boundary or the total length is not exact. */
    fun rescale(track: MotionCaptionTrack, toFps: Int): MotionCaptionTrack? {
        if (toFps == track.fps) return track
        val total = convertFrame(track.totalFrames, track.fps, toFps) ?: return null
        val cues = track.cues.map { cue ->
            val start = convertFrame(cue.startFrame, track.fps, toFps) ?: return null
            val end = convertFrame(cue.endFrame, track.fps, toFps) ?: return null
            cue.copy(startFrame = start, endFrame = end)
        }
        return MotionCaptionTrack(toFps, total, cues)
    }
}

object MotionCaptionSrt {
    /**
     * Deterministic SRT for one locale of a validated track. Times are whole frames floored to milliseconds
     * (`frame * 1000 / fps`), so the same track always yields byte-identical output.
     */
    fun render(track: MotionCaptionTrack, locale: String): String = buildString {
        track.cues.filter { it.locale == locale }
            .sortedWith(compareBy({ it.startFrame }, { it.endFrame }))
            .forEachIndexed { i, cue ->
                append(i + 1).append('\n')
                append(timestamp(cue.startFrame, track.fps)).append(" --> ").append(timestamp(cue.endFrame, track.fps)).append('\n')
                append(cue.text).append("\n\n")
            }
    }

    internal fun timestamp(frame: Int, fps: Int): String {
        val ms = frame.toLong() * 1000L / fps
        val h = ms / 3_600_000
        val m = (ms / 60_000) % 60
        val s = (ms / 1000) % 60
        val millis = ms % 1000
        return "${pad(h, 2)}:${pad(m, 2)}:${pad(s, 2)},${pad(millis, 3)}"
    }

    private fun pad(value: Long, width: Int): String = value.toString().padStart(width, '0')
}

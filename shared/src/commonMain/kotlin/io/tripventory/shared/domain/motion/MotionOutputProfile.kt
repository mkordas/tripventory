package io.tripventory.shared.domain.motion

/**
 * Versioned export output profiles (TV-539). Pure data and integer rational math: no rendering, I/O or clock.
 * The v1 script schema and its 30 fps canonical hash are untouched; a profile only says how a script is
 * sampled into output frames.
 */
enum class MotionOutputKind { LEGACY_1080_30, NATIVE_4K_60, TRAVEL_FILM }

data class MotionOutputProfile(
    val id: String,
    val version: Int,
    val kind: MotionOutputKind,
    val format: MotionFormat,
    val width: Int,
    val height: Int,
    val fps: Int,
    val minFrames: Int,
    val maxFrames: Int,
    val silent: Boolean = true,
) {
    /** Stable pin over every field that changes output pixels or timing; never changes silently for a version. */
    fun pinHash(): String = Sha256.hex(
        "tripventory.motion.profile|$id|v$version|${kind.name}|${format.name}|${width}x$height|$fps|$minFrames|$maxFrames|silent=$silent"
            .encodeToByteArray(),
    )

    companion object {
        const val NATIVE_FPS = 60
        const val NATIVE_MAX_FRAMES = 60 * NATIVE_FPS
        const val NATIVE_MIN_FRAMES = 10 * NATIVE_FPS

        val NATIVE_STORY_9_16 = MotionOutputProfile(
            "native-4k60-story-9-16", 1, MotionOutputKind.NATIVE_4K_60, MotionFormat.STORY_9_16,
            2160, 3840, NATIVE_FPS, NATIVE_MIN_FRAMES, NATIVE_MAX_FRAMES,
        )
        val NATIVE_PORTRAIT_4_5 = MotionOutputProfile(
            "native-4k60-portrait-4-5", 1, MotionOutputKind.NATIVE_4K_60, MotionFormat.PORTRAIT_4_5,
            2160, 2700, NATIVE_FPS, NATIVE_MIN_FRAMES, NATIVE_MAX_FRAMES,
        )

        /**
         * The travel film, at most a minute long. Every variant samples the same continuous axis, so none is a resampled copy of
         * another. These are not script profiles: [native] and the resolver never offer them.
         */
        fun travelFilm(label: String, width: Int, fps: Int): MotionOutputProfile {
            require(fps == 30 || fps == NATIVE_FPS)
            require(width % 18 == 0)
            return MotionOutputProfile(
                "travel-film-$label$fps-story-9-16", 1, MotionOutputKind.TRAVEL_FILM, MotionFormat.STORY_9_16,
                width, width / 9 * 16, fps, 1, 60 * fps,
            )
        }

        /** A separate, closed 90-second profile for the private Timeline film, not other exports. */
        fun timelineFilm(fps: Int): MotionOutputProfile {
            require(fps == 30 || fps == NATIVE_FPS)
            return MotionOutputProfile(
                "timeline-film-1080p$fps-story-9-16", 1, MotionOutputKind.TRAVEL_FILM, MotionFormat.STORY_9_16,
                1080, 1920, fps, 1, 90 * fps,
            )
        }

        fun legacy(format: MotionFormat) = MotionOutputProfile(
            "legacy-1080p30-${format.name.lowercase().replace('_', '-')}", 1, MotionOutputKind.LEGACY_1080_30, format,
            format.width, format.height, MotionLimits.FPS, MotionLimits.MIN_TOTAL_FRAMES, MotionLimits.MAX_TOTAL_FRAMES,
        )

        fun native(format: MotionFormat): MotionOutputProfile = when (format) {
            MotionFormat.STORY_9_16 -> NATIVE_STORY_9_16
            MotionFormat.PORTRAIT_4_5 -> NATIVE_PORTRAIT_4_5
        }

        val allNative: List<MotionOutputProfile> = listOf(NATIVE_STORY_9_16, NATIVE_PORTRAIT_4_5)
    }
}

/** Integer timebase between source and output frames: whole frames are exact; the fraction is truncated to permille (exact for 30 to 60). */
class MotionTimebase(val sourceFps: Int, val outputFps: Int) {
    init { require(sourceFps > 0 && outputFps > 0) }

    /** Output frames for [sourceFrames], or null when the count is not an exact integer (no rounding drift). */
    fun exactOutputFrames(sourceFrames: Int): Int? {
        val n = sourceFrames.toLong() * outputFps
        return if (n % sourceFps == 0L && n / sourceFps <= Int.MAX_VALUE) (n / sourceFps).toInt() else null
    }

    /** Source position of output frame [n]: whole source frame plus the exact remainder in permille. */
    fun sample(n: Int): TimebaseSample {
        require(n >= 0) { "output frame must be >= 0" }
        val num = n.toLong() * sourceFps
        return TimebaseSample((num / outputFps).toInt(), ((num % outputFps) * 1000 / outputFps).toInt(), num % outputFps == 0L)
    }
}

data class TimebaseSample(val sourceFrame: Int, val fractionPermille: Int, val aligned: Boolean)

/** One scene at one output frame, after resampling. */
data class ResampledScene(val timelineScene: TimelineScene, val localSourceFrame: Int, val progressPermille: Int, val opacityPermille: Int)

/**
 * Resamples a compiled 30 fps legacy timeline to a higher output rate. Aligned output frames equal the authored
 * source frame exactly (cuts, holds); between frames, continuous tracks (progress, fade opacity) are linearly
 * interpolated only while the scene continues; a scene ending at the next source frame is held, never blended
 * with a frame it does not occupy.
 */
object MotionLegacyResampler {
    fun at(timeline: MotionTimeline, base: MotionTimebase, outputFrame: Int): List<ResampledScene> {
        if (outputFrame < 0) return emptyList()
        val s = base.sample(outputFrame)
        val here = timeline.activeAt(s.sourceFrame)
        if (s.aligned || s.fractionPermille == 0) return here.map(::plain)
        val next = timeline.activeAt(s.sourceFrame + 1).associateBy { it.timelineScene.index }
        return here.map { a ->
            val b = next[a.timelineScene.index] ?: return@map plain(a)
            ResampledScene(
                a.timelineScene, a.localFrame,
                lerp(a.progressPermille, b.progressPermille, s.fractionPermille),
                lerp(a.opacityPermille, b.opacityPermille, s.fractionPermille),
            )
        }
    }

    private fun plain(a: ActiveScene) = ResampledScene(a.timelineScene, a.localFrame, a.progressPermille, a.opacityPermille)
    private fun floorDiv1000(x: Long): Long = if (x >= 0) x / 1000 else -((-x + 999) / 1000)
    private fun lerp(a: Int, b: Int, permille: Int): Int = a + floorDiv1000((b - a).toLong() * permille).toInt()
}

enum class MotionExportMode { NATIVE, LEGACY_RESAMPLED }

enum class MotionProfileIssue { UNSUPPORTED_LEGACY_FPS, UNSUPPORTED_SCHEMA, NON_INTEGRAL_FRAME_COUNT, FRAME_COUNT_OUT_OF_RANGE }

sealed class MotionProfileResolution {
    /**
     * [claimsNativeCadence] is true only for scripts authored at the profile rate; resampled legacy scripts never
     * claim it and [disclosure] must be shown. [manifestHash] pins script + profile + mode.
     */
    data class Resolved(
        val profile: MotionOutputProfile,
        val mode: MotionExportMode,
        val outputFrames: Int,
        val scriptHash: String,
        val profileHash: String,
        val manifestHash: String,
        val claimsNativeCadence: Boolean,
        val disclosure: String?,
    ) : MotionProfileResolution()

    /** Legacy script that can be resampled exactly, but only after the user explicitly accepts the disclosure. */
    data class NeedsExplicitChoice(val profile: MotionOutputProfile, val disclosure: String) : MotionProfileResolution()

    data class Unsupported(val issue: MotionProfileIssue, val detail: String) : MotionProfileResolution()
}

object MotionProfileResolver {
    const val LEGACY_DISCLOSURE = "LEGACY_30_FPS_INTERPOLATED_TO_60: authored at 30 fps; cuts exact, continuous motion interpolated, not native 60 fps"

    /** Native scripts use the reserved v2 schema (TV-526). Callers must pass scripts that already passed the decoder/validator. */
    const val NATIVE_SCHEMA_VERSION = 2

    /** Never downgrades: a script that cannot meet the native profile is refused or needs [acceptLegacyResample]. */
    fun resolve(script: MotionScript, acceptLegacyResample: Boolean = false): MotionProfileResolution {
        val profile = MotionOutputProfile.native(script.format)
        val total = MotionTimelineCompiler.totalFrames(script.scenes)
        val native = script.fps == profile.fps
        if (native && script.schemaVersion != NATIVE_SCHEMA_VERSION) return MotionProfileResolution.Unsupported(MotionProfileIssue.UNSUPPORTED_SCHEMA, "${script.schemaVersion}")
        if (!native) {
            if (script.fps != MotionLimits.FPS) return MotionProfileResolution.Unsupported(MotionProfileIssue.UNSUPPORTED_LEGACY_FPS, "${script.fps}")
            if (script.schemaVersion != MotionLimits.SCHEMA_VERSION) return MotionProfileResolution.Unsupported(MotionProfileIssue.UNSUPPORTED_SCHEMA, "${script.schemaVersion}")
        }
        val out = if (native) total else MotionTimebase(script.fps, profile.fps).exactOutputFrames(total)
            ?: return MotionProfileResolution.Unsupported(MotionProfileIssue.NON_INTEGRAL_FRAME_COUNT, "$total")
        if (out !in profile.minFrames..profile.maxFrames) {
            return MotionProfileResolution.Unsupported(MotionProfileIssue.FRAME_COUNT_OUT_OF_RANGE, "$out")
        }
        if (!native && !acceptLegacyResample) return MotionProfileResolution.NeedsExplicitChoice(profile, LEGACY_DISCLOSURE)
        val mode = if (native) MotionExportMode.NATIVE else MotionExportMode.LEGACY_RESAMPLED
        return resolved(profile, mode, out, MotionCanonical.hash(script))
    }

    /** Resolves cadence and identity for a validated draft. Rendering availability is a separate capability. */
    fun resolve(document: MotionDocumentResult.Composition): MotionProfileResolution.Resolved =
        resolved(MotionOutputProfile.native(document.script.format), MotionExportMode.NATIVE, document.timeline.totalFrames, document.hash)

    private fun resolved(
        profile: MotionOutputProfile,
        mode: MotionExportMode,
        outputFrames: Int,
        scriptHash: String,
    ): MotionProfileResolution.Resolved {
        val profileHash = profile.pinHash()
        val native = mode == MotionExportMode.NATIVE
        val manifest = Sha256.hex("tripventory.motion.export|$scriptHash|$profileHash|${mode.name}|$outputFrames".encodeToByteArray())
        return MotionProfileResolution.Resolved(
            profile, mode, outputFrames, scriptHash, profileHash, manifest, native, if (native) null else LEGACY_DISCLOSURE,
        )
    }
}

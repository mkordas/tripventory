package io.tripventory.compose.motion.web

import io.tripventory.shared.domain.motion.MotionOutputProfile

/**
 * TV-543 qualification rules for the optional local browser encoder. Pure: the dev/test-only browser probe reports
 * an [EncodingObservation]; this decides what the finding means. A finding never enables export (TV-546) and a
 * codec claim is never rights approval (TV-544/547).
 */
enum class EncodingFinding { UNSUPPORTED, INCONCLUSIVE, VERIFIED }

data class EncodingObservation(
    val apiPresent: Boolean,
    val configSupported: Boolean,
    val requestedFrames: Int,
    val encodedFrames: Int,
    val inspectedFrames: Int,
    val dropped: Int,
    val duplicated: Int,
    val cadenceExact: Boolean,
    val silentFallback: Boolean = false,
    val decodedIdentityExact: Boolean = false,
    val decodedCadenceExact: Boolean = false,
    val observedWidth: Int? = null,
    val observedHeight: Int? = null,
)

data class EncodingVerdict(val finding: EncodingFinding, val reason: String) {
    /** Always false: a qualification result alone never turns export on. */
    val enablesExport: Boolean get() = false
}

object MotionEncodingQualification {
    /** The spec requires at least this many distinct frames to be encoded and inspected. */
    const val MIN_EVIDENCE_FRAMES = 600

    fun evaluate(profile: MotionOutputProfile, o: EncodingObservation): EncodingVerdict {
        if (!o.apiPresent) return EncodingVerdict(EncodingFinding.UNSUPPORTED, "WebCodecs unavailable")
        if (!o.configSupported) return EncodingVerdict(EncodingFinding.UNSUPPORTED, "native ${profile.id} configuration rejected")
        if (o.silentFallback) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "silent fallback to another profile")
        if (o.requestedFrames < MIN_EVIDENCE_FRAMES) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "fewer than $MIN_EVIDENCE_FRAMES frames requested")
        if (o.requestedFrames > profile.maxFrames) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "above the ${profile.maxFrames}-frame ceiling")
        if (o.dropped != 0 || o.duplicated != 0) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "dropped ${o.dropped} / duplicated ${o.duplicated} frames")
        if (o.encodedFrames != o.requestedFrames) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "encoded ${o.encodedFrames} of ${o.requestedFrames} frames")
        if (o.inspectedFrames != o.requestedFrames) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "inspected ${o.inspectedFrames} of ${o.requestedFrames} frames")
        if (!o.cadenceExact || !o.decodedCadenceExact) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "frame cadence is not ${profile.fps} fps")
        if (!o.decodedIdentityExact) return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "decoded visual number differs or repeats")
        if (o.observedWidth != profile.width || o.observedHeight != profile.height)
            return EncodingVerdict(EncodingFinding.INCONCLUSIVE, "decoded display dimensions differ from ${profile.id}")
        return EncodingVerdict(EncodingFinding.VERIFIED, "${o.requestedFrames} frames at ${profile.fps} fps for ${profile.id}")
    }
}

package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import kotlin.concurrent.Volatile

actual object AutopilotMediaExporter {
    @Volatile private var cancelled = false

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
        cancelled = false
        val (w, h) = AutopilotFrameRenderer.dimensionsFor(aspectRatio)
        val px = AutopilotFrameRenderer.renderFrame(w, h, 1f, title, segments, samples, discoveries, style, privacyZones)
        if (cancelled) error("Export cancelled")
        val png = AutopilotPngEncoder.encodeArgb(w, h, px)
        return "Rendered PNG poster (${w}x${h}, ${png.size / 1024} KB). Native AVFoundation MP4 encoding requires iOS host bridge."
    }

    actual fun cancel() {
        cancelled = true
    }
}

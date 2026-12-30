package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

actual object AutopilotMediaExporter {
    private val cancelled = AtomicBoolean(false)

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
        cancelled.set(false)
        val (w, h) = AutopilotFrameRenderer.dimensionsFor(aspectRatio)
        val px = AutopilotFrameRenderer.renderFrame(w, h, 1f, title, segments, samples, discoveries, style, privacyZones)
        if (cancelled.get()) error("Export cancelled")
        val png = AutopilotPngEncoder.encodeArgb(w, h, px)
        val dir = File(System.getProperty("java.io.tmpdir") ?: ".", "tripventory-exports").apply { mkdirs() }
        val file = File(dir, "tripventory-${aspectRatio.replace(':', 'x')}-poster.png")
        file.writeBytes(png)
        return "Exported PNG poster (${w}x${h}, ${png.size / 1024} KB). On-device MP4 reel encoding uses native MediaCodec on Android."
    }

    actual fun cancel() {
        cancelled.set(true)
    }
}

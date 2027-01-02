package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact

/**
 * Result of a real media export operation (AP14, F12).
 * Never substitutes JSON manifests for real PNG or H.264 MP4 media.
 */
data class AutopilotExportArtifact(
    val format: String, // "MP4" | "PNG"
    val pathOrLabel: String,
    val bytesWritten: Long,
    val width: Int,
    val height: Int,
    val durationSeconds: Int,
    val frameCount: Int,
    val metadataStripped: Boolean = true
)

/**
 * Cross-platform real media exporter for Tripventory Autopilot posters & trip reels.
 * - JVM: encodes real H.264 MP4 via `ffmpeg` (when installed) + real zero-metadata PNG poster.
 * - Wasm: generates and downloads real zero-metadata PNG poster Blob in the browser (honest MP4 note).
 * - Android/iOS: writes real zero-metadata PNG poster via pure-KMP encoder (honest hardware MP4 status).
 */
expect object AutopilotMediaExporter {
    suspend fun export(
        title: String,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        discoveries: List<ConfirmedDiscoveryFact>,
        aspectRatio: String,
        durationSeconds: Int,
        style: String,
        privacyZones: List<io.tripventory.shared.autopilot.LocalPrivacyZone> = emptyList()
    ): String

    fun cancel()
}

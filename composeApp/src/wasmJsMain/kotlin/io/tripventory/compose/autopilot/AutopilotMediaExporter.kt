package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(name, mime, b64) => {
  const bin = atob(b64);
  const arr = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
  const blob = new Blob([arr], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
  return true;
}""")
private external fun downloadExportBlob(name: String, mime: String, base64: String): Boolean

actual object AutopilotMediaExporter {
    private var cancelled = false

    @OptIn(ExperimentalEncodingApi::class)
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
        val safeName = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "trip" }.take(28)
        val filename = "$safeName-${aspectRatio.replace(':', 'x')}-poster.png"
        val b64 = Base64.encode(png)
        downloadExportBlob(filename, "image/png", b64)
        return "Downloaded $filename (${w}x${h}, ${png.size / 1024} KB)"
    }

    actual fun cancel() {
        cancelled = true
    }
}

package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.LocalPrivacyZone
import kotlinx.coroutines.CancellationException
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

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => {
  try { return typeof MediaRecorder !== 'undefined' && typeof HTMLCanvasElement !== 'undefined' && typeof HTMLCanvasElement.prototype.captureStream === 'function'; }
  catch (_) { return false; }
}""")
private external fun supportsWebmRecorder(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(name, w, h, b64PngFrames, fps) => {
  try {
    const parts = b64PngFrames.split('|');
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    const stream = canvas.captureStream(fps);
    const mime = MediaRecorder.isTypeSupported('video/webm;codecs=vp8') ? 'video/webm;codecs=vp8' : 'video/webm';
    const rec = new MediaRecorder(stream, { mimeType: mime });
    const chunks = [];
    rec.ondataavailable = (e) => { if (e.data && e.data.size > 0) chunks.push(e.data); };
    rec.onstop = () => {
      const blob = new Blob(chunks, { type: 'video/webm' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = name;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 2000);
    };
    rec.start();
    let idx = 0;
    const drawNext = () => {
      if (idx >= parts.length) { rec.stop(); return; }
      const img = new Image();
      img.onload = () => { ctx.drawImage(img, 0, 0, w, h); idx++; setTimeout(drawNext, Math.round(1000 / fps)); };
      img.src = 'data:image/png;base64,' + parts[idx];
    };
    drawNext();
    return true;
  } catch (_) { return false; }
}""")
private external fun recordAndDownloadWebm(name: String, w: Int, h: Int, b64PngFrames: String, fps: Int): Boolean

/**
 * Web media exporter (R09 / AP14):
 * - Exports PNG poster when `durationSeconds <= 0` or `style == "POSTER"`.
 * - Exports real WebM reel via `<canvas>.captureStream()` + `MediaRecorder` when supported,
 *   with honest PNG poster fallback label when browser lacks `MediaRecorder`.
 */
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
        privacyZones: List<LocalPrivacyZone>
    ): String {
        cancelled = false
        val (w, h) = AutopilotFrameRenderer.dimensionsFor(aspectRatio)
        val safeTitle = io.tripventory.shared.autopilot.PrivacyRedactionEngine().redactText(title, privacyZones)
        val safeName = safeTitle.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "trip" }.take(28)
        val ratioSlug = aspectRatio.replace(':', 'x')

        if (durationSeconds > 0 && !style.equals("POSTER", ignoreCase = true) && supportsWebmRecorder()) {
            val frameCount = 6
            val encodedFrames = ArrayList<String>(frameCount)
            for (i in 0 until frameCount) {
                if (cancelled) throw CancellationException("Export cancelled")
                val frac = i.toFloat() / (frameCount - 1).toFloat()
                val px = AutopilotFrameRenderer.renderFrame(w, h, frac, title, segments, samples, discoveries, style, privacyZones)
                encodedFrames += Base64.encode(AutopilotPngEncoder.encodeArgb(w, h, px))
            }
            val filename = "$safeName-$ratioSlug-${durationSeconds}s.webm"
            if (recordAndDownloadWebm(filename, w, h, encodedFrames.joinToString("|"), 3)) {
                return "Recording WebM reel $filename (${w}x${h}, ${durationSeconds}s target)"
            }
        }

        val px = AutopilotFrameRenderer.renderFrame(w, h, 1f, title, segments, samples, discoveries, style, privacyZones)
        if (cancelled) throw CancellationException("Export cancelled")
        val png = AutopilotPngEncoder.encodeArgb(w, h, px)
        val filename = "$safeName-$ratioSlug-poster.png"
        val b64 = Base64.encode(png)
        downloadExportBlob(filename, "image/png", b64)
        return if (durationSeconds > 0 && !style.equals("POSTER", ignoreCase = true)) {
            "Downloaded PNG poster $filename (${w}x${h}, ${png.size / 1024} KB; WebM MediaRecorder unavailable)"
        } else {
            "Downloaded $filename (${w}x${h}, ${png.size / 1024} KB)"
        }
    }

    actual fun cancel() {
        cancelled = true
    }
}

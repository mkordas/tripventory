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
@JsFun("""(op, name, w, h, frame) => {
  const key = '__tvAutopilotVideo';
  let job = globalThis[key];
  if (op === 'open') {
    if (job) return -1;
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) return -1;
    const imgData = ctx.createImageData(w, h);
    const stream = canvas.captureStream(24);
    const track = stream.getVideoTracks ? stream.getVideoTracks()[0] : null;
    try {
      const recorder = new MediaRecorder(stream, {mimeType:'video/webm'});
      job = {ctx, imgData, stream, track, recorder, state:0, parts:[]};
      globalThis[key] = job;
      recorder.ondataavailable = e => { if (e.data.size) job.parts.push(e.data); };
      recorder.onerror = () => { job.state = -1; };
      recorder.onstop = () => {
        if (globalThis[key] !== job || job.state !== 2) return;
        try {
          const blob = new Blob(job.parts,{type:'video/webm'});
          if (!blob.size) throw Error('Empty recording');
          const a = document.createElement('a');
          a.href = URL.createObjectURL(blob);
          a.download = name;
          document.body.appendChild(a);
          a.click();
          a.remove();
          setTimeout(() => URL.revokeObjectURL(a.href), 30000);
          job.state = 3;
        } catch (_) { job.state = -1; }
      };
    } catch (_) { stream.getTracks().forEach(t => t.stop()); return -1; }
    return 0;
  }
  if (!job) return -1;
  if (op === 'close') {
    delete globalThis[key];
    if (job.recorder.state !== 'inactive') job.recorder.stop();
    job.stream.getTracks().forEach(t => t.stop());
    return 0;
  }
  if (job.state < 0 || document.hidden) return -1;
  if (op === 'frame') {
    try {
      const bin = atob(frame);
      const data = job.imgData.data;
      const len = data.length;
      if (bin.length !== len) { job.state = -1; return -1; }
      for (let i = 0; i < len; i++) data[i] = bin.charCodeAt(i);
      job.ctx.putImageData(job.imgData, 0, 0);
      if (job.recorder.state === 'inactive') job.recorder.start(250);
      if (job.track && typeof job.track.requestFrame === 'function') job.track.requestFrame();
      job.state = 0;
    } catch (_) { job.state = -1; return -1; }
  }
  if (op === 'finish') {
    job.state = 2;
    job.recorder.stop();
  }
  return job.state;
}""")
private external fun webVideo(op: String, name: String, width: Int, height: Int, frame: String): Int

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

        if (durationSeconds > 0 && !style.equals("POSTER", ignoreCase = true)) {
            check(supportsWebmRecorder()) { "WebM unavailable. Select PNG poster instead." }
            val filename = "$safeName-$ratioSlug-${durationSeconds}s.webm"
            val durationMs = durationSeconds * 1000L
            val clock = kotlin.time.TimeSource.Monotonic
            val projection = io.tripventory.shared.autopilot.AutopilotPublicProjection.build(
                title = title,
                segments = segments,
                samples = samples,
                discoveries = discoveries,
                privacyZones = privacyZones
            )
            val background = AutopilotFrameRenderer.prepareBackground(w, h, style)
            val rgba = ByteArray(w * h * 4)
            fun command(op: String, frame: String = "") = webVideo(op, filename, w, h, frame)
            suspend fun awaitState(expected: Int) {
                val waiting = clock.markNow()
                while (true) {
                    if (cancelled) throw CancellationException("Export cancelled")
                    val state = command("status")
                    check(state >= 0 && waiting.elapsedNow().inWholeSeconds < 15) { "WebM recording interrupted" }
                    if (state == expected) return
                    kotlinx.coroutines.delay(16)
                }
            }
            check(command("open") == 0) { "Cannot initialize WebM" }
            try {
                fun draw(progress: Float) {
                    if (cancelled) throw CancellationException("Export cancelled")
                    val pixels = AutopilotFrameRenderer.renderProjection(w, h, progress, projection, style, background)
                    var dst = 0
                    for (i in pixels.indices) {
                        val px = pixels[i]
                        rgba[dst++] = ((px ushr 16) and 0xFF).toByte()
                        rgba[dst++] = ((px ushr 8) and 0xFF).toByte()
                        rgba[dst++] = (px and 0xFF).toByte()
                        rgba[dst++] = ((px ushr 24) and 0xFF).toByte()
                    }
                    check(command("frame", Base64.encode(rgba)) >= 0) { "WebM frame submission failed" }
                }
                draw(0f)
                val start = clock.markNow()
                val animationMs = durationMs - 150L
                while (true) {
                    val elapsed = start.elapsedNow().inWholeMilliseconds
                    if (elapsed >= animationMs) break
                    draw(elapsed.toFloat() / animationMs)
                    val remaining = elapsed + 50L - start.elapsedNow().inWholeMilliseconds
                    kotlinx.coroutines.delay(remaining.coerceAtLeast(16L))
                }
                draw(1f)
                kotlinx.coroutines.delay((durationMs - start.elapsedNow().inWholeMilliseconds).coerceAtLeast(45L))
                if (cancelled) throw CancellationException("Export cancelled")
                check(command("finish") >= 0)
                awaitState(3)
                return "WebM · $filename"
            } finally {
                command("close")
            }
        }

        val px = AutopilotFrameRenderer.renderFrame(w, h, 1f, title, segments, samples, discoveries, style, privacyZones)
        if (cancelled) throw CancellationException("Export cancelled")
        val png = AutopilotPngEncoder.encodeArgb(w, h, px)
        val filename = "$safeName-$ratioSlug-poster.png"
        val b64 = Base64.encode(png)
        downloadExportBlob(filename, "image/png", b64)
        return "Downloaded $filename (${w}x${h}, ${png.size / 1024} KB)"
    }

    actual fun cancel() { cancelled = true }
}

package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import io.tripventory.shared.domain.timeline.TimelineLength
import kotlin.js.Promise
import kotlinx.coroutines.await
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.skia.ColorType
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import org.khronos.webgl.toInt8Array

@JsFun("""(accept, onChosen) => {
  const input = document.createElement('input');
  input.type = 'file'; input.accept = accept;
  input.style.position = 'fixed'; input.style.opacity = '0'; input.style.pointerEvents = 'none';
  input.setAttribute('data-testid', 'timeline-file');
  let done = false;
  const finish = (file) => { if (done) return; done = true; input.remove(); onChosen(file); };
  input.addEventListener('change', () => finish((input.files && input.files[0]) || null), { once: true });
  input.addEventListener('cancel', () => finish(null), { once: true });
  document.body.appendChild(input); input.click();
}""")
private external fun chooseFile(accept: String, onChosen: (JsAny?) -> Unit)

@JsFun("(f) => f.name")
private external fun nameOf(file: JsAny): String

@JsFun("(f) => f.size")
private external fun sizeOf(file: JsAny): Double

@JsFun("(f, from, to) => f.slice(from, to).arrayBuffer()")
private external fun readSlice(file: JsAny, from: Double, to: Double): Promise<ArrayBuffer>

/** A turn of the browser. Timers sleep for a second in a hidden tab; a message does not. */
@JsFun("() => new Promise(r => { const c = new MessageChannel(); c.port1.onmessage = () => { c.port1.close(); r(null); }; c.port2.postMessage(0); })")
private external fun turn(): Promise<JsAny?>

private class WebTimelineSource(private val file: JsAny) : TimelineSource {
    override val name = nameOf(file)
    override val bytes: Long = sizeOf(file).toLong()
    override suspend fun read(onPiece: suspend (ByteArray, Int) -> Unit) {
        var at = 0L
        while (at < bytes) {
            currentCoroutineContext().ensureActive()
            val end = minOf(bytes, at + PIECE)
            val piece = Int8Array(readSlice(file, at.toDouble(), end.toDouble()).await<ArrayBuffer>()).toByteArray()
            // A file that changed or a phone that took it back must not end as a short history.
            check(piece.size.toLong() == end - at) { "The file changed while it was read" }
            onPiece(piece, piece.size)
            at = end
            turn().await<JsAny?>()
        }
    }
    private companion object { const val PIECE = 1L shl 20 }
}

@Composable
internal actual fun rememberTimelineChooser(endings: List<String>, onChosen: (TimelineSource?) -> Unit): () -> Unit {
    val current by rememberUpdatedState(onChosen)
    return remember { { val callback = current; chooseFile(endings.joinToString(",") { ".$it" }) { file -> callback(file?.let(::WebTimelineSource)) } } }
}

@JsFun("() => typeof VideoEncoder === 'function' && typeof VideoFrame === 'function'")
private external fun hasEncoder(): Boolean

/** Opens one encoder with its queue, its pieces and the first error, if any. */
@JsFun("""(codec, width, height, fps, bitrate, hardware) => {
  const s = { chunks: [], sizes: [], shown: [], keys: [], avcC: null, colour: null, error: null, waiting: null };
  const wake = () => { const w = s.waiting; s.waiting = null; if (w) w(null); };
  s.wake = wake;
  s.encoder = new VideoEncoder({
    output: (chunk, meta) => {
      const d = meta && meta.decoderConfig;
      if (d && d.description && !s.avcC) {
        s.avcC = ArrayBuffer.isView(d.description) ? d.description.buffer.slice(d.description.byteOffset, d.description.byteOffset + d.description.byteLength) : d.description.slice(0);
        s.colour = d.colorSpace || null;
      }
      const data = new ArrayBuffer(chunk.byteLength);
      chunk.copyTo(data);
      s.chunks.push(data); s.sizes.push(chunk.byteLength); s.shown.push(Math.round(chunk.timestamp * fps / 1e6)); s.keys.push(chunk.type === 'key');
      wake();
    },
    error: (e) => { s.error = String((e && e.name) || 'EncodingError'); wake(); }
  });
  try {
    s.encoder.configure({ codec, width, height, bitrate, framerate: fps, latencyMode: 'quality', hardwareAcceleration: hardware, avc: { format: 'avc' } });
  } catch (failure) {
    // The Kotlin caller cannot close a session that failed before it was returned.
    try { if (s.encoder.state !== 'closed') s.encoder.close(); } catch (_) { }
    throw failure;
  }
  return s;
}""")
private external fun openEncoder(codec: String, width: Int, height: Int, fps: Int, bitrate: Int, hardware: String): JsAny

/** The picture in the memory of Skia as the planes of a video, in the same colours as [TimelineStage] gives. */
@JsFun("""(s, wasm, at, width, height, blueFirst) => {
  const from = new Uint8Array(wasm._.memory.buffer, at >>> 0, width * height * 4), size = width * height;
  const out = s.planes || (s.planes = new Uint8Array(size * 3 / 2)), red = blueFirst ? 2 : 0, blue = 2 - red;
  for (let y = 0; y < height; y += 2) for (let x = 0; x < width; x += 2) {
    let r = 0, g = 0, b = 0;
    for (let k = 0; k < 4; k++) {
      const p = (y + (k >> 1)) * width + x + (k & 1), i = p * 4, pr = from[i + red], pg = from[i + 1], pb = from[i + blue];
      out[p] = 16 + ((11966 * pr + 40254 * pg + 4064 * pb + 32768) >> 16); r += pr; g += pg; b += pb;
    }
    const c = size + (y * width >> 2) + (x >> 1);
    out[c] = 128 + ((-6596 * r - 22189 * g + 28785 * b + 131072) >> 18);
    out[c + (size >> 2)] = 128 + ((28785 * r - 26145 * g - 2640 * b + 131072) >> 18);
  }
  return out;
}""")
private external fun planesOf(session: JsAny, wasm: JsAny, at: Int, width: Int, height: Int, blueFirst: Boolean): JsAny

/** Planes of a picture that is already in the colours of a video, so no browser chooses a range of its own. It copies them at once. */
@JsFun("""(s, planes, width, height, index, fps, key) => {
  if (s.error) throw new Error(s.error);
  const frame = new VideoFrame(planes, { format: 'I420', codedWidth: width, codedHeight: height, timestamp: Math.round(index * 1e6 / fps), duration: Math.round(1e6 / fps),
    colorSpace: { primaries: 'bt709', transfer: 'bt709', matrix: 'bt709', fullRange: false } });
  try { s.encoder.encode(frame, { keyFrame: key }); } finally { frame.close(); }
}""")
private external fun encodePlanes(session: JsAny, planes: JsAny, width: Int, height: Int, index: Int, fps: Int, key: Boolean)

@JsFun("(s) => s.encoder.encodeQueueSize")
private external fun waiting(session: JsAny): Int

@JsFun("(s) => new Promise(r => { s.waiting = r; setTimeout(s.wake, 250); })")
private external fun nextPiece(session: JsAny): Promise<JsAny?>

@JsFun("(s) => s.encoder.flush().then(() => null, (e) => { s.error = s.error || String((e && e.name) || 'EncodingError'); return null; })")
private external fun flush(session: JsAny): Promise<JsAny?>

@JsFun("(s) => { try { if (s.encoder.state !== 'closed') s.encoder.close(); } catch (e) { } }")
private external fun closeEncoder(session: JsAny)

@JsFun("(s) => { s.chunks = []; s.sizes = []; }")
private external fun forget(session: JsAny)

@JsFun("(s) => s.error")
private external fun errorOf(session: JsAny): String?

@JsFun("(s) => s.chunks.length")
private external fun pieces(session: JsAny): Int

@JsFun("(s, i) => s.sizes[i]")
private external fun pieceSize(session: JsAny, i: Int): Int

@JsFun("(s, i) => s.shown[i]")
private external fun pieceShown(session: JsAny, i: Int): Int

@JsFun("(s, i) => s.keys[i]")
private external fun pieceKey(session: JsAny, i: Int): Boolean

@JsFun("(s) => s.avcC ? new Int8Array(s.avcC) : null")
private external fun description(session: JsAny): Int8Array?

/** The colours that the encoder really used, packed as numbers of H.273, or -1 when it does not say. */
@JsFun("""(s) => {
  const c = s.colour; if (!c || !c.matrix) return -1;
  const p = { bt709: 1, bt470bg: 5, smpte170m: 6 }[c.primaries] || 1;
  const t = { bt709: 1, smpte170m: 6, 'iec61966-2-1': 13 }[c.transfer] || 1;
  const m = { bt709: 1, bt470bg: 5, smpte170m: 6 }[c.matrix];
  return m ? p + t * 100 + m * 10000 + (c.fullRange ? 1000000 : 0) : -1;
}""")
private external fun colourOf(session: JsAny): Int

@JsFun("(s, head) => { const b = new Blob([head, ...s.chunks], { type: 'video/mp4' }); s.chunks = []; return b; }")
private external fun join(session: JsAny, head: Int8Array): JsAny

@JsFun("""(blob, name) => {
  try {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60000);
    return true;
  } catch (e) { return false; }
}""")
private external fun download(blob: JsAny, name: String): Boolean

@JsFun("""(blob) => {
  try { return !!(navigator.share && navigator.canShare && navigator.canShare({ files: [new File([blob], 'film.mp4', { type: 'video/mp4' })] })); } catch (e) { return false; }
}""")
private external fun sharesFiles(blob: JsAny): Boolean

@JsFun("(blob, name) => navigator.share({ files: [new File([blob], name, { type: 'video/mp4' })] }).then(() => 1, (e) => (e && e.name === 'AbortError') ? 0 : -1)")
private external fun shareFile(blob: JsAny, name: String): Promise<JsNumber>

private class WebTimelineVideo(blob: JsAny) : TimelineVideo {
    private var held: JsAny? = blob
    override val bytes: Long = sizeOf(blob).toLong()
    override val canShare: Boolean = sharesFiles(blob)
    override suspend fun save(name: String, valid: () -> Boolean): Boolean = valid() && held?.let { download(it, name) } == true
    override suspend fun share(name: String, valid: () -> Boolean): Boolean = valid() && held?.let { shareFile(it, name).await<JsNumber>().toInt() == 1 } == true
    override fun release() { held = null }
}

/** WebCodecs writes H.264, and [Mp4Header] makes a file of it. Everything stays in the memory of the page. */
private object WebTimelineRecorder : TimelineRecorder {
    private const val FPS = TimelineLength.RATE
    private fun codecs(fps: Int) = if (fps == FPS) listOf("avc1.64002a", "avc1.4d002a", "avc1.42e02a")
        else listOf("avc1.640028", "avc1.4d0028", "avc1.42e028")
    private var fast: TimelineEncodeChoice? = null
    private var slow: TimelineEncodeChoice? = null
    private var asked = false

    override suspend fun able(): Boolean {
        if (asked) return fast != null || slow != null
        if (hasEncoder()) {
            suspend fun qualify(fps: Int): TimelineEncodeChoice? {
                for (hardware in listOf("no-preference", "prefer-software")) for (codec in codecs(fps)) {
                    if (trial(codec, hardware, fps)) return TimelineEncodeChoice(codec, hardware, fps)
                }
                return null
            }
            fast = qualify(FPS)
            slow = qualify(TimelineLength.FPS)
        }
        asked = true
        return fast != null || slow != null
    }

    private suspend fun trial(codec: String, hardware: String, fps: Int): Boolean {
        val session = try { openEncoder(codec, FILM_WIDTH, FILM_HEIGHT, fps, FILM_BITRATE, hardware) } catch (_: Throwable) { return false }
        return try {
            val picture = ImageBitmap(FILM_WIDTH, FILM_HEIGHT)
            repeat(2) { submit(session, picture, it, fps) }
            flush(session).await<JsAny?>()
            currentCoroutineContext().ensureActive()
            errorOf(session) == null && validMp4Samples(encodedSamples(session), 2, description(session)?.toByteArray())
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { false }
        finally { closeEncoder(session); forget(session) }
    }

    private fun encodedSamples(session: JsAny): List<Mp4Sample> =
        List(pieces(session)) { Mp4Sample(pieceSize(session, it), pieceShown(session, it), pieceKey(session, it)) }

    private fun submit(session: JsAny, planes: JsAny, index: Int, fps: Int) = encodePlanes(session, planes, FILM_WIDTH, FILM_HEIGHT, index, fps, index % (2 * fps) == 0)

    private fun submit(session: JsAny, picture: ImageBitmap, index: Int, fps: Int) {
        val pixels = checkNotNull(picture.asSkiaBitmap().peekPixels()) { "No pixels" }
        try {
            check(pixels.rowBytes == FILM_WIDTH * 4)
            submit(session, planesOf(session, loadedWasm, pixels.addr, FILM_WIDTH, FILM_HEIGHT, pixels.info.colorType == ColorType.BGRA_8888), index, fps)
        } finally { pixels.close() }
    }

    override suspend fun record(frames: Int, draw: (Int, Canvas) -> Unit, progress: (Int) -> Unit): TimelineVideo {
        check(able()) { "No encoder" }
        require(frames in 1..TimelineLength.LONG.seconds * FPS && frames % TimelineLength.PICTURES == 0)
        // The paint stage and encoder capability are independent. Use a rate actually
        // qualified for this browser, even when only 30 fps could be opened.
        val stage = TimelineStage.open(FILM_WIDTH, FILM_HEIGHT)
        val choice = checkNotNull(timelineEncodeChoice(stage != null, fast, slow))
        val step = choice.step; val fps = choice.fps; val count = frames / step
        val session = try { openEncoder(choice.codec, FILM_WIDTH, FILM_HEIGHT, fps, FILM_BITRATE, choice.hardware) } catch (e: Throwable) { stage?.close(); throw e }
        try {
            val picture by lazy { ImageBitmap(FILM_WIDTH, FILM_HEIGHT) }
            val canvas by lazy { Canvas(picture) }
            try { for (n in 0 until count) {
                currentCoroutineContext().ensureActive()
                if (stage != null) stage.paint({ draw(n * step, it) }) { submit(session, it, n, fps) }
                else { draw(n * step, canvas); submit(session, picture, n, fps) }
                while (waiting(session) > 4 && errorOf(session) == null) { currentCoroutineContext().ensureActive(); nextPiece(session).await<JsAny?>() }
                if (n % 2 == 1) turn().await<JsAny?>()
                if (n % 6 == 0) progress(n * 100 / count)
            } } finally { stage?.close() }
            flush(session).await<JsAny?>()
            currentCoroutineContext().ensureActive()
            check(errorOf(session) == null) { "Encoder: ${errorOf(session)}" }
            // An encoder may drop pictures to keep up. Such a film would be shorter than promised, so it is not handed over.
            val samples = encodedSamples(session)
            val avcC = description(session)?.toByteArray()
            check(validMp4Samples(samples, count, avcC)) { "The encoder lost or misplaced pictures" }
            val colour = colourOf(session).takeIf { it >= 0 }?.let { Mp4Colour(it % 100, it / 100 % 100, it / 10_000 % 100, it >= 1_000_000) }
            val head = Mp4Header.build(FILM_WIDTH, FILM_HEIGHT, fps, samples, checkNotNull(avcC), colour)
            progress(100)
            return WebTimelineVideo(join(session, head.toInt8Array()))
        } finally { closeEncoder(session); forget(session) }
    }
}

@Composable
internal actual fun rememberTimelineRecorder(): TimelineRecorder? = WebTimelineRecorder

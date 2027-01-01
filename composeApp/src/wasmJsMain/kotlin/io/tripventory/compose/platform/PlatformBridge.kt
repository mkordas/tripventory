package io.tripventory.compose

import androidx.compose.ui.graphics.asSkiaBitmap
import kotlin.js.JsBoolean
import kotlin.js.Promise
import kotlin.js.toBoolean
import kotlinx.coroutines.await

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => (typeof location !== 'undefined' ? location.hash : '')")
private external fun browserHash(): String

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => (typeof location !== 'undefined' ? location.origin : '')")
private external fun browserOrigin(): String

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(h) => { if (typeof location !== 'undefined' && location.hash !== h) location.hash = h; }")
private external fun setBrowserHash(hash: String)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(t) => {
  try {
    if (navigator.clipboard && window.isSecureContext) { navigator.clipboard.writeText(t).catch(() => {}); return true; }
  } catch (e) { }
  try {
    const area = document.createElement('textarea');
    area.value = t; area.setAttribute('readonly', ''); area.style.position = 'fixed'; area.style.opacity = '0';
    document.body.appendChild(area); area.select();
    const ok = document.execCommand('copy');
    area.remove();
    return ok;
  } catch (e) { return false; }
}""")
private external fun browserCopy(text: String): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(name, mime, content) => {
  const blob = new Blob([content], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url; a.download = name;
  document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}""")
private external fun browserDownload(name: String, mime: String, content: String)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(accept, maxBytes, maxChars, asBase64, onLoaded, onTooLarge, onCancelled) => {
  if (typeof document === 'undefined') { onCancelled(); return; }
  const input = document.createElement('input');
  input.type = 'file';
  if (accept) input.accept = accept;
  input.style.position = 'fixed';
  input.style.opacity = '0';
  input.style.pointerEvents = 'none';
  let settled = false;
  const finish = (cb) => {
    if (settled) return;
    settled = true;
    input.remove();
    cb();
  };
  input.addEventListener('change', () => {
    const file = input.files && input.files[0];
    if (!file) { finish(onCancelled); return; }
    if (file.size > maxBytes) { finish(() => onTooLarge(file.name || '')); return; }
    if (asBase64) {
      const reader = new FileReader();
      reader.onload = () => finish(() => onLoaded(file.name || '', (String(reader.result || '').split(',')[1] || '')));
      reader.onerror = () => finish(onCancelled);
      reader.readAsDataURL(file);
      return;
    }
    if (maxChars >= 0) {
      file.arrayBuffer().then(buffer => {
        const bytes = new Uint8Array(buffer);
        let units = 0;
        for (const b of bytes) {
          if ((b & 192) !== 128) units += b >= 240 ? 2 : 1;
          if (units > maxChars) { finish(() => onTooLarge(file.name || '')); return; }
        }
        const text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
        finish(() => onLoaded(file.name || '', text));
      }).catch(() => finish(onCancelled));
      return;
    }
    const reader = new FileReader();
    reader.onload = () => finish(() => onLoaded(file.name || '', String(reader.result || '')));
    reader.onerror = () => finish(onCancelled);
    reader.readAsText(file);
  }, { once: true });
  input.addEventListener('cancel', () => finish(onCancelled), { once: true });
  document.body.appendChild(input);
  input.click();
}""")
private external fun browserOpenTextFile(
    accept: String,
    maxBytes: Double,
    maxChars: Int,
    asBase64: Boolean,
    onLoaded: (String, String) -> Unit,
    onTooLarge: (String) -> Unit,
    onCancelled: () -> Unit
)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(name, mime, b64, share) => {
  const bin = atob(b64);
  const arr = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
  const blob = new Blob([arr], { type: mime });
  const download = () => {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url; a.download = name;
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };
  try {
    if (share && navigator.canShare && navigator.share) {
      const file = new File([blob], name, { type: mime });
      if (navigator.canShare({ files: [file] })) {
        navigator.share({ files: [file] }).catch((e) => { if (!e || e.name !== 'AbortError') download(); });
        return true;
      }
    }
  } catch (e) { }
  download();
  return true;
}""")
private external fun browserSaveBytes(name: String, mime: String, base64: String, share: Boolean): Boolean

actual fun platformRouteHash(): String = browserHash()

internal actual fun platformNeedsOverviewSemanticsRebind(): Boolean = true

@JsFun("""(expectedTop, expectedHeight, repair) => {
    const app = document.getElementById('tripventory-app');
    if (!app || !Number.isFinite(expectedTop) || !Number.isFinite(expectedHeight) || expectedHeight <= 0) return -1;
    const roots = [...new Set([app, ...Array.from(app.querySelectorAll('compose-component')).map(h =>
        h.shadowRoot ?? h.firstElementChild?.shadowRoot).filter(Boolean)])];
    const find = id => roots.flatMap(root => Array.from(root.querySelectorAll('#' + id)));
    const lists = find('main-scroll-list'), shelves = find('overview-band-rarity-vault');
    if (lists.length !== 1 || shelves.length !== 1) return -1;
    const list = lists[0], shelf = shelves[0];
    if (!list.isConnected || !shelf.isConnected || !list.contains(shelf) ||
        getComputedStyle(list).overflowY !== 'scroll' ||
        getComputedStyle(shelf).visibility !== 'visible') return -1;
    for (let node = shelf; node; node = node.parentElement ?? node.getRootNode()?.host ?? null) {
        if (node.matches('[inert],[hidden],[aria-hidden=true]')) return -1;
    }
    const l = list.getBoundingClientRect(), s = shelf.getBoundingClientRect();
    const actualTop = s.top - l.top;
    // The target is fully inside the Compose viewport, but the DOM mirror
    // positions it below the real viewport with a stale native scroll origin.
    if (l.width <= 0 || l.height <= 0 || Math.abs(s.height - expectedHeight) > 2 ||
        expectedTop < -2 || expectedTop + expectedHeight > l.height + 2) return -1;
    if (Math.abs(actualTop - expectedTop) <= 2) return 0;
    if (actualTop - expectedTop < 16 || actualTop + expectedHeight <= l.height ||
        list.scrollHeight <= list.clientHeight) return -1;
    if (!repair) return 1;
    // The real Compose shelf is already framed. A reattached native scroller can
    // retain origin zero even after framework scroll pulses. Match only its
    // independently verified shelf offset, never focus or scroll the canvas.
    const next = list.scrollTop + actualTop - expectedTop;
    if (next < 0 || next > list.scrollHeight - list.clientHeight + 1) return -1;
    // Do not feed this exact programmatic reconciliation back into Compose as
    // an assistive-technology scroll gesture. Any different scroll remains live.
    const suppress = event => {
        if (event.target !== list) return;
        cleanup();
        if (list.isConnected && Math.abs(list.scrollTop - next) <= 1) {
            event.stopImmediatePropagation();
        }
    };
    // Native scroll does not cross a shadow boundary. Observe its own root.
    const eventRoot = list.getRootNode();
    const cleanup = () => eventRoot.removeEventListener('scroll', suppress, true);
    eventRoot.addEventListener('scroll', suppress, true);
    list.scrollTo({ top: next, behavior: 'instant' });
    requestAnimationFrame(() => requestAnimationFrame(cleanup));
    return Math.abs(shelf.getBoundingClientRect().top - l.top - expectedTop) <= 2 ? 0 : 1;
}""")
private external fun browserOverviewMirrorNeedsRefresh(expectedTop: Double, expectedHeight: Double, repair: Boolean): Int

internal actual fun platformOverviewMirrorNeedsRefresh(expectedShelfTop: Double, expectedShelfHeight: Double, repair: Boolean): Boolean? =
    when (browserOverviewMirrorNeedsRefresh(expectedShelfTop, expectedShelfHeight, repair)) {
        1 -> true
        0 -> false
        else -> null
    }

actual fun platformWebBaseUrl(): String? =
    browserPreviewOrigin().ifEmpty { browserOrigin() }.takeIf { it.startsWith("http") }

actual fun initializePlatformWebBaseUrl(url: String?) = Unit

actual fun platformSetRouteHash(hash: String) = setBrowserHash(hash)

actual fun platformCopyText(text: String): Boolean = browserCopy(text)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""async (text) => {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch (e) { return false; }
}""")
private external fun browserCopyConfirmed(text: String): Promise<JsBoolean>

@OptIn(ExperimentalWasmJsInterop::class)
actual suspend fun platformCopyTextConfirmed(text: String): Boolean? =
    browserCopyConfirmed(text).await().toBoolean()

@androidx.compose.runtime.Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean {
    val blocked = LocalDemoPrivateActionsBlocked.current
    return { fileName, mimeType, content ->
        if (blocked) false else {
            browserDownload(fileName, mimeType, content)
            true
        }
    }
}

@androidx.compose.runtime.Composable
actual fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    maxBytes: Long,
    maxChars: Int?,
    asBase64: Boolean,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit {
    val currentOnPicked = androidx.compose.runtime.rememberUpdatedState(onPicked)
    val accept = acceptExtensions.joinToString(",") { ".${it.trimStart('.')}" }
    return androidx.compose.runtime.remember(accept, maxBytes, maxChars, asBase64) {
        {
            browserOpenTextFile(
                accept = accept,
                maxBytes = maxBytes.toDouble(),
                maxChars = maxChars ?: -1,
                asBase64 = asBase64,
                onLoaded = { name, content -> currentOnPicked.value(PickedTextFile(name, content)) },
                onTooLarge = { name -> currentOnPicked.value(PickedTextFile(name, "", tooLarge = true)) },
                onCancelled = { currentOnPicked.value(null) }
            )
        }
    }
}

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
@androidx.compose.runtime.Composable
actual fun rememberSaveBinaryFiles(): (List<io.tripventory.compose.BinaryFile>, String, String) -> Boolean {
    val blocked = LocalDemoPrivateActionsBlocked.current
    return { files, _, archiveName ->
        !blocked && files.isNotEmpty() && browserSaveBytes(archiveName, "application/zip", kotlin.io.encoding.Base64.encode(io.tripventory.compose.ZipArchive.build(files)), false)
    }
}

actual fun encodePng(image: androidx.compose.ui.graphics.ImageBitmap): ByteArray? =
    org.jetbrains.skia.Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
@androidx.compose.runtime.Composable
actual fun rememberSaveBinaryFile(): (String, String, ByteArray, Boolean) -> Boolean {
    val blocked = LocalDemoPrivateActionsBlocked.current
    return { fileName, mimeType, bytes, share ->
        !blocked && browserSaveBytes(fileName, mimeType, kotlin.io.encoding.Base64.encode(bytes), share)
    }
}

/** Opens the point in Google Maps in a new tab. */
@androidx.compose.runtime.Composable
actual fun rememberOpenMapPoint(): (Double, Double, String) -> Boolean {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    return androidx.compose.runtime.remember(uriHandler) {
        { latitude: Double, longitude: Double, _: String ->
            runCatching { uriHandler.openUri(io.tripventory.compose.MapLinks.googleMapsUrl(latitude, longitude)) }.isSuccess
        }
    }
}

@androidx.compose.runtime.Composable
internal actual fun rememberSensitiveBookingClipboard(): ((String) -> Boolean)? = null

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => !window.matchMedia("(pointer: coarse)").matches""")
private external fun browserSupportsMouseTextSelection(): Boolean

internal actual fun platformSupportsMouseTextSelection(): Boolean = browserSupportsMouseTextSelection()

internal actual fun platformUsesWheelZoom(): Boolean = browserSupportsMouseTextSelection()

internal actual fun platformMotionExportBridge(): io.tripventory.compose.motion.export.PlatformMotionExportBridge =
    io.tripventory.compose.motion.export.PlatformMotionExportBridge(
        platform = io.tripventory.compose.motion.export.MotionExportPlatformTarget.WEB,
        encoder = io.tripventory.compose.motion.export.UnsupportedLocalMotionEncoder(
            io.tripventory.compose.motion.export.MotionExportPlatformTarget.WEB,
            io.tripventory.compose.motion.export.MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY,
        ),
        deviceId = "web-browser",
    )

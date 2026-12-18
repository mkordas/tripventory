package io.tripventory.compose

import androidx.compose.ui.graphics.asSkiaBitmap
import kotlin.time.Clock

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
@JsFun("""(accept, maxBytes, onLoaded, onTooLarge, onCancelled) => {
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

actual fun platformWebBaseUrl(): String? =
    browserPreviewOrigin().ifEmpty { browserOrigin() }.takeIf { it.startsWith("http") }

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(onSample, onError) => {
  if (typeof navigator === 'undefined' || !navigator.geolocation) { onError(); return; }
  navigator.geolocation.getCurrentPosition(
    (position) => {
      const c = position.coords;
      onSample(c.latitude, c.longitude, c.accuracy);
    },
    () => onError(),
    { enableHighAccuracy: false, timeout: 10000, maximumAge: 60000 }
  );
}""")
private external fun browserOneShotLocation(
    onSample: (Double, Double, Double) -> Unit,
    onError: () -> Unit,
)

actual fun platformSetRouteHash(hash: String) = setBrowserHash(hash)

actual fun platformCopyText(text: String): Boolean = browserCopy(text)

@androidx.compose.runtime.Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean = { fileName, mimeType, content ->
    browserDownload(fileName, mimeType, content)
    true
}

@androidx.compose.runtime.Composable
actual fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    maxBytes: Long,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit {
    val currentOnPicked = androidx.compose.runtime.rememberUpdatedState(onPicked)
    val accept = acceptExtensions.joinToString(",") { ".${it.trimStart('.')}" }
    return androidx.compose.runtime.remember(accept, maxBytes) {
        {
            browserOpenTextFile(
                accept = accept,
                maxBytes = maxBytes.toDouble(),
                onLoaded = { name, content -> currentOnPicked.value(PickedTextFile(name, content)) },
                onTooLarge = { name -> currentOnPicked.value(PickedTextFile(name, "", tooLarge = true)) },
                onCancelled = { currentOnPicked.value(null) }
            )
        }
    }
}

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
@androidx.compose.runtime.Composable
actual fun rememberSaveBinaryFiles(): (List<io.tripventory.compose.BinaryFile>, String, String) -> Boolean = { files, _, archiveName ->
    files.isNotEmpty() && browserSaveBytes(archiveName, "application/zip", kotlin.io.encoding.Base64.encode(io.tripventory.compose.ZipArchive.build(files)), false)
}

actual fun encodePng(image: androidx.compose.ui.graphics.ImageBitmap): ByteArray? =
    org.jetbrains.skia.Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
@androidx.compose.runtime.Composable
actual fun rememberSaveBinaryFile(): (String, String, ByteArray, Boolean) -> Boolean = { fileName, mimeType, bytes, share ->
    browserSaveBytes(fileName, mimeType, kotlin.io.encoding.Base64.encode(bytes), share)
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
actual fun rememberOneShotLocation(): OneShotLocationRequest = androidx.compose.runtime.remember {
    OneShotLocationRequest { onResult ->
        browserOneShotLocation(
            onSample = { latitude, longitude, accuracy ->
                onResult(
                    OneShotLocationResult(
                        sample = DeviceLocationSample(
                            clientSampleId = "browser-one-shot",
                            recordedAt = Clock.System.now().toString(),
                            latitude = latitude,
                            longitude = longitude,
                            accuracyMeters = accuracy,
                        )
                    )
                )
            },
            onError = {
                onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            },
        )
    }
}

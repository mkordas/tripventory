package io.tripventory.compose

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => (typeof location !== 'undefined' ? location.hash : '')")
private external fun browserHash(): String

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

actual fun platformRouteHash(): String = browserHash()

actual fun platformSetRouteHash(hash: String) = setBrowserHash(hash)

actual fun platformCopyText(text: String): Boolean = browserCopy(text)

@androidx.compose.runtime.Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean = { fileName, mimeType, content ->
    browserDownload(fileName, mimeType, content)
    true
}

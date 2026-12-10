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

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(accept, onLoaded, onCancelled) => {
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
    const reader = new FileReader();
    reader.onload = () => finish(() => onLoaded(file.name || '', String(reader.result || '')));
    reader.onerror = () => finish(onCancelled);
    reader.readAsText(file);
  }, { once: true });
  input.addEventListener('cancel', () => finish(onCancelled), { once: true });
  document.body.appendChild(input);
  input.click();
}""")
private external fun browserOpenTextFile(accept: String, onLoaded: (String, String) -> Unit, onCancelled: () -> Unit)

actual fun platformRouteHash(): String = browserHash()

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
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit {
    val currentOnPicked = androidx.compose.runtime.rememberUpdatedState(onPicked)
    val accept = acceptExtensions.joinToString(",") { ".${it.trimStart('.')}" }
    return androidx.compose.runtime.remember(accept) {
        {
            browserOpenTextFile(
                accept = accept,
                onLoaded = { name, content -> currentOnPicked.value(PickedTextFile(name, content)) },
                onCancelled = { currentOnPicked.value(null) }
            )
        }
    }
}

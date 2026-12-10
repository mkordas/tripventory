package io.tripventory.compose

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => typeof location !== 'undefined' && (location.hostname === '127.0.0.1' || location.hostname === 'localhost')")
private external fun browserIsLocalHost(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { if (typeof location !== 'undefined') location.reload(); }")
private external fun browserReloadPage()

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(url, onMessage, onDisconnected) => {
  if (typeof EventSource === 'undefined') return () => {};
  const es = new EventSource(url);
  let closed = false;
  es.addEventListener('status', (event) => {
    if (!closed && event && typeof event.data === 'string') {
      onMessage(event.data);
    }
  });
  es.onerror = () => {
    if (!closed) {
      closed = true;
      try { es.close(); } catch (e) { }
      onDisconnected();
    }
  };
  return () => {
    if (!closed) {
      closed = true;
      try { es.close(); } catch (e) { }
    }
  };
}""")
private external fun browserSubscribeEventSource(
    url: String,
    onMessage: (String) -> Unit,
    onDisconnected: () -> Unit
): () -> Unit

actual fun platformIsDevEnvironment(): Boolean = browserIsLocalHost()

actual fun platformReloadPage() = browserReloadPage()

actual fun platformSubscribeDevEvents(
    url: String,
    onMessage: (String) -> Unit,
    onDisconnected: () -> Unit
): () -> Unit = browserSubscribeEventSource(url, onMessage, onDisconnected)

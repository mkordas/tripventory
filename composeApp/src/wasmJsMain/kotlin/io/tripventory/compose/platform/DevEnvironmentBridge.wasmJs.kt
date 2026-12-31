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

actual fun platformIsDevEnvironment(): Boolean = browserIsLocalHost() || browserPreviewOrigin().isNotEmpty()

actual fun platformReloadPage() = browserReloadPage()

actual fun platformSubscribeDevEvents(
    url: String,
    onMessage: (String) -> Unit,
    onDisconnected: () -> Unit
): () -> Unit = browserSubscribeEventSource(url, onMessage, onDisconnected)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(tag, x, y, width, height) => {
    if (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1') return;
    if (tag !== 'overview-sets' && tag !== 'overview-countries') return;
    const frames = window.__tripventoryOverviewDisclosureLayout ??= Object.create(null);
    if (location.hash !== '#/overview' || ![x, y, width, height].every(Number.isFinite) || width <= 0 || height <= 0) {
        delete frames[tag];
    } else {
        frames[tag] = { route: location.hash, rect: [x, y, width, height] };
    }
}""")
private external fun recordOverviewDisclosureLayout(
    tag: String, x: Double, y: Double, width: Double, height: Double,
)

internal actual fun platformRecordOverviewDisclosureLayout(
    tag: String, x: Double, y: Double, width: Double, height: Double,
) = recordOverviewDisclosureLayout(tag, x, y, width, height)


@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(x, y, width, height) => {
    if (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1') return;
    if (location.hash !== '#/explore/collections' || ![x, y, width, height].every(Number.isFinite) || width <= 0 || height <= 0) {
        delete window.__tripventoryNationalParksChoiceLayout;
    } else {
        window.__tripventoryNationalParksChoiceLayout = { route: location.hash, rect: [x, y, width, height] };
    }
}""")
private external fun recordNationalParksChoiceLayout(
    x: Double, y: Double, width: Double, height: Double,
)

internal actual fun platformRecordNationalParksChoiceLayout(
    x: Double, y: Double, width: Double, height: Double,
) = recordNationalParksChoiceLayout(x, y, width, height)

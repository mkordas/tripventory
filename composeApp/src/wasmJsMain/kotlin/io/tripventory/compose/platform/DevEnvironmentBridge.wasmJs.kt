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
    const overview = tag === 'overview-sets' || tag === 'overview-countries';
    const collection = tag === 'collection-place-search' || /^collection-add-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(tag) || /^collection-timing-(?:strip|months|month-(?:all|[1-9]|1[0-2]))$/.test(tag);
    if (!overview && !collection) return;
    const frames = overview
        ? (window.__tripventoryOverviewDisclosureLayout ??= Object.create(null))
        : (window.__tripventoryCollectionActionLayout ??= Object.create(null));
    const route = overview ? '#/overview' : '#/explore/collections';
    if (location.hash !== route || ![x, y, width, height].every(Number.isFinite) || width <= 0 || height <= 0) {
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


@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(id, x, y, width, height) => {
    if (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1') return;
    if (id !== 'a1a0a188-efdc-6a1d-2abe-b9980c45fb1c' && id !== 'e2a21283-f9b7-26e7-864c-b426d39a2a7e') return;
    const frames = window.__tripventorySeasonalCollectionOptionLayout ??= Object.create(null);
    if (location.hash !== '#/explore/collections' || ![x, y, width, height].every(Number.isFinite) || width <= 0 || height <= 0) {
        delete frames[id];
    } else {
        frames[id] = { route: location.hash, rect: [x, y, width, height] };
    }
}""")
private external fun recordSeasonalCollectionOptionLayout(
    publicEntityId: String, x: Double, y: Double, width: Double, height: Double,
)

internal actual fun platformRecordSeasonalCollectionOptionLayout(
    publicEntityId: String, x: Double, y: Double, width: Double, height: Double,
) = recordSeasonalCollectionOptionLayout(publicEntityId, x, y, width, height)

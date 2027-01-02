package io.tripventory.compose.mappamundi

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => {
    if (typeof location === 'undefined' || (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1')) return false;
    return Array.isArray(window.__tvMappaMovingDraws?.samples);
}""")
private external fun localDrawProbeEnabled(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(posesMs, geometryMs, overlayMs, totalMs, geometryCalls) => {
    if (typeof location === 'undefined' || (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1')) return;
    const state = window.__tvMappaMovingDraws;
    if (!state?.capturing || !Array.isArray(state.samples) || state.samples.length >= 512) return;
    // Capture the real draw synchronously. A pending next-frame callback can
    // otherwise suppress the next actual draw before that callback executes.
    state.samples.push(performance.now());
    if (Array.isArray(state.stages) && state.stages.length < 512) {
        state.stages.push([posesMs, geometryMs, overlayMs, totalMs, geometryCalls]);
    }
}""")
private external fun recordLocalMovingDraw(posesMs: Double, geometryMs: Double, overlayMs: Double, totalMs: Double, geometryCalls: Int)

internal actual fun platformMappaDrawProbeEnabled(): Boolean = localDrawProbeEnabled()

// Called only by the locally enabled probe at the end of a changed Canvas draw.
// The local test deduplicates display-frame intervals separately; no account, position or network data.
internal actual fun platformRecordMappaMovingDraw(posesMs: Double, geometryMs: Double, overlayMs: Double, totalMs: Double, geometryCalls: Int) = recordLocalMovingDraw(posesMs, geometryMs, overlayMs, totalMs, geometryCalls)

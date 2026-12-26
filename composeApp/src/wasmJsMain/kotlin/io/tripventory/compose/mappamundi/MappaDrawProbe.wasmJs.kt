package io.tripventory.compose.mappamundi

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => {
    if (typeof location === 'undefined' || (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1')) return false;
    return Array.isArray(window.__tvMappaMovingDraws?.samples);
}""")
private external fun localDrawProbeEnabled(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => {
    if (typeof location === 'undefined' || (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1')) return;
    const state = window.__tvMappaMovingDraws;
    if (!state?.capturing || state.pending || !Array.isArray(state.samples) || state.samples.length >= 512) return;
    state.pending = true;
    requestAnimationFrame(t => {
        state.pending = false;
        if (window.__tvMappaMovingDraws === state && state.capturing && state.samples.length < 512) state.samples.push(t);
    });
}""")
private external fun recordLocalMovingDraw()

internal actual fun platformMappaDrawProbeEnabled(): Boolean = localDrawProbeEnabled()

// Called only by the locally enabled probe at the end of a changed Canvas draw.
// One sample at most per display frame, with no account, position or network data.
internal actual fun platformRecordMappaMovingDraw() = recordLocalMovingDraw()

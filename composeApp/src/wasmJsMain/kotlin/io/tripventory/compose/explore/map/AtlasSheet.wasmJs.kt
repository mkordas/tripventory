package io.tripventory.compose.explore.map

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal actual fun ImageBitmap.finished(): ImageBitmap = apply { asSkiaBitmap().setImmutable() }

internal actual val bundledFilesNeedNetwork: Boolean = true

@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun requestIdle(atMostMs: Int, block: () -> Unit) {
    js("globalThis.requestIdleCallback ? globalThis.requestIdleCallback(() => block(), { timeout: atMostMs }) : setTimeout(() => block(), 16)")
}

internal actual suspend fun whenIdle(atMostMs: Int) = suspendCancellableCoroutine { waiting ->
    requestIdle(atMostMs) { if (waiting.isActive) waiting.resume(Unit) }
}

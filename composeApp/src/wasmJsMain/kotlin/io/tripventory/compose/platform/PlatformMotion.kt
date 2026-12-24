package io.tripventory.compose

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches")
private external fun browserPrefersReducedMotion(): Boolean

internal actual fun platformPrefersReducedMotion(): Boolean = browserPrefersReducedMotion()

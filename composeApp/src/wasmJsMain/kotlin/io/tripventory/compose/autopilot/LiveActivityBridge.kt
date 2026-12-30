package io.tripventory.compose.autopilot

actual object LiveActivityBridge {
    actual val isSupported: Boolean = false
    actual fun update(snapshot: LiveActivitySnapshot) = Unit
    actual fun end() = Unit
}

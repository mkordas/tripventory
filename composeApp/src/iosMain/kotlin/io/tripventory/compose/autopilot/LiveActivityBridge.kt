package io.tripventory.compose.autopilot

/** iOS Live Activity bridge (Swift host subscribes to updates to drive ActivityKit when authorized). */
actual object LiveActivityBridge {
    actual val isSupported: Boolean = true
    var listener: ((LiveActivitySnapshot?) -> Unit)? = null
    actual fun update(snapshot: LiveActivitySnapshot) { listener?.invoke(snapshot) }
    actual fun end() { listener?.invoke(null) }
}

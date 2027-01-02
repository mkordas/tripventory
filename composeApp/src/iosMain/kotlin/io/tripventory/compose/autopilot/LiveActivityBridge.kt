package io.tripventory.compose.autopilot

/** iOS Live Activity bridge (Swift host subscribes to updates to drive ActivityKit when authorized). */
actual object LiveActivityBridge {
    /** False until a WidgetKit/ActivityKit host extension registers a live listener. */
    actual val isSupported: Boolean get() = listener != null
    var listener: ((LiveActivitySnapshot?) -> Unit)? = null
    actual fun update(snapshot: LiveActivitySnapshot) { listener?.invoke(snapshot) }
    actual fun end() { listener?.invoke(null) }
}

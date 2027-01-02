package io.tripventory.compose.autopilot

/** Android updates are routed through RoadTripLocationService foreground notification; listener receives latest state. */
actual object LiveActivityBridge {
    actual val isSupported: Boolean get() = listener != null
    @Volatile var listener: ((LiveActivitySnapshot?) -> Unit)? = null
    actual fun update(snapshot: LiveActivitySnapshot) { listener?.invoke(snapshot) }
    actual fun end() { listener?.invoke(null) }
}

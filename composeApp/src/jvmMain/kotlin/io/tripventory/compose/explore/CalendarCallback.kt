package io.tripventory.compose.explore

internal actual fun listenCalendar(state: String, receive: (String) -> Unit): () -> Unit = {}
internal actual val calendarCallbackSupported: Boolean = false

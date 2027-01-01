@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
package io.tripventory.compose.explore

import kotlin.js.js

internal actual fun listenCalendar(state: String, receive: (String) -> Unit): () -> Unit = js("""(() => {
    const channel = new BroadcastChannel("tripventory-calendar-" + state);
    channel.onmessage = event => {
        if (event.origin === location.origin && typeof event.data === "string") {
            channel.close();
            receive(event.data);
        }
    };
    return () => channel.close();
})()""")
internal actual val calendarCallbackSupported: Boolean = true

package io.tripventory.compose.flight.journey

import io.ktor.client.engine.js.JsError

// Ktor's pinned Wasm commonFetch wraps a rejected browser fetch promise as
// Error("Fail to fetch", JsError(reason)). No generic Error, parsing failure,
// HTTP denial or coroutine cancellation may inherit the offline exception.
internal actual fun isRejectedJourneyTransport(error: Throwable): Boolean =
    error is Error && error.message == "Fail to fetch" && error.cause is JsError

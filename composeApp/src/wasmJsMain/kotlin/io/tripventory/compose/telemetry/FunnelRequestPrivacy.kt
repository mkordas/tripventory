package io.tripventory.compose.telemetry

import io.ktor.client.fetchOptions
import io.ktor.client.request.HttpRequestBuilder
import kotlin.js.toJsString

/** Ktor Wasm applies these options after engine defaults and before the browser fetch. */
internal actual fun HttpRequestBuilder.applyFunnelPrivacy() {
    fetchOptions {
        credentials = "omit".toJsString()
        referrer = ""
        referrerPolicy = "no-referrer".toJsString()
        redirect = "error".toJsString()
        cache = "no-store".toJsString()
    }
}

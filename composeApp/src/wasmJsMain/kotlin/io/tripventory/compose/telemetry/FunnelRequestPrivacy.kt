package io.tripventory.compose.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.fetchOptions
import io.ktor.client.request.HttpRequestBuilder
import kotlin.js.toJsString

internal actual fun createFunnelHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(configure)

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

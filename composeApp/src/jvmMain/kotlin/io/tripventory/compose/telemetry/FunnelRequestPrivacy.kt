package io.tripventory.compose.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.request.HttpRequestBuilder

internal actual fun createFunnelHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(configure)

// Dedicated native client does not install cookie/auth/referrer or retry plugins.
internal actual fun HttpRequestBuilder.applyFunnelPrivacy() = Unit

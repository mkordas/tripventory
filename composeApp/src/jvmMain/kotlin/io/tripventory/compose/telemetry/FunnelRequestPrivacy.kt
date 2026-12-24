package io.tripventory.compose.telemetry

import io.ktor.client.request.HttpRequestBuilder

// Dedicated native client does not install cookie/auth/referrer or retry plugins.
internal actual fun HttpRequestBuilder.applyFunnelPrivacy() = Unit

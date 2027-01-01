package io.tripventory.compose

// Wasm's kotlinx-datetime distribution has no named-zone database by default.
internal actual fun browserAirportClock(epochMillis: Double, zoneId: String): String? =
    io.tripventory.shared.deals.readBrowserAirportClock(epochMillis, zoneId).ifEmpty { null }

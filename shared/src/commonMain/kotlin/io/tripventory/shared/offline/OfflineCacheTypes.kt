package io.tripventory.shared.offline

internal data class FlightRecovery(
    val key: String,
    val encoded: String,
    val sourceAttempts: Map<String, Long> = emptyMap(),
    val expectedSources: Map<String, String> = emptyMap(),
)

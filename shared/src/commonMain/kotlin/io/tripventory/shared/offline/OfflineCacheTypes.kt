package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.GenerationReceiptOutcome

internal data class FlightRecovery(
    val key: String,
    val encoded: String,
    val sourceAttempts: Map<String, Long> = emptyMap(),
    val expectedSources: Map<String, String> = emptyMap(),
)

internal data class PeriodIndexWitness(val encoded: String, val manifest: String,
    val receipt: suspend () -> GenerationReceiptOutcome, val failureRevision: Long)

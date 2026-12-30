package io.tripventory.compose.flight.journey

// Native transports already report typed I/O or timeout failures through the shared policy.
internal actual fun isRejectedJourneyTransport(error: Throwable): Boolean = false

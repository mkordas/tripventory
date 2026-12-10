package io.tripventory.compose

/** True only when running against a local development host/backend (never in production). */
expect fun platformIsDevEnvironment(): Boolean

/** Reloads the current page in browser targets; no-op on native platforms. */
expect fun platformReloadPage()

/**
 * Subscribes to a Server-Sent Events stream for local dev status updates.
 * Returns a cleanup callback that closes the underlying connection.
 */
expect fun platformSubscribeDevEvents(
    url: String,
    onMessage: (String) -> Unit,
    onDisconnected: () -> Unit
): () -> Unit

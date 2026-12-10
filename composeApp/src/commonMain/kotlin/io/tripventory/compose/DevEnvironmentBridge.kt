package io.tripventory.compose

/**
 * Best-effort hint that the app targets a local development host. NOT a production guard: native targets derive it from
 * a hard-coded API URL. The badge stays hidden unless the backend serves `/api/v1/dev/status`, which only the `local`
 * Spring profile registers.
 */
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

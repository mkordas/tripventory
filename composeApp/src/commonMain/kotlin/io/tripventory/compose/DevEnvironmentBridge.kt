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

/** Local-browser test evidence of real Compose layout for allowlisted Overview and collection actions, independent of the accessibility mirror.
 * No application data is recorded, and other targets are no-ops. A non-positive size clears the tag. */
internal expect fun platformRecordOverviewDisclosureLayout(
    tag: String, x: Double, y: Double, width: Double, height: Double,
)


/** Local-browser evidence for the public National Parks choice only; no account or collection data. */
internal expect fun platformRecordNationalParksChoiceLayout(
    x: Double, y: Double, width: Double, height: Double,
)


/** Local-browser layout evidence for two fixed public catalogue suggestions used by the seasonal E2E. */
internal expect fun platformRecordSeasonalCollectionOptionLayout(
    publicEntityId: String, x: Double, y: Double, width: Double, height: Double,
)

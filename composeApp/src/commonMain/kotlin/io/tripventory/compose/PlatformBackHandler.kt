package io.tripventory.compose

import androidx.compose.runtime.Composable

/**
 * System back on Android; the handler composed last wins. A no-op elsewhere: the web has browser history
 * and iOS uses the in-app back buttons.
 */
@Composable
internal expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

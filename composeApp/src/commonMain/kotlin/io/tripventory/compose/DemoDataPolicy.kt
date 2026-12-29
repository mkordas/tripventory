package io.tripventory.compose

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Browser demo history is editable but does not grant app-generated export,
 * sharing, account administration or collection of the viewer's location.
 * This is a UI/device boundary, not a way to prevent manual copying or screenshots
 * of information already visible to an authenticated viewer.
 */
internal val LocalDemoPrivateActionsBlocked = staticCompositionLocalOf { false }

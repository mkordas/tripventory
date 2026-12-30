package io.tripventory.compose.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/** Native maps already own their touch gestures. Web supplies a scoped browser default-action guard. */
internal val LocalMapPinchRegion = staticCompositionLocalOf<@Composable (Modifier) -> Modifier> { { it } }

@Composable
internal fun Modifier.mapPinchRegion(): Modifier = LocalMapPinchRegion.current(this)

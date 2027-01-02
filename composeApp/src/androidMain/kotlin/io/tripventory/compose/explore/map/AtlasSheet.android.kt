package io.tripventory.compose.explore.map

import androidx.compose.ui.graphics.ImageBitmap

internal actual fun ImageBitmap.finished(): ImageBitmap = apply { prepareToDraw() }

internal actual val bundledFilesNeedNetwork: Boolean = false

internal actual suspend fun whenIdle(atMostMs: Int) = Unit

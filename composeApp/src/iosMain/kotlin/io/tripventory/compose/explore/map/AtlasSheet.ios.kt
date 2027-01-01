package io.tripventory.compose.explore.map

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap

internal actual fun ImageBitmap.finished(): ImageBitmap = apply { asSkiaBitmap().setImmutable() }

internal actual val bundledFilesNeedNetwork: Boolean = false

internal actual suspend fun whenIdle(atMostMs: Int) = Unit

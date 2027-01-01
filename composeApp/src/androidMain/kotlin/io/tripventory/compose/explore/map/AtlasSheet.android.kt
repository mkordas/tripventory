package io.tripventory.compose.explore.map

import androidx.compose.ui.graphics.ImageBitmap

internal actual fun ImageBitmap.finished(): ImageBitmap = apply { prepareToDraw() }

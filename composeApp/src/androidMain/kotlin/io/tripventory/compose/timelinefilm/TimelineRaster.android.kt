package io.tripventory.compose.timelinefilm

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap

internal actual fun ImageBitmap.replacePixels(argb: IntArray) = asAndroidBitmap().setPixels(argb, 0, width, 0, 0, width, height)

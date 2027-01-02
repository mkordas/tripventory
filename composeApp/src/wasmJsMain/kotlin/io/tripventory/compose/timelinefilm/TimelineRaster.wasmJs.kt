package io.tripventory.compose.timelinefilm

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun ImageBitmap.replacePixels(argb: IntArray) {
    check(asSkiaBitmap().installPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL), premultiplied(argb), width * 4)) { "No pixels" }
}

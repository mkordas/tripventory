package io.tripventory.compose.aircraft

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidReceiveMemoryWarningNotification

internal actual class AircraftSurface actual constructor(width: Int, height: Int) {
    private val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    private val bitmap = Bitmap().apply { allocPixels(info) }
    private val bytes = ByteArray(width * height * 4)
    actual val image: ImageBitmap = bitmap.asComposeImageBitmap()

    actual fun write(pixels: IntArray) {
        var o = 0
        for (i in 0 until bytes.size / 4) {
            val p = pixels[i]
            bytes[o] = p.toByte(); bytes[o + 1] = (p shr 8).toByte(); bytes[o + 2] = (p shr 16).toByte(); bytes[o + 3] = (p shr 24).toByte()
            o += 4
        }
        bitmap.installPixels(info, bytes, info.minRowBytes)
        bitmap.notifyPixelsChanged()
    }
}

@Composable
internal actual fun MemoryPressureEffect(onPressure: () -> Unit) {
    DisposableEffect(Unit) {
        val observer = NSNotificationCenter.defaultCenter.addObserverForName(
            UIApplicationDidReceiveMemoryWarningNotification, null, NSOperationQueue.mainQueue) { onPressure() }
        onDispose { NSNotificationCenter.defaultCenter.removeObserver(observer) }
    }
}

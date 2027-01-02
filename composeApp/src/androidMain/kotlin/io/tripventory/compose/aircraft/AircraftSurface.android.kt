package io.tripventory.compose.aircraft

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import java.nio.IntBuffer

internal actual class AircraftSurface actual constructor(width: Int, height: Int) {
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val bytes = IntArray(width * height)
    actual val image: ImageBitmap = bitmap.asImageBitmap()

    // The buffer of a bitmap holds red in its lowest byte. Copying it skips the multiplication that setPixels would do again.
    actual fun write(pixels: IntArray) {
        for (i in bytes.indices) {
            val p = pixels[i]
            bytes[i] = (p and 0xff00ff00.toInt()) or (p shr 16 and 0xff) or (p and 0xff shl 16)
        }
        bitmap.copyPixelsFromBuffer(IntBuffer.wrap(bytes))
    }
}

@Composable
internal actual fun MemoryPressureEffect(onPressure: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val pressure by rememberUpdatedState(onPressure)
    DisposableEffect(context) {
        val callbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) = pressure()
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Deprecated("Deprecated in Java") override fun onLowMemory() = pressure()
        }
        context.registerComponentCallbacks(callbacks)
        onDispose { context.unregisterComponentCallbacks(callbacks) }
    }
}

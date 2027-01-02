package io.tripventory.compose.aircraft

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/** A picture that premultiplied ARGB pixels can be written into again and again. No platform shader or graphics context is involved. */
internal expect class AircraftSurface(width: Int, height: Int) {
    val image: ImageBitmap
    fun write(pixels: IntArray)
}

/** Calls [onPressure] when the system runs short of memory. The web has no such signal. */
@Composable
internal expect fun MemoryPressureEffect(onPressure: () -> Unit)

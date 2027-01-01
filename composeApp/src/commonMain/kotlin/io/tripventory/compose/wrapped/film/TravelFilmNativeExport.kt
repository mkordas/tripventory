package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.shared.domain.wrapped.TravelFilmOutput

/** Native export uses a fresh instance of the same travel-film painter, never the moving preview. */
internal class TravelFilmNativeFrames(
    val output: TravelFilmOutput,
    val count: Int,
    private val painter: TravelFilmPainter,
    val microsAt: (Int) -> Long,
) {
    fun draw(index: Int, bitmap: ImageBitmap) {
        require(index in 0 until count)
        val canvas = Canvas(bitmap)
        val size = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
        val micros = microsAt(index)
        painter.drawGlobe(canvas, size, micros)
        painter.drawOver(canvas, size, micros)
    }
}

internal interface TravelFilmNativeExporter {
    fun supports(output: TravelFilmOutput): Boolean
    suspend fun export(
        name: String, share: Boolean, current: () -> Boolean,
        createFrames: () -> TravelFilmNativeFrames,
        onHandoff: () -> Unit, progress: (Int) -> Unit,
    ): Boolean
}

internal expect fun travelFilmNativeExporter(): TravelFilmNativeExporter?

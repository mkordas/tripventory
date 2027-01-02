package io.tripventory.compose.wrapped.film

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.shared.domain.wrapped.TravelFilmOutput

/** The frames of one finished, already redacted film. They come from an own painter, never from the moving preview. */
internal class FilmVideoFrames(
    val output: TravelFilmOutput, val count: Int, private val microsAt: (Int) -> Long, private val draw: (Canvas, Size, Long) -> Unit,
) {
    fun draw(index: Int, bitmap: ImageBitmap) {
        require(index in 0 until count)
        draw(Canvas(bitmap), Size(bitmap.width.toFloat(), bitmap.height.toFloat()), microsAt(index))
    }
}

/**
 * Makes a silent MP4 on this device and hands it to the system. The shape follows the native export of the Travel film in
 * #1258, so its host can serve both films with one adapter; there is no encoder here and none is duplicated.
 */
internal interface FilmVideoExporter {
    /** Whether this device makes exactly this size and frame rate. A smaller one is never chosen silently. */
    fun supports(output: TravelFilmOutput): Boolean

    /**
     * False when nothing was handed over. [current] is asked until the handover and turns false when the account, the film or the
     * screen is gone. Cancelling the coroutine removes the unfinished file.
     */
    suspend fun export(
        name: String, share: Boolean, current: () -> Boolean, createFrames: () -> FilmVideoFrames, onHandoff: () -> Unit, progress: (Int) -> Unit,
    ): Boolean
}

/**
 * The encoder that a platform has been cleared to use. Null on every platform today (TV-547, TV-553, TV-554), and then the
 * Studio offers no video on the device: only the cover and the project for a computer.
 */
internal val LocalFilmVideoExporter = staticCompositionLocalOf<FilmVideoExporter?> { null }

package io.tripventory.compose.globe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln

/** How the ground looks. Scene, camera and routes are the same in every style; a [theme] also brings its own colours and light. */
internal enum class GlobeStyle(val theme: GlobeTheme? = null) {
    /** Tripventory's own cartography: vector, light, always available. */
    ATLAS,
    /** NASA Blue Marble by day; the night side shows city lights. */
    SATELLITE,
    /** City lights everywhere, whatever the hour. */
    NIGHT(GlobeTheme.NIGHT),
    /** Sunlight everywhere under a bright sky. */
    DAY(GlobeTheme.DAY),
    /** The edge between day and night. */
    SUNSET(GlobeTheme.SUNSET);

    val palette: GlobePalette get() = theme?.palette ?: globePalette()
}

/** Equirectangular pictures of the Earth with their halved copies, because fragment programs get no automatic ones. */
internal class GlobeImagery(val day: List<ImageBitmap>, val lights: List<ImageBitmap>) {
    /** City lights at full size around one place; [left] and [top] are pixels of the whole picture at that size. */
    class CloseUp(val lights: ImageBitmap, val left: Int, val top: Int)

    companion object {
        private const val LEVELS = 4

        /** Loaded only when an imagery style is first chosen, then owned by the active globe. Null when the device cannot decode it: Atlas stays. */
        suspend fun load(): GlobeImagery? = try {
            val day = readBundledResourceBytes("files/globe/blue-marble.webp")
            val lights = readBundledResourceBytes("files/globe/city-lights.webp")
            withContext(Dispatchers.Default) {
                GlobeImagery(levels(day.decodeToImageBitmap()), levels(lightness(lights.decodeToImageBitmap())))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

        private const val TILE = 1125
        private const val COLUMNS = 12
        const val FINE_WIDTH = TILE * COLUMNS
        private const val FINE_HEIGHT = FINE_WIDTH / 2

        /** Reads only the squares around [centre]. Null when they cannot be read: the coarser picture of the whole Earth stays. */
        suspend fun closeUp(centre: GlobeVector): CloseUp? = try {
            val at = centre.toCoordinate()
            val perDegree = FINE_WIDTH / 360.0
            val high = (CLOSE_DEGREES * 2 * perDegree).toInt()
            val wide = (CLOSE_DEGREES * 2 * perDegree / cos(at.latitude * GlobeVector.RAD).coerceAtLeast(0.5)).toInt()
            val left = ((at.longitude + 180) * perDegree).toInt() - wide / 2
            val top = (((90 - at.latitude) * perDegree).toInt() - high / 2).coerceIn(0, FINE_HEIGHT - high)
            val target = ImageBitmap(wide, high, ImageBitmapConfig.Alpha8)
            val canvas = Canvas(target)
            for (row in top / TILE..(top + high - 1) / TILE) for (column in left.floorDiv(TILE)..(left + wide - 1).floorDiv(TILE)) {
                val bytes = readBundledResourceBytes("files/globe/lights/$row-${column.mod(COLUMNS)}.webp")
                withContext(Dispatchers.Default) {
                    val square = lightness(bytes.decodeToImageBitmap())
                    canvas.drawImage(square, Offset((column * TILE - left).toFloat(), (row * TILE - top).toFloat()), Paint().apply { blendMode = BlendMode.Src })
                }
            }
            CloseUp(target, left, top)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

        /** Half the height of a close-up. */
        private const val CLOSE_DEGREES = 13.0

        /** Level of detail at which one texel covers about one screen pixel under the camera. */
        fun levelOf(view: GlobeView, image: ImageBitmap): Double {
            val texelsPerRadian = image.width / (2 * PI)
            val pixelsPerRadian = view.focalPx / view.pose.range
            return (ln(texelsPerRadian / pixelsPerRadian) / ln(2.0) - 0.25).coerceIn(0.0, LEVELS - 1.0)
        }

        private fun levels(full: ImageBitmap): List<ImageBitmap> =
            generateSequence(full) { scaled(it, it.width / 2, it.height / 2, it.config, null) }.take(LEVELS).toList()

        /** One byte per pixel instead of four. */
        private fun lightness(image: ImageBitmap): ImageBitmap {
            val toAlpha = ColorMatrix(floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f))
            return scaled(image, image.width, image.height, ImageBitmapConfig.Alpha8, ColorFilter.colorMatrix(toAlpha))
        }

        private fun scaled(source: ImageBitmap, width: Int, height: Int, config: ImageBitmapConfig, filter: ColorFilter?): ImageBitmap {
            val target = ImageBitmap(width, height, config)
            // Exactly half size with linear sampling averages each block of four.
            val paint = Paint().apply { colorFilter = filter; filterQuality = FilterQuality.Low; blendMode = BlendMode.Src }
            Canvas(target).drawImageRect(
                source, IntOffset.Zero, IntSize(source.width, source.height), IntOffset.Zero, IntSize(width, height), paint,
            )
            return target
        }
    }
}

package io.tripventory.compose.motion.encoder

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import io.tripventory.compose.motion.CollectorFrame
import io.tripventory.compose.motion.CollectorLayout
import io.tripventory.compose.motion.CollectorLayoutTokens
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.PlacedShape
import io.tripventory.compose.motion.ShapeRole
import io.tripventory.compose.motion.drawCollectorCard
import java.io.File
import kotlin.math.abs

/** Real common Collector paint plus a twelve-bit frame index to detect repeated or shifted frames. */
@RequiresApi(29)
internal class CollectorProbe(private val pump: MotionFramePump) {
    private val profile = pump.profile
    private val size = Size(profile.width.toFloat(), profile.height.toFloat())
    private val safe = MotionSafeArea.REELS_V1.bounds(size)
    private val track = Rect(safe.left, safe.center.y, safe.right, safe.center.y + 120f)
    private val palette = CollectorPalette(Color(0xFF11213B), Color(0xFF081322), Color(0xFF36E4AC))
    private val layout = CollectorLayout(
        emptyList(), listOf(PlacedShape(ShapeRole.TRACK, track, 20f), PlacedShape(ShapeRole.FILL, track, 20f)),
        CollectorLayoutTokens.scale(size.width),
    )
    private val checkpoints = listOf(0, 1, pump.frames / 2, pump.frames - 2, pump.frames - 1)
    private val expected = mutableMapOf<Int, List<Int>>()

    fun draw(scope: DrawScope, frame: Int) = with(scope) {
        drawCollectorCard(palette, layout, CollectorFrame.at(frame, pump.frames, CollectorMotion.STANDARD))
        for (i in 0 until 12) {
            val color = if (frame and (1 shl i) == 0) Color.Black else Color.White
            drawRect(color, marker(i), Size(80f, 80f))
        }
    }

    private fun marker(i: Int) = Offset(safe.left + i * 120f, safe.top + 240f)

    fun capture(frame: Int, bitmap: Bitmap) {
        if (frame in checkpoints) expected[frame] = sample(bitmap)
    }

    private fun sample(bitmap: Bitmap): List<Int> {
        check(bitmap.width == profile.width && bitmap.height == profile.height)
        return buildList {
            for (i in 0 until 12) {
                val pos = marker(i)
                add(bitmap.getPixel(pos.x.toInt() + 40, pos.y.toInt() + 40))
            }
            for (i in 1..9 step 2) {
                val x = (track.left + track.width * i / 11).toInt()
                add(bitmap.getPixel(x, track.center.y.toInt()))
                add(bitmap.getPixel(x, safe.bottom.toInt()))
            }
        }
    }

    fun verify(file: File, checkActive: () -> Unit): Int {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            check(extractor.trackCount == 1)
            val trackFormat = extractor.getTrackFormat(0)
            check(trackFormat.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_AVC)
            check(trackFormat.getInteger(MediaFormat.KEY_WIDTH) == profile.width)
            check(trackFormat.getInteger(MediaFormat.KEY_HEIGHT) == profile.height)
            val duration = trackFormat.getLong(MediaFormat.KEY_DURATION)
            check(abs(duration - pump.timeUs(pump.frames)) <= 1_000)
            extractor.selectTrack(0)
            for (i in 0 until pump.frames) {
                checkActive()
                check(extractor.sampleTrackIndex == 0)
                pump.verifySample(i, extractor.sampleTime)
                check(extractor.advance() == (i < pump.frames - 1))
            }
        } finally {
            extractor.release()
        }
        val decoder = MediaMetadataRetriever()
        var worst = 0
        try {
            decoder.setDataSource(file.absolutePath)
            for (frame in checkpoints) {
                checkActive()
                val bitmap = checkNotNull(decoder.getFrameAtIndex(frame))
                try {
                    val decoded = sample(bitmap)
                    expected.getValue(frame).forEachIndexed { index, rgb ->
                        for (shift in 0..16 step 8) {
                            val delta = (rgb shr shift and 255) - (decoded[index] shr shift and 255)
                            worst = maxOf(worst, abs(delta))
                        }
                    }
                    check(worst <= 24) { "Decoded sample mismatch" }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            decoder.release()
        }
        return worst
    }
}

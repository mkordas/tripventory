package io.tripventory.compose.motion.editorial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionPlaybackEffect
import io.tripventory.compose.motion.MotionPlaybackState
import io.tripventory.compose.motion.motionPreviewLayers
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.shared.domain.motion.MotionLimits

/** Live 30 fps vector playback for an imported editorial MotionScript v1 preset. */
@Composable
internal fun EditorialMotionLegacyPlayer(
    preparation: EditorialPreviewPreparation.LegacyReady,
    previewHeightLimit: Dp? = null,
) {
    val strings = LocalUiStrings.current
    val script = preparation.script
    val timeline = preparation.timeline
    val snapshot = preparation.snapshot
    val registry = preparation.registry
    val factIndex = remember(snapshot) { snapshot.facts.associateBy { it.id } }
    val lifecycle = rememberMotionAppLifecycle()
    val playback = remember(script, timeline.totalFrames) {
        MotionPlaybackState(timeline.totalFrames, MotionLimits.FPS)
    }
    MotionPlaybackEffect(playback, lifecycle = lifecycle, enabled = timeline.totalFrames > 0)
    val ratio = script.format.width.toFloat() / script.format.height.toFloat()
    val maxWidth = previewHeightLimit?.times(ratio) ?: 400.dp

    Column(
        modifier = Modifier.fillMaxWidth().testTag("motion-v1-player"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.widthIn(max = maxWidth).fillMaxWidth().aspectRatio(ratio),
        ) {
            Canvas(Modifier.fillMaxSize().testTag("motion-preview")) {
                drawRect(Color(0xFF06222E))
                motionPreviewLayers(timeline.activeAt(playback.frame), reduced = false).forEach { (active, opacity) ->
                    val input = MotionFrameInput.of(
                        active.copy(opacityPermille = 1000),
                        script.format,
                        script.locale,
                        script.seed,
                        snapshot,
                        CollectorMotion.STANDARD,
                        factIndex,
                    )
                    if (opacity == 1000) registry.draw(this, input)
                    else if (opacity > 0) drawLegacyLayer(opacity) { registry.draw(this, input) }
                }
            }
        }
        key(playback) {
            Button(
                onClick = { playback.togglePlay() },
                modifier = Modifier.testTag(if (playback.playing) "motion-pause" else "motion-play"),
            ) {
                Text(
                    strings.text(if (playback.playing) UiTextMotion.PAUSE else UiTextMotion.PLAY),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private fun DrawScope.drawLegacyLayer(opacity: Int, draw: DrawScope.() -> Unit) {
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(0f, 0f, size.width, size.height), Paint().apply { alpha = opacity / 1000f })
        try {
            draw()
        } finally {
            canvas.restore()
        }
    }
}

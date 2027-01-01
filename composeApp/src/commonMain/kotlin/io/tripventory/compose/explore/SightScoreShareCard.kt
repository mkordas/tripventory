package io.tripventory.compose.explore

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.PlaceArtRasterizer
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.encodePng
import io.tripventory.compose.founder.founderByline
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.art.PlaceArtDrawing
import kotlinx.coroutines.launch

/** Public catalogue inputs only: never a user identifier, a visit, a personal weight or a photo. */
@Composable
internal fun SightScoreShareCard(name: String, artKey: String?, published: PublishedSightScore) {
    val store = LocalPlaceArtStore.current
    val current = remember(artKey, store) { Any() }
    val result by produceState<Pair<Any, PlaceArtDrawing?>?>(null, current) {
        value = current to store.get(artKey)
    }
    val art = result?.takeIf { it.first === current }?.second ?: return
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer()
    val save = rememberSaveBinaryFile()
    val scope = rememberCoroutineScope()
    var busy by remember(name, art, published) { mutableStateOf(false) }
    var saved by remember(name, art, published) { mutableStateOf<Boolean?>(null) }
    TextButton(enabled = !busy, modifier = Modifier.testTag("sight-score-share-card"), onClick = {
        busy = true
        saved = null
        scope.launch {
            try {
                saved = cancellableRunCatching {
                    val score = published.score
                    val image = renderScoreCard(
                        name, strings.text(UiTextWorld.SIGHT_SCORE_TITLE), founderByline(strings), score.display(strings),
                        SightScoreDimension.entries.map { strings.text(it.labelKey()) to score.display(strings, it) },
                        art, measurer,
                    )
                    encodePng(image)?.let { save("tripventory-score.png", "image/png", it, false) } == true
                }.getOrDefault(false)
            } finally {
                busy = false
            }
        }
    }) {
        Text(strings.text(UiTextWorld.SIGHT_SCORE_SAVE_CARD))
    }
    saved?.let { ok ->
        Text(strings.text(if (ok) UiTextWorld.SIGHT_SCORE_CARD_SAVED else UiTextWorld.SIGHT_SCORE_CARD_FAILED),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sight-score-share-result"))
    }
}

private fun renderScoreCard(
    name: String,
    title: String,
    byline: String,
    overall: String,
    dimensions: List<Pair<String, String>>,
    art: PlaceArtDrawing,
    measurer: TextMeasurer,
): ImageBitmap {
    val width = 768
    val height = 960
    val density = Density(1f, 1f)
    val size = Size(width.toFloat(), height.toFloat())
    val bitmap = ImageBitmap(width, height)
    val original = PlaceArtRasterizer.renderDrawing(art, InkState.INKED, 352)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), size) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF171E2D), Color(0xFF0D111B))))
        drawRoundRect(Color(0xFF243049), Offset(48f, 48f), Size(672f, 864f), CornerRadius(34f))
        drawImage(original, topLeft = Offset(208f, 80f))
        val paper = Color(0xFFF2F4FF)
        val accent = Color(0xFFEAC780)
        fun text(value: String, sizeSp: Int, x: Float, y: Float, maxWidth: Int,
                 color: Color = paper, lines: Int = 1, bold: Boolean = false) {
            val layout = measurer.measure(
                AnnotatedString(value),
                style = TextStyle(color = color, fontSize = sizeSp.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium),
                overflow = TextOverflow.Ellipsis, maxLines = lines, constraints = Constraints(maxWidth = maxWidth),
                density = density,
            )
            drawText(layout, topLeft = Offset(x, y))
        }
        text(name, 43, 82f, 452f, 604, lines = 2, bold = true)
        text(title, 23, 82f, 561f, 465, accent)
        text(byline, 19, 82f, 595f, 465)
        text(overall, 54, 555f, 551f, 130, accent, bold = true)
        dimensions.forEachIndexed { index, (label, score) ->
            val y = 647f + 45f * index
            text(label, 22, 82f, y, 470)
            text(score, 24, 592f, y, 92, bold = true)
        }
    }
    return bitmap
}

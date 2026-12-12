package io.tripventory.compose.motion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/** Place inside a box sized to [layout]. The canvas shares its text positions with the selectable preview. */
@Composable
internal fun CollectorPreviewContent(palette: CollectorPalette, layout: CollectorLayout, frame: CollectorFrame = CollectorFrame.Still) {
    val density = LocalDensity.current
    Canvas(Modifier.fillMaxSize()) { drawCollectorCard(palette, layout, frame, drawTexts = false) }
    layout.texts.forEach { text ->
        BasicText(
            text.text, style = text.style, maxLines = text.maxLines, overflow = CollectorTextTokens.Overflow,
            modifier = Modifier.offset { IntOffset(text.x.roundToInt(), text.y.roundToInt()) }.width(with(density) { text.width.toDp() })
        )
    }
}

package io.tripventory.compose.aviation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.encodePng
import io.tripventory.compose.rememberSaveBinaryFile
import kotlinx.coroutines.launch

/** Explicit local PNG export. No journey, account, tail, timestamp or location metadata. */
@Composable
internal fun AviationStory(title: String, subtitle: String, aircraft: String?, accent: Color) {
    val measurer = rememberTextMeasurer()
    val save = rememberSaveBinaryFile()
    val scope = rememberCoroutineScope()
    var result by remember(title, subtitle) { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    TextButton(enabled = !busy, onClick = {
        busy = true
        scope.launch {
            try {
                result = cancellableRunCatching {
                    val image = renderAviationStory(measurer, title, subtitle, aircraft, accent)
                    encodePng(image)?.let { save("Tripventory-Aviation.png", "image/png", it, false) } == true
                }.getOrDefault(false)
            } finally { busy = false }
        }
    }, modifier = Modifier.testTag("aviation-export")) {
        Text(journalText("export"))
    }
    result?.let { Text(journalText(if (it) "saved" else "error"), style = MaterialTheme.typography.labelMedium) }
}

internal fun renderAviationStory(
    measurer: TextMeasurer, title: String, subtitle: String, aircraft: String?, accent: Color,
): ImageBitmap {
    val bitmap = ImageBitmap(1080, 1920)
    val profile = aircraft?.let { AircraftIllustrationProfile.forIcao(it) }
    val paper = Color(0xFFF0F3FA)
    CanvasDrawScope().draw(Density(1f, 1f), LayoutDirection.Ltr, Canvas(bitmap), Size(1080f, 1920f)) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF101522), Color(0xFF202A3C), Color(0xFF101522))))
        val origin = Offset(540f, 864f)
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .22f), Color.Transparent), origin, 500f), 500f, origin)
        for (r in listOf(168f, 336f, 444f)) drawCircle(accent.copy(alpha = .24f), r, origin, style = Stroke(2f))
        for (index in 0 until 72) {
            val angle = index * kotlin.math.PI / 36
            val v = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
            drawLine(accent, origin + v * 444f, origin + v * (if (index % 6 == 0) 466f else 452f), 2f)
        }
        if (profile != null) {
            drawAircraftPlanform(profile, origin, 379f, accent, paper, Color(0xFF9AABC6), true, 28f)
        } else {
            drawCircle(accent, 36f, origin)
            drawArc(paper, -140f, 280f, false, Offset(375f, 699f), Size(330f, 330f), style = Stroke(9f))
        }
        fun line(text: String, y: Float, font: Int, ink: Color, lines: Int = 1) {
            val layout = measurer.measure(
                AnnotatedString(text), style = TextStyle(color = ink, fontSize = font.sp, fontWeight = FontWeight.SemiBold),
                constraints = Constraints(maxWidth = 900), maxLines = lines, overflow = TextOverflow.Ellipsis,
                density = Density(1f, 1f),
            )
            drawText(layout, topLeft = Offset((1080f - layout.size.width) / 2f, y))
        }
        line("TRIPVENTORY", 218f, 40, accent)
        line(title, 1384f, 72, paper, 2)
        line(subtitle, 1600f, 38, accent, 2)
    }
    return bitmap
}

package io.tripventory.compose.countryprofile

import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.LocalUiStrings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.shared.countryprofile.CardCashBand
import io.tripventory.shared.countryprofile.DrivingSide
import io.tripventory.shared.countryprofile.MeasurementInfoDto
import io.tripventory.shared.countryprofile.TapWaterVerdict

/**
 * Custom vector artwork for all 8 owner sign-off essentials (§9).
 * Crisp optical weight, dark-atlas palette, non-color geometric cues, and localized screen-reader descriptions.
 */

@Composable
internal fun TapWaterGraphic(
    verdict: TapWaterVerdict,
    a11yLabel: String,
    modifier: Modifier = Modifier.size(48.dp),
) {
    val accent = when (verdict) {
        TapWaterVerdict.SAFE_TO_DRINK -> Color(0xFF48B591)
        TapWaterVerdict.BOIL_FIRST -> Color(0xFFFFB96D)
        TapWaterVerdict.BOTTLED_ONLY, TapWaterVerdict.DO_NOT_USE -> Color(0xFFEF7A7A)
        else -> Color(0xFF9AA7C0)
    }
    Canvas(modifier.semantics { contentDescription = a11yLabel }) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.055f, cap = StrokeCap.Round)
        when (verdict) {
            TapWaterVerdict.SAFE_TO_DRINK -> {
                // Faucet spout + drop + faceted glass
                drawLine(accent, Offset(w * 0.25f, h * 0.16f), Offset(w * 0.56f, h * 0.16f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
                drawLine(accent, Offset(w * 0.56f, h * 0.16f), Offset(w * 0.56f, h * 0.28f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
                drawCircle(accent, radius = w * 0.045f, center = Offset(w * 0.56f, h * 0.40f))
                val glass = Path().apply {
                    moveTo(w * 0.30f, h * 0.48f)
                    lineTo(w * 0.72f, h * 0.48f)
                    lineTo(w * 0.65f, h * 0.88f)
                    lineTo(w * 0.37f, h * 0.88f)
                    close()
                }
                drawPath(glass, accent.copy(alpha = 0.24f))
                drawPath(glass, accent, style = stroke)
            }
            TapWaterVerdict.BOIL_FIRST -> {
                // Kettle silhouette + steam waves
                val kettle = Path().apply {
                    moveTo(w * 0.24f, h * 0.52f)
                    lineTo(w * 0.72f, h * 0.52f)
                    lineTo(w * 0.76f, h * 0.84f)
                    lineTo(w * 0.20f, h * 0.84f)
                    close()
                }
                drawPath(kettle, accent.copy(alpha = 0.22f))
                drawPath(kettle, accent, style = stroke)
                drawLine(accent, Offset(w * 0.72f, h * 0.60f), Offset(w * 0.88f, h * 0.48f), strokeWidth = w * 0.055f, cap = StrokeCap.Round)
                listOf(0.36f, 0.48f, 0.60f).forEach { sx ->
                    val steam = Path().apply {
                        moveTo(w * sx, h * 0.42f)
                        quadraticTo(w * (sx + 0.06f), h * 0.30f, w * sx, h * 0.18f)
                    }
                    drawPath(steam, accent, style = Stroke(width = w * 0.045f, cap = StrokeCap.Round))
                }
            }
            TapWaterVerdict.BOTTLED_ONLY, TapWaterVerdict.DO_NOT_USE -> {
                // Sealed bottle silhouette
                drawRoundRect(accent, Offset(w * 0.40f, h * 0.12f), Size(w * 0.20f, h * 0.10f), CornerRadius(w * 0.03f))
                val bottle = Path().apply {
                    moveTo(w * 0.42f, h * 0.22f)
                    lineTo(w * 0.58f, h * 0.22f)
                    lineTo(w * 0.68f, h * 0.38f)
                    lineTo(w * 0.68f, h * 0.86f)
                    lineTo(w * 0.32f, h * 0.86f)
                    lineTo(w * 0.32f, h * 0.38f)
                    close()
                }
                drawPath(bottle, accent.copy(alpha = 0.22f))
                drawPath(bottle, accent, style = stroke)
                drawRect(accent.copy(alpha = 0.55f), Offset(w * 0.32f, h * 0.54f), Size(w * 0.36f, h * 0.16f))
            }
            TapWaterVerdict.UNKNOWN -> {
                // Water drop holding a question mark: we could not verify it either way.
                val drop = Path().apply {
                    moveTo(w * 0.50f, h * 0.06f)
                    cubicTo(w * 0.60f, h * 0.26f, w * 0.84f, h * 0.40f, w * 0.84f, h * 0.62f)
                    cubicTo(w * 0.84f, h * 0.81f, w * 0.69f, h * 0.94f, w * 0.50f, h * 0.94f)
                    cubicTo(w * 0.31f, h * 0.94f, w * 0.16f, h * 0.81f, w * 0.16f, h * 0.62f)
                    cubicTo(w * 0.16f, h * 0.40f, w * 0.40f, h * 0.26f, w * 0.50f, h * 0.06f)
                    close()
                }
                drawPath(drop, accent.copy(alpha = 0.20f))
                drawPath(drop, accent, style = stroke)
                val mark = Path().apply {
                    moveTo(w * 0.39f, h * 0.51f)
                    cubicTo(w * 0.39f, h * 0.36f, w * 0.63f, h * 0.36f, w * 0.63f, h * 0.51f)
                    cubicTo(w * 0.63f, h * 0.60f, w * 0.50f, h * 0.61f, w * 0.50f, h * 0.70f)
                }
                drawPath(mark, Color(0xFFDCE4FF), style = Stroke(width = w * 0.075f, cap = StrokeCap.Round))
                drawCircle(Color(0xFFDCE4FF), radius = w * 0.045f, center = Offset(w * 0.50f, h * 0.82f))
            }
            else -> {
                drawCircle(accent, radius = w * 0.34f, style = stroke)
                drawLine(accent, Offset(w * 0.50f, h * 0.32f), Offset(w * 0.50f, h * 0.56f), strokeWidth = w * 0.06f, cap = StrokeCap.Round)
                drawCircle(accent, radius = w * 0.04f, center = Offset(w * 0.50f, h * 0.69f))
            }
        }
    }
}

/** Technical front-view power socket drawing real pin geometry per IEC type. */
@Composable
internal fun PowerSocketGraphic(
    socketType: String,
    compatible: Boolean,
    modifier: Modifier = Modifier.size(48.dp),
) {
    val norm = socketType.trim().uppercase()
    val plateColor = Color(0xFF28344B)
    val rimColor = if (compatible) Color(0xFF48B591) else Color(0xFF9CAED2)
    val holeColor = Color(0xFF0A0F1A)
    val description = LocalUiStrings.current.text(UiTextWorld.A11Y_SOCKET_TYPE, norm)

    Canvas(modifier.semantics { contentDescription = description }) {
        val w = size.width
        val h = size.height
        val c = Offset(w / 2f, h / 2f)
        drawRoundRect(plateColor, Offset(w * 0.08f, h * 0.08f), Size(w * 0.84f, h * 0.84f), CornerRadius(w * 0.18f))
        drawRoundRect(rimColor, Offset(w * 0.08f, h * 0.08f), Size(w * 0.84f, h * 0.84f), CornerRadius(w * 0.18f), style = Stroke(width = w * 0.032f))
        when (norm) {
            "A", "B" -> {
                // Vertical flat blades (+ optional bottom ground pin for B)
                drawRect(holeColor, Offset(w * 0.30f, h * 0.30f), Size(w * 0.09f, h * 0.28f))
                drawRect(holeColor, Offset(w * 0.61f, h * 0.32f), Size(w * 0.09f, h * 0.24f))
                if (norm == "B") {
                    drawCircle(holeColor, radius = w * 0.075f, center = Offset(w * 0.50f, h * 0.72f))
                }
            }
            "G" -> {
                // UK rectangular triangular layout (vertical top earth, horizontal bottom L/N)
                drawRect(holeColor, Offset(w * 0.455f, h * 0.22f), Size(w * 0.09f, h * 0.20f))
                drawRect(holeColor, Offset(w * 0.24f, h * 0.60f), Size(w * 0.18f, h * 0.09f))
                drawRect(holeColor, Offset(w * 0.58f, h * 0.60f), Size(w * 0.18f, h * 0.09f))
            }
            "I" -> {
                // AU/NZ angled flat blades + vertical ground
                val left = Path().apply {
                    moveTo(w * 0.30f, h * 0.30f); lineTo(w * 0.36f, h * 0.26f)
                    lineTo(w * 0.45f, h * 0.44f); lineTo(w * 0.39f, h * 0.48f); close()
                }
                val right = Path().apply {
                    moveTo(w * 0.70f, h * 0.30f); lineTo(w * 0.64f, h * 0.26f)
                    lineTo(w * 0.55f, h * 0.44f); lineTo(w * 0.61f, h * 0.48f); close()
                }
                drawPath(left, holeColor)
                drawPath(right, holeColor)
                drawRect(holeColor, Offset(w * 0.46f, h * 0.62f), Size(w * 0.08f, h * 0.18f))
            }
            "L", "J", "N", "H" -> {
                drawCircle(holeColor, radius = w * 0.075f, center = Offset(w * 0.30f, h * 0.50f))
                drawCircle(holeColor, radius = w * 0.075f, center = Offset(w * 0.70f, h * 0.50f))
                val midY = if (norm == "L") h * 0.50f else h * 0.66f
                drawCircle(holeColor, radius = w * 0.065f, center = Offset(w * 0.50f, midY))
            }
            "D", "M" -> {
                drawCircle(holeColor, radius = w * 0.11f, center = Offset(w * 0.50f, h * 0.31f))
                drawCircle(holeColor, radius = w * 0.08f, center = Offset(w * 0.31f, h * 0.65f))
                drawCircle(holeColor, radius = w * 0.08f, center = Offset(w * 0.69f, h * 0.65f))
            }
            else -> {
                // C / E / F round European recess
                if (norm == "F" || norm == "E") {
                    drawCircle(Color(0xFF1A2233), radius = w * 0.30f, center = c)
                    drawCircle(rimColor.copy(alpha = 0.45f), radius = w * 0.30f, center = c, style = Stroke(width = w * 0.025f))
                }
                drawCircle(holeColor, radius = w * 0.058f, center = Offset(w * 0.33f, h * 0.50f))
                drawCircle(holeColor, radius = w * 0.058f, center = Offset(w * 0.67f, h * 0.50f))
                if (norm == "E") {
                    drawCircle(rimColor, radius = w * 0.05f, center = Offset(w * 0.50f, h * 0.31f))
                }
                if (norm == "F") {
                    drawRect(rimColor, Offset(w * 0.45f, h * 0.21f), Size(w * 0.10f, h * 0.05f))
                    drawRect(rimColor, Offset(w * 0.45f, h * 0.74f), Size(w * 0.10f, h * 0.05f))
                }
            }
        }
    }
}

/** Payment card + folded banknote split graphic representing card vs cash reality. */
@Composable
internal fun CardCashGraphic(
    band: CardCashBand,
    a11yLabel: String,
    modifier: Modifier = Modifier.size(width = 64.dp, height = 38.dp),
) {
    val cardWeight = when (band) {
        CardCashBand.CARD_USUALLY_ENOUGH -> 1f
        CardCashBand.CARD_PLUS_CASH_BACKUP -> 0.85f
        CardCashBand.ALWAYS_CARRY_CASH -> 0.35f
        else -> 0.5f
    }
    val cashWeight = when (band) {
        CardCashBand.CARD_USUALLY_ENOUGH -> 0.32f
        CardCashBand.CARD_PLUS_CASH_BACKUP -> 0.78f
        CardCashBand.ALWAYS_CARRY_CASH -> 1f
        else -> 0.5f
    }
    val brand = Color(0xFF879CF3)
    val cashGreen = Color(0xFF48B591)

    Canvas(modifier.semantics { contentDescription = a11yLabel }) {
        val w = size.width
        val h = size.height
        // Card on left
        drawRoundRect(brand.copy(alpha = 0.18f + 0.55f * cardWeight), Offset(w * 0.04f, h * 0.16f), Size(w * 0.42f, h * 0.68f), CornerRadius(w * 0.06f))
        drawRoundRect(brand.copy(alpha = 0.35f + 0.65f * cardWeight), Offset(w * 0.04f, h * 0.16f), Size(w * 0.42f, h * 0.68f), CornerRadius(w * 0.06f), style = Stroke(width = 1.4.dp.toPx()))
        drawRect(Color(0xFF101522).copy(alpha = 0.65f), Offset(w * 0.04f, h * 0.34f), Size(w * 0.42f, h * 0.14f))
        // Banknote on right
        drawRoundRect(cashGreen.copy(alpha = 0.16f + 0.50f * cashWeight), Offset(w * 0.54f, h * 0.22f), Size(w * 0.42f, h * 0.56f), CornerRadius(w * 0.04f))
        drawRoundRect(cashGreen.copy(alpha = 0.35f + 0.65f * cashWeight), Offset(w * 0.54f, h * 0.22f), Size(w * 0.42f, h * 0.56f), CornerRadius(w * 0.04f), style = Stroke(width = 1.4.dp.toPx()))
        drawCircle(cashGreen.copy(alpha = 0.35f + 0.65f * cashWeight), radius = h * 0.13f, center = Offset(w * 0.75f, h * 0.50f))
    }
}

/**
 * Graphic-only driving side road diagram (§9.4).
 * Two lanes top-down, dashed centre line, traveller car moving upward in the correct lane,
 * opposing traffic moving downward. NEVER mirrored by UI language.
 */
@Composable
internal fun DrivingSideGraphic(
    side: DrivingSide,
    a11yLabel: String,
    modifier: Modifier = Modifier.size(width = 48.dp, height = 48.dp),
) {
    val roadBg = Color(0xFF151C2B)
    val dash = Color(0xFF8A98B5)
    val playerColor = Color(0xFF879CF3)
    val opposingColor = Color(0xFF5E6B84)

    Canvas(modifier.clip(RoundedCornerShape(10.dp)).semantics { contentDescription = a11yLabel }) {
        val w = size.width
        val h = size.height
        drawRect(roadBg)
        // Dashed centre line
        drawLine(
            color = dash,
            start = Offset(w * 0.50f, h * 0.06f),
            end = Offset(w * 0.50f, h * 0.94f),
            strokeWidth = w * 0.045f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(h * 0.14f, h * 0.10f), 0f),
        )
        if (side == DrivingSide.UNKNOWN) return@Canvas
        val playerLaneX = if (side == DrivingSide.LEFT) w * 0.26f else w * 0.74f
        val opposingLaneX = if (side == DrivingSide.LEFT) w * 0.74f else w * 0.26f
        // Upward arrow + highlighted traveller car
        val upArrow = Path().apply {
            moveTo(playerLaneX, h * 0.12f)
            lineTo(playerLaneX - w * 0.10f, h * 0.28f)
            lineTo(playerLaneX + w * 0.10f, h * 0.28f)
            close()
        }
        drawPath(upArrow, playerColor)
        drawRoundRect(
            color = playerColor,
            topLeft = Offset(playerLaneX - w * 0.11f, h * 0.36f),
            size = Size(w * 0.22f, h * 0.44f),
            cornerRadius = CornerRadius(w * 0.06f),
        )
        // Downward opposing traffic cue
        val downArrow = Path().apply {
            moveTo(opposingLaneX, h * 0.86f)
            lineTo(opposingLaneX - w * 0.09f, h * 0.70f)
            lineTo(opposingLaneX + w * 0.09f, h * 0.70f)
            close()
        }
        drawPath(downArrow, opposingColor)
        drawRoundRect(
            color = opposingColor.copy(alpha = 0.65f),
            topLeft = Offset(opposingLaneX - w * 0.10f, h * 0.20f),
            size = Size(w * 0.20f, h * 0.38f),
            cornerRadius = CornerRadius(w * 0.05f),
        )
    }
}

/** 5-step English practicality speech indicator (§9.7) — distinct from official language status. */
@Composable
internal fun EnglishPracticalityBars(
    band: Int?,
    a11yLabel: String,
    modifier: Modifier = Modifier,
) {
    val active = band?.coerceIn(1, 5) ?: 0
    val filled = when {
        active >= 4 -> Color(0xFF48B591)
        active == 3 -> Color(0xFF879CF3)
        active in 1..2 -> Color(0xFFFFB96D)
        else -> Color(0xFF4B5670)
    }
    Row(
        modifier = modifier.semantics { contentDescription = a11yLabel },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (step in 1..5) {
            Box(
                modifier = Modifier
                    .width(6.dp)
                    .height((8 + step * 3).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (step <= active) filled else Color(0xFF2B364D))
            )
        }
    }
}

/** Compact graphic-only measurement system strip showing ONLY unit symbols (§9.8). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MeasurementUnitsStrip(
    info: MeasurementInfoDto,
    modifier: Modifier = Modifier,
) {
    val items = listOf(info.distanceUnit, info.speedUnit, info.temperatureUnit, info.weightUnit, info.fuelUnit)
    FlowRow(
        modifier = modifier.fillMaxWidth().testTag("cp-measurement-units"),
        maxItemsInEachRow = 3,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEachIndexed { index, unit ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1A2233))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text(
                    text = unit,
                    modifier = Modifier.testTag("cp-unit-$index"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

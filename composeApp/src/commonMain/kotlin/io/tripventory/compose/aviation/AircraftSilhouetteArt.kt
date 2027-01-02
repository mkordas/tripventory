package io.tripventory.compose.aviation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.accent
import io.tripventory.compose.globe.GlobeAircraftShape
import io.tripventory.shared.domain.RarityTier
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Distinct 2D technical silhouette families for collector cards and the Aircraft Passport blueprint plate.
 * Reuses published proportions from [GlobeAircraftShape] and adds iconic planform/elevation profiles
 * such as delta-wing supersonics and double-deck airframes.
 */
internal enum class AircraftIllustrationProfile(
    val shape: GlobeAircraftShape,
    val isDelta: Boolean = false,
    val isQuadEngine: Boolean = false,
    val isDoubleDeck: Boolean = false,
    val isHump: Boolean = false,
    val isHighWing: Boolean = false,
    val isTTail: Boolean = false,
    val isRearEngine: Boolean = false,
    val isTurboprop: Boolean = false,
    val isLightProp: Boolean = false,
) {
    CONCORDE(GlobeAircraftShape.GENERIC_JET, isDelta = true),
    A380(GlobeAircraftShape.AIRBUS_A380, isQuadEngine = true, isDoubleDeck = true),
    B747(GlobeAircraftShape.BOEING_747, isQuadEngine = true, isHump = true),
    A340(GlobeAircraftShape.AIRBUS_A330, isQuadEngine = true),
    A350(GlobeAircraftShape.AIRBUS_A350),
    B787(GlobeAircraftShape.BOEING_787),
    B777(GlobeAircraftShape.BOEING_777),
    A330(GlobeAircraftShape.AIRBUS_A330),
    A220(GlobeAircraftShape.AIRBUS_A320),
    E_JET(GlobeAircraftShape.REGIONAL_JET),
    E2(GlobeAircraftShape.REGIONAL_JET),
    A320_NEO(GlobeAircraftShape.AIRBUS_A320),
    A320(GlobeAircraftShape.AIRBUS_A320),
    CLASSIC(GlobeAircraftShape.BOEING_737),
    MAX(GlobeAircraftShape.BOEING_737),
    B757(GlobeAircraftShape.GENERIC_JET),
    B767(GlobeAircraftShape.GENERIC_JET),
    ATR(GlobeAircraftShape.TURBOPROP, isHighWing = true, isTTail = true, isTurboprop = true),
    DASH(GlobeAircraftShape.TURBOPROP, isHighWing = true, isTTail = true, isTurboprop = true),
    B737(GlobeAircraftShape.BOEING_737),
    REGIONAL_JET(GlobeAircraftShape.REGIONAL_JET, isRearEngine = true, isTTail = true),
    TURBOPROP(GlobeAircraftShape.TURBOPROP, isHighWing = true, isTTail = true, isTurboprop = true),
    LIGHT_PROP(GlobeAircraftShape.LIGHT_PROPELLER, isHighWing = true, isLightProp = true),
    GENERIC_JET(GlobeAircraftShape.GENERIC_JET);

    companion object {
        fun forIcao(icao: String?): AircraftIllustrationProfile {
            val code = icao?.trim()?.uppercase().orEmpty()
            return when {
                code in setOf("CONC", "T144") -> CONCORDE
                code == "A388" -> A380
                code.matches(Regex("B74[1-8SRD]|BLCF")) -> B747
                code in setOf("A342", "A343", "A345", "A346") -> A340
                code in setOf("A359", "A35K") -> A350
                code.matches(Regex("B78[89X]")) -> B787
                code.matches(Regex("B77[23LWFX]|B77[89]")) -> B777
                code in setOf("A332", "A333", "A337", "A338", "A339") -> A330
                code in setOf("BCS1", "BCS3") -> A220
                code in setOf("A19N", "A20N", "A21N") -> A320_NEO
                code in setOf("A318", "A319", "A320", "A321") -> A320
                code in setOf("B37M", "B38M", "B39M", "B3XM") -> MAX
                code.matches(Regex("B73[1-5]")) -> CLASSIC
                code.matches(Regex("B73[6-9]")) -> B737
                code.startsWith("B75") -> B757
                code.startsWith("B76") -> B767
                code in setOf("E170", "E75L", "E75S", "E175", "E190", "E195") -> E_JET
                code in setOf("E275", "E290", "E295") -> E2
                code.startsWith("AT4") || code.startsWith("AT7") -> ATR
                code.startsWith("DH8") -> DASH
                else -> when (GlobeAircraftShape.forIcao(code)) {
                    GlobeAircraftShape.REGIONAL_JET -> REGIONAL_JET
                    GlobeAircraftShape.TURBOPROP -> TURBOPROP
                    GlobeAircraftShape.LIGHT_PROPELLER -> LIGHT_PROP
                    else -> GENERIC_JET
                }
            }
        }
    }
}

/** Crisp top-down collector planform illustration for fleet cards and Flight Details. */
@Composable
internal fun AircraftCardIllustration(
    icao: String?,
    rarity: RarityTier?,
    collected: Boolean,
    isLegacy: Boolean,
    modifier: Modifier = Modifier,
    contentDescriptionText: String? = null,
) {
    val profile = remember(icao) { AircraftIllustrationProfile.forIcao(icao) }
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
    val baseAccent = when {
        isLegacy && collected -> TripventorySemanticColors.achievement
        rarity != null -> rarity.accent()
        else -> MaterialTheme.colorScheme.primary
    }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (collected) 0.16f else 0.12f)
    val semMod = if (contentDescriptionText != null) modifier.semantics { contentDescription = contentDescriptionText } else modifier

    Box(
        semMod
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        baseAccent.copy(alpha = if (collected) 0.16f else 0.06f),
                        surfaceColor,
                    )
                )
            )
    ) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            drawBlueprintGrid(gridColor, stepCount = 6)
            val cx = size.width * 0.5f
            val cy = size.height * 0.52f
            val scale = minOf(size.width, size.height) * 0.42f
            drawAircraftPlanform(
                profile = profile,
                center = Offset(cx, cy),
                radius = scale,
                accent = baseAccent,
                bodyColor = if (collected) onSurface.copy(alpha = 0.90f) else baseAccent.copy(alpha = 0.16f),
                wingColor = if (collected) onSurface.copy(alpha = 0.72f) else baseAccent.copy(alpha = 0.10f),
                collected = collected,
                rotationDeg = -18f,
            )
        }
    }
}

/** Wide flagship hero blueprint plate for the Aircraft Passport (planform + side profile elevation). */
@Composable
internal fun AircraftPassportHeroArt(
    icao: String?,
    rarity: RarityTier?,
    collected: Boolean,
    isLegacy: Boolean,
    modifier: Modifier = Modifier,
    contentDescriptionText: String? = null,
) {
    val profile = remember(icao) { AircraftIllustrationProfile.forIcao(icao) }
    val surfaceLow = MaterialTheme.colorScheme.surfaceContainerLow
    val surfaceBase = MaterialTheme.colorScheme.surface
    val accent = when {
        isLegacy && collected -> TripventorySemanticColors.achievement
        rarity != null -> rarity.accent()
        else -> MaterialTheme.colorScheme.primary
    }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f)
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val semMod = if (contentDescriptionText != null) modifier.semantics { contentDescription = contentDescriptionText } else modifier

    Box(
        semMod
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        accent.copy(alpha = if (collected) 0.20f else 0.08f),
                        surfaceBase,
                        surfaceLow,
                    )
                )
            )
    ) {
        Canvas(Modifier.fillMaxSize().padding(12.dp)) {
            drawBlueprintGrid(gridColor, stepCount = 8)
            // Subtle calibration ticks along top and bottom borders
            for (i in 1..7) {
                val x = size.width * i / 8f
                val h = if (i % 2 == 0) 6.dp.toPx() else 3.5.dp.toPx()
                drawLine(tickColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                drawLine(tickColor, Offset(x, size.height), Offset(x, size.height - h), strokeWidth = 1f)
            }

            // Give the fin its full clearance, including the double-decker on wide layouts.
            val wide = size.width > size.height * 2.35f
            val maxLength = if (wide) size.height * 1.65f else size.height * 1.09f
            drawSideElevation(
                profile = profile,
                center = if (wide) Offset(size.width * .33f, size.height * .61f)
                    else Offset(size.width * .50f, size.height * .35f),
                length = minOf(size.width * (if (wide) .59f else .83f), maxLength),
                accent = accent,
                bodyColor = if (collected) onSurface.copy(alpha = 0.92f) else accent.copy(alpha = 0.14f),
                collected = collected,
            )

            // Datum axis separator between elevation and planform
            val axisY = size.height * 0.56f
            drawLine(
                color = tickColor.copy(alpha = 0.20f),
                start = if (wide) Offset(size.width * .66f, 0f) else Offset(0f, axisY),
                end = if (wide) Offset(size.width * .66f, size.height) else Offset(size.width, axisY),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )

            // Planform silhouette (lower-right focal view)
            drawAircraftPlanform(
                profile = profile,
                center = if (wide) Offset(size.width * .83f, size.height * .50f)
                    else Offset(size.width * .50f, size.height * .775f),
                radius = if (wide) minOf(size.height * .42f, size.width * .142f)
                    else minOf(size.width * .31f, size.height * .19f),
                accent = accent,
                bodyColor = if (collected) onSurface.copy(alpha = 0.90f) else accent.copy(alpha = 0.14f),
                wingColor = if (collected) onSurface.copy(alpha = 0.74f) else accent.copy(alpha = 0.08f),
                collected = collected,
                rotationDeg = 0f,
            )
        }
    }
}

private fun DrawScope.drawBlueprintGrid(color: Color, stepCount: Int) {
    for (i in 1 until stepCount) {
        val x = size.width * i / stepCount
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 0.8f)
    }
    val rows = (stepCount * (size.height / size.width.coerceAtLeast(1f))).toInt().coerceIn(3, 8)
    for (j in 1 until rows) {
        val y = size.height * j / rows
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.8f)
    }
}

internal fun DrawScope.drawAircraftPlanform(
    profile: AircraftIllustrationProfile,
    center: Offset,
    radius: Float,
    accent: Color,
    bodyColor: Color,
    wingColor: Color,
    collected: Boolean,
    rotationDeg: Float,
) {
    val rad = (rotationDeg * kotlin.math.PI / 180.0)
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    fun pt(nx: Float, ny: Float): Offset {
        // Local coords: nose at (0, -1), tail at (0, +1), right wingtip at (+1, ...)
        val sx = nx * radius
        val sy = ny * radius
        return Offset(
            center.x + sx * cosR - sy * sinR,
            center.y + sx * sinR + sy * cosR,
        )
    }

    val strokeEffect = if (collected) null else PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
    val rimStroke = Stroke(width = if (collected) 1.4.dp.toPx() else 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = strokeEffect)

    val geometry = profile.geometry()
    val wingSpan = when {
        geometry != null -> geometry.span
        profile.isDelta -> 0.56f
        profile.isDoubleDeck -> 1.08f
        profile.isTurboprop -> 0.94f
        profile.isLightProp -> 0.98f
        profile.isRearEngine -> 0.72f
        else -> 0.96f
    }
    val bodyW = when {
        geometry != null -> geometry.width
        profile.isDoubleDeck -> 0.155f
        profile.isHump || profile == AircraftIllustrationProfile.A350 || profile == AircraftIllustrationProfile.B787 || profile == AircraftIllustrationProfile.B777 || profile == AircraftIllustrationProfile.A330 || profile == AircraftIllustrationProfile.A340 -> 0.115f
        profile.isDelta -> 0.068f
        profile.isLightProp -> 0.075f
        else -> 0.095f
    }

    // Wings
    val wingPath = Path().apply {
        if (profile.isDelta) {
            moveTo(pt(0f, -0.36f).x, pt(0f, -0.36f).y)
            lineTo(pt(wingSpan, 0.78f).x, pt(wingSpan, 0.78f).y)
            lineTo(pt(0f, 0.84f).x, pt(0f, 0.84f).y)
            lineTo(pt(-wingSpan, 0.78f).x, pt(-wingSpan, 0.78f).y)
            close()
        } else if (profile.isTurboprop || profile.isLightProp) {
            moveTo(pt(-wingSpan, -0.14f).x, pt(-wingSpan, -0.14f).y)
            lineTo(pt(wingSpan, -0.14f).x, pt(wingSpan, -0.14f).y)
            lineTo(pt(wingSpan * 0.92f, 0.08f).x, pt(wingSpan * 0.92f, 0.08f).y)
            lineTo(pt(0f, 0.12f).x, pt(0f, 0.12f).y)
            lineTo(pt(-wingSpan * 0.92f, 0.08f).x, pt(-wingSpan * 0.92f, 0.08f).y)
            close()
        } else {
            val sweepBack = geometry?.sweep ?: if (profile.isHump) 0.42f else if (profile.isDoubleDeck) 0.36f else 0.28f
            val rootFront = if (profile.isRearEngine) 0.02f else -0.26f
            val rootBack = if (profile.isRearEngine) 0.32f else if (profile.isDoubleDeck) 0.26f else 0.16f
            moveTo(pt(0f, rootFront).x, pt(0f, rootFront).y)
            lineTo(pt(wingSpan, rootFront + sweepBack + 0.10f).x, pt(wingSpan, rootFront + sweepBack + 0.10f).y)
            lineTo(pt(wingSpan * 0.96f, rootFront + sweepBack + 0.21f).x, pt(wingSpan * 0.96f, rootFront + sweepBack + 0.21f).y)
            lineTo(pt(0f, rootBack).x, pt(0f, rootBack).y)
            lineTo(pt(-wingSpan * 0.96f, rootFront + sweepBack + 0.21f).x, pt(-wingSpan * 0.96f, rootFront + sweepBack + 0.21f).y)
            lineTo(pt(-wingSpan, rootFront + sweepBack + 0.10f).x, pt(-wingSpan, rootFront + sweepBack + 0.10f).y)
            close()
        }
    }
    drawPath(wingPath, brush = Brush.linearGradient(
        listOf(wingColor.copy(alpha = wingColor.alpha * .62f), bodyColor, wingColor),
        start = pt(0f, -.34f), end = pt(0f, .28f),
    ))
    if (geometry != null && geometry.tip > 0f) {
        for (sign in listOf(-1f, 1f)) {
            val x = sign * wingSpan
            val y = geometry.sweep - .105f
            drawLine(accent, pt(x * .975f, y), pt(x * 1.035f, y + geometry.tip),
                strokeWidth = radius * .036f, cap = StrokeCap.Round)
            if (profile == AircraftIllustrationProfile.MAX) {
                drawLine(accent, pt(x * .975f, y), pt(x * 1.04f, y - .09f), strokeWidth = radius * .03f)
            }
        }
    }
    drawPath(wingPath, color = accent.copy(alpha = if (collected) 0.65f else 0.55f), style = rimStroke)

    // Horizontal stabilizers (non-delta)
    if (!profile.isDelta) {
        val hSpan = if (profile.isLightProp) 0.30f else if (profile.isDoubleDeck) 0.40f else 0.34f
        val tailPath = Path().apply {
            moveTo(pt(0f, 0.66f).x, pt(0f, 0.66f).y)
            lineTo(pt(hSpan, 0.86f).x, pt(hSpan, 0.86f).y)
            lineTo(pt(hSpan * 0.92f, 0.95f).x, pt(hSpan * 0.92f, 0.95f).y)
            lineTo(pt(0f, 0.88f).x, pt(0f, 0.88f).y)
            lineTo(pt(-hSpan * 0.92f, 0.95f).x, pt(-hSpan * 0.92f, 0.95f).y)
            lineTo(pt(-hSpan, 0.86f).x, pt(-hSpan, 0.86f).y)
            close()
        }
        drawPath(tailPath, color = wingColor)
        drawPath(tailPath, color = accent.copy(alpha = if (collected) 0.65f else 0.55f), style = rimStroke)
    }

    // Engines (nacelles / props) — quad-engine pods positioned clearly ahead of leading edge
    val nacelleOffsets: List<Pair<Float, Float>> = when {
        profile.isLightProp -> listOf(0f to -0.96f)
        profile.isRearEngine -> listOf(-0.18f to 0.54f, 0.18f to 0.54f)
        profile.isQuadEngine -> listOf(-0.34f to -0.18f, 0.34f to -0.18f, -0.66f to 0.02f, 0.66f to 0.02f)
        profile.isDelta -> listOf(-0.22f to 0.56f, 0.22f to 0.56f)
        profile.isTurboprop -> listOf(-0.34f to -0.18f, 0.34f to -0.18f)
        else -> listOf(-0.34f to -0.18f, 0.34f to -0.18f)
    }
    for ((nx, ny) in nacelleOffsets) {
        val rx = radius * (geometry?.pod ?: if (profile.isLightProp) 0.12f else if (profile.isQuadEngine) 0.068f else 0.058f)
        if (profile.isTurboprop || profile.isLightProp) {
            drawLine(accent.copy(alpha = 0.85f), pt(nx - 0.11f, ny), pt(nx + 0.11f, ny), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        } else {
            val front = pt(nx, ny - .105f)
            val rear = pt(nx, ny + .09f)
            drawLine(Brush.linearGradient(listOf(bodyColor, accent, wingColor), front, rear),
                front, rear, strokeWidth = rx * 1.65f, cap = StrokeCap.Round)
            drawLine(Color(0xFF142133), pt(nx - .036f, ny - .105f), pt(nx + .036f, ny - .105f),
                strokeWidth = radius * .026f, cap = StrokeCap.Round)
        }
    }

    // Fuselage
    val fuselage = Path().apply {
        val noseTip = pt(0f, -1.0f)
        val shoulderL = pt(-bodyW, -0.62f)
        val shoulderR = pt(bodyW, -0.62f)
        val hipL = pt(-bodyW, 0.54f)
        val hipR = pt(bodyW, 0.54f)
        val tailTip = pt(0f, 0.98f)
        moveTo(noseTip.x, noseTip.y)
        quadraticTo(shoulderL.x, pt(-0.88f, -0.88f).y.let { noseTip.y + (shoulderL.y - noseTip.y) * 0.45f }, shoulderL.x, shoulderL.y)
        lineTo(hipL.x, hipL.y)
        quadraticTo(pt(-bodyW * 0.7f, 0.84f).x, pt(-bodyW * 0.7f, 0.84f).y, tailTip.x, tailTip.y)
        quadraticTo(pt(bodyW * 0.7f, 0.84f).x, pt(bodyW * 0.7f, 0.84f).y, hipR.x, hipR.y)
        lineTo(shoulderR.x, shoulderR.y)
        quadraticTo(shoulderR.x, noseTip.y + (shoulderR.y - noseTip.y) * 0.45f, noseTip.x, noseTip.y)
        close()
    }
    drawPath(fuselage, brush = Brush.linearGradient(
        listOf(wingColor, bodyColor, wingColor), pt(-bodyW, 0f), pt(bodyW, 0f),
    ))
    drawPath(fuselage, color = accent.copy(alpha = if (collected) 0.9f else 0.7f), style = rimStroke)

    // Subtle cockpit glazing accent on collected aircraft
    if (collected) {
        val glass = pt(0f, -0.78f)
        drawCircle(accent, radius = (radius * bodyW * 0.55f).coerceAtLeast(1.8f), center = glass)
    }
}

internal fun DrawScope.drawSideElevation(
    profile: AircraftIllustrationProfile,
    center: Offset,
    length: Float,
    accent: Color,
    bodyColor: Color,
    collected: Boolean,
) {
    val half = length * 0.5f
    val geometry = profile.geometry()
    val thickness = when {
        geometry != null -> length * geometry.width * .82f
        profile.isDoubleDeck -> length * 0.115f
        profile.isHump -> length * 0.095f
        profile.isLightProp -> length * 0.085f
        profile.isDelta -> length * 0.048f
        else -> length * 0.072f
    }
    val noseX = center.x - half
    val tailX = center.x + half
    val yBase = center.y + thickness * 0.35f
    val strokeEffect = if (collected) null else PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
    val rim = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = strokeEffect)

    val fuselage = Path().apply {
        moveTo(noseX, center.y + thickness * 0.05f)
        // Nose cone upper curve
        quadraticTo(noseX + length * 0.04f, center.y - thickness * 0.65f, noseX + length * 0.14f, center.y - thickness * 0.65f)
        if (profile.isHump) {
            // Iconic 747 upper deck hump
            lineTo(noseX + length * 0.33f, center.y - thickness * 0.65f)
            quadraticTo(noseX + length * 0.39f, center.y - thickness * 0.42f, noseX + length * 0.43f, center.y - thickness * 0.38f)
            lineTo(tailX - length * 0.16f, center.y - thickness * 0.38f)
        } else {
            lineTo(tailX - length * 0.16f, center.y - thickness * 0.65f)
        }
        // Tail fin
        val finTopY = center.y - thickness * (if (profile.isDelta) 2.2f else 2.5f)
        lineTo(tailX - length * 0.03f, finTopY)
        lineTo(tailX + length * 0.02f, finTopY)
        lineTo(tailX - length * 0.02f, center.y - thickness * 0.10f)
        // Tail cone belly
        lineTo(tailX - length * 0.14f, yBase)
        lineTo(noseX + length * 0.11f, yBase)
        quadraticTo(noseX + length * 0.03f, yBase, noseX, center.y + thickness * 0.05f)
        close()
    }
    drawPath(fuselage, brush = Brush.verticalGradient(
        listOf(bodyColor, bodyColor, accent.copy(alpha = bodyColor.alpha * .68f)),
        center.y - thickness, yBase,
    ))
    drawPath(fuselage, color = accent.copy(alpha = if (collected) 0.85f else 0.6f), style = rim)

    // Cockpit windshield glazing accent
    if (collected) {
        val windshield = Path().apply {
            moveTo(noseX + length * 0.055f, center.y - thickness * 0.24f)
            lineTo(noseX + length * 0.105f, center.y - thickness * 0.44f)
            lineTo(noseX + length * 0.135f, center.y - thickness * 0.44f)
            lineTo(noseX + length * 0.125f, center.y - thickness * 0.22f)
            close()
        }
        drawPath(windshield, color = accent.copy(alpha = 0.85f))
    }

    // Subtle cabin window hairline for collected airframes
    if (collected && !profile.isLightProp) {
        val lineY = center.y - thickness * 0.24f
        drawLine(
            color = accent.copy(alpha = 0.55f),
            start = Offset(noseX + length * 0.16f, lineY),
            end = Offset(tailX - length * 0.22f, lineY),
            strokeWidth = 1.4.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3.5f)),
        )
        if (profile.isDoubleDeck) {
            val upperY = center.y - thickness * 0.46f
            drawLine(
                color = accent.copy(alpha = 0.48f),
                start = Offset(noseX + length * 0.17f, upperY),
                end = Offset(tailX - length * 0.24f, upperY),
                strokeWidth = 1.2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3.5f)),
            )
        }
    }

    // Under-wing engine pod nacelle (for wing-mounted jets)
    if (!profile.isLightProp && !profile.isTurboprop && !profile.isRearEngine && !profile.isDelta) {
        drawRoundRect(
            color = if (collected) accent.copy(alpha = 0.88f) else accent.copy(alpha = 0.42f),
            topLeft = Offset(center.x - length * 0.12f, yBase - thickness * 0.04f),
            size = Size(length * 0.10f, length * (geometry?.pod ?: .064f) * .63f),
            cornerRadius = CornerRadius(6f, 6f),
        )
    }

    if (profile.isRearEngine) {
        drawLine(accent, Offset(tailX - length * .24f, center.y), Offset(tailX - length * .16f, center.y),
            strokeWidth = thickness * .55f, cap = StrokeCap.Round)
    }
    if (profile.isTurboprop) {
        val x = center.x - length * .12f
        drawLine(accent, Offset(x, center.y - thickness * 1.2f), Offset(x, yBase + thickness * .45f),
            strokeWidth = length * .009f, cap = StrokeCap.Round)
    }
    // Side wing chord highlight
    val wingY = if (profile.isHighWing) center.y - thickness * 0.55f else center.y + thickness * 0.10f
    drawRoundRect(
        color = accent.copy(alpha = if (collected) 0.78f else 0.38f),
        topLeft = Offset(center.x - length * 0.07f, wingY),
        size = Size(length * 0.20f, thickness * 0.24f),
        cornerRadius = CornerRadius(5f, 5f),
    )

    // Horizontal tail stabilizer fin
    if (!profile.isDelta) {
        drawRoundRect(
            color = accent.copy(alpha = if (collected) 0.70f else 0.35f),
            topLeft = Offset(tailX - length * 0.11f, center.y - thickness * 0.22f),
            size = Size(length * 0.085f, thickness * 0.14f),
            cornerRadius = CornerRadius(3f, 3f),
        )
    }

    // Ground/datum reference line under side profile
    drawLine(
        color = accent.copy(alpha = 0.22f),
        start = Offset(noseX - 10f, yBase + thickness * 0.55f),
        end = Offset(tailX + 10f, yBase + thickness * 0.55f),
        strokeWidth = 1f,
    )
}

/** Optical proportions within the collector plate, deliberately independent of globe LOD. */
private data class WingGeometry(val span: Float, val width: Float, val sweep: Float, val pod: Float, val tip: Float)
private fun AircraftIllustrationProfile.geometry(): WingGeometry? = when (this) {
    AircraftIllustrationProfile.A220 -> WingGeometry(.94f, .094f, .25f, .081f, .14f)
    AircraftIllustrationProfile.A320_NEO -> WingGeometry(.95f, .102f, .32f, .083f, .16f)
    AircraftIllustrationProfile.A320 -> WingGeometry(.91f, .102f, .32f, .066f, .045f)
    AircraftIllustrationProfile.E_JET -> WingGeometry(.79f, .079f, .23f, .055f, .11f)
    AircraftIllustrationProfile.E2 -> WingGeometry(.87f, .076f, .30f, .074f, 0f)
    AircraftIllustrationProfile.CLASSIC -> WingGeometry(.88f, .107f, .30f, .056f, 0f)
    AircraftIllustrationProfile.B737 -> WingGeometry(.91f, .092f, .34f, .064f, .125f)
    AircraftIllustrationProfile.MAX -> WingGeometry(.92f, .092f, .34f, .078f, .105f)
    AircraftIllustrationProfile.B757 -> WingGeometry(.80f, .076f, .37f, .061f, .08f)
    AircraftIllustrationProfile.B767 -> WingGeometry(.86f, .093f, .39f, .073f, 0f)
    AircraftIllustrationProfile.A350 -> WingGeometry(.97f, .092f, .46f, .082f, .12f)
    AircraftIllustrationProfile.A330 -> WingGeometry(.99f, .095f, .39f, .071f, .09f)
    AircraftIllustrationProfile.B787 -> WingGeometry(1.02f, .098f, .49f, .079f, 0f)
    AircraftIllustrationProfile.B777 -> WingGeometry(.88f, .091f, .42f, .093f, 0f)
    AircraftIllustrationProfile.ATR -> WingGeometry(1.015f, .112f, .02f, .064f, 0f)
    AircraftIllustrationProfile.DASH -> WingGeometry(.87f, .086f, .01f, .058f, 0f)
    else -> null
}

package io.tripventory.compose.achievements

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.accent
import io.tripventory.compose.labelKey
import io.tripventory.shared.domain.RarityTier
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Faceted star/crest emblem whose arm count matches the tier number (`tier.ordinal + 1`, 1..6)
 * drawn in [RarityTier.accent].
 *
 * - 1 (`COMMON`): upward spire/gem
 * - 2 (`UNCOMMON`): vertical 2-pointed compass diamond
 * - 3 (`RARE`): 3-pointed faceted star
 * - 4 (`EPIC`): 4-pointed faceted star
 * - 5 (`LEGENDARY`): 5-pointed faceted star
 * - 6 (`MYTHIC`): 6-pointed faceted star with a luminous center sparkle
 */
@Composable
internal fun TierEmblem(
    tier: RarityTier,
    earned: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
    medallion: Boolean = true,
) {
    val label = LocalUiStrings.current.text(tier.labelKey())
    val accent = tier.accent()
    val mutedStroke = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val mutedFill = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f)
    val mutedRing = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)

    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = label },
    ) {
        val outerMedallionR = this.size.minDimension * 0.48f
        if (medallion) {
            drawCircle(
                color = Color(0xFF101522).copy(alpha = if (earned) 0.92f else 0.72f),
                radius = outerMedallionR,
                center = center,
            )
            if (earned && tier >= RarityTier.RARE) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.22f), Color.Transparent),
                        center = center,
                        radius = outerMedallionR,
                    ),
                    radius = outerMedallionR,
                    center = center,
                )
            }
            val ringWidth = when {
                !earned -> 1.dp.toPx()
                tier >= RarityTier.LEGENDARY -> 1.75.dp.toPx()
                else -> 1.5.dp.toPx()
            }
            drawCircle(
                color = if (earned) accent else mutedRing,
                radius = outerMedallionR - ringWidth * 0.5f,
                center = center,
                style = Stroke(width = ringWidth),
            )
        }

        val starRadius = this.size.minDimension * (if (medallion) 0.34f else 0.46f)
        val vertices = tierEmblemVertices(tier, center, starRadius)
        drawFacetedEmblem(
            tier = tier,
            vertices = vertices,
            center = center,
            starRadius = starRadius,
            accent = accent,
            earned = earned,
            mutedFill = mutedFill,
            mutedStroke = mutedStroke,
        )
    }
}

private fun tierEmblemVertices(tier: RarityTier, center: Offset, radius: Float): List<Offset> {
    val arms = tier.ordinal + 1
    return when (arms) {
        1 -> listOf(
            center + Offset(0f, -radius),
            center + Offset(radius * 0.56f, -radius * 0.04f),
            center + Offset(radius * 0.34f, radius * 0.68f),
            center + Offset(0f, radius * 0.86f),
            center + Offset(-radius * 0.34f, radius * 0.68f),
            center + Offset(-radius * 0.56f, -radius * 0.04f),
        )
        2 -> listOf(
            center + Offset(0f, -radius),
            center + Offset(radius * 0.36f, 0f),
            center + Offset(0f, radius),
            center + Offset(-radius * 0.36f, 0f),
        )
        else -> {
            val innerRatio = when (arms) {
                3 -> 0.34f
                4 -> 0.34f
                5 -> 0.40f
                else -> 0.42f
            }
            val innerRadius = radius * innerRatio
            List(arms * 2) { index ->
                val r = if (index % 2 == 0) radius else innerRadius
                val angle = -PI / 2.0 + PI * index / arms
                center + Offset(cos(angle).toFloat() * r, sin(angle).toFloat() * r)
            }
        }
    }
}

private fun DrawScope.drawFacetedEmblem(
    tier: RarityTier,
    vertices: List<Offset>,
    center: Offset,
    starRadius: Float,
    accent: Color,
    earned: Boolean,
    mutedFill: Color,
    mutedStroke: Color,
) {
    val outline = Path().apply {
        vertices.forEachIndexed { index, point ->
            if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
        }
        close()
    }

    if (!earned) {
        drawPath(outline, color = mutedFill)
        drawPath(
            outline,
            color = mutedStroke,
            style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Round),
        )
        return
    }

    val lightFacet = lerp(accent, Color.White, 0.32f)
    val darkFacet = lerp(accent, Color.Black, 0.16f)
    val edgeHighlight = lerp(accent, Color.White, 0.48f).copy(alpha = 0.72f)
    val facetCenter = if (tier == RarityTier.COMMON) {
        center + Offset(0f, -starRadius * 0.08f)
    } else {
        center
    }

    vertices.indices.forEach { i ->
        val a = vertices[i]
        val b = vertices[(i + 1) % vertices.size]
        val facetColor = when {
            i % 2 == 0 -> lightFacet
            i % 4 == 1 -> accent
            else -> darkFacet
        }
        val facet = Path().apply {
            moveTo(facetCenter.x, facetCenter.y)
            lineTo(a.x, a.y)
            lineTo(b.x, b.y)
            close()
        }
        drawPath(facet, color = facetColor)
    }

    drawPath(
        outline,
        color = edgeHighlight,
        style = Stroke(width = 0.85.dp.toPx(), join = StrokeJoin.Round),
    )

    if (tier == RarityTier.MYTHIC) {
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = starRadius * 0.14f,
            center = center,
        )
    }
}

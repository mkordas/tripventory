package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.shared.api.CountryItemDto

@Composable
internal fun CountryFlag(item: CountryItemDto, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val flagDescription = strings.text(UiText.COUNTRY_FLAG, item.name)
    val key = item.flagAssetKey ?: item.mapKey
    if (key in CUSTOM_FLAGS) {
        Canvas(modifier.clip(RoundedCornerShape(4.dp)).background(Color.White).semantics {
            contentDescription = flagDescription
        }) { drawCustomFlag(key) }
    } else {
        Text(
            text = item.flagEmoji ?: "🌍",
            modifier = modifier.semantics { contentDescription = flagDescription },
            fontSize = 23.sp,
            maxLines = 1
        )
    }
}

internal val CUSTOM_FLAGS = setOf(
    "TRANSNISTRIA", "NORTHERN_CYPRUS", "SABA", "KOSOVO", "SOMALILAND",
    "ABKHAZIA", "SOUTH_OSSETIA", "WESTERN_SAHARA",
    "ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND",
    "BONAIRE", "SINT_EUSTATIUS", "GUERNSEY", "JERSEY", "ISLE_OF_MAN", "ALDERNEY", "SARK", "SAINT_HELENA", "NORWAY"
)

internal fun DrawScope.drawCustomFlag(key: String) {
    val w = size.width
    val h = size.height
    when (key) {
        "TRANSNISTRIA" -> {
            drawRect(Color(0xFFB91C2B)); drawRect(Color(0xFF16834A), topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            val gold = Color(0xFFFFD34D)
            // Compact hammer-and-sickle emblem in the hoist canton.
            val sickle = Path().apply {
                moveTo(w * .17f, h * .58f)
                cubicTo(w * .18f, h * .42f, w * .27f, h * .34f, w * .36f, h * .40f)
                cubicTo(w * .29f, h * .39f, w * .24f, h * .48f, w * .23f, h * .59f)
            }
            drawPath(sickle, gold, style = Stroke(width = h * .045f))
            val hammerHead = Path().apply {
                moveTo(w * .21f, h * .32f); lineTo(w * .29f, h * .25f)
                lineTo(w * .37f, h * .33f); lineTo(w * .30f, h * .40f); close()
            }
            drawPath(hammerHead, gold)
            drawLine(gold, Offset(w * .29f, h * .38f), Offset(w * .40f, h * .54f), strokeWidth = h * .045f)
            drawStar(Offset(w * .25f, h * .16f), h * .07f, gold)
        }
        "NORTHERN_CYPRUS" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCF142B), size = androidx.compose.ui.geometry.Size(w, h * .16f))
            drawRect(Color(0xFFCF142B), topLeft = Offset(0f, h * .84f), size = androidx.compose.ui.geometry.Size(w, h * .16f))
            val red = Color(0xFFCF142B)
            drawCircle(red, h * .22f, Offset(w * .42f, h * .51f))
            drawCircle(Color.White, h * .18f, Offset(w * .47f, h * .47f))
            drawStar(Offset(w * .68f, h * .5f), h * .14f, red)
        }
        "SABA" -> {
            drawRect(Color(0xFFCB2027), size = androidx.compose.ui.geometry.Size(w, h / 2))
            drawRect(Color(0xFF164B9A), topLeft = Offset(0f, h / 2), size = androidx.compose.ui.geometry.Size(w, h / 2))
            val diamond = Path().apply { moveTo(w * .5f, h * .06f); lineTo(w * .94f, h * .5f); lineTo(w * .5f, h * .94f); lineTo(w * .06f, h * .5f); close() }
            drawPath(diamond, Color.White)
            drawStar(Offset(w * .5f, h * .5f), h * .22f, Color(0xFFFFD21F))
        }
        "KOSOVO" -> {
            drawRect(Color(0xFF244AA5))
            drawPath(Path().apply { moveTo(w * .43f, h * .12f); lineTo(w * .57f, h * .12f); lineTo(w * .52f, h * .40f); lineTo(w * .65f, h * .54f); lineTo(w * .50f, h * .86f); lineTo(w * .36f, h * .57f); close() }, Color(0xFFFFD43B))
            for (i in 0..5) drawStar(Offset(w * (.19f + i * .125f), h * .27f), h * .07f, Color.White)
        }
        "SOMALILAND" -> {
            drawRect(Color(0xFF16853D), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color.White, topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * 2 / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawStar(Offset(w * .5f, h * .5f), h * .18f, Color.Black)
        }
        "ABKHAZIA" -> {
            val green = Color(0xFF159447)
            repeat(7) { index ->
                drawRect(if (index % 2 == 0) green else Color.White,
                    topLeft = Offset(0f, h * index / 7f),
                    size = androidx.compose.ui.geometry.Size(w, h / 7f))
            }
            drawRect(Color(0xFFDA2028), size = androidx.compose.ui.geometry.Size(w * .42f, h * .48f))
            repeat(7) { index -> drawStar(Offset(w * (.07f + (index % 4) * .09f), h * (.10f + (index / 4) * .14f)), h * .035f, Color.White) }
            // Simplified open hand emblem at flag-chip scale.
            val hand = Path().apply {
                moveTo(w * .15f, h * .43f); lineTo(w * .17f, h * .31f); lineTo(w * .20f, h * .31f)
                lineTo(w * .22f, h * .43f); lineTo(w * .24f, h * .25f); lineTo(w * .28f, h * .25f)
                lineTo(w * .29f, h * .43f); lineTo(w * .32f, h * .30f); lineTo(w * .36f, h * .31f)
                lineTo(w * .35f, h * .48f); lineTo(w * .39f, h * .41f); lineTo(w * .42f, h * .43f)
                lineTo(w * .38f, h * .62f); lineTo(w * .31f, h * .70f); lineTo(w * .24f, h * .65f)
                lineTo(w * .18f, h * .55f); close()
            }
            drawPath(hand, Color.White)
        }
        "SOUTH_OSSETIA" -> {
            drawRect(Color.White, size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFFFFD83D), topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFFFF2028), topLeft = Offset(0f, h * 2 / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
        }
        "WESTERN_SAHARA" -> {
            drawRect(Color.Black, size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color.White, topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFF087A3D), topLeft = Offset(0f, h * 2 / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            val red = Color(0xFFCE1126)
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .43f, h * .5f); lineTo(0f, h); close() }, red)
            drawCircle(red, h * .105f, Offset(w * .60f, h * .5f))
            drawCircle(Color.White, h * .083f, Offset(w * .63f, h * .47f))
            drawStar(Offset(w * .68f, h * .53f), h * .075f, red)
        }
        "ENGLAND" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .40f, 0f), size = androidx.compose.ui.geometry.Size(w * .20f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .38f), size = androidx.compose.ui.geometry.Size(w, h * .24f))
        }
        "SCOTLAND" -> {
            drawRect(Color(0xFF0065BD))
            val white = Color.White
            val first = Path().apply { moveTo(0f, 0f); lineTo(w * .18f, 0f); lineTo(w, h * .82f); lineTo(w, h); lineTo(w * .82f, h); lineTo(0f, h * .18f); close() }
            val second = Path().apply { moveTo(w * .82f, 0f); lineTo(w, 0f); lineTo(w, h * .18f); lineTo(w * .18f, h); lineTo(0f, h); lineTo(0f, h * .82f); close() }
            drawPath(first, white); drawPath(second, white)
        }
        "WALES" -> {
            drawRect(Color.White, size = androidx.compose.ui.geometry.Size(w, h / 2))
            drawRect(Color(0xFF16834A), topLeft = Offset(0f, h / 2), size = androidx.compose.ui.geometry.Size(w, h / 2))
            val dragon = Path().apply {
                moveTo(w * .27f, h * .72f); lineTo(w * .42f, h * .62f); lineTo(w * .38f, h * .42f)
                lineTo(w * .53f, h * .49f); lineTo(w * .62f, h * .30f); lineTo(w * .64f, h * .52f)
                lineTo(w * .78f, h * .42f); lineTo(w * .70f, h * .65f); lineTo(w * .57f, h * .74f)
                lineTo(w * .62f, h * .90f); lineTo(w * .48f, h * .79f); lineTo(w * .35f, h * .92f); close()
            }
            drawPath(dragon, Color(0xFFCE1126))
        }
        "NORTHERN_IRELAND" -> {
            // Neutral Union Flag representation: Northern Ireland has no separate current official flag.
            drawRect(Color(0xFF012169))
            val white = Color.White
            val red = Color(0xFFC8102E)
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .12f, 0f); lineTo(w, h * .88f); lineTo(w, h); lineTo(w * .88f, h); lineTo(0f, h * .12f); close() }, white)
            drawPath(Path().apply { moveTo(w * .88f, 0f); lineTo(w, 0f); lineTo(w, h * .12f); lineTo(w * .12f, h); lineTo(0f, h); lineTo(0f, h * .88f); close() }, white)
            drawRect(white, topLeft = Offset(w * .36f, 0f), size = androidx.compose.ui.geometry.Size(w * .28f, h))
            drawRect(white, topLeft = Offset(0f, h * .34f), size = androidx.compose.ui.geometry.Size(w, h * .32f))
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .055f, 0f); lineTo(w, h * .945f); lineTo(w, h); lineTo(w * .945f, h); lineTo(0f, h * .055f); close() }, red)
            drawPath(Path().apply { moveTo(w * .945f, 0f); lineTo(w, 0f); lineTo(w, h * .055f); lineTo(w * .055f, h); lineTo(0f, h); lineTo(0f, h * .945f); close() }, red)
            drawRect(red, topLeft = Offset(w * .43f, 0f), size = androidx.compose.ui.geometry.Size(w * .14f, h))
            drawRect(red, topLeft = Offset(0f, h * .42f), size = androidx.compose.ui.geometry.Size(w, h * .16f))
        }
        "BONAIRE" -> {
            drawRect(Color(0xFF0055A4))
            drawRect(Color(0xFFFFD500), topLeft = Offset(w * .36f, 0f), size = androidx.compose.ui.geometry.Size(w * .64f, h * .42f))
            drawPath(Path().apply { moveTo(0f, h); lineTo(w * .50f, h * .46f); lineTo(w, h); close() }, Color(0xFFFFD500))
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .43f, 0f); lineTo(0f, h * .48f); close() }, Color.White)
            drawStar(Offset(w * .18f, h * .22f), h * .11f, Color(0xFFCE1126))
        }
        "SINT_EUSTATIUS" -> {
            drawRect(Color(0xFF204A87))
            val diamond = Path().apply { moveTo(w * .5f, h * .06f); lineTo(w * .95f, h * .5f); lineTo(w * .5f, h * .94f); lineTo(w * .05f, h * .5f); close() }
            drawPath(diamond, Color(0xFFCE1126))
            val inner = Path().apply { moveTo(w * .5f, h * .13f); lineTo(w * .88f, h * .5f); lineTo(w * .5f, h * .87f); lineTo(w * .12f, h * .5f); close() }
            drawPath(inner, Color.White)
            val island = Path().apply {
                moveTo(w * .21f, h * .58f); lineTo(w * .32f, h * .52f); lineTo(w * .40f, h * .55f)
                lineTo(w * .51f, h * .49f); lineTo(w * .66f, h * .54f); lineTo(w * .78f, h * .64f)
                lineTo(w * .63f, h * .68f); lineTo(w * .40f, h * .67f); close()
            }
            drawPath(island, Color(0xFF16834A))
            drawStar(Offset(w * .5f, h * .34f), h * .10f, Color(0xFFFFD21F))
        }
        "GUERNSEY" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .39f, 0f), size = androidx.compose.ui.geometry.Size(w * .22f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .36f), size = androidx.compose.ui.geometry.Size(w, h * .28f))
            drawRect(Color(0xFFFFD21F), topLeft = Offset(w * .45f, 0f), size = androidx.compose.ui.geometry.Size(w * .10f, h))
            drawRect(Color(0xFFFFD21F), topLeft = Offset(0f, h * .43f), size = androidx.compose.ui.geometry.Size(w, h * .14f))
        }
        "JERSEY" -> {
            drawRect(Color.White)
            val red = Color(0xFFCE1126)
            val saltire = Path().apply {
                moveTo(w * .43f, 0f); lineTo(w * .57f, 0f); lineTo(w, h * .43f)
                lineTo(w, h * .57f); lineTo(w * .57f, h); lineTo(w * .43f, h)
                lineTo(0f, h * .57f); lineTo(0f, h * .43f); close()
            }
            drawPath(saltire, red)
            val shield = Path().apply {
                moveTo(w * .42f, h * .31f); lineTo(w * .58f, h * .31f)
                lineTo(w * .56f, h * .55f); lineTo(w * .50f, h * .68f)
                lineTo(w * .44f, h * .55f); close()
            }
            drawPath(shield, Color(0xFFFFD21F))
            drawLine(Color(0xFFCE1126), Offset(w * .45f, h * .42f), Offset(w * .55f, h * .42f), h * .035f)
        }
        "ISLE_OF_MAN" -> {
            drawRect(Color(0xFFCE1126))
            val gold = Color(0xFFFFD21F)
            val center = Offset(w * .5f, h * .5f)
            // Compact triskelion: three stylised legs radiating from a shared centre.
            repeat(3) { index ->
                val angle = (-90.0 + index * 120.0) * (kotlin.math.PI / 180.0)
                val mid = Offset(
                    center.x + kotlin.math.cos(angle).toFloat() * w * .18f,
                    center.y + kotlin.math.sin(angle).toFloat() * h * .18f
                )
                val end = Offset(
                    center.x + kotlin.math.cos(angle).toFloat() * w * .34f,
                    center.y + kotlin.math.sin(angle).toFloat() * h * .34f
                )
                drawLine(gold, center, mid, strokeWidth = h * .11f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(gold, mid, end, strokeWidth = h * .10f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(gold, h * .075f, mid)
                drawCircle(gold, h * .055f, end)
            }
        }
        "ALDERNEY" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .40f, 0f), size = androidx.compose.ui.geometry.Size(w * .20f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .39f), size = androidx.compose.ui.geometry.Size(w, h * .22f))
            drawCircle(Color(0xFFFFD21F), h * .26f, Offset(w * .5f, h * .5f))
            drawCircle(Color(0xFF16834A), h * .205f, Offset(w * .5f, h * .5f))
            val lion = Path().apply {
                moveTo(w * .42f, h * .62f); lineTo(w * .39f, h * .47f); lineTo(w * .47f, h * .40f)
                lineTo(w * .55f, h * .45f); lineTo(w * .58f, h * .36f); lineTo(w * .64f, h * .45f)
                lineTo(w * .60f, h * .54f); lineTo(w * .54f, h * .62f); lineTo(w * .58f, h * .70f)
                lineTo(w * .48f, h * .66f); close()
            }
            drawPath(lion, Color(0xFFFFD21F))
        }
        "SARK" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .40f, 0f), size = androidx.compose.ui.geometry.Size(w * .20f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .39f), size = androidx.compose.ui.geometry.Size(w, h * .22f))
            // Norman lions in the upper hoist canton, reduced to clear golden heraldic marks.
            repeat(2) { index ->
                val y = h * (.16f + index * .15f)
                val lion = Path().apply {
                    moveTo(w * .07f, y + h * .045f); lineTo(w * .14f, y); lineTo(w * .19f, y + h * .035f)
                    lineTo(w * .28f, y + h * .015f); lineTo(w * .25f, y + h * .075f)
                    lineTo(w * .20f, y + h * .09f); lineTo(w * .12f, y + h * .085f); close()
                }
                drawPath(lion, Color(0xFFFFD21F))
            }
        }
        "SAINT_HELENA" -> {
            drawRect(Color(0xFF1F3B7A))
            drawRect(Color(0xFFCE1126), size = androidx.compose.ui.geometry.Size(w * .38f, h * .45f))
            drawRect(Color.White, topLeft = Offset(w * .12f, 0f), size = androidx.compose.ui.geometry.Size(w * .12f, h * .45f))
            drawRect(Color.White, topLeft = Offset(0f, h * .15f), size = androidx.compose.ui.geometry.Size(w * .38f, h * .15f))
            drawPath(Path().apply { moveTo(w * .62f, h * .45f); lineTo(w * .83f, h * .45f); lineTo(w * .92f, h * .72f); lineTo(w * .72f, h * .90f); lineTo(w * .56f, h * .67f); close() }, Color(0xFFFFD21F))
        }
        "NORWAY" -> {
            drawRect(Color(0xFFBA0C2F))
            drawRect(Color.White, topLeft = Offset(w * .27f, 0f), size = androidx.compose.ui.geometry.Size(w * .22f, h))
            drawRect(Color.White, topLeft = Offset(0f, h * .36f), size = androidx.compose.ui.geometry.Size(w, h * .28f))
            drawRect(Color(0xFF00205B), topLeft = Offset(w * .32f, 0f), size = androidx.compose.ui.geometry.Size(w * .12f, h))
            drawRect(Color(0xFF00205B), topLeft = Offset(0f, h * .42f), size = androidx.compose.ui.geometry.Size(w, h * .16f))
        }
    }
}

private fun DrawScope.drawStar(center: Offset, radius: Float, color: Color) {
    val path = Path()
    for (index in 0 until 10) {
        val angle = (-90.0 + index * 36.0) * (kotlin.math.PI / 180.0)
        val r = if (index % 2 == 0) radius else radius * .43f
        val point = Offset(center.x + kotlin.math.cos(angle).toFloat() * r, center.y + kotlin.math.sin(angle).toFloat() * r)
        if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
    }
    path.close()
    drawPath(path, color)
}


/**
 * The flags of a trip's countries in one row. A token is an emoji, or "asset:KEY" for a territory without an emoji
 * (Transnistria, Kosovo...), which is drawn with the same vector flags as the country list.
 */
@Composable
internal fun TripFlagRow(flags: List<String>, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Row(modifier, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        flags.forEach { token ->
            val key = token.removePrefix("asset:")
            when {
                token.startsWith("asset:") && key in CUSTOM_FLAGS ->
                    Canvas(Modifier.size(width = 24.dp, height = 16.dp).clip(RoundedCornerShape(3.dp)).background(Color.White)) { drawCustomFlag(key) }
                token.startsWith("asset:") -> Text("🌍", fontSize = 18.sp, maxLines = 1)
                else -> Text(token, fontSize = 20.sp, maxLines = 1)
            }
        }
    }
}

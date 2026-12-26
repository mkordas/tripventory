package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.shared.api.CountryItemDto

@Composable
internal fun CountryFlag(item: CountryItemDto, modifier: Modifier = Modifier, emojiSize: TextUnit = 23.sp,
                         emojiFamily: androidx.compose.ui.text.font.FontFamily = androidx.compose.ui.text.font.FontFamily.Default) {
    val strings = LocalUiStrings.current
    val flagDescription = strings.text(UiTextWorld.COUNTRY_FLAG, item.name)
    // Ascension and Tristan da Cunha share Saint Helena's catalogue flag key but fly their own ensigns.
    val key = countryFlagArtworkKey(item.mapKey, item.flagAssetKey) ?: item.mapKey
    if (key in CUSTOM_FLAGS) {
        Canvas(modifier.clip(RoundedCornerShape(4.dp)).background(Color.White).semantics {
            contentDescription = flagDescription
        }) { drawCustomFlag(key) }
    } else {
        Text(
            text = item.flagEmoji ?: "🌍",
            modifier = modifier.semantics { contentDescription = flagDescription },
            fontSize = emojiSize,
            fontFamily = emojiFamily,
            maxLines = 1
        )
    }
}

internal val CUSTOM_FLAGS = setOf(
    "TRANSNISTRIA", "NORTHERN_CYPRUS", "SABA", "KOSOVO", "SOMALILAND",
    "ABKHAZIA", "SOUTH_OSSETIA", "WESTERN_SAHARA",
    "ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND",
    "BONAIRE", "SINT_EUSTATIUS", "GUERNSEY", "JERSEY", "ISLE_OF_MAN", "ALDERNEY", "SARK", "SAINT_HELENA", "NORWAY",
    "TRISTAN_DA_CUNHA", "ASCENSION_ISLAND", "ITA", "AUT", "POL"
)

internal val OWN_ENSIGNS = setOf("TRISTAN_DA_CUNHA", "ASCENSION_ISLAND")

/** Catalogue asset key vs territory map key: Ascension and Tristan da Cunha share Saint Helena's asset but fly their own ensigns. */
internal fun countryFlagArtworkKey(mapKey: String?, flagAssetKey: String?): String? {
    val map = mapKey ?: return flagAssetKey
    return if (map in OWN_ENSIGNS) map else flagAssetKey ?: map
}

internal fun DrawScope.drawCustomFlag(key: String) {
    val w = size.width
    val h = size.height
    when (key) {
        "ITA" -> {
            drawRect(Color.White)
            drawRect(Color(0xFF009246), size = androidx.compose.ui.geometry.Size(w / 3, h))
            drawRect(Color(0xFFCE2B37), topLeft = Offset(w * 2 / 3, 0f), size = androidx.compose.ui.geometry.Size(w / 3, h))
        }
        "AUT" -> {
            drawRect(Color(0xFFED2939))
            drawRect(Color.White, topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
        }
        "POL" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFDC143C), topLeft = Offset(0f, h / 2), size = androidx.compose.ui.geometry.Size(w, h / 2))
        }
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
            // White field, a blue triangle in the lower fly, a yellow triangle in the upper hoist and a dark compass rose with a red star.
            drawRect(Color.White)
            drawPath(Path().apply { moveTo(w, 0f); lineTo(w, h); lineTo(0f, h); close() }, Color(0xFF003087))
            drawPath(Path().apply { moveTo(0f, h * .4167f); lineTo(0f, 0f); lineTo(w * .4167f, 0f); close() }, Color(0xFFFFD700))
            val dark = Color(0xFF101820)
            val c = Offset(w * .2778f, h * .4306f)
            val u = h / 180f
            drawPath(Path().apply {
                moveTo(c.x, c.y - 45 * u); lineTo(c.x + 26 * u, c.y); lineTo(c.x, c.y + 45 * u); lineTo(c.x - 26 * u, c.y); close()
                moveTo(c.x + 45 * u, c.y); lineTo(c.x, c.y + 26 * u); lineTo(c.x - 45 * u, c.y); lineTo(c.x, c.y - 26 * u); close()
            }, dark)
            drawCircle(dark, 39 * u, c)
            drawCircle(Color.White, 33.75f * u, c)
            drawPath(Path().apply {
                moveTo(c.x, c.y + 22.5f * u); lineTo(c.x - 19.5f * u, c.y - 11.25f * u); lineTo(c.x + 19.5f * u, c.y - 11.25f * u); close()
                moveTo(c.x, c.y - 22.5f * u); lineTo(c.x + 19.5f * u, c.y + 11.25f * u); lineTo(c.x - 19.5f * u, c.y + 11.25f * u); close()
            }, Color(0xFFD50032))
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
            // White field, red saltire, and the arms (a red shield with golden lions) under a golden crown at the centre.
            drawRect(Color.White)
            val red = Color(0xFFCE1126)
            drawLine(red, Offset(0f, 0f), Offset(w, h), strokeWidth = h * .17f)
            drawLine(red, Offset(w, 0f), Offset(0f, h), strokeWidth = h * .17f)
            val shield = Path().apply {
                moveTo(w * .41f, h * .27f); lineTo(w * .59f, h * .27f)
                lineTo(w * .58f, h * .56f); lineTo(w * .50f, h * .70f)
                lineTo(w * .42f, h * .56f); close()
            }
            drawPath(shield, Color.White)
            drawPath(shield, red, style = Stroke(width = h * .035f))
            repeat(3) { i -> drawRect(Color(0xFFFFD21F), topLeft = Offset(w * .44f, h * (.33f + i * .08f)), size = androidx.compose.ui.geometry.Size(w * .12f, h * .045f)) }
            drawRect(Color(0xFFFFD21F), topLeft = Offset(w * .42f, h * .17f), size = androidx.compose.ui.geometry.Size(w * .16f, h * .07f))
        }
        "ISLE_OF_MAN" -> {
            drawRect(Color(0xFFCE1126))
            val silver = Color(0xFFF1F1F1)
            val gold = Color(0xFFFFD21F)
            val centre = Offset(w * .5f, h * .5f)
            // Triskelion: three armoured legs, each a thigh, a bent knee and a shin whose foot, with a golden spur, points anticlockwise.
            repeat(3) { index ->
                rotate(index * 120f, pivot = centre) {
                    val u = h
                    val hip = Offset(centre.x, centre.y)
                    val knee = Offset(centre.x + u * .04f, centre.y - u * .20f)
                    val ankle = Offset(centre.x - u * .13f, centre.y - u * .27f)
                    val toe = Offset(centre.x - u * .26f, centre.y - u * .24f)
                    val cap = androidx.compose.ui.graphics.StrokeCap.Round
                    drawLine(silver, hip, knee, strokeWidth = u * .115f, cap = cap)
                    drawLine(silver, knee, ankle, strokeWidth = u * .095f, cap = cap)
                    drawLine(silver, ankle, toe, strokeWidth = u * .08f, cap = cap)
                    drawCircle(silver, u * .065f, knee)
                    drawCircle(gold, u * .045f, Offset(ankle.x - u * .02f, ankle.y + u * .06f))
                }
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
            drawEnsign(w, h)
            // Shield: sky over a green headland, in the fly.
            val shield = shieldPath(w * .66f, h * .46f, w * .24f, h * .42f)
            drawPath(shield, Color(0xFF5BA8E0))
            drawPath(Path().apply { moveTo(w * .66f, h * .74f); lineTo(w * .74f, h * .56f); lineTo(w * .90f, h * .74f); lineTo(w * .78f, h * .86f); close() }, Color(0xFF3E8E41))
            drawPath(shield, Color(0xFFFFD21F), style = Stroke(width = h * .03f))
        }
        "ASCENSION_ISLAND" -> {
            drawEnsign(w, h)
            val shield = shieldPath(w * .66f, h * .46f, w * .24f, h * .42f)
            drawPath(shield, Color(0xFF1F5FBF))
            drawPath(Path().apply { moveTo(w * .67f, h * .76f); lineTo(w * .78f, h * .55f); lineTo(w * .89f, h * .76f); lineTo(w * .78f, h * .84f); close() }, Color(0xFF6B8E23))
            drawPath(shield, Color.White, style = Stroke(width = h * .03f))
        }
        "TRISTAN_DA_CUNHA" -> {
            drawEnsign(w, h)
            val lobster = Color(0xFFB9803F)
            // The two crayfish supporters, the crowned helm and the shield with its blue chief and white field.
            drawOval(lobster, topLeft = Offset(w * .575f, h * .48f), size = androidx.compose.ui.geometry.Size(w * .12f, h * .28f))
            drawOval(lobster, topLeft = Offset(w * .805f, h * .48f), size = androidx.compose.ui.geometry.Size(w * .12f, h * .28f))
            drawPath(Path().apply { moveTo(w * .70f, h * .20f); lineTo(w * .76f, h * .06f); lineTo(w * .79f, h * .22f); close() }, Color.White)
            drawRect(Color(0xFFFFD21F), topLeft = Offset(w * .70f, h * .24f), size = androidx.compose.ui.geometry.Size(w * .12f, h * .08f))
            drawRect(Color(0xFFB8BEC6), topLeft = Offset(w * .715f, h * .34f), size = androidx.compose.ui.geometry.Size(w * .09f, h * .16f))
            val shield = shieldPath(w * .685f, h * .51f, w * .13f, h * .31f)
            drawPath(shield, Color.White)
            drawRect(Color(0xFF1F6FE0), topLeft = Offset(w * .685f, h * .51f), size = androidx.compose.ui.geometry.Size(w * .13f, h * .13f))
            drawPath(Path().apply { moveTo(w * .75f, h * .62f); lineTo(w * .79f, h * .72f); lineTo(w * .75f, h * .77f); lineTo(w * .71f, h * .72f); close() }, Color(0xFF1F6FE0))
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

/** A blue ensign: navy field with a Union Jack in the upper hoist quarter (simplified, centred diagonals). */
private fun DrawScope.drawEnsign(w: Float, h: Float) {
    drawRect(Color(0xFF012169))
    clipRect(0f, 0f, w * .5f, h * .5f) { drawUnionJack(w * .5f, h * .5f) }
}

private fun DrawScope.drawUnionJack(w: Float, h: Float) {
    val red = Color(0xFFC8102E)
    drawRect(Color(0xFF012169), size = androidx.compose.ui.geometry.Size(w, h))
    val stroke = h * .2f
    drawLine(Color.White, Offset(0f, 0f), Offset(w, h), strokeWidth = stroke)
    drawLine(Color.White, Offset(w, 0f), Offset(0f, h), strokeWidth = stroke)
    drawLine(red, Offset(0f, 0f), Offset(w, h), strokeWidth = stroke * .35f)
    drawLine(red, Offset(w, 0f), Offset(0f, h), strokeWidth = stroke * .35f)
    drawRect(Color.White, topLeft = Offset(w * .4f, 0f), size = androidx.compose.ui.geometry.Size(w * .2f, h))
    drawRect(Color.White, topLeft = Offset(0f, h * .35f), size = androidx.compose.ui.geometry.Size(w, h * .3f))
    drawRect(red, topLeft = Offset(w * .44f, 0f), size = androidx.compose.ui.geometry.Size(w * .12f, h))
    drawRect(red, topLeft = Offset(0f, h * .42f), size = androidx.compose.ui.geometry.Size(w, h * .16f))
}

/** A heater shield with its top-left corner at (x, y). */
private fun shieldPath(x: Float, y: Float, width: Float, height: Float) = Path().apply {
    moveTo(x, y); lineTo(x + width, y); lineTo(x + width, y + height * .55f)
    quadraticTo(x + width, y + height * .9f, x + width / 2, y + height)
    quadraticTo(x, y + height * .9f, x, y + height * .55f); close()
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
 * Explicitly uses [androidx.compose.ui.text.font.FontFamily.Default] so Skiko/WasmJS delegates regional-indicator
 * glyphs to the platform emoji font fallback (note: headless Chromium may race on first-frame emoji load).
 */
/** Decode only a complete pair of Unicode regional indicators (not arbitrary text or one indicator). */
internal fun regionalFlagIso2(token: String): String? {
    if (token.length != 4) return null
    fun letter(i: Int): Char? {
        if (token[i].code != 0xD83C || token[i + 1].code !in 0xDDE6..0xDDFF) return null
        return ('A'.code + token[i + 1].code - 0xDDE6).toChar()
    }
    return "${letter(0) ?: return null}${letter(2) ?: return null}"
}

internal fun tripFlagArtworkKey(token: String): String? {
    if (token.startsWith("asset:")) return token.removePrefix("asset:").takeIf { it in CUSTOM_FLAGS }
    return when (regionalFlagIso2(token)) {
        "IT" -> "ITA"
        "AT" -> "AUT"
        "PL" -> "POL"
        "NO" -> "NORWAY"
        "GG" -> "GUERNSEY"
        "JE" -> "JERSEY"
        "IM" -> "ISLE_OF_MAN"
        "SH" -> "SAINT_HELENA"
        "EH" -> "WESTERN_SAHARA"
        "XK" -> "KOSOVO"
        else -> null
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripFlagRow(
    flags: List<String>,
    modifier: Modifier = Modifier,
    preferStableCountryCodes: Boolean = false,
    emojiSize: TextUnit = 20.sp
) {
    val clean = flags.filter { it.isNotBlank() }
    if (preferStableCountryCodes) {
        FlowRow(
            modifier,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)
        ) {
            clean.forEach { TripFlagToken(it, true, emojiSize) }
        }
    } else {
        androidx.compose.foundation.layout.Row(
            modifier,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            clean.forEach { TripFlagToken(it, false, emojiSize) }
        }
    }
}

@Composable
private fun TripFlagToken(token: String, preferStableCountryCodes: Boolean, emojiSize: TextUnit) {
    val strings = LocalUiStrings.current
    val iso2 = regionalFlagIso2(token)
    val key = tripFlagArtworkKey(token)
    val hDp = (emojiSize.value * 0.8f).coerceAtLeast(10f).dp
    val wDp = (hDp.value * 1.5f).dp
    when {
        key != null -> Canvas(Modifier.size(width = wDp, height = hDp).clip(RoundedCornerShape(3.dp))
            .background(Color.White).testTag("trip-flag-$key").semantics {
                contentDescription = strings.text(UiTextWorld.COUNTRY_FLAG, iso2 ?: key)
            }) { drawCustomFlag(key) }
        preferStableCountryCodes && iso2 != null -> Text(iso2, modifier = Modifier.testTag("trip-flag-code-$iso2").semantics {
            contentDescription = strings.text(UiTextWorld.COUNTRY_CODE, iso2)
        }, fontSize = 12.sp, maxLines = 1)
        preferStableCountryCodes -> Unit  // No invented flag or unrecognised glyph.
        token.startsWith("asset:") -> Text("🌍", fontSize = (emojiSize.value - 2f).coerceAtLeast(10f).sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Default, maxLines = 1)
        else -> Text(token, fontSize = emojiSize, fontFamily = androidx.compose.ui.text.font.FontFamily.Default, maxLines = 1)
    }
}

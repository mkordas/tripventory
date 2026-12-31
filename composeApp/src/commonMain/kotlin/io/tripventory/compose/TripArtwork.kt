package io.tripventory.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

@Composable
internal fun compactTripLayout(): Boolean = with(androidx.compose.ui.platform.LocalDensity.current) {
    androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() < 600.dp
}

/**
 * The original 24 dp trip glyph artwork is compiled into the common vector bundle.
 * Wasm must not fetch tiny XML images on the first cold/offline Journeys composition.
 * The retained source XML artwork is the parity oracle; see TripArtworkParityTest.
 */
internal enum class TripArt(internal val sourceName: String, vararg strokes: Pair<Long, String>) {
    Journal("journal",
        0xFFACBFF1 to "M6 3H20V21H6C2 21 2 16 6 16H20M3 18V6Q3 3 6 3M8 3V16M12 8H16M12 11H14",
        0xFF91C9CB to "M12 8H16M12 11H14",
    ),
    Import("import",
        0xFFBCC7DB to "M12 3V15M7 10L12 15L17 10M3 15V18Q3 21 6 21H18Q21 21 21 18V15",
        0xFF93CBC9 to "M12 3V15M7 10L12 15L17 10",
    ),
    Stats("stats",
        0xFFBCC7DB to "M5 19V13M12 19V5M19 19V9",
        0xFF9DB5EF to "M12 19V5",
    ),
    Wrapped("wrap",
        0xFFB6B7E9 to "M3 16L1 5L13 3M6 7H21V21H6ZM13.5 10Q14 13.5 17 14Q14 14.5 13.5 18Q13 14.5 10 14Q13 13.5 13.5 10Z",
        0xFFE2C7A1 to "M13.5 10Q14 13.5 17 14Q14 14.5 13.5 18Q13 14.5 10 14Q13 13.5 13.5 10Z",
    ),
    Route("route",
        0xFFB0C1E5 to "M8 18H16C23 18 23 12 16 12H8C2 12 2 6 8 6H16M2.3,18a2.7,2.7 0,1 0,5.4,0a2.7,2.7 0,1 0,-5.4,0M16.3,6a2.7,2.7 0,1 0,5.4,0a2.7,2.7 0,1 0,-5.4,0",
        0xFF92D1C9 to "M2.3,18a2.7,2.7 0,1 0,5.4,0a2.7,2.7 0,1 0,-5.4,0",
    ),
    Tag("tag",
        0xFFACBFF1 to "M3 3H12L21 12L12 21L3 12ZM6.8,8a1.2,1.2 0,1 0,2.4,0a1.2,1.2 0,1 0,-2.4,0",
        0xFF94C9C6 to "M6.8,8a1.2,1.2 0,1 0,2.4,0a1.2,1.2 0,1 0,-2.4,0",
    ),
    Search("search",
        0xFFBCC7DB to "M3,10a7,7 0,1 0,14,0a7,7 0,1 0,-14,0M15 15L21 21",
        0xFF8EC5C9 to "M15 15L21 21",
    ),
    Edit("edit",
        0xFFBCC7DB to "M4 16L16 4Q18 2 20 4Q22 6 20 8L8 20L3 21ZM14 6L18 10",
    ),
    Bin("bin",
        0xFFBCC7DB to "M3 6H21M9 5V3H15V5M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6M10 10V17M14 10V17",
    ),
    City("city",
        0xFFA9BBE7 to "M2 21H22M4 21V7L13 3V21M13 9L20 12V21M8 10H9M8 14H9M8 18H9M16 15H17M16 18H17",
    ),
    Airport("airport",
        0xFF8FCBC7 to "M3 13L7 14L11 10L3 6L5 4L15 6L18 3Q22 1 21 5L17 9L20 19L18 21L13 13L9 17L10 21L8 22L5 17L2 15Z",
    ),
    Monument("monument",
        0xFFD9BD98 to "M2 9L12 3L22 9ZM5 12V18M10 12V18M14 12V18M19 12V18M2 21H22",
    ),
    Pin("pin",
        0xFFBCC7DB to "M12 22C7 17 4 13 4 10A8 8 0 1 1 20 10Q20 15 12 22ZM9,10a3,3 0,1 0,6,0a3,3 0,1 0,-6,0",
    ),
    ;

    val image: ImageVector by lazy {
        ImageVector.Builder("TripArt.$name", 24.dp, 24.dp, 24f, 24f).apply {
            for ((color, data) in strokes) {
                addPath(
                    pathData = addPathNodes(data),
                    stroke = SolidColor(Color(color)),
                    strokeLineWidth = 1.7f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
    }
}

@Composable
internal fun TripGlyph(art: TripArt, description: String? = null, modifier: Modifier = Modifier) {
    Image(art.image, description, modifier.size(if (compactTripLayout()) 18.dp else 20.dp))
}

@Composable
internal fun TripPlaceBadge(type: String) {
    val art = when (type) {
        "CITY" -> TripArt.City
        "AIRPORT" -> TripArt.Airport
        "ATTRACTION" -> TripArt.Monument
        else -> TripArt.Pin
    }
    TripGlyph(art)
}

// Ship the decorative skyline inside the common vector bundle rather than fetching
// a separate resource when an empty Journeys screen first mounts offline.
private val tripSummitArtwork: ImageVector by lazy {
    ImageVector.Builder("TripSummit", 480.dp, 116.dp, 480f, 116f)
        .addPath(pathData = addPathNodes("M18 94L103 62L134 71L183 41L268 80L342 43L463 94Z"),
        fill = SolidColor(Color(0xFF2B374F)))
        .addPath(pathData = addPathNodes("M268,53a24,24 0,1 0,48,0a24,24 0,1 0,-48,0"),
        fill = SolidColor(Color(0xFFD7AF88)))
        .addPath(pathData = addPathNodes("M71 94L156 61L176 67L222 23L263 63L276 58L333 94Z"),
        fill = SolidColor(Color(0xFF485C88)))
        .addPath(pathData = addPathNodes("M145 94L222 23L189 75L204 68L182 94Z"),
        fill = SolidColor(Color(0xFF7187B5)))
        .addPath(pathData = addPathNodes("M183 59L222 23L250 51L223 35L215 44L210 41Z"),
        fill = SolidColor(Color(0xFFBDCEEB)))
        .addPath(pathData = addPathNodes("M37 94L131 80L163 84L212 67L255 82L332 61L420 94Z"),
        fill = SolidColor(Color(0xFF30435F)))
        .addPath(pathData = addPathNodes("M92 94H405L220 100Z"),
        fill = SolidColor(Color(0xFF4F7587)))
        .addPath(pathData = addPathNodes("M172 104H281M232 109H260"),
        stroke = SolidColor(Color(0xFF75A5AD)),
        strokeLineWidth = 1.4f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round)
        .addPath(pathData = addPathNodes("M114 81C165 53 198 105 265 79S337 66 367 41"),
        stroke = SolidColor(Color(0xFF91D0CA)),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round)
        .addPath(pathData = addPathNodes("M110.3,81a3.7,3.7 0,1 0,7.4,0a3.7,3.7 0,1 0,-7.4,0"),
        fill = SolidColor(Color(0xFFCBD6EC)))
        .addPath(pathData = addPathNodes("M367 43Q356 32 356 25A11 11 0 1 1 378 25Q378 32 367 43Z"),
        stroke = SolidColor(Color(0xFFE1C5A3)),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round)
        .addPath(pathData = addPathNodes("M364,25a3,3 0,1 0,6,0a3,3 0,1 0,-6,0"),
        fill = SolidColor(Color(0xFFE1C5A3)))
        .build()
}

@Composable
internal fun TripLandscape() {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(tripSummitArtwork, null,
            Modifier.widthIn(max = 390.dp).fillMaxWidth().aspectRatio(480f / 116f), contentScale = ContentScale.Fit)
    }
}

@Composable
internal fun TripChevron(expanded: Boolean) {
    Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp))
}

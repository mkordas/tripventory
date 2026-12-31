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
import io.tripventory.compose.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun compactTripLayout(): Boolean = with(androidx.compose.ui.platform.LocalDensity.current) {
    androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() < 600.dp
}

/** Stroke-based SVG paths packaged as vector drawables for Android, iOS and Wasm. */
internal enum class TripArt(val drawable: DrawableResource) {
    Journal(Res.drawable.trip_journal), Import(Res.drawable.trip_import),
    Stats(Res.drawable.trip_stats), Wrapped(Res.drawable.trip_wrap),
    Route(Res.drawable.trip_route), Tag(Res.drawable.trip_tag),
    Search(Res.drawable.trip_search), Edit(Res.drawable.trip_edit), Bin(Res.drawable.trip_bin),
    City(Res.drawable.trip_city), Airport(Res.drawable.trip_airport),
    Monument(Res.drawable.trip_monument), Pin(Res.drawable.trip_pin)
}

@Composable
internal fun TripGlyph(art: TripArt, description: String? = null, modifier: Modifier = Modifier) {
    Image(painterResource(art.drawable), description, modifier.size(if (compactTripLayout()) 18.dp else 20.dp))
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

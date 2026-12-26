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

@Composable
internal fun TripLandscape() {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(painterResource(Res.drawable.trip_summit), null,
            Modifier.widthIn(max = 390.dp).fillMaxWidth().aspectRatio(480f / 116f), contentScale = ContentScale.Fit)
    }
}

@Composable
internal fun TripChevron(expanded: Boolean) {
    Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp))
}

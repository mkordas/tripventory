package io.tripventory.compose.countryprofile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.countryprofile.CountryProfileDto
import kotlin.math.cos
import kotlin.math.max

internal enum class CountryMapLens {
    WORLD,
    COUNTRY,
    ROUTE,
}

/**
 * Edge-to-edge zoomable, pannable 2D geographic atlas panel built on bundled [WorldMapData].
 * Serves as the truthful 2D equivalent while unmerged 3D globe PRs (#921, #924, #887) remain open.
 * Always keeps an accessible non-map list toggle and avoids trapping normal page scroll.
 */
@Composable
internal fun CountryProfileCartography(
    profile: CountryProfileDto,
    modifier: Modifier = Modifier,
    compareKey: String? = null,
    heightDp: Int = 248,
) {
    val strings = LocalUiStrings.current
    var lens by remember { mutableStateOf(CountryMapLens.COUNTRY) }
    var zoom by remember(profile.mapKey, lens) { mutableFloatStateOf(1f) }
    var panX by remember(profile.mapKey, lens) { mutableFloatStateOf(0f) }
    var panY by remember(profile.mapKey, lens) { mutableFloatStateOf(0f) }
    var showAltList by remember { mutableStateOf(false) }

    val allRings by androidx.compose.runtime.produceState(initialValue = WorldMapData.rings) {
        if (value.isEmpty()) {
            value = WorldMapData.ensureLoaded()
        }
    }
    val targetRings = remember(profile.mapKey, allRings) {
        allRings.filter { it.countryKey.equals(profile.mapKey, ignoreCase = true) }
    }
    val compareRings = remember(compareKey, allRings) {
        if (compareKey.isNullOrBlank()) emptyList()
        else allRings.filter { it.countryKey.equals(compareKey, ignoreCase = true) }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0C1220), Color(0xFF10192D), Color(0xFF0B111E)),
                )
            )
            .semantics {
                contentDescription = "${profile.name} geographic map"
            },
    ) {
        if (showAltList) {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                profile.atlas.regionName?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (profile.atlas.neighbourKeys.isNotEmpty()) {
                    Text(
                        text = "Borders: ${profile.atlas.neighbourKeys.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                val coords = if (profile.centerLatitude != null && profile.centerLongitude != null) {
                    "${profile.centerLatitude}, ${profile.centerLongitude}"
                } else null
                if (coords != null) {
                    Text(
                        text = "Center: $coords",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(profile.mapKey, lens) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            val nextZoom = (zoom * gestureZoom).coerceIn(1f, 5f)
                            zoom = nextZoom
                            if (nextZoom > 1.05f) {
                                panX += pan.x
                                panY += pan.y
                            } else {
                                panX = 0f
                                panY = 0f
                            }
                        }
                    },
            ) {
                // Fine cartographic graticule
                val gridColor = Color(0xFF879CF3).copy(alpha = 0.07f)
                val stepX = size.width / 6f
                val stepY = size.height / 4f
                for (gx in 1..5) {
                    drawLine(gridColor, Offset(gx * stepX, 0f), Offset(gx * stepX, size.height), strokeWidth = 1f)
                }
                for (gy in 1..3) {
                    drawLine(gridColor, Offset(0f, gy * stepY), Offset(size.width, gy * stepY), strokeWidth = 1f)
                }

                val activeAccent = if (profile.visited) Color(0xFF48B591) else Color(0xFF879CF3)
                if (lens == CountryMapLens.WORLD || targetRings.isEmpty()) {
                    // World equirectangular context with active country highlighted
                    val pad = 12.dp.toPx()
                    val w = size.width - pad * 2f
                    val h = size.height - pad * 2f
                    for (ring in allRings) {
                        val coords = ring.coordinates
                        if (coords.size < 6) continue
                        val path = Path()
                        var i = 0
                        while (i + 1 < coords.size) {
                            val x = pad + ((coords[i] + 180f) / 360f) * w * zoom + panX
                            val y = pad + ((90f - coords[i + 1]) / 180f) * h * zoom + panY
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            i += 2
                        }
                        path.close()
                        val isTarget = ring.countryKey.equals(profile.mapKey, ignoreCase = true)
                        drawPath(path, if (isTarget) activeAccent.copy(alpha = 0.65f) else Color(0xFF23304A).copy(alpha = 0.72f))
                        if (isTarget) {
                            drawPath(path, activeAccent, style = Stroke(width = 1.6.dp.toPx()))
                        }
                    }
                } else {
                    // Country focus framing with antimeridian safety and coastal halo
                    val minLon = targetRings.minOf { it.minLon }
                    val maxLon = targetRings.maxOf { it.maxLon }
                    val minLat = targetRings.minOf { it.minLat }
                    val maxLat = targetRings.maxOf { it.maxLat }
                    val wrapsAntimeridian = (maxLon - minLon) > 240f
                    val midLatRad = ((minLat + maxLat) * 0.5) * kotlin.math.PI / 180.0
                    val cosLat = max(0.25, cos(midLatRad)).toFloat()
                    val normMinLon = if (wrapsAntimeridian) 150f else minLon
                    val normMaxLon = if (wrapsAntimeridian) 210f else maxLon
                    val spanLon = max(0.15f, (normMaxLon - normMinLon) * cosLat)
                    val spanLat = max(0.15f, maxLat - minLat)
                    val pad = 28.dp.toPx()
                    val availW = (size.width - pad * 2f).coerceAtLeast(1f)
                    val availH = (size.height - pad * 2f).coerceAtLeast(1f)
                    val scale = minOf(availW / spanLon, availH / spanLat) * zoom
                    val offX = (size.width - spanLon * scale) * 0.5f + panX
                    val offY = (size.height - spanLat * scale) * 0.5f + panY

                    // Optional equal-area neighbour / compare silhouette
                    if (compareRings.isNotEmpty()) {
                        for (ring in compareRings) {
                            val coords = ring.coordinates
                            if (coords.size < 6) continue
                            val cMinLon = compareRings.minOf { it.minLon }
                            val cMaxLat = compareRings.maxOf { it.maxLat }
                            val path = Path()
                            var i = 0
                            while (i + 1 < coords.size) {
                                val x = offX + (coords[i] - cMinLon) * cosLat * scale
                                val y = offY + (cMaxLat - coords[i + 1]) * scale
                                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                i += 2
                            }
                            path.close()
                            drawPath(path, Color(0xFFFFB96D).copy(alpha = 0.16f))
                            drawPath(path, Color(0xFFFFB96D).copy(alpha = 0.7f), style = Stroke(width = 1.dp.toPx()))
                        }
                    }

                    // Active country polygon(s) with luminous perimeter
                    for (ring in targetRings) {
                        val coords = ring.coordinates
                        if (coords.size < 6) continue
                        val path = Path()
                        var i = 0
                        while (i + 1 < coords.size) {
                            val rawLon = coords[i]
                            val lon = if (wrapsAntimeridian && rawLon < 0f) rawLon + 360f else rawLon
                            val x = offX + (lon - normMinLon) * cosLat * scale
                            val y = offY + (maxLat - coords[i + 1]) * scale
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            i += 2
                        }
                        path.close()
                        drawPath(path, activeAccent.copy(alpha = 0.18f))
                        drawPath(path, activeAccent.copy(alpha = 0.32f), style = Stroke(width = 5.dp.toPx()))
                        drawPath(path, activeAccent, style = Stroke(width = 1.6.dp.toPx()))
                    }

                    // Capital / center beacon
                    if (profile.centerLatitude != null && profile.centerLongitude != null) {
                        val rawLon = profile.centerLongitude!!.toFloat()
                        val lon = if (wrapsAntimeridian && rawLon < 0f) rawLon + 360f else rawLon
                        val cx = offX + (lon - normMinLon) * cosLat * scale
                        val cy = offY + (maxLat - profile.centerLatitude!!.toFloat()) * scale
                        drawCircle(Color(0xFFFFFFFF).copy(alpha = 0.18f), radius = 10.dp.toPx(), center = Offset(cx, cy))
                        drawCircle(Color(0xFFFFFFFF), radius = 3.5.dp.toPx(), center = Offset(cx, cy))
                    }
                }
            }
        }

        // Top-left compact segmented control: World / Country / Route
        Surface(
            shape = RoundedCornerShape(50),
            color = Color(0xFF101522).copy(alpha = 0.85f),
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
        ) {
            Row(modifier = Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf(
                    CountryMapLens.WORLD to strings.text(UiTextCountryProfile.MAP_WORLD),
                    CountryMapLens.COUNTRY to strings.text(UiTextCountryProfile.MAP_COUNTRY),
                    CountryMapLens.ROUTE to strings.text(UiTextCountryProfile.MAP_ROUTE),
                ).forEach { (option, label) ->
                    val selected = lens == option && !showAltList
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) Color(0xFF879CF3).copy(alpha = 0.25f) else Color.Transparent)
                            .clickable(role = Role.Tab) {
                                showAltList = false
                                lens = option
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) Color(0xFFCBD6FF) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Bottom-right controls: Fit & List alternative
        Row(
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (zoom > 1.05f || panX != 0f || panY != 0f) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xFF101522).copy(alpha = 0.85f),
                    modifier = Modifier.clickable {
                        zoom = 1f; panX = 0f; panY = 0f
                    },
                ) {
                    Text(
                        text = strings.text(UiTextCountryProfile.MAP_FIT),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0xFF101522).copy(alpha = 0.85f),
                modifier = Modifier.clickable { showAltList = !showAltList },
            ) {
                Text(
                    text = strings.text(UiTextCountryProfile.MAP_ALT_LIST),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        // Discreet capital / region caption
        val caption = listOfNotNull(profile.atlas.capital, profile.atlas.regionName).joinToString(" · ")
        if (caption.isNotEmpty() && !showAltList) {
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFD6DEEE),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF101522).copy(alpha = 0.72f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

package io.tripventory.compose.countryprofile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.countryFramingBounds
import io.tripventory.shared.api.CountryItemDto
import kotlin.math.cos
import kotlin.math.max

/** CompositionLocal callback to open the typed interactive Country Profile (`#/country/<key>`). */
internal val LocalOpenCountryProfile = staticCompositionLocalOf<((String) -> Unit)?> { null }

/**
 * Shared accessible link combining [CountryFlag] + country name as one destination.
 * On pointer hover or keyboard focus, shows a lightweight silhouette preview (zero network calls).
 */
@Composable
internal fun CountryLink(
    country: CountryItemDto,
    onOpenCountry: (String) -> Unit,
    modifier: Modifier = Modifier,
    showPreview: Boolean = true,
    visitedLabel: String? = null,
    ratingText: String? = null,
) {
    val strings = LocalUiStrings.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val showPopup = showPreview && (hovered || focused)
    val a11yLabel = "${country.name} — ${strings.text(UiTextCountryProfile.OPEN_PROFILE)}"

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .hoverable(interactionSource)
                .onKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) true else false
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = { onOpenCountry(country.mapKey) },
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = a11yLabel
                }
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CountryFlag(country, Modifier.size(width = 24.dp, height = 17.dp), emojiSize = 15.sp)
            Text(
                text = country.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showPopup) {
            Popup(
                alignment = Alignment.TopStart,
                properties = PopupProperties(focusable = false),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier.padding(top = 34.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CountryMiniSilhouette(
                            mapKey = country.mapKey,
                            accent = if (country.visited) Color(0xFF48B591) else Color(0xFF879CF3),
                            modifier = Modifier.size(56.dp, 40.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = country.name,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = buildList {
                                ratingText?.let { add(it) }
                                if (visitedLabel != null) add(visitedLabel)
                                else if (country.visited) add(strings.text("cp.visited"))
                            }.joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (country.visited) Color(0xFF48B591) else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Lightweight zero-network country outline rendered directly from bundled [WorldMapData]. */
@Composable
internal fun CountryMiniSilhouette(
    mapKey: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val rings = remember(mapKey) {
        WorldMapData.rings.filter { it.countryKey.equals(mapKey, ignoreCase = true) }
    }
    val frame = remember(rings) { countryFramingBounds(rings) }
    Canvas(modifier = modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF101522))) {
        if (frame == null) {
            drawCircle(color = accent.copy(alpha = 0.35f), radius = size.minDimension * 0.25f)
            return@Canvas
        }
        val minLon = frame.west
        val maxLon = frame.east
        val minLat = frame.south
        val maxLat = frame.north
        val midLatRad = ((minLat + maxLat) * 0.5) * kotlin.math.PI / 180.0
        val cosLat = max(0.25, cos(midLatRad)).toFloat()
        val spanLon = max(0.05f, (maxLon - minLon) * cosLat)
        val spanLat = max(0.05f, maxLat - minLat)
        val pad = 4.dp.toPx()
        val availW = (size.width - pad * 2f).coerceAtLeast(1f)
        val availH = (size.height - pad * 2f).coerceAtLeast(1f)
        val scale = minOf(availW / spanLon, availH / spanLat)
        val drawW = spanLon * scale
        val drawH = spanLat * scale
        val offX = (size.width - drawW) * 0.5f
        val offY = (size.height - drawH) * 0.5f

        for (ring in rings) {
            val coords = ring.coordinates
            if (coords.size < 6) continue
            val path = Path()
            val longitudeShift = frame.longitudeShift(ring)
            var i = 0
            while (i + 1 < coords.size) {
                val lon = coords[i] + longitudeShift
                val lat = coords[i + 1]
                val x = offX + (lon - minLon) * cosLat * scale
                val y = offY + (maxLat - lat) * scale
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                i += 2
            }
            path.close()
            drawPath(path, accent.copy(alpha = 0.22f))
            drawPath(path, accent, style = Stroke(width = 1.2.dp.toPx()))
        }
        drawCircle(accent.copy(alpha = 0.08f), radius = 0f, center = Offset.Zero)
    }
}

package io.tripventory.compose.globe

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import io.tripventory.compose.TripventoryDarkColors
import io.tripventory.compose.TripventorySemanticColors

/** How a line on the globe came to be known. Drawn differently, never merged: an estimate must not look observed. */
internal enum class GlobeRouteKind {
    /** Recorded positions, or positions observed while the flight was tracked. */
    RECORDED,
    /** Recorded positions with a current live fix at the end. */
    LIVE,
    /** Great-circle progress derived from the schedule. */
    ESTIMATED,
    /** From the current position to the destination. */
    REMAINING,
    /** The itinerary that was abandoned by a diversion. */
    ORIGINAL_PLAN,
    /** Other airport pairs in a rotation, without measured ground tracks. */
    CONTEXT_ESTIMATE,
    /** Subsequent estimated legs of the assigned aircraft. */
    ONWARD,
    /** Joins two recorded stretches without claiming where the aircraft flew. */
    MISSING_TELEMETRY,
}

@Immutable
internal data class GlobeRoute(val points: List<GlobeVector>, val kind: GlobeRouteKind)

internal enum class GlobeMarkerKind { ORIGIN, DESTINATION, ABANDONED }

@Immutable
internal data class GlobeMarker(val position: GlobeVector, val kind: GlobeMarkerKind, val label: String? = null, val flag: GlobeFlag? = null)

@Immutable
internal data class GlobeAircraft(
    val position: GlobeVector,
    val headingDegrees: Double,
    val shape: GlobeAircraftShape = GlobeAircraftShape.GENERIC_JET,
    val live: Boolean = false,
)

/** What is on the globe, independent of who looks at it, how it is drawn, and where the data came from. */
@Immutable
internal data class GlobeScene(
    val routes: List<GlobeRoute> = emptyList(),
    val markers: List<GlobeMarker> = emptyList(),
    val aircraft: GlobeAircraft? = null,
    /** Point where the Sun is overhead at the depicted instant; null draws neutral light without day or night. */
    val subsolarPoint: GlobeVector? = null,
    /** Territory keys to tint, decided by the canonical footprint owner and never by the renderer. */
    val visitedKeys: Set<String> = emptySet(),
    val territoryNames: Map<String, String> = emptyMap(),
    /** Raised arcs, nodes and the moving silhouette of a film; null everywhere else. */
    val film: GlobeFilmLayer? = null,
    /** In a rotation the timeline also identifies every stop. Prefer omission to overlapping labels. */
    val declutterStops: Boolean = false,
)

@Immutable
internal data class GlobePalette(
    val space: Color,
    val oceanDeep: Color,
    val oceanShelf: Color,
    val land: Color,
    val visitedLand: Color,
    val border: Color,
    val graticule: Color,
    val night: Color,
    val star: Color,
    val brand: Color,
    val live: Color,
    val ink: Color,
    val muted: Color,
    val label: Color,
    val visitedGradientEnd: Color? = null,
    /** Colours of the sky from top to bottom; null leaves it in [space]. */
    val sky: List<Color>? = null,
    /** Words on the sky. [ink] stays for everything that lies on the Earth. */
    val type: Color = Color.White,
    val quietType: Color = Color(0xFFD3DCEC),
    /** Changing colours of a block of codes. */
    val tints: List<Color> = listOf(Color.White, Color(0xFF8FEFFF), Color(0xFF9CB8FF), Color(0xFFC3A8FF)),
    /** Start and end colours of film routes. */
    val arcs: List<Pair<Color, Color>> = listOf(Color(0xFF216BFF) to Color(0xFF73EDFF), Color(0xFF8C5CFF) to Color(0xFF73EDFF), Color(0xFF216BFF) to Color(0xFF8C5CFF)),
    val glow: Color = Color(0xFF73EDFF),
    /** Routes add their light to a dark picture; over a bright one they are painted. */
    val additive: Boolean = true,
) {
    val bright: Boolean get() = !additive
}

/** Atlas: deep ocean, quiet slate land and crisp outlines, so the journey is always the brightest thing on screen. */
internal fun globePalette(): GlobePalette = ATLAS_PALETTE

private val ATLAS_PALETTE = GlobePalette(
    space = Color(0xFF0A0E18),
    oceanDeep = Color(0xFF10304F),
    oceanShelf = Color(0xFF2A6390),
    land = Color(0xFF526B70),
    visitedLand = Color(0xFF3D9C78),
    border = Color(0x9ABFD2DE),
    graticule = Color(0x1F93C5FD),
    night = Color(0xFF060B18),
    star = Color(0xFFDCE6FF),
    brand = TripventoryDarkColors.primary,
    live = TripventorySemanticColors.success,
    ink = Color(0xFFF6F8FE),
    muted = TripventoryDarkColors.onSurfaceVariant,
    label = TripventoryDarkColors.onSurface,
)

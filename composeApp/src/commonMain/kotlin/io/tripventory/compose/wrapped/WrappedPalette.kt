package io.tripventory.compose.wrapped

import androidx.compose.ui.graphics.Color
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.shared.domain.wrapped.WrappedSlideKind

/**
 * The colours of the film "My year on the map". Depth is the navy of the app and of the Travel film; brand blue, the mint of the
 * year passport and the gold of the atlas cover speak only where they mean something. The film is drawn the same whatever theme
 * or control surrounds it, so none of these follow the state of the interface.
 */
internal object YearMapPalette {
    private val passport = WrappedSlideKind.YEAR_PASSPORT.palette()
    private val brand = io.tripventory.compose.TripventoryDarkColors.primary

    /** Paper around the year and the edges of every picture. */
    val ink = Color(0xFF080D19)
    val inkLight = Color(0xFF0E1527)
    val ocean = Color(0xFF101B32)
    /** Light over the region that the film is about. */
    val light = brand
    val coast = Color(0xFF5D78AE)
    val graticule = Color(0xFF8FA6D6)
    val land = Color(0xFF2C3E5E)
    val earlier = Color(0xFF526887)
    val earlierEdge = Color(0xFF8499B8)
    val returning = brand
    val returningEdge = Color(0xFFE6EBFF)
    val fresh = passport.accent
    val freshEdge = Color(0xFFD2FFF7)
    /** A visit of the year whose earlier history is not certain. */
    val visited = Color(0xFFDDE6F4)
    val milestone = WrappedSlideKind.ATLAS_COVER.palette().accent
    val type = Color(0xFFF5F7FF)
    val quietType = Color(0xFFB9C4DD)

    /** Seen through the cut-out year the same map is lit from behind, so the figures read at the size of a thumbnail. */
    val windowTop = Color(0xFF52689F)
    val windowBottom = Color(0xFF34467A)
    val windowLand = Color(0xFF8094CB)
}

/** The colours of one kind of slide. Deliberately cool and warm neutrals: no pink or magenta. */
internal fun WrappedSlideKind.palette(): CollectorPalette = when (this) {
    WrappedSlideKind.YEAR_PASSPORT -> CollectorPalette(Color(0xFF06222E), Color(0xFF0B4A55), Color(0xFF5EEAD4))
    WrappedSlideKind.JOURNEY_PASSPORT -> CollectorPalette(Color(0xFF1A1030), Color(0xFF3A2670), Color(0xFFFFB86B))
    WrappedSlideKind.EXPLORE, WrappedSlideKind.WORLDMARK -> CollectorPalette(Color(0xFF07182B), Color(0xFF123A5C), Color(0xFF8BE3D0))
    WrappedSlideKind.STAMP_SHEET, WrappedSlideKind.ATLAS_COVER -> CollectorPalette(Color(0xFF101A33), Color(0xFF263F78), Color(0xFFF2C46D))
    WrappedSlideKind.LIFETIME_PASSPORT -> CollectorPalette(Color(0xFF0A1A33), Color(0xFF16305C), Color(0xFFF5C95C))
    WrappedSlideKind.AIRPORT_COLLECTOR -> CollectorPalette(Color(0xFF08183A), Color(0xFF15408A), Color(0xFF7CC0FF))
    WrappedSlideKind.FLEET_RECAP -> CollectorPalette(Color(0xFF0A2420), Color(0xFF14473B), Color(0xFF6EE7A8))
    WrappedSlideKind.WORLD_SET_MILESTONE -> CollectorPalette(Color(0xFF2A1708), Color(0xFF52330F), Color(0xFFFFB454))
    WrappedSlideKind.COLLECTOR_CARD -> CollectorPalette(Color(0xFF14171F), Color(0xFF2A303D), Color(0xFFEBCB7A))
    WrappedSlideKind.DISTANCE -> CollectorPalette(Color(0xFF0B1B2B), Color(0xFF1D3F5E), Color(0xFF67E8F9))
    WrappedSlideKind.FLIGHTS_BY_MONTH -> CollectorPalette(Color(0xFF0A2318), Color(0xFF14532D), Color(0xFFA3E635))
    WrappedSlideKind.FLIGHTS_BY_YEAR -> CollectorPalette(Color(0xFF1F1A08), Color(0xFF4A3B0E), Color(0xFFFACC15))
    WrappedSlideKind.TOP_ROUTES -> CollectorPalette(Color(0xFF2A120D), Color(0xFF5C2417), Color(0xFFFF9A76))
    WrappedSlideKind.TOP_AIRPORTS -> CollectorPalette(Color(0xFF111C2E), Color(0xFF283A5E), Color(0xFF93C5FD))
    WrappedSlideKind.TOP_AIRLINES -> CollectorPalette(Color(0xFF1C1B0E), Color(0xFF45431A), Color(0xFFE5E05A))
    WrappedSlideKind.TOP_AIRCRAFT -> CollectorPalette(Color(0xFF0E2430), Color(0xFF1D5A73), Color(0xFF7DD3FC))
    WrappedSlideKind.YEAR_VS_LAST -> CollectorPalette(Color(0xFF081F2E), Color(0xFF17566B), Color(0xFF4ADE80))
    WrappedSlideKind.YEAR_DISCOVERIES -> CollectorPalette(Color(0xFF0A2029), Color(0xFF145263), Color(0xFF38BDF8))
    WrappedSlideKind.MONTH_PATTERN -> CollectorPalette(Color(0xFF0E1236), Color(0xFF2D3A8C), Color(0xFF93A8FF))
    WrappedSlideKind.FLIGHT_LENGTHS -> CollectorPalette(Color(0xFF101820), Color(0xFF2B3B4A), Color(0xFFBEF264))
    WrappedSlideKind.TOP_LONGEST -> CollectorPalette(Color(0xFF14102E), Color(0xFF352A70), Color(0xFFFFD166))
    WrappedSlideKind.TOP_COUNTRIES -> CollectorPalette(Color(0xFF1A1236), Color(0xFF3B2A78), Color(0xFFC4B5FD))
    WrappedSlideKind.AROUND_THE_GLOBE -> CollectorPalette(Color(0xFF04262B), Color(0xFF0B5560), Color(0xFFFB923C))
    WrappedSlideKind.HABITS -> CollectorPalette(Color(0xFF0F2A1D), Color(0xFF1F6B4A), Color(0xFFFDE047))
    WrappedSlideKind.COUNTRY_TALLY -> CollectorPalette(Color(0xFF06222B), Color(0xFF0E4F63), Color(0xFF22D3EE))
    WrappedSlideKind.RAREST_COUNTRIES -> CollectorPalette(Color(0xFF1A1030), Color(0xFF3A2670), Color(0xFFA78BFA))
    WrappedSlideKind.COUNTRY_EXTREMES -> CollectorPalette(Color(0xFF0B1F2A), Color(0xFF1D4E5F), Color(0xFF5EEAD4))
    WrappedSlideKind.RECENT_COUNTRIES -> CollectorPalette(Color(0xFF1B1A0A), Color(0xFF4A4413), Color(0xFFFDE047))
    WrappedSlideKind.POPULATION_REACH -> CollectorPalette(Color(0xFF2A1408), Color(0xFF63330F), Color(0xFFFB923C))
    WrappedSlideKind.LANDMARKS -> CollectorPalette(Color(0xFF0F2318), Color(0xFF1E5A3A), Color(0xFF86EFAC))
    WrappedSlideKind.HIGHEST_PLACES -> CollectorPalette(Color(0xFF101C30), Color(0xFF2A4A7A), Color(0xFFBAE6FD))
    WrappedSlideKind.PLACES_TIMELINE -> CollectorPalette(Color(0xFF1C1408), Color(0xFF4F3A12), Color(0xFFFCD34D))
    WrappedSlideKind.HIDDEN_GEMS -> CollectorPalette(Color(0xFF0C2A2A), Color(0xFF146666), Color(0xFF2DD4BF))
    WrappedSlideKind.MOST_REVISITED -> CollectorPalette(Color(0xFF241410), Color(0xFF5A2E1E), Color(0xFFFDBA74))
    WrappedSlideKind.SIGHTS_PROGRESS -> CollectorPalette(Color(0xFF14233A), Color(0xFF2C4F86), Color(0xFF7DD3FC))
    WrappedSlideKind.TOP_SIGHTS_SEEN -> CollectorPalette(Color(0xFF221A0C), Color(0xFF5B4515), Color(0xFFFACC15))
    WrappedSlideKind.SIGHT_EXTREMES -> CollectorPalette(Color(0xFF0B2420), Color(0xFF17594C), Color(0xFF6EE7B7))
    WrappedSlideKind.ROAD_TRIPS_OVERVIEW -> CollectorPalette(Color(0xFF1F1A12), Color(0xFF4A3C26), Color(0xFFF59E0B))
    WrappedSlideKind.LONGEST_TRIPS -> CollectorPalette(Color(0xFF1A1630), Color(0xFF3B3470), Color(0xFFC7D2FE))
    WrappedSlideKind.TRAVEL_MODES -> CollectorPalette(Color(0xFF0F2430), Color(0xFF1E586E), Color(0xFF67E8F9))
    WrappedSlideKind.ROAD_COUNTRIES -> CollectorPalette(Color(0xFF2A1810), Color(0xFF5E3520), Color(0xFFFDBA74))
    WrappedSlideKind.ROAD_FIRSTS -> CollectorPalette(Color(0xFF0E2A12), Color(0xFF1E6B2C), Color(0xFFBEF264))
    WrappedSlideKind.ROAD_PACE -> CollectorPalette(Color(0xFF1E1B2E), Color(0xFF3F3A66), Color(0xFFFDE68A))
    WrappedSlideKind.JOURNEYS_TOTAL -> CollectorPalette(Color(0xFF081A2E), Color(0xFF174A7C), Color(0xFF38BDF8))
    WrappedSlideKind.ALL_IN_ONE -> CollectorPalette(Color(0xFF161616), Color(0xFF2E2E3A), Color(0xFFF5C95C))
    WrappedSlideKind.TRAVEL_STREAK -> CollectorPalette(Color(0xFF1B2A0F), Color(0xFF3F6B1B), Color(0xFFA3E635))
    WrappedSlideKind.TROPHY_CABINET -> CollectorPalette(Color(0xFF2A2008), Color(0xFF6B5210), Color(0xFFFFD166))
    WrappedSlideKind.CLOSEST_SETS -> CollectorPalette(Color(0xFF14212E), Color(0xFF2E5675), Color(0xFF93C5FD))
    WrappedSlideKind.EXPLORER_SCORE -> CollectorPalette(Color(0xFF0F1B2E), Color(0xFF1F3F7A), Color(0xFFFBBF24))
    WrappedSlideKind.COMPASS -> CollectorPalette(Color(0xFF0A1F2E), Color(0xFF14506E), Color(0xFF22D3EE))
    WrappedSlideKind.FARTHEST_APART -> CollectorPalette(Color(0xFF120F2E), Color(0xFF2F2A78), Color(0xFF818CF8))
    WrappedSlideKind.AIRPORTS_BY_COUNTRY -> CollectorPalette(Color(0xFF0C2030), Color(0xFF1C5272), Color(0xFF7DD3FC))
    WrappedSlideKind.ROUND_TRIPS -> CollectorPalette(Color(0xFF1F1410), Color(0xFF4D3426), Color(0xFFFCD34D))
    WrappedSlideKind.REPEAT_AIRCRAFT -> CollectorPalette(Color(0xFF0E2220), Color(0xFF1A5750), Color(0xFF5EEAD4))
}

package io.tripventory.compose.globe

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * A staged look of the globe: its colours and where its Sun stands. One theme serves the Travel film, a live flight and the path of
 * one flight alike. The Sun is stage light that follows the camera and says nothing about the hour; the styles without a theme keep
 * the real one.
 *
 * @param palette every colour, also those of the drawn globe that replaces the pictures on older devices.
 */
internal class GlobeTheme private constructor(val palette: GlobePalette, private val side: Double, private val height: Double, private val behind: Double, val light: GlobeStageLight = GlobeStageLight()) {
    /** @param sway from -1 to 1, a slow walk of the light during a film. */
    fun sun(view: GlobeView, sway: Double = 0.0): GlobeVector = (view.right * (side + 0.18 * sway) + view.up * height + view.look * behind).normalized()

    companion object {
        /** White type and coloured light on an almost black sky. Borders are only hinted at: at night the cities draw the map. */
        val NIGHT = GlobeTheme(globePalette().copy(
            space = Color(0xFF03050B), night = Color(0xFF03050B), brand = Color(0xFF1F7DFF), ink = Color.White, border = Color(0x4DBFD2EE), graticule = Color.Transparent,
        ), side = 0.42, height = 0.56, behind = 0.70)

        /** Dark type on a bright sky over the sunlit Earth; warm routes, because blue would drown in the sea. */
        val DAY = GlobeTheme(globePalette().copy(
            space = Color(0xFFEAF4FF), sky = listOf(Color(0xFFF7FBFF), Color(0xFFD6EAFF), Color(0xFF9CCBFA)),
            oceanDeep = Color(0xFF2B78B8), oceanShelf = Color(0xFF63B0DC), land = Color(0xFF9DB58A), visitedLand = Color(0xFFE8B04A),
            border = Color(0x66FFFFFF), graticule = Color.Transparent, night = Color(0xFF0A2342), star = Color.Transparent,
            brand = Color(0xFFFF4A2E), live = Color(0xFF16C172), ink = Color.White, muted = Color(0xFFDDE8F4), label = Color(0xFF0A1B33),
            type = Color(0xFF0A1B33), quietType = Color(0xFF3D5573), tints = listOf(Color(0xFF0A1B33), Color(0xFFE23A1E), Color(0xFF1762D6), Color(0xFF7A35C9)),
            arcs = listOf(Color(0xFFFF3D1F) to Color(0xFFFF8A1F), Color(0xFFE5267F) to Color(0xFFFF5A2B), Color(0xFFFF3D1F) to Color(0xFFD61F8C)),
            glow = Color(0xFFFFF1D6), additive = false,
        ), side = 0.32, height = 0.42, behind = -0.85, light = GlobeStageLight(exposure = 2.1f))

        /** The last light: the day ends across the picture, cities wake up on one side of it. */
        val SUNSET = GlobeTheme(globePalette().copy(
            space = Color(0xFF140A26), sky = listOf(Color(0xFF150B2E), Color(0xFF4A1C55), Color(0xFFB9475F)),
            oceanDeep = Color(0xFF3A2352), oceanShelf = Color(0xFF7D4468), land = Color(0xFF9C5F5C), visitedLand = Color(0xFFFFB65C),
            border = Color(0x3DFFE0C8), graticule = Color.Transparent, night = Color(0xFF12081F), star = Color(0x99FFE6DA),
            brand = Color(0xFFFF8A3D), ink = Color.White, quietType = Color(0xFFF6D9D6),
            tints = listOf(Color.White, Color(0xFFFFD08A), Color(0xFFFF9E8C), Color(0xFFFFA6D5)),
            arcs = listOf(Color(0xFFFF7A2E) to Color(0xFFFFE08A), Color(0xFFFF4F8B) to Color(0xFFFFC27A), Color(0xFFFF7A2E) to Color(0xFFFF6FB5)),
            glow = Color(0xFFFFD28A),
        ), side = 0.88, height = 0.34, behind = -0.10, light = GlobeStageLight(exposure = 2.6f, sunlight = Color(1f, 0.66f, 0.46f), air = Color(0xFFFF8C6B)))
    }
}

/** The look that the person chose. It belongs to them and not to a screen, so every globe opened afterwards follows it. */
@Stable
internal class GlobeLook {
    /** Null until something is chosen; each screen then starts with its own default. */
    var style by mutableStateOf<GlobeStyle?>(null)
    /** Flags beside the names of places. */
    var flags by mutableStateOf(false)
}

/** Null outside the running app; a screen then keeps a look of its own. */
internal val LocalGlobeLook = compositionLocalOf<GlobeLook?> { null }

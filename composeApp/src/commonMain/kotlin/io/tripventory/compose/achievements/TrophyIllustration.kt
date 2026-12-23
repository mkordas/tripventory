package io.tripventory.compose.achievements

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.trophy_airport_rarity
import io.tripventory.compose.resources.trophy_best_of_both_worlds
import io.tripventory.compose.resources.trophy_border_crosser
import io.tripventory.compose.resources.trophy_capitals
import io.tripventory.compose.resources.trophy_earth_living_museum
import io.tripventory.compose.resources.trophy_echoes_of_civilization
import io.tripventory.compose.resources.trophy_equatorial_belt
import io.tripventory.compose.resources.trophy_extended_atlas
import io.tripventory.compose.resources.trophy_extreme_approaches
import io.tripventory.compose.resources.trophy_fleet_collector
import io.tripventory.compose.resources.trophy_heritage_complete
import io.tripventory.compose.resources.trophy_high_altitude
import io.tripventory.compose.resources.trophy_islands_nature
import io.tripventory.compose.resources.trophy_iso249
import io.tripventory.compose.resources.trophy_mega_hubs
import io.tripventory.compose.resources.trophy_nature_masterpieces
import io.tripventory.compose.resources.trophy_polar_hemispheres
import io.tripventory.compose.resources.trophy_remote_islands
import io.tripventory.compose.resources.trophy_top_cities
import io.tripventory.compose.resources.trophy_un193
import io.tripventory.compose.resources.trophy_unesco
import io.tripventory.compose.resources.trophy_vaulted_time_traveller
import io.tripventory.compose.resources.trophy_where_worlds_meet
import io.tripventory.compose.resources.trophy_world_icons
import org.jetbrains.compose.resources.painterResource

/** Family artwork is decorative and independent of the places actually collected. */
@Composable
internal fun TrophyIllustration(familyId: String) {
    val art = when (familyId) {
        "airport_rarity" -> Res.drawable.trophy_airport_rarity
        "best_of_both_worlds" -> Res.drawable.trophy_best_of_both_worlds
        "border_crosser" -> Res.drawable.trophy_border_crosser
        "capitals" -> Res.drawable.trophy_capitals
        "earth_living_museum" -> Res.drawable.trophy_earth_living_museum
        "echoes_of_civilization" -> Res.drawable.trophy_echoes_of_civilization
        "equatorial_belt" -> Res.drawable.trophy_equatorial_belt
        "extended_atlas" -> Res.drawable.trophy_extended_atlas
        "extreme_approaches" -> Res.drawable.trophy_extreme_approaches
        "fleet_collector" -> Res.drawable.trophy_fleet_collector
        "heritage_complete" -> Res.drawable.trophy_heritage_complete
        "high_altitude" -> Res.drawable.trophy_high_altitude
        "islands_nature" -> Res.drawable.trophy_islands_nature
        "iso249" -> Res.drawable.trophy_iso249
        "mega_hubs" -> Res.drawable.trophy_mega_hubs
        "nature_masterpieces" -> Res.drawable.trophy_nature_masterpieces
        "polar_hemispheres" -> Res.drawable.trophy_polar_hemispheres
        "remote_islands" -> Res.drawable.trophy_remote_islands
        "top_cities" -> Res.drawable.trophy_top_cities
        "un193" -> Res.drawable.trophy_un193
        "unesco" -> Res.drawable.trophy_unesco
        "vaulted_time_traveller" -> Res.drawable.trophy_vaulted_time_traveller
        "where_worlds_meet" -> Res.drawable.trophy_where_worlds_meet
        "world_icons" -> Res.drawable.trophy_world_icons
        else -> Res.drawable.trophy_extended_atlas
    }
    Image(
        painter = painterResource(art),
        contentDescription = null,
        modifier = Modifier.size(65.dp, 52.dp).clip(RoundedCornerShape(8.dp))
            .testTag("trophy-art-$familyId"),
    )
}

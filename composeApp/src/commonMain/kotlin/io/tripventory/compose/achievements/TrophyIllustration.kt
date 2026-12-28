package io.tripventory.compose.achievements

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.testTag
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
import io.tripventory.compose.resources.trophy_airport_completion_pl
import io.tripventory.compose.resources.trophy_airport_completion_nl
import io.tripventory.compose.resources.trophy_metro_explorer
import io.tripventory.compose.resources.trophy_flight_distance
import io.tripventory.compose.resources.trophy_year_of_discovery
import io.tripventory.compose.resources.trophy_continental_weave
import io.tripventory.compose.resources.trophy_domestic_window
import io.tripventory.compose.resources.trophy_parallel_paths
import io.tripventory.compose.resources.trophy_thread_of_years
import io.tripventory.compose.resources.trophy_decades_of_discovery
import io.tripventory.compose.resources.trophy_country_portrait
import io.tripventory.compose.resources.trophy_beyond_the_capital
import io.tripventory.compose.resources.trophy_four_chapters
import io.tripventory.compose.resources.trophy_local_lens
import io.tripventory.compose.resources.trophy_flight_timeline
import io.tripventory.compose.resources.trophy_airport_atlas
import io.tripventory.compose.resources.trophy_route_odyssey
import io.tripventory.compose.resources.trophy_airline_passport
import io.tripventory.compose.resources.trophy_carrier_world
import io.tripventory.compose.resources.trophy_carrier_heritage
import io.tripventory.compose.resources.trophy_carrier_choices
import io.tripventory.compose.resources.trophy_aircraft_diversity
import io.tripventory.compose.resources.trophy_aircraft_lineages
import io.tripventory.compose.resources.trophy_aircraft_makers
import io.tripventory.compose.resources.trophy_propeller_heritage
import io.tripventory.compose.resources.trophy_classic_aircraft
import io.tripventory.compose.resources.trophy_flight_calendar
import io.tripventory.compose.resources.trophy_flight_years
import io.tripventory.compose.resources.trophy_continent_af
import io.tripventory.compose.resources.trophy_continent_as
import io.tripventory.compose.resources.trophy_continent_eu
import io.tripventory.compose.resources.trophy_continent_na
import io.tripventory.compose.resources.trophy_continent_sa
import io.tripventory.compose.resources.trophy_continent_oc
import io.tripventory.compose.resources.trophy_many_doors
import io.tripventory.compose.resources.trophy_islands_by_sea
import io.tripventory.compose.resources.trophy_sky_secrets
import io.tripventory.compose.resources.trophy_waymarked_world
import io.tripventory.compose.resources.trophy_roads_with_a_name
import io.tripventory.compose.resources.trophy_gateway_constellation
import io.tripventory.compose.resources.trophy_cabin_under_50
import io.tripventory.compose.resources.trophy_cabin_under_100
import io.tripventory.compose.resources.trophy_cabin_under_25
import io.tripventory.compose.resources.trophy_cabin_under_15
import io.tripventory.compose.resources.trophy_first_airbus
import io.tripventory.compose.resources.trophy_first_boeing
import io.tripventory.compose.resources.trophy_first_embraer
import io.tripventory.compose.resources.trophy_first_dhc
import io.tripventory.compose.resources.trophy_first_atr
import io.tripventory.compose.resources.trophy_first_bombardier
import io.tripventory.compose.resources.trophy_first_mcdonnell_douglas
import io.tripventory.compose.resources.trophy_first_cessna
import io.tripventory.compose.resources.trophy_first_fokker
import io.tripventory.compose.resources.trophy_first_saab
import io.tripventory.compose.resources.trophy_first_beechcraft
import io.tripventory.compose.resources.trophy_first_bae_systems
import io.tripventory.compose.resources.trophy_cabin_under_5
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageVector
import org.jetbrains.compose.resources.painterResource

internal val LocalOfflineTrophies = staticCompositionLocalOf<Map<DrawableResource, String>> { emptyMap() }

/** Family artwork is decorative and independent of the places actually collected. */
@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun TrophyIllustration(
    familyId: String,
    modifier: Modifier,
    earned: Boolean,
) {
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
        "airport_completion_pl" -> Res.drawable.trophy_airport_completion_pl
        "airport_completion_nl" -> Res.drawable.trophy_airport_completion_nl
        "metro_explorer" -> Res.drawable.trophy_metro_explorer
        "flight_distance" -> Res.drawable.trophy_flight_distance
        "year_of_discovery" -> Res.drawable.trophy_year_of_discovery
        "continental_weave" -> Res.drawable.trophy_continental_weave
        "domestic_window" -> Res.drawable.trophy_domestic_window
        "parallel_paths" -> Res.drawable.trophy_parallel_paths
        "thread_of_years" -> Res.drawable.trophy_thread_of_years
        "decades_of_discovery" -> Res.drawable.trophy_decades_of_discovery
        "country_portrait" -> Res.drawable.trophy_country_portrait
        "beyond_the_capital" -> Res.drawable.trophy_beyond_the_capital
        "four_chapters" -> Res.drawable.trophy_four_chapters
        "local_lens" -> Res.drawable.trophy_local_lens
        "flight_timeline" -> Res.drawable.trophy_flight_timeline
        "airport_atlas" -> Res.drawable.trophy_airport_atlas
        "route_odyssey" -> Res.drawable.trophy_route_odyssey
        "airline_passport" -> Res.drawable.trophy_airline_passport
        "carrier_world" -> Res.drawable.trophy_carrier_world
        "carrier_heritage" -> Res.drawable.trophy_carrier_heritage
        "carrier_choices" -> Res.drawable.trophy_carrier_choices
        "aircraft_diversity" -> Res.drawable.trophy_aircraft_diversity
        "aircraft_lineages" -> Res.drawable.trophy_aircraft_lineages
        "aircraft_makers" -> Res.drawable.trophy_aircraft_makers
        "propeller_heritage" -> Res.drawable.trophy_propeller_heritage
        "classic_aircraft" -> Res.drawable.trophy_classic_aircraft
        "flight_calendar" -> Res.drawable.trophy_flight_calendar
        "flight_years" -> Res.drawable.trophy_flight_years
        "continent_af" -> Res.drawable.trophy_continent_af
        "continent_as" -> Res.drawable.trophy_continent_as
        "continent_eu" -> Res.drawable.trophy_continent_eu
        "continent_na" -> Res.drawable.trophy_continent_na
        "continent_sa" -> Res.drawable.trophy_continent_sa
        "continent_oc" -> Res.drawable.trophy_continent_oc
        "many_doors" -> Res.drawable.trophy_many_doors
        "islands_by_sea" -> Res.drawable.trophy_islands_by_sea
        "sky_secrets" -> Res.drawable.trophy_sky_secrets
        "waymarked_world" -> Res.drawable.trophy_waymarked_world
        "roads_with_a_name" -> Res.drawable.trophy_roads_with_a_name
        "gateway_constellation" -> Res.drawable.trophy_gateway_constellation
        "cabin_under_50" -> Res.drawable.trophy_cabin_under_50
        "cabin_under_100" -> Res.drawable.trophy_cabin_under_100
        "cabin_under_25" -> Res.drawable.trophy_cabin_under_25
        "cabin_under_15" -> Res.drawable.trophy_cabin_under_15
        "first_airbus" -> Res.drawable.trophy_first_airbus
        "first_boeing" -> Res.drawable.trophy_first_boeing
        "first_embraer" -> Res.drawable.trophy_first_embraer
        "first_dhc" -> Res.drawable.trophy_first_dhc
        "first_atr" -> Res.drawable.trophy_first_atr
        "first_bombardier" -> Res.drawable.trophy_first_bombardier
        "first_mcdonnell_douglas" -> Res.drawable.trophy_first_mcdonnell_douglas
        "first_cessna" -> Res.drawable.trophy_first_cessna
        "first_fokker" -> Res.drawable.trophy_first_fokker
        "first_saab" -> Res.drawable.trophy_first_saab
        "first_beechcraft" -> Res.drawable.trophy_first_beechcraft
        "first_bae_systems" -> Res.drawable.trophy_first_bae_systems
        "cabin_under_5" -> Res.drawable.trophy_cabin_under_5
        else -> Res.drawable.trophy_extended_atlas
    }
    val xml = LocalOfflineTrophies.current[art]
    val painter = if (xml == null) {
        painterResource(art)
    } else {
        val density = LocalDensity.current
        rememberVectorPainter(remember(art, density) { xml.encodeToByteArray().decodeToImageVector(density) })
    }
    // Keep family colours legible before unlock. Earned art uses the original palette.
    val muted = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.62f) }) }
    Image(
        painter = painter,
        contentDescription = null,
        colorFilter = if (earned) null else muted,
        alpha = if (earned) 1f else 0.88f,
        modifier = modifier.testTag("trophy-art-$familyId"),
    )
}

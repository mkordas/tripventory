package io.tripventory.compose.mappamundi

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.mappamundi.MappaMundiTotals
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Renders the real map through Skia. Set `MAPPA_RENDER_DIR` to keep the frames as PNG files. */
class MappaMundiVisualJvmTest {
    private val renderDir = System.getenv("MAPPA_RENDER_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }

    private companion object { var world: MappaWorld? = null }

    private fun country(name: String, iso2: String, iso3: String, continent: String, visits: Int, visitors: Long) =
        OverviewStatsCountryDto(name = name, isoAlpha2 = iso2, isoAlpha3 = iso3, mapKey = iso3, annualVisitors = visitors,
            mappa = MappaMundiTotals(visits, visits, visits, visits * 4 % 17 + 1, visits % 5, 2004 + (name.length * 7 + visits) % 18, continent))

    private val few = listOf(
        country("Italy", "IT", "ITA", "EU", 3, 40_000_000), country("Japan", "JP", "JPN", "AS", 2, 25_000_000),
        country("Australia", "AU", "AUS", "OC", 1, 9_000_000), country("Brazil", "BR", "BRA", "SA", 1, 6_000_000),
        country("Canada", "CA", "CAN", "NA", 1, 22_000_000), country("Germany", "DE", "DEU", "EU", 1, 39_000_000),
        country("South Africa", "ZA", "ZAF", "AF", 1, 10_000_000),
    )
    private val many = few + listOf(
        country("Poland", "PL", "POL", "EU", 9, 19_000_000), country("France", "FR", "FRA", "EU", 6, 90_000_000),
        country("Spain", "ES", "ESP", "EU", 5, 80_000_000), country("Iceland", "IS", "ISL", "EU", 2, 2_000_000),
        country("Norway", "NO", "NOR", "EU", 2, 6_000_000), country("United States", "US", "USA", "NA", 6, 79_000_000),
        country("Mexico", "MX", "MEX", "NA", 2, 45_000_000), country("Peru", "PE", "PER", "SA", 2, 4_000_000),
        country("Bhutan", "BT", "BTN", "AS", 1, 100_000), country("Tuvalu", "TV", "TUV", "OC", 1, 3_000),
        country("New Zealand", "NZ", "NZL", "OC", 3, 3_900_000), country("Kenya", "KE", "KEN", "AF", 2, 2_000_000),
        country("Morocco", "MA", "MAR", "AF", 3, 13_000_000), country("Egypt", "EG", "EGY", "AF", 2, 13_000_000),
        country("India", "IN", "IND", "AS", 3, 17_000_000), country("Thailand", "TH", "THA", "AS", 4, 39_000_000),
        country("Indonesia", "ID", "IDN", "AS", 2, 16_000_000), country("Greece", "GR", "GRC", "EU", 4, 31_000_000),
        country("United Kingdom", "GB", "GBR", "EU", 4, 39_000_000),
    )

    private fun render(name: String, width: Int, height: Int, countries: List<OverviewStatsCountryDto>,
        language: String = "en", fontScale: Float = 1f, at: Long = 2_100, mode: MappaMode = MappaMode.ATLAS): Int = runBlocking {
        val tag = UiLanguages.fromTag(language)
        UiStrings.ensureLoaded(tag)
        val world = world ?: projectWorld(WorldMapData.ensureLoaded()).also { world = it }
        val density = 2f
        val scene = ImageComposeScene((width * density).toInt(), (height * density).toInt(), Density(density, fontScale)) {
            CompositionLocalProvider(LocalUiStrings provides UiStrings(tag)) {
                TripventoryTheme {
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        MappaEntry {}
                        MappaContent(countries, world, mode)
                    }
                }
            }
        }
        try {
            var image = scene.render(0)
            for (millis in 50..at step 50) image = scene.render(millis * 1_000_000)
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes
            renderDir?.let { File(it, "$name.png").writeBytes(bytes) }
            bytes.contentHashCode()
        } finally {
            scene.close()
        }
    }

    @Test
    fun medallionsLiftOffTheRealMapAndSettle() {
        val opening = render("phone-opening", 390, 844, few, at = 700)
        val settled = render("phone", 390, 844, few)
        assertTrue(opening != settled, "The opening frame must differ from the settled map")
        assertTrue(settled == render("phone-again", 390, 844, few, at = 2_400), "Nothing may move at rest")
    }

    @Test
    fun rendersWideDenseEmptyAndLargeText() {
        render("wide", 1000, 800, few)
        render("wide-many", 1000, 800, many)
        render("phone-many", 390, 844, many)
        render("bubbles-phone", 390, 844, few, mode = MappaMode.BUBBLES)
        render("bubbles-wide-many", 1000, 800, many, mode = MappaMode.BUBBLES)
        render("globe-phone", 390, 844, many, at = 3_000, mode = MappaMode.GLOBE)
        render("globe-wide", 1000, 800, many, at = 11_000, mode = MappaMode.GLOBE)
        render("phone-empty", 390, 600, emptyList())
        render("phone-large-text", 390, 1400, few, language = "pl", fontScale = 2f)
    }
}

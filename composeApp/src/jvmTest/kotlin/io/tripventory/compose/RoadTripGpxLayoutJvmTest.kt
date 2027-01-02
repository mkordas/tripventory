package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.timeline.LogbookRow
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.api.RoadTripCityStopDto
import io.tripventory.shared.api.RoadTripDto
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(ComposeSceneOnEdt::class)
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class RoadTripGpxLayoutJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `interrupted GPS trip never claims active recording and always shows its point count`() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val trip = RoadTripDto(id = "gps", activityId = "activity", title = "Synthetic route",
            captureMode = "GPS_RECORDING", status = "RECORDING", rowVersion = 0,
            createdAt = "2026-07-01T10:00:00Z", startsOn = "2026-07-01",
            travelMode = "CAR", customTitle = false, countriesVisited = listOf("France"), trackPointCount = 3)
        for (running in listOf(false, true)) {
            val density = Density(1f)
            val scene = ImageComposeScene(width = 390, height = 844, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            RoadTripListItem(trip, strings, onOpen = {}, onEdit = {}, onDelete = {}, locallyRecording = running)
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val tags = nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                assertTrue(("road-trip-recording-pill" in tags) == running)
                val count = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "road-trip-points-gps" }
                assertTrue(count.config.getOrNull(SemanticsProperties.Text)?.any { it.text == strings.text(UiTextWorld.GPS_POINTS_SAVED, 3L) } == true)
            } finally { scene.close() }
        }
    }

    @Test
    fun `German GPX choice remains readable at 200 percent`() {
        for (width in listOf(320, 920)) {
            val height = 640
            val density = Density(1f, 2f)
            val strings = UiStrings(UiLanguages.fromTag("de"))
            val scene = ImageComposeScene(width = width, height = height, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            RoadTripGpxImportPanel(
                                api = noCalls<RoadTripApi>(),
                                travelDataApi = noCalls<TravelDataApi>(),
                                strings = strings,
                                onCreated = { error("Initial GPX card must not create a trip") },
                                onOpenLogbook = { error("Initial display must not navigate") },
                            )
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val choose = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "road-trip-gpx-pick-file" }
                val touch = choose.touchBoundsInRoot
                assertTrue(touch.width >= 44f && touch.height >= 44f && touch.left >= 0f && touch.top >= 0f &&
                    touch.right <= width.toFloat() && touch.bottom <= height.toFloat(), "GPX choice clipped or undersized: $touch")
                for ((key, short) in listOf(UiTextWorld.ROAD_GPX_IMPORT_TITLE to "GPX",
                        UiTextWorld.LOGBOOK_TITLE to strings.text(UiTextWorld.ROAD_LOG_SHORT))) {
                    val full = strings.text(key)
                    val text = if (width < 600) short else full
                    assertTrue(nodes.any { full in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                    val node = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == text } == true }
                    val bounds = node.boundsInRoot
                    assertTrue(bounds.width > 0f && bounds.height > 0f && bounds.left >= 0f && bounds.top >= 0f &&
                        bounds.right <= width.toFloat() && bounds.bottom <= height.toFloat(), "$key clipped: $bounds")
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                    assertTrue(!layouts.single().hasVisualOverflow, "$key ($text) overflows at 200% (width $width): $bounds")
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `short localized starred route and distance fit the compact itinerary`() {
        val strings = UiStrings(UiLanguages.fromTag("pl"))
        val density = Density(1f)
        val trip = RoadTripDto(id = "short-trip", activityId = "activity", title = "Paryż → Frankfurt",
            captureMode = "HISTORICAL_CITIES", status = "COMPLETED", rowVersion = 0,
            createdAt = "2026-07-01T10:00:00Z", startsOn = "2026-07-01", endsOn = "2026-07-04",
            travelMode = "CAR", distanceKm = 477.9, customTitle = false,
            countriesVisited = listOf("Francja", "Niemcy"), firstTimeCountries = listOf("Francja", "Niemcy"),
            cityStops = listOf(
                RoadTripCityStopDto("stop-0", 0, "geo-0", "Paryż", countryNames = listOf("Francja")),
                RoadTripCityStopDto("stop-1", 1, "geo-1", "Frankfurt", countryNames = listOf("Niemcy")),
            ))
        val scene = ImageComposeScene(width = 390, height = 844, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        RoadTripListItem(trip, strings, onOpen = {}, onEdit = {}, onDelete = {})
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            fun bounds(tag: String) = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }.boundsInRoot
            val card = bounds("road-trip-item-short-trip")
            val first = bounds("road-trip-country-fresh-short-trip-0")
            val second = bounds("road-trip-country-fresh-short-trip-1")
            val distance = bounds("road-trip-distance-short-trip")
            assertTrue(card.height <= 120f, "Compact itinerary must retain its height: $card")
            assertTrue(first.right <= second.left && second.right <= distance.left &&
                distance.right <= card.right, "Both country labels and distance must fit in one real row")
            assertTrue(first.top < distance.bottom && distance.top < first.bottom &&
                second.top < distance.bottom && distance.top < second.bottom, "The trailing distance must share the country row")
        } finally { scene.close() }
    }

    @Test
    fun `compact long trip shows every first recorded country beyond two lines`() =
        assertLongTripCountries(390, 1f)

    @Test
    fun `compact long trip keeps every first recorded country readable at 200 percent`() =
        assertLongTripCountries(320, 2f)

    @Test
    fun `compact long trip keeps real Polish country names readable at 200 percent`() {
        val language = UiLanguages.fromTag("pl")
        val names = TerritoryNames.allFor(language)
        val countries = listOf("GBR", "CZE", "ARE", "BIH", "MKD", "SAU", "ZAF", "TTO", "COD").map(names::getValue)
        // The bundled long sovereign-country name, not a fabricated oversized string or fallback key.
        assertTrue(countries.last() == "Demokratyczna Republika Konga")
        assertLongTripCountries(320, 2f, languageTag = "pl", countries = countries)
    }

    private fun assertLongTripCountries(
        width: Int,
        fontScale: Float,
        languageTag: String = "en",
        countries: List<String> = listOf("United Kingdom", "Czech Republic", "United Arab Emirates",
            "Bosnia and Herzegovina", "North Macedonia", "Saudi Arabia", "South Africa", "Trinidad and Tobago",
            "Saint Helena, Ascension and Tristan da Cunha"),
    ) {
        val starred = countries.takeLast(3)
        val trip = RoadTripDto(id = "long-trip", activityId = "activity", title = "Long trip",
            captureMode = "HISTORICAL_CITIES", status = "COMPLETED", rowVersion = 0,
            createdAt = "2024-01-01T10:00:00Z", customTitle = true,
            countriesVisited = countries, firstTimeCountries = starred,
            cityStops = countries.mapIndexed { index, country ->
                RoadTripCityStopDto("stop-$index", index, "geo-$index", "City $index", countryNames = listOf(country))
            })
        val strings = UiStrings(UiLanguages.fromTag(languageTag))
        run {
            val height = 1400
            val density = Density(1f, fontScale)
            val scene = ImageComposeScene(width = width, height = height, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            RoadTripListItem(trip, strings, onOpen = {}, onEdit = {}, onDelete = {})
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val countryRow = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "road-trip-first-time-${trip.id}" }
                val first = nodes.single { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "${countries.first()}," } == true
                }
                for (country in starred) {
                    val index = countries.indexOf(country)
                    val label = if (index < countries.lastIndex) "$country," else country
                    val group = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) ==
                        "road-trip-country-fresh-${trip.id}-$index" }
                    val star = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) ==
                        "road-trip-country-star-${trip.id}-$index" }
                    val node = nodes.single { item ->
                        item.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                    }
                    val bounds = group.boundsInRoot
                    val glyph = star.boundsInRoot
                    val nameBounds = node.boundsInRoot
                    assertTrue(star.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "★" } == true)
                    assertTrue(glyph.width > 0f && glyph.height > 0f && glyph.left >= bounds.left &&
                        glyph.right <= nameBounds.left && nameBounds.right <= bounds.right &&
                        nameBounds.width > 0f && nameBounds.height > 0f && nameBounds.bottom <= bounds.bottom,
                        "The actual star must sit beside the first line of its country: $country $glyph $nameBounds")
                    assertTrue(bounds.width > 0f && bounds.height > 0f && bounds.left >= 0f &&
                        bounds.right <= width.toFloat() && bounds.bottom <= height.toFloat(),
                        "The actual first recorded country is clipped at $width / $fontScale: $country $bounds")
                    if (fontScale > 1.25f) {
                        assertTrue(bounds.width >= countryRow.boundsInRoot.width - 1f,
                            "Large text needs the full available width: $country $bounds vs ${countryRow.boundsInRoot}")
                    } else if (country == "South Africa") {
                        assertTrue(bounds.width < countryRow.boundsInRoot.width - 1f,
                            "A short ordinary-size star should remain compact: $bounds")
                    }
                    assertTrue(bounds.top >= first.boundsInRoot.top + 2 * first.boundsInRoot.height,
                        "The fixture must exercise a star beyond the old two-line cap")
                    assertTrue(strings.text(UiTextWorld.ROAD_FIRST_TIME, country) in
                        group.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty())
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                    val layout = layouts.single()
                    val starLayouts = mutableListOf<TextLayoutResult>()
                    assertTrue(star.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(starLayouts) == true)
                    val starLayout = starLayouts.single()
                    assertTrue(!starLayout.hasVisualOverflow && starLayout.lineCount == 1,
                        "Star must fit at $width / $fontScale for $country: size=${starLayout.size}, paragraph width=${starLayout.multiParagraph.width}")
                    assertTrue(kotlin.math.abs(glyph.top + starLayout.firstBaseline - nameBounds.top - layout.firstBaseline) <= 2f,
                        "The star and actual name first baseline must align: $country")
                    assertTrue(!layout.hasVisualOverflow,
                        "$country must be readable, not ellipsized ($width / $fontScale): width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight}, size=${layout.size}, constraints=${layout.layoutInput.constraints}, lines=${layout.lineCount}")
                    if (fontScale <= 1.25f && country == "South Africa") {
                        assertTrue(layout.lineCount == 1, "The ordinary compact star must not wrap")
                        assertTrue(layout.size.width >= kotlin.math.ceil(layout.multiParagraph.width).toInt(),
                            "The full ordinary star paragraph needs enough physical pixels")
                    }
                    if (fontScale > 1.25f && country == countries.last()) {
                        assertTrue(layout.lineCount >= 2, "The fixture must exercise actual wrapping of a long country name")
                    }
                }
            } finally { scene.close() }
        }
    }

    @Test
    fun `date steps replace placeholders and keep a complete range on phone and desktop`() {
        val strings = UiStrings(UiLanguages.fromTag("pl"))
        val year = Clock.System.todayIn(kotlinx.datetime.TimeZone.currentSystemDefault()).year - 1
        for (width in listOf(320, 440)) {
            val from = androidx.compose.runtime.mutableStateOf("")
            val to = androidx.compose.runtime.mutableStateOf("")
            val dispatcher = StandardTestDispatcher()
            val scene = ImageComposeScene(width = width, height = 1000, density = Density(1f), coroutineContext = dispatcher) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides strings) {
                        // Match the vertically scrolling Trips host. The grid must measure all
                        // rows even when the last week extends below the viewport.
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            StepDateRangeField(from.value, to.value, { f, t -> from.value = f; to.value = t },
                                strings.text(UiTextWorld.ROAD_DATES_OPTIONAL), "dates")
                        }
                    }
                }
            }
            try {
                var frame = 0L
                // Each step replaces a grid of nodes. Finish layout and pending effects on the
                // same test thread before reading bounds or disposing the scene.
                fun settle() {
                    repeat(120) {
                        dispatcher.scheduler.runCurrent()
                        scene.render(frame).close()
                        frame += 32_000_000L
                        dispatcher.scheduler.runCurrent()
                        if (!scene.hasInvalidations()) return
                    }
                    error("Date picker never settled at width $width")
                }
                settle()
                for (tag in listOf("dates", "dates-year-$year", "dates-month-1", "dates-day-3", "dates-end-$year-01-05")) {
                    val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                    assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == "–" } == true })
                    val node = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    assertTrue(node.boundsInRoot.width > 0 && node.boundsInRoot.right <= width, tag)
                    assertTrue(node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true, tag)
                    settle()
                }
                assertTrue(from.value == "$year-01-03" && to.value == "$year-01-05")
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `logbook exposes selection changes on the actionable row only`() {
        val selected = androidx.compose.runtime.mutableStateOf<Boolean?>(false)
        val scene = ImageComposeScene(width = 390, height = 300, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag("pl"))) {
                    LogbookRow(LogbookEntryDto("id", "TRIP", "2025-03-08", title = "Route"),
                        onOpen = { selected.value = true }, selected = selected.value)
                }
            }
        }
        try {
            var frame = 0L
            fun row(): SemanticsNode {
                repeat(2) {
                    scene.render(frame).close()
                    frame += 32_000_000L
                }
                return scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                    .single { it.config.getOrNull(SemanticsActions.OnClick) != null }
            }
            assertTrue(row().config.getOrNull(SemanticsProperties.Selected) == false)
            assertTrue(row().config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            assertTrue(row().config.getOrNull(SemanticsProperties.Selected) == true)
            selected.value = null
            assertTrue(row().config.getOrNull(SemanticsProperties.Selected) == null)
        } finally {
            scene.close()
        }
    }

    private inline fun <reified T : Any> noCalls(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { proxy, method, args ->
            // Compose can compare remembered inputs, but rendering must not call API operations.
            when (method.name) {
                "equals" -> proxy === args?.singleOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "NoCalls(${T::class.java.simpleName})"
                else -> error("Unexpected API call: ${method.name}")
            }
        } as T

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

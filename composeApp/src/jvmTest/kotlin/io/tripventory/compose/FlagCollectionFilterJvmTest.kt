package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import io.tripventory.compose.countryprofile.LocalOpenCountryProfile
import io.tripventory.compose.map.CountryMapPicker
import io.tripventory.shared.api.CountryItemDto
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CountryRarity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlagCollectionFilterJvmTest {
    @Test
    fun `flags open the canonical profile without changing the tier filter`() {
        registerSkikoComposeImplementation()
        try {
            val countries = listOf(
                OverviewStatsCountryDto(isoAlpha2 = "PL", name = "Poland", geoEntityId = "poland", annualVisitors = 10_000_000),
                OverviewStatsCountryDto(isoAlpha2 = "FR", name = "France", geoEntityId = "france", mapKey = "FRA", annualVisitors = 50_000),
            )
            val tiers = mutableStateOf(emptySet<CountryRarity>())
            val selected = mutableStateOf<String?>(null)
            val scene = ImageComposeScene(width = 390, height = 300) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag("en"))) {
                        FlagCollection(countries, tiers.value, { tiers.value = it }, { selected.value = it })
                    }
                }
            }
            try {
                fun tags(): List<SemanticsNode> = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                fun node(tag: String) = tags().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                fun click(tag: String) {
                    assertTrue(node(tag).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                }
                fun visibleFlags() = tags().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                    .filter { it == "overview-flag-FR" || it == "overview-flag-PL" }.toSet()

                scene.render(0L).close()
                assertEquals(setOf("overview-flag-FR", "overview-flag-PL"), visibleFlags())
                click("overview-flag-tier-epic")
                scene.render(32_000_000L).close()
                assertEquals(setOf("overview-flag-FR"), visibleFlags())

                click("overview-flag-FR")
                scene.render(64_000_000L).close()
                assertEquals("FRA", selected.value)
                assertEquals(setOf("overview-flag-FR"), visibleFlags())

                click("overview-flag-tier-epic")
                scene.render(96_000_000L).close()
                assertEquals(setOf("overview-flag-FR", "overview-flag-PL"), visibleFlags())
            } finally {
                scene.close()
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }

    @Test
    fun `country panel in scrollable overview switches dependent territories and links to the islands`() {
        registerSkikoComposeImplementation()
        try {
            val country = CountryItemDto(geoEntityId = "islands", mapKey = "FLK", name = "Falkland Islands",
                categoryCodes = listOf("DEPENDENT_TERRITORY", "ISO_3166_1_ENTITY"), annualVisitors = 50000, population = 3662)
            val base = setOf("UN_MEMBER_STATE")
            for ((width, fontScale) in listOf(360 to 1f, 390 to 1f, 390 to 2f, 1080 to 1f)) {
                val included = mutableStateOf(base)
                var destination: String? = null
                val controls = AtlasControls()
                val scene = ImageComposeScene(width = width, height = 844) {
                    TripventoryTheme {
                        val strings = UiStrings(UiLanguages.fromTag("en"))
                        CompositionLocalProvider(
                            LocalDensity provides Density(1f, fontScale),
                            LocalUiStrings provides strings,
                            LocalOpenCountryProfile provides { destination = it }
                        ) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                CountryMapPicker(listOf(country), country.geoEntityId, "World", controls = controls,
                                    countryPanel = {
                                        val action = definitionActions(country, included.value).single()
                                        CountryInfoCard(country, CountryVisitActions({}, {}, {}, false, false, {}), onClose = {},
                                            definition = CountryDefinitionUi(country.counts(included.value),
                                                listOf(DefinitionOption(action, strings.definitionLabel(action, null), listOf("A", "B"))),
                                                busy = false, failed = false, onApply = { included.value = it.apply(included.value) }))
                                    }, onSelect = {})
                            }
                        }
                    }
                }
                try {
                    fun node(tag: String) = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                        .single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    fun click(tag: String) {
                        val target = node(tag)
                        val visible = target.boundsInRoot
                        assertTrue(visible.height >= target.size.height - 1f && visible.width >= target.size.width - 1f,
                            "$tag is clipped at width $width, font scale $fontScale")
                        assertTrue(target.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                    }
                    scene.render(0L).close()
                    val map = node("country-map-canvas").boundsInRoot
                    val panel = node("overview-country-panel").boundsInRoot
                    assertTrue(panel.left >= 0f && panel.right <= width.toFloat(),
                        "Panel overflows horizontally at width $width: ${panel.left}..${panel.right}")
                    assertTrue(panel.height > 0 && panel.bottom <= 740f)
                    if (width <= 390) assertTrue(panel.top >= map.bottom) else assertTrue(panel.bottom <= map.bottom)
                    assertTrue(node("overview-country-population").boundsInRoot.width > 0)
                    assertTrue(node("overview-country-visitors").boundsInRoot.width > 0)
                    click("overview-country-definition-which")
                    scene.render(16_000_000L).close()
                    assertEquals(base, included.value)
                    click("overview-country-definition-include")
                    scene.render(32_000_000L).close()
                    assertEquals(base + "ISO_3166_1_ENTITY", included.value)
                    click("overview-country-definition-exclude")
                    assertEquals(base, included.value)
                    click("overview-country-open-profile")
                    assertEquals("FLK", destination)
                } finally {
                    scene.close()
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }

    @Test
    fun `read only country card uses the outer scroll and never offers recording actions`() {
        registerSkikoComposeImplementation()
        try {
            val country = CountryItemDto(geoEntityId = "islands", mapKey = "FLK", name = "Falkland Islands",
                categoryCodes = listOf("DEPENDENT_TERRITORY", "ISO_3166_1_ENTITY"), annualVisitors = 50000, population = 3662)
            for (width in listOf(390, 1080)) {
                val scene = ImageComposeScene(width = width, height = 844) {
                    TripventoryTheme {
                        CompositionLocalProvider(
                            LocalUiStrings provides UiStrings(UiLanguages.fromTag("en")),
                            LocalOpenCountryProfile provides {}
                        ) {
                            // Like Mappa, the outer list supplies unbounded vertical space to its items.
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                CountryInfoCard(country, actions = null, onClose = {}, measureLine = "3 visits since 2004",
                                    scrollContent = false)
                            }
                        }
                    }
                }
                try {
                    fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                    fun node(tag: String) = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    fun noRecordingActions() {
                        val tags = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                        assertTrue(tags.none { it in setOf("overview-mark-visited", "overview-mark-year",
                            "overview-add-flight", "overview-add-trip", "overview-allow-manual") })
                    }
                    scene.render(0L).close()
                    assertTrue(node("mappa-country-measure").boundsInRoot.height > 0)
                    assertTrue(node("overview-country-population").boundsInRoot.height > 0)
                    assertTrue(node("overview-country-visitors").boundsInRoot.height > 0)
                    noRecordingActions()
                    assertTrue(node("overview-country-definition-toggle").config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                    scene.render(32_000_000L).close()
                    assertTrue(node("overview-country-definition-toggle-content").boundsInRoot.height > 0)
                    noRecordingActions()
                } finally {
                    scene.close()
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }

    @Test
    fun `manual marking row opens year picker full width and records picked year`() {
        registerSkikoComposeImplementation()
        try {
            val country = CountryItemDto(geoEntityId = "islands", mapKey = "FLK", name = "Falkland Islands",
                categoryCodes = listOf("DEPENDENT_TERRITORY", "ISO_3166_1_ENTITY"), annualVisitors = 50000, population = 3662)
            for (width in listOf(360, 390)) {
                var markedYear: Int? = -1
                val scene = ImageComposeScene(width = width, height = 844) {
                    TripventoryTheme {
                        CompositionLocalProvider(
                            LocalDensity provides Density(1f, 1f),
                            LocalUiStrings provides UiStrings(UiLanguages.fromTag("en")),
                            LocalOpenCountryProfile provides {}
                        ) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                CountryMapPicker(listOf(country), country.geoEntityId, "World", controls = AtlasControls(),
                                    countryPanel = {
                                        CountryInfoCard(
                                            country,
                                            CountryVisitActions({}, {}, { markedYear = it }, marking = false, manualAllowed = true, onAllowManualAndMark = {}),
                                            onClose = {}
                                        )
                                    }, onSelect = {})
                            }
                        }
                    }
                }
                try {
                    fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                    fun node(tag: String) = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    scene.render(0L).close()
                    val panel = node("overview-country-panel").boundsInRoot
                    assertTrue(panel.left >= 0f && panel.right <= width.toFloat())
                    val yearField = node("overview-mark-year")
                    val disclosure = node("overview-country-definition-toggle")
                    assertTrue(yearField.boundsInRoot.bottom <= disclosure.boundsInRoot.top + 1f,
                        "Manual marking row must sit above the disclosure row at width $width")
                    assertTrue(yearField.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                    scene.render(16_000_000L).close()
                    val stepYear = node("overview-mark-year-step-year").boundsInRoot
                    val expandedPanel = node("overview-country-panel").boundsInRoot
                    assertTrue(stepYear.left >= expandedPanel.left && stepYear.right <= expandedPanel.right,
                        "Expanded year picker must fit within country panel at width $width")
                    val yearChip = nodes().first {
                        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("overview-mark-year-year-") == true
                    }
                    val expectedYear = yearChip.config.getOrNull(SemanticsProperties.TestTag)!!.removePrefix("overview-mark-year-year-").toInt()
                    assertTrue(yearChip.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                    scene.render(32_000_000L).close()
                    assertTrue(node("overview-mark-visited").config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                    assertEquals(expectedYear, markedYear)
                } finally {
                    scene.close()
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        children.forEach { yieldAll(it.subtree()) }
    }
}

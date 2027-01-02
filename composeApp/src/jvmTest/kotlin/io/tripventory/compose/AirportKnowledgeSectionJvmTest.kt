package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.Density
import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.compose.briefing.FlightDetailGuideEntry
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.BriefingTerminalDto
import io.tripventory.shared.api.SecurityRuleDto
import io.tripventory.shared.api.WifiNetworkDto
import io.tripventory.shared.api.TerminalTransferDto
import io.tripventory.shared.api.LoungeProfileDto
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AirportKnowledgeSectionJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun emptyGroupsRenderNothing() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 400, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    AirportPassportKnowledge(groups = emptyList(), onOpenUrl = {})
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            assertNull(findByTag(scene, "airport-passport-knowledge"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun allSixGroupsRenderInOrderAndSourcesExpandToOpenSafeUrl() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("WATER_REFILL", "YES", listOf("https://example.test/water"), "2026-12-20", stale = false),
                AirportFactDto("SIGNATURE_AMENITY", "changi.jewel", listOf("https://example.test/jewel"), "2026-11-15", stale = false, localizedText = "Jewel Rain Vortex"),
                AirportFactDto("CITY_RAIL_MIN", "28", listOf("https://example.test/rail"), "2026-10-01", stale = false),
                AirportFactDto("AIRSIDE_LOUNGES", "3", listOf("https://example.test/lounges"), "2026-09-10", stale = false),
                AirportFactDto("OPEN_24H", "NO", listOf("https://example.test/hours"), "2026-08-05", stale = false),
                AirportFactDto("TRANSIT_VISA_REQUIRED", "YES", listOf("https://example.test/visa"), "2026-07-01", stale = false),
            ),
        )
        val groups = buildAirportKnowledgeGroups(dto, strings)
        val openedUrls = mutableListOf<String>()
        val scene = ImageComposeScene(width = 480, height = 1600, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    AirportPassportKnowledge(groups = groups, onOpenUrl = { openedUrls += it })
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val expectedOrder = listOf("transit", "rest", "lounges", "getting_there", "highlights", "practical")
            val tops = expectedOrder.map { key ->
                assertNotNull(findByTag(scene, "airport-knowledge-group-$key"), "Missing group $key").boundsInRoot.top
            }
            assertEquals(tops.sorted(), tops)

            val visa = assertNotNull(findByTag(scene, "airport-knowledge-fact-transit_visa_required"))
            assertTrue(semanticText(visa).contains("Yes"))

            assertNull(findByTag(scene, "airport-knowledge-sources-transit"))
            val toggle = assertNotNull(findByTag(scene, "airport-knowledge-sources-toggle-transit"))
            assertTrue(toggle.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()

            val sources = assertNotNull(findByTag(scene, "airport-knowledge-sources-transit"))
            assertTrue(semanticText(sources).contains("Checked July 2026"))
            val link = findFirstClickable(sources)
            assertNotNull(link, "Expected clickable source link")
            assertTrue(link.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            assertEquals(listOf("https://example.test/visa"), openedUrls)
        } finally {
            scene.close()
        }
    }

    @Test
    fun narrow360dpAt200PercentScaleStacksFactRowAndKeepsLongSourceLinkBounded() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto(
                    code = "TRANSIT_VISA_REQUIRED",
                    value = "YES",
                    sourceUrls = listOf(
                        "https://very-long-airport-information-domain.example.test/facilities/very-long-path-for-transit-visa-guidance-and-border-requirements",
                        "https://very-long-airport-information-domain.example.test/facilities/second-very-long-path-for-transit-connections-and-passport-control",
                    ),
                    verifiedOn = "2026-12-01",
                    stale = false,
                ),
            ),
        )
        val groups = buildAirportKnowledgeGroups(dto, strings)
        val density = Density(1f, fontScale = 2f)
        val scene = ImageComposeScene(width = 360, height = 1200, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalUiStrings provides strings,
                    LocalDensity provides density,
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        AirportPassportKnowledge(groups = groups, onOpenUrl = {})
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val fact = assertNotNull(findByTag(scene, "airport-knowledge-fact-transit_visa_required"))
            assertTrue(fact.boundsInRoot.width > 0f && fact.boundsInRoot.right <= 360f)

            val toggle = assertNotNull(findByTag(scene, "airport-knowledge-sources-toggle-transit"))
            assertTrue(toggle.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()

            val sources = assertNotNull(findByTag(scene, "airport-knowledge-sources-transit"))
            val link = assertNotNull(findFirstClickable(sources))
            assertTrue(link.boundsInRoot.width > 0f && link.boundsInRoot.right <= 360f)
        } finally {
            scene.close()
        }
    }

    @Test
    fun compoundLiquidsGuideKeepsBaseLimitAndSeparateAllowanceAt200Percent() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val t1 = SecurityRuleDto("prg-t1", "t1", queue = "ALL", containerLimitMl = 100,
            totalLimitMl = 1000, bagCapacityMl = 1000, requiresTransparentBag = true, removeLiquids = true,
            direction = "DEPARTURES", notesEn = "Pack small containers in one transparent resealable 1 L bag. Present liquids separately. Follow security staff instructions for electronics.")
        val t2 = SecurityRuleDto("prg-t2", "t2", queue = "ALL", containerLimitMl = 100,
            bagCapacityMl = 1000, requiresTransparentBag = true, additionalContainerLimitMl = 2000,
            additionalContainerCount = 1, direction = "DEPARTURES",
            notesEn = "Pack small containers in one transparent resealable 1 L bag, plus 1 container up to 2 L (over 100 ml) per person. Liquids and large electronics may remain packed on CT-equipped lanes only; follow security staff instructions.")
        val dto = AirportBriefingDto(airportId = "prg-fixture", iata = "PRG",
            terminals = listOf(BriefingTerminalDto("t1", "Terminal 1"), BriefingTerminalDto("t2", "Terminal 2")),
            securityRules = listOf(t1, t2))
        val density = Density(1f, 2f)
        val scene = ImageComposeScene(width = 360, height = 1800, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings, LocalDensity provides density) {
                    AirportBriefingDetailsBlock(dto)
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val t2Button = assertNotNull(findByTag(scene, "briefing-terminal-t2"))
            assertTrue(t2Button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()
            val text = semanticText(assertNotNull(findByTag(scene, "airport-briefing-details")))
            assertTrue(text.contains("Per container: 100 ml"))
            assertTrue(text.contains("Conditional limit: 1 × 2 L"))
            assertTrue(text.contains("1 container up to 2 L (over 100 ml) per person"))
            assertTrue(text.contains("CT-equipped lanes only"))
            assertTrue(!text.contains("Remove liquids:"))
            assertTrue(!text.contains("Per container: 2 L"))
            val t1Button = assertNotNull(findByTag(scene, "briefing-terminal-t1"))
            assertTrue(t1Button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(128_000_000L).close()
            scene.render(160_000_000L).close()
            val first = semanticText(assertNotNull(findByTag(scene, "airport-briefing-details")))
            assertTrue(first.contains("Per container: 100 ml"))
            assertTrue(first.contains("Present liquids separately."))
            assertTrue(!first.contains("Conditional limit: 100 ml"))
            assertTrue(!first.contains("2 L"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun practicalGuideFiltersTerminalsAndKeepsUnknownWifiAndConditionalRulesHonestAt200Percent() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val dto = AirportBriefingDto(
            airportId = "airport-fixture", iata = "TST",
            terminals = listOf(BriefingTerminalDto("t1", "Terminal 1"), BriefingTerminalDto("t2", "Terminal 2")),
            securityRules = listOf(SecurityRuleDto("r", "t1", containerLimitMl = 2000, notesEn = "One container only")),
            wifiNetworks = listOf(
                WifiNetworkDto("wifi", terminal = "t1", ssid = "Fixture Wi-Fi", passwordPolicy = "EMAIL_REQUIRED", publicPassword = "NOT-A-PUBLIC-PASSWORD"),
            ),
            loungeProfiles = listOf(LoungeProfileDto("l", terminal = "t2", name = "Fixture Lounge")),
            terminalTransfers = listOf(TerminalTransferDto("t1", "t2", frequencyDayMin = 15, frequencyNightMin = 30,
                nightWindowLocal = "02:30-04:00", status = "ACTIVE")),
        )
        val density = Density(1f, 2f)
        val scene = ImageComposeScene(width = 360, height = 2200, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings, LocalDensity provides density) {
                    AirportBriefingDetailsBlock(dto)
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val root = assertNotNull(findByTag(scene, "airport-briefing-details"))
            val all = semanticText(root)
            assertTrue(all.contains("Conditional limit") && all.contains("One container only"))
            assertTrue(all.contains("Fixture Wi-Fi") && all.contains("Email required"))
            assertTrue(!all.contains("NOT-A-PUBLIC-PASSWORD"))
            assertTrue(all.contains("Daytime: every 15 min") && all.contains("Nighttime: every 30 min"))
            assertTrue(all.contains("Fixture Lounge"))
            val t1 = assertNotNull(findByTag(scene, "briefing-terminal-t1"))
            assertTrue(t1.boundsInRoot.width > 0 && t1.boundsInRoot.right <= 360f)
            assertTrue(t1.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()
            val filtered = semanticText(assertNotNull(findByTag(scene, "airport-briefing-details")))
            assertTrue(filtered.contains("Fixture Wi-Fi") && filtered.contains("Nighttime: every 30 min"))
            assertTrue(!filtered.contains("Fixture Lounge"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun departureWaterGuideAtLargeTextFiltersBeforeRenderingItsHeading() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val dep = io.tripventory.shared.api.BriefingPlaceDto("dep", "fixture", "t1", gateOrLandmark = "Departure fountain", flow = "DEPARTURES")
        val arr = io.tripventory.shared.api.BriefingPlaceDto("arr", "fixture", "t2", gateOrLandmark = "Arrival fountain", flow = "ARRIVALS")
        val guide = AirportBriefingDto(airportId = "fixture", iata = "TST",
            terminals = listOf(BriefingTerminalDto("t1", "Terminal one"), BriefingTerminalDto("t2", "Terminal two")),
            places = listOf(dep, arr),
            services = listOf(io.tripventory.shared.api.BriefingServiceDto("s1", "dep", "WATER_REFILL"),
                io.tripventory.shared.api.BriefingServiceDto("s2", "arr", "WATER_REFILL")),
            claims = listOf("s1", "s2").map { io.tripventory.shared.api.BriefingClaimDto(it, listOf("category", "placeId"), listOf("source")) } +
                listOf("dep", "arr").map { io.tripventory.shared.api.BriefingClaimDto(it, listOf("flow", "terminal", "gateOrLandmark"), listOf("source")) })
        val density = Density(1f, 2f)
        val scene = ImageComposeScene(width = 360, height = 1300, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings, LocalDensity provides density) {
                    AirportBriefingDetailsBlock(guide, section = io.tripventory.compose.briefing.BriefingGuideSection.WATER, flightGuide = true)
                }
            }
        }
        try {
            scene.render(0L).close(); scene.render(32_000_000L).close()
            val initial = semanticText(assertNotNull(findByTag(scene, "airport-briefing-details")))
            assertTrue(initial.contains("Departure fountain"))
            assertTrue(!initial.contains("Arrival fountain"))
            val terminal = assertNotNull(findByTag(scene, "briefing-terminal-t2"))
            assertTrue(terminal.boundsInRoot.width > 0 && terminal.boundsInRoot.right <= 360f)
            assertTrue(terminal.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close(); scene.render(96_000_000L).close()
            val selected = semanticText(assertNotNull(findByTag(scene, "airport-briefing-details")))
            assertTrue(selected.contains("No verified departure refill point"))
            assertTrue(!selected.contains("Departure fountain") && !selected.contains("Arrival fountain"))
        } finally { scene.close() }
    }

    @Test
    fun detailGuideRequiresExplicitOpenAndDropsStateOnDisconnectAndAccountChange() {
        val prior = OfflineMode.disconnected.value
        val client = HttpClient(MockEngine { error("Unexpected network request") })
        val account = mutableStateOf("fixture-a")
        val allowed = mutableStateOf(true)
        val responses = mutableListOf<String>()
        val airport = AirportSnapshotEntryDto("airport-fixture", "TST", name = "Fixture airport", lifecycleStatus = "ACTIVE")
        val row = SavedFlightOption("flight-fixture", "XX100", "TST → EXM", "PLANNED",
            departureZone = "UTC", arrivalZone = "UTC", originIata = "TST", destinationIata = "EXM",
            scheduledDepartureInstant = (Clock.System.now() + 2.hours).toString())
        val api = object : TravelDataApi by KtorTravelDataApi(client, "https://example.test") {
            override suspend fun airportBriefingKnowledge(iata: String, requestedLanguage: String?): AirportKnowledgeDto {
                responses += iata
                return AirportKnowledgeDto(
                    airportId = airport.geoEntityId,
                    briefing = AirportBriefingDto(airportId = airport.geoEntityId, iata = iata,
                        wifiNetworks = listOf(WifiNetworkDto("fixture-wifi", ssid = "Fixture network"))),
                )
            }
        }
        OfflineMode.disconnected.value = false
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 844, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    FlightDetailGuideEntry(row, mapOf("TST" to airport), api, strings, account.value, { allowed.value })
                }
            }
        }
        var time = 0L
        fun settle() { repeat(15) { scene.render(time).close(); time += 32_000_000L } }
        fun openGuide() {
            val button = assertNotNull(findByTag(scene, "flight-detail-airport-guide-open"))
            assertTrue(button.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            settle()
        }
        try {
            settle()
            assertTrue(responses.isEmpty(), "No implicit airport guide request")
            openGuide()
            assertEquals(listOf("TST"), responses)
            assertNotNull(findByTag(scene, "flight-detail-airport-guide"))
            OfflineMode.disconnected.value = true
            settle()
            assertNull(findByTag(scene, "flight-detail-airport-guide"))
            assertNull(findByTag(scene, "flight-detail-airport-guide-open"))
            assertEquals(listOf("TST"), responses)
            OfflineMode.disconnected.value = false
            settle()
            assertNotNull(findByTag(scene, "flight-detail-airport-guide-open"))
            assertNull(findByTag(scene, "flight-detail-airport-guide"))
            openGuide()
            assertEquals(listOf("TST", "TST"), responses)
            account.value = "fixture-b"
            settle()
            assertNull(findByTag(scene, "flight-detail-airport-guide"))
            assertEquals(2, responses.size)
            allowed.value = false
            settle()
            assertNull(findByTag(scene, "flight-detail-airport-guide-open"))
        } finally {
            scene.close()
            client.close()
            OfflineMode.disconnected.value = prior
        }
    }

    private fun semanticText(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } +
            " " + node.children.joinToString(" ") { semanticText(it) }).trim()

    private fun findFirstClickable(node: SemanticsNode): SemanticsNode? {
        if (node.config.getOrNull(SemanticsActions.OnClick) != null) return node
        for (child in node.children) {
            findFirstClickable(child)?.let { return it }
        }
        return null
    }

    private fun findByTag(scene: ImageComposeScene, tag: String): SemanticsNode? =
        scene.semanticsOwners.firstNotNullOfOrNull { findByTag(it.unmergedRootSemanticsNode, tag) }

    private fun findByTag(node: SemanticsNode, tag: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        for (child in node.children) {
            findByTag(child, tag)?.let { return it }
        }
        return null
    }
}

package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.lang.reflect.Proxy
import io.tripventory.shared.api.*
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(ComposeSceneOnEdt::class)
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class TripExchangeTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun exchangeActions() {
        for ((width,scale) in listOf(360 to 1f, 920 to 1f, 320 to 2f)) {
            val density = Density(1f,scale)
            val api = noCalls<io.tripventory.compose.story.StoryApi>()
            val strings = UiStrings(UiLanguages.fromTag("pl"))
            val state = TripExchangeState()
            val scene = ImageComposeScene(width = width,height = 2200,density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            TripExchangeCard(api,state) { error("No import expected") }
                        }
                    }
                }
            }
            try {
                var t = 0L
                fun render(state: String) {
                    repeat(3) { scene.render(t).close(); t += 300_000_000L }
                    scene.render(t).use { image ->
                        image.encodeToData()?.use { data ->
                            java.io.File("build/exchange-$state-$width.png").writeBytes(data.bytes)
                        }
                    }
                }
                fun node(tag: String) = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                    .single { it.config.getOrNull(SemanticsProperties.TestTag) == "exchange-$tag" }
                fun click(tag: String) {
                    assertTrue(node(tag).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                }
                render("closed")
                click("toggle")
                render("open")
                assertTrue(node("pick").boundsInRoot.height >= 40f)
                click("export")
                render("export")
                click("format-gpx")
                render("gpx")
                assertTrue(node("format-gpx").config.getOrNull(SemanticsProperties.Selected) == true)
                assertTrue(node("download").boundsInRoot.height >= 40f)
                click("import")
                state.fileName = "italy.tvx.json"
                state.preview = ExchangePreview(listOf(StoryJourneyDraftDto("j","Wakacje we Włoszech",orderMode = "PARTIAL",
                    visits = listOf("Siena","Florencja","Rzym").map {
                        StoryVisitDraftDto(it,it,geoEntityId = "id-$it",time = StoryTimeDto(rawExpression = "--08"))
                    },legs = listOf(
                        StoryLegDraftDto("a","BUS","OUTBOUND",originLabel = "Polska",time = StoryTimeDto(rawExpression = "--07")),
                        StoryLegDraftDto("b","CAR","RETURN",destinationLabel = "Polska",time = StoryTimeDto(rawExpression = "--09"))
                    ),orderEdges = listOf(
                        StoryOrderEdgeDto("a","Siena"),
                        StoryOrderEdgeDto("a","Florencja"),
                        StoryOrderEdgeDto("a","Rzym"),
                        StoryOrderEdgeDto("Siena","b"),
                        StoryOrderEdgeDto("Florencja","b"),
                        StoryOrderEdgeDto("Rzym","b")
                    )
                )),"operation")
                render("review")
                assertTrue(node("confirm").boundsInRoot.height >= 40f)
                val summary = node("order-summary").subtree().flatMap {
                    it.config.getOrNull(SemanticsProperties.Text).orEmpty().asSequence()
                }.joinToString(" ") { it.text }
                assertTrue(summary.contains("Siena") && summary.contains("Florencja") && summary.contains("Rzym"))
                assertTrue(summary.contains("Autobus") && summary.contains("Samochód"))
                assertTrue(summary.contains("dowolnej kolejności"))
                click("order-relations-toggle")
                render("review-expanded")
                val edgesText = node("order-edges").config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
                assertTrue(edgesText.contains("Siena") && edgesText.contains("Florencja") && edgesText.contains("Rzym"))
                kotlin.test.assertEquals(6,edgesText.count { it == '→' })
                click("order-relations-toggle")
                render("review-collapsed")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) == null)

                state.preview = ExchangePreview(listOf(StoryJourneyDraftDto("j","Missing id",
                    visits = listOf(StoryVisitDraftDto("v","Siena",geoEntityId = null,needsResolution = false))
                )),"op-missing")
                render("missing-id")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) != null)

                state.preview = ExchangePreview(listOf(StoryJourneyDraftDto("j","Ambiguous flight",
                    flights = listOf(StoryFlightDraftDto("f",originIata = "OLD",destinationIata = "FCO",
                        originAirportId = null,destinationAirportId = "fco-id",departureDate = "1995-08-01",
                        timePrecision = "DATE_ONLY",originOptions = listOf(
                            AirportOptionDto("ap1","AAA1","Old Airport 1"),
                            AirportOptionDto("ap2","AAA2","Old Airport 2")
                        )))
                )),"op-flight")
                state.passenger = true
                render("flight-options")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) != null)
                click("flight-origin-AAA1")
                render("flight-selected")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) == null)

                val sameDay = StoryFlightArrivalDateOptionDto("2020-05-01","FRA","fra-id")
                val nextDay = StoryFlightArrivalDateOptionDto("2020-05-02","FRA","fra-id")
                state.preview = ExchangePreview(listOf(StoryJourneyDraftDto("standalone-f2","Legacy flight",
                    flights = listOf(StoryFlightDraftDto("f2",originIata = "KRK",destinationIata = "FRA",
                        originAirportId = "krk-id",departureDate = "2020-05-01",timePrecision = "DATE_ONLY",
                        portableFlight = StoryPortableFlightFactsDto(legacyScheduledOnly = true,
                            arrivalDateNeedsReview = true,arrivalDateOptions = listOf(sameDay,nextDay)))
                    )
                )),"legacy-flight")
                state.passenger = true
                render("flight-arrival-required")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) != null)
                click("flight-arrival-f2-2020-05-02")
                render("flight-arrival-selected")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) == null)
                click("flight-f2")
                render("flight-excluded")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) != null)
                assertTrue(!state.passenger)

                state.preview = ExchangePreview(listOf(StoryJourneyDraftDto("j","Track endpoint",
                    visits = listOf(StoryVisitDraftDto("endpoint","41.9, 12.5",included = false,
                        needsResolution = true,provenanceNote = "TRACK_ENDPOINT_CANDIDATE",
                        latitude = 41.9,longitude = 12.5,
                        candidates = listOf(StoryCandidatePlaceDto("rome","Rome","Rome","CITY",countryCode = "IT"))))
                )),"track-endpoint")
                render("track-unselected")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) != null)
                click("visit-endpoint")
                render("track-needs-choice")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) != null)
                click("visit-candidate-endpoint-rome")
                render("track-explicit-choice")
                assertTrue(node("confirm").config.getOrNull(SemanticsProperties.Disabled) == null)
                kotlin.test.assertEquals("TRACK_ENDPOINT_CANDIDATE",
                    state.preview!!.selectedJourneys().single().visits.single().provenanceNote)
            } finally { scene.close() }
        }
    }

    @Test
    fun projectionPreservesOnlyKnownPrecedence() {
        val edges = listOf(StoryOrderEdgeDto("a","b"), StoryOrderEdgeDto("b","c"))
        val visits = listOf("a","b","c","d").map { StoryVisitDraftDto(it,it,included = it != "b") }
        val journey = StoryJourneyDraftDto("j","Trip",orderMode = "PARTIAL",visits = visits,orderEdges = edges)
        val result = ExchangePreview(listOf(journey),"op").selectedJourneys().single()
        kotlin.test.assertEquals(listOf(StoryOrderEdgeDto("a","c")),result.orderEdges)
        kotlin.test.assertEquals(listOf("a","c","d"),result.visits.map { it.clientKey })
        kotlin.test.assertFails {
            projectExchangeOrder(listOf("a","b"),setOf("a"),
                listOf(StoryOrderEdgeDto("a","b"),StoryOrderEdgeDto("b","a")))
        }
    }

    @Test
    fun onlyExactTwoAnchorGraphMayGroupUnorderedVisits() {
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val visits = listOf("Siena","Florence","Rome").map { StoryVisitDraftDto(it,it,time = StoryTimeDto(rawExpression = "--08")) }
        val legs = listOf(StoryLegDraftDto("bus","BUS","OUTBOUND"),StoryLegDraftDto("car","CAR","RETURN"))
        val edges = visits.flatMap { listOf(StoryOrderEdgeDto("bus",it.clientKey), StoryOrderEdgeDto(it.clientKey,"car")) }
        val journey = StoryJourneyDraftDto("j","Italy",orderMode = "PARTIAL",visits = visits,legs = legs,orderEdges = edges)
        val group = kotlin.test.assertNotNull(exchangeOrderGroup(journey,strings))
        kotlin.test.assertEquals(listOf("Florence","Rome","Siena"),group.names)
        kotlin.test.assertEquals("bus",group.before.clientKey)
        kotlin.test.assertEquals("car",group.after.clientKey)
        kotlin.test.assertNull(exchangeOrderGroup(journey.copy(orderEdges = edges.dropLast(1)),strings))
        kotlin.test.assertNull(exchangeOrderGroup(journey.copy(orderEdges = edges + StoryOrderEdgeDto("Siena","Rome")),strings))
    }

    @Test
    fun projectionDoesNotExpandUnboundedCrossProduct() {
        val before = (1..102).map { "before-$it" }
        val after = (1..102).map { "after-$it" }
        val retained = before + after
        val edges = before.map { StoryOrderEdgeDto(it,"removed") } + after.map { StoryOrderEdgeDto("removed",it) }
        kotlin.test.assertFails {
            projectExchangeOrder(retained + "removed",retained.toSet(),edges)
        }
    }

    @Test
    fun candidateChangeCannotCarrySideOrCanonicalMetadata() {
        val original = StoryVisitDraftDto("v","peak",geoEntityId = "old",countryCode = "CH",
            countrySideIds = listOf("ch"),countrySideCodes = listOf("CH"),alreadyInHistory = true,possibleDuplicateOfVisitId = "old-visit",
            mappedFromCityId = "city",mappedFromCityName = "Old city",justTheTown = true,
            time = StoryTimeDto(rawExpression = "--08"),latitude = 46.0,longitude = 7.0)
        val choice = StoryCandidatePlaceDto("new","New","New","CITY",countryCode = "IT",
            countryName = "Italy",flagEmoji="🇮🇹",isVisibleCity = true,artSlug = "new-art")
        kotlin.test.assertFails { original.selectExchangeCandidate(choice) }
        kotlin.test.assertEquals(original.countrySideIds,
            original.selectExchangeCandidate(choice.copy(geoEntityId="old",countryCode="CH")).countrySideIds)
        val selected = original.copy(countrySideIds = emptyList(),countrySideCodes = emptyList()).selectExchangeCandidate(choice)
        kotlin.test.assertEquals("IT",selected.countryCode)
        kotlin.test.assertTrue(selected.countrySideIds.isEmpty())
        kotlin.test.assertNull(selected.possibleDuplicateOfVisitId)
        kotlin.test.assertNull(selected.mappedFromCityId)
        kotlin.test.assertEquals(original.time,selected.time)
        kotlin.test.assertEquals(original.latitude,selected.latitude)
    }

    @Test
    fun actualDestinationMustResolveOnlyWhenExplicitlyKnown() {
        val flight = StoryFlightDraftDto("f",originAirportId = "a",destinationAirportId = "b",status = "DIVERTED",
            portableFlight = StoryPortableFlightFactsDto(actualDestinationCode = "OLD"))
        assertTrue(flight.exchangeEndpointUnresolved())
        kotlin.test.assertFalse(flight.copy(portableFlight = StoryPortableFlightFactsDto()).exchangeEndpointUnresolved())
        val selected = flight.copy(portableFlight = StoryPortableFlightFactsDto(actualDestinationCode = "ABCD",
            actualDestinationAirportId = "actual",actualDestinationOptions = listOf(AirportOptionDto("actual","ABCD","Actual airport"))))
        kotlin.test.assertFalse(selected.exchangeEndpointUnresolved())
        val request = ExchangePreview(listOf(StoryJourneyDraftDto("j","Flight",flights = listOf(selected))),"op")
            .selectedJourneys().single().flights.single()
        kotlin.test.assertEquals("ABCD",request.portableFlight?.actualDestinationCode)
        kotlin.test.assertEquals("actual",request.portableFlight?.actualDestinationAirportId)
        kotlin.test.assertTrue(request.portableFlight?.actualDestinationOptions.orEmpty().isEmpty())
    }

    @Test
    fun choosingAnotherArrivalDayResetsDatedIdentityAndDuplicate() {
        val first = StoryFlightArrivalDateOptionDto("2020-05-01","OLD","old-id")
        val second = StoryFlightArrivalDateOptionDto("2020-05-02","NEW",airportOptions = listOf(
            AirportOptionDto("new-a","NEW1","New Airport 1"),AirportOptionDto("new-b","NEW2","New Airport 2")))
        val facts = StoryPortableFlightFactsDto(legacyScheduledOnly = true,arrivalDateNeedsReview = true,
            arrivalDateOptions = listOf(first,second))
        val legacy = StoryFlightDraftDto("f",originAirportId = "origin",destinationAirportId = "stale",
            destinationIata = "OLD",departureDate = "2020-05-01",timePrecision = "DATE_ONLY",portableFlight = facts)
        assertTrue(legacy.exchangeEndpointUnresolved())
        val picked = legacy.selectExchangeArrivalDate(first)
        kotlin.test.assertFalse(picked.exchangeEndpointUnresolved())
        val prior = picked.copy(destinationLabel = "Old Airport",possibleDuplicateOfFlightId = "old-duplicate")
        val changed = prior.selectExchangeArrivalDate(second)
        kotlin.test.assertEquals("2020-05-02",changed.arrivalDate)
        kotlin.test.assertEquals("NEW",changed.destinationIata)
        kotlin.test.assertNull(changed.destinationAirportId)
        kotlin.test.assertNull(changed.destinationLabel)
        kotlin.test.assertNull(changed.possibleDuplicateOfFlightId)
        kotlin.test.assertEquals(second.airportOptions,changed.destinationOptions)
        assertTrue(changed.exchangeEndpointUnresolved())
        val resolved = changed.copy(destinationAirportId = "new-a",destinationIata = "NEW1")
        kotlin.test.assertFalse(resolved.exchangeEndpointUnresolved())
        kotlin.test.assertEquals(resolved,resolved.selectExchangeArrivalDate(second))
        kotlin.test.assertFails { legacy.selectExchangeArrivalDate(first.copy(date = "2020-05-03")) }
        val request = ExchangePreview(listOf(StoryJourneyDraftDto("standalone-f","Flight",flights = listOf(resolved))),"op")
            .selectedJourneys().single().flights.single()
        kotlin.test.assertEquals("2020-05-02",request.arrivalDate)
        kotlin.test.assertTrue(request.portableFlight?.arrivalDateNeedsReview == true)
        kotlin.test.assertTrue(request.portableFlight?.arrivalDateOptions.orEmpty().isEmpty())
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

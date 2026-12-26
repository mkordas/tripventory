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
                val edgesText = node("order-edges").config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
                assertTrue(edgesText.contains("Siena") && edgesText.contains("Florencja") && edgesText.contains("Rzym") && edgesText.contains("→"))
                assertTrue(edgesText.contains("Autobus") && edgesText.contains("Samochód"))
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
            } finally { scene.close() }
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

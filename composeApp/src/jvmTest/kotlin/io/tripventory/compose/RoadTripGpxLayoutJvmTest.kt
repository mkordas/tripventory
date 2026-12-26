package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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
    fun `German GPX choice remains readable at 200 percent`() {
        val width = 320
        val height = 640
        val density = Density(1f, 2f)
        val strings = UiStrings(UiLanguages.fromTag("de"))
        for (gpsAvailable in listOf(false, true)) {
            val scene = ImageComposeScene(width = width, height = height, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            RoadTripGpxImportPanel(
                                api = noCalls<RoadTripApi>(),
                                travelDataApi = noCalls<TravelDataApi>(),
                                strings = strings,
                                onCreated = { error("Initial GPX card must not create a trip") },
                                gpsAvailable = gpsAvailable,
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
                for (key in listOf(UiTextWorld.ROAD_GPX_IMPORT_TITLE, UiTextWorld.ROAD_GPX_IMPORT_HINT,
                    UiTextWorld.ROAD_GPX_CHOOSE_FILE)) {
                    val text = strings.text(key)
                    val node = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == text } == true }
                    val bounds = node.boundsInRoot
                    assertTrue(bounds.width > 0f && bounds.height > 0f && bounds.left >= 0f && bounds.top >= 0f &&
                        bounds.right <= width.toFloat() && bounds.bottom <= height.toFloat(), "$key clipped: $bounds")
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                    assertTrue(!layouts.single().hasVisualOverflow, "$key overflows at 200% (GPS available: $gpsAvailable)")
                }
            } finally {
                scene.close()
            }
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

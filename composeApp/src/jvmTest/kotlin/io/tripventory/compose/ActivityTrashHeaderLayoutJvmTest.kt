package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ActivityTrashHeaderLayoutJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `German Trash heading and Back fit on a narrow phone at 200 percent`() {
        val width = 320
        val height = 300
        val density = Density(1f, 2f)
        val strings = UiStrings(UiLanguages.fromTag("de"))
        var backActions = 0
        var fullWidthTitle: TextLayoutResult? = null
        val http = HttpClient(MockEngine { request ->
            assertEquals("/api/v1/activities/trash", request.url.encodedPath)
            respond("[]", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.tripventory.test")
            val scene = ImageComposeScene(width = width, height = height, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        // Compare with the real font in this environment, not a hard-coded
                        // line count: font fallbacks at 200% differ across runners.
                        val usableWidth = width - 2 * with(density) { 16.dp.roundToPx() }
                        fullWidthTitle = rememberTextMeasurer().measure(
                            text = strings.text(UiTextTrash.TITLE),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            constraints = Constraints(maxWidth = usableWidth),
                        )
                        Box(Modifier.fillMaxWidth().padding(16.dp)) {
                            ActivityTrashPage(api, strings, onBack = { backActions += 1 })
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val title = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "trash-heading" }
                val back = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "trash-back" }
                assertTrue(SemanticsProperties.Heading in title.config)
                assertEquals("Papierkorb", title.config.getOrNull(SemanticsProperties.Text)?.single()?.text)
                val titleBounds = title.boundsInRoot
                val backBounds = back.boundsInRoot
                val touch = back.touchBoundsInRoot
                assertTrue(titleBounds.width > 0f && titleBounds.right <= width.toFloat() &&
                    titleBounds.top >= 0f && titleBounds.bottom <= height.toFloat(), "Trash heading clipped: $titleBounds")
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(title.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                val actual = layouts.single()
                val reference = checkNotNull(fullWidthTitle)
                assertEquals(reference.lineCount, actual.lineCount,
                    "Back must not add wrapping beyond the full-width heading: actual=${actual.size}, reference=${reference.size}")
                assertTrue(!actual.hasVisualOverflow, "The entire heading must remain readable")
                if (reference.lineCount > 1) {
                    assertTrue(titleBounds.top - backBounds.bottom >= 7f,
                        "A heading that naturally wraps must receive its own row below Back")
                }
                val separated = titleBounds.left - backBounds.right >= 8f || titleBounds.top - backBounds.bottom >= 7f
                assertTrue(separated, "Heading and Back are not distinct")
                assertTrue(touch.width >= 44f && touch.height >= 44f && touch.left >= 0f &&
                    touch.top >= 0f && touch.right <= width.toFloat() && touch.bottom <= height.toFloat(), "Back target clipped or undersized: $touch")
                scene.sendPointerEvent(PointerEventType.Press, backBounds.center, type = PointerType.Touch)
                scene.sendPointerEvent(PointerEventType.Release, backBounds.center, type = PointerType.Touch)
                scene.render(64_000_000L).close()
                assertEquals(1, backActions)
            } finally {
                scene.close()
            }
        } finally {
            http.close()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

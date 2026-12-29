package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AppPrimaryNavigationLayoutJvmTest {
    @BeforeTest fun setup() { registerSkikoComposeImplementation() }
    @AfterTest fun cleanup() { clearSkikoComposeImplementation() }

    @Test
    fun largeTextDestinationsRemainReadableAndReachable() = runBlocking {
        for (language in listOf("de", "en", "es", "fr", "it", "pl", "pt")) {
            verify(320, 844, language, 2f, rail = false)
            verify(1440, 1000, language, 2f, rail = true)
        }
        for (language in listOf("en", "pl")) verify(390, 844, language, 2f, rail = false)
    }

    @Test
    fun ordinaryPhoneKeepsOneRowWithSixDestinations() = runBlocking {
        for (language in listOf("de", "en", "es", "fr", "it", "pl", "pt")) {
            verify(390, 844, language, 1f, rail = false)
        }
    }

    private suspend fun verify(width: Int, height: Int, language: String, fontScale: Float, rail: Boolean) {
        val lang = UiLanguages.fromTag(language)
        UiStrings.ensureLoaded(lang)
        val strings = UiStrings(lang)
        val density = Density(1f, fontScale)
        val selected = mutableStateOf(AppDestination.OVERVIEW)
        var settings = false
        val visits = mutableListOf<AppDestination>()
        val scene = ImageComposeScene(width, height, density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                    // The parent reserves physical side/bottom safe drawing space.
                    Box(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                        val onDestination: (AppDestination) -> Unit = { destination -> visits.add(destination); selected.value = destination }
                        if (rail) {
                            AppPrimaryRail(appNavigationRailWidth(true, strings), strings, selected.value, false,
                                onDestination, onSettings = { settings = true })
                        } else {
                            Box(Modifier.align(Alignment.BottomCenter)) {
                                AppPrimaryBottomNavigation((width - 16).dp, strings, selected.value, onDestination)
                            }
                        }
                    }
                }
            }
        }
        try {
            var time = 0L
            fun frame() { scene.render(time).close(); time += 64_000_000L }
            repeat(4) { frame() }
            fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            fun node(tag: String) = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            val region = if (rail) "main-navigation-rail" else "main-bottom-navigation"
            fun complete(target: SemanticsNode) {
                val b = target.touchBoundsInRoot
                val dock = node(region).boundsInRoot
                assertTrue(b.width >= 48f && b.height >= 48f && b.left >= 8f && b.top >= 0f &&
                    b.right <= width - 8f && b.bottom <= height - 16f &&
                    b.left >= dock.left - 1f && b.right <= dock.right + 1f &&
                    b.top >= dock.top - 1f && b.bottom <= dock.bottom + 1f,
                    "Unavailable navigation action: ${target.config} $b in $dock")
                if (!rail || fontScale >= 1.5f) assertTrue(b.height >= 80f,
                    "Custom navigation target must keep its actual 80dp min height: $b")
                assertNotNull(target.config.getOrNull(SemanticsActions.OnClick))
                assertEquals(Role.Tab, target.config.getOrNull(SemanticsProperties.Role))
            }
            fun readable(target: SemanticsNode, text: String) {
                val leaf = target.subtree().single {
                    it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == text
                }
                val b = leaf.boundsInRoot
                assertTrue(b.width + 1f >= leaf.size.width && b.height + 1f >= leaf.size.height &&
                    b.left >= 0f && b.top >= 0f && b.right <= width && b.bottom <= height, "Clipped $text: $b")
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(leaf.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                val layout = layouts.single()
                assertTrue(!layout.hasVisualOverflow && layout.lineCount == 1 && !layout.isLineEllipsized(0),
                    "Broken navigation label $text at ${width}px/$language/$fontScale: ${layout.size} " +
                        "paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height}, lines=${layout.lineCount}, " +
                        "overflowWidth=${layout.didOverflowWidth}, overflowHeight=${layout.didOverflowHeight}, ellipsis=${layout.isLineEllipsized(0)}")
            }
            fun tap(target: SemanticsNode) {
                scene.sendPointerEvent(PointerEventType.Press, target.boundsInRoot.center, type = PointerType.Touch)
                scene.sendPointerEvent(PointerEventType.Release, target.boundsInRoot.center, type = PointerType.Touch)
                frame()
                frame()
            }
            val initialRows = AppDestination.entries.map { node("navigation-${it.name.lowercase()}").boundsInRoot.top }.distinct()
            if (!rail && fontScale == 1f) assertEquals(1, initialRows.size)
            if (!rail && fontScale == 2f) assertTrue(initialRows.size in 2..3,
                "Unexpected navigation rows ${initialRows.size}: $language, ${width}px, font scale $fontScale")
            if (!rail && width == 390 && fontScale == 2f && language == "en") {
                val sizes = AppDestination.entries.groupingBy {
                    node("navigation-${it.name.lowercase()}").boundsInRoot.top
                }.eachCount().values.sorted()
                assertEquals(listOf(3, 3), sizes, "Balance all six destinations across two rows")
            }
            if (rail && fontScale == 2f) assertTrue(node(region).boundsInRoot.width > 96f)
            for (destination in AppDestination.entries) {
                val tag = "navigation-${destination.name.lowercase()}"
                val item = node(tag)
                complete(item)
                val full = strings.text(destination.labelKey)
                val visual = if (!rail && destination == AppDestination.ACHIEVEMENTS) strings.text(UiText.NAV_ACHIEVEMENTS_COMPACT) else full
                readable(item, visual)
                if (visual != full) assertEquals(listOf(full), item.config.getOrNull(SemanticsProperties.ContentDescription))
                tap(item)
                assertEquals(destination, visits.last())
                assertEquals(true, node(tag).config.getOrNull(SemanticsProperties.Selected))
            }
            assertEquals(AppDestination.entries.toList(), visits)
            if (rail) {
                val item = node("navigation-options")
                complete(item)
                readable(item, strings.text(UiText.SETTINGS_TITLE))
                tap(item)
                assertTrue(settings)
            }
        } finally { scene.close() }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

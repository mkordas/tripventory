package io.tripventory.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class WelcomeScreenTest {
    @Test
    fun welcomeActionsFitAndSignInIsWired() {
        registerSkikoComposeImplementation()
        try {
            val sizes = listOf(390 to 844, 1440 to 900, 360 to 640, 960 to 860)
            val cases = sizes.map { it to UiLanguages.fromTag("pl") } +
                UiLanguages.supported.filter { it.code != "pl" }.map { (360 to 640) to it }
            val demoCases = listOf(390 to 844, 1440 to 1000).flatMap { size ->
                listOf(1f, 2f).map { scale -> Triple(size, UiLanguages.fromTag("en"), scale) }
            }
            val ordinaryCases = cases.map { Triple(it.first, it.second, null) }
            for ((size, language, demoScale) in ordinaryCases + demoCases) {
                val (width, height) = size
                val strings = UiStrings(language)
                var calls = 0
                var demoCalls = 0
                val density = Density(1f, demoScale ?: 1f)
                var selected = UiLanguages.SYSTEM
                val scene = ImageComposeScene(width = width, height = height, density = density) {
                    TripventoryTheme {
                        CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                            WelcomeScreen(
                                selectedCode = UiLanguages.SYSTEM, language = language, onLanguage = { selected = it },
                                restoring = false, busy = false, blocked = false, error = null,
                                onSignIn = { calls++ }, notice = {},
                                onDemo = if (demoScale != null) ({ demoCalls++; Unit }) else null,
                            )
                        }
                    }
                }
                try {
                    repeat(3) { scene.render(it * 32_000_000L).close() }
                    fun SemanticsNode.descendants(): List<SemanticsNode> = listOf(this) + children.flatMap { it.descendants() }
                    val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.descendants() }
                    fun action(tag: String) = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    val signIn = action("google-sign-in-button")
                    val picker = action("welcome-language")
                    assertTrue(picker.boundsInRoot.left > width / 2)
                    assertTrue(signIn.boundsInRoot.height >= 55f && signIn.boundsInRoot.bottom <= height, "$width ${language.code}: ${signIn.boundsInRoot}")
                    if (demoScale != null) {
                        val demo = action("demo-code-entry")
                        val box = demo.boundsInRoot
                        assertTrue(box.top >= signIn.boundsInRoot.bottom && box.height >= 55f && box.bottom <= height,
                            "Demo must fit below Google at ${width}px, scale $demoScale: $box")
                        assertTrue(demo.config[SemanticsActions.OnClick].action!!.invoke())
                        assertEquals(1, demoCalls)
                        assertEquals(0, calls)
                    } else {
                        assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.TestTag) == "demo-code-entry" })
                    }
                    assertTrue(signIn.config[SemanticsActions.OnClick].action!!.invoke())
                    assertEquals(1, calls)
                    assertTrue(picker.config[SemanticsActions.OnClick].action!!.invoke())
                    repeat(10) { scene.render(150_000_000L + it * 32_000_000L).close() }
                    val english = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.descendants() }
                        .single { node ->
                            node.config.getOrNull(SemanticsActions.OnClick) != null &&
                                node.descendants().any { child ->
                                    child.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "English" } == true
                                }
                        }
                    assertTrue(english.config[SemanticsActions.OnClick].action!!.invoke())
                    assertEquals("en", selected)
                } finally {
                    scene.close()
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }
}

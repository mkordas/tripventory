package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
@Suppress("DEPRECATION")
class TripDateCopyLayoutJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `German trip dates copy and retry stay readable at 200 percent`() {
        val width = 320
        val height = 400
        val dates = "28.–31. Dezember 2026"
        val strings = UiStrings(UiLanguages.fromTag("de"))
        var stored = AnnotatedString("previous contents")
        var reject = true
        val clipboard = object : ClipboardManager {
            override fun setText(annotatedString: AnnotatedString) {
                check(!reject) { "Clipboard denied" }
                stored = annotatedString
            }

            override fun getText(): AnnotatedString = stored
        }
        val density = Density(1f, 2f)
        val scene = ImageComposeScene(width = width, height = height, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalClipboardManager provides clipboard) {
                    // Same horizontal space as the detail card after its badge, gap and padding.
                    Column(Modifier.fillMaxWidth().padding(start = 86.dp, end = 16.dp)) {
                        TripDateCopyAction("trip-copy-layout", dates, strings)
                    }
                }
            }
        }
        try {
            fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            fun assertReadable(key: String) {
                val label = strings.text(key)
                val node = nodes().single { it.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
                val bounds = node.boundsInRoot
                assertTrue(bounds.width > 0f && bounds.height > 0f && bounds.left >= 86f && bounds.right <= 304f &&
                    bounds.top >= 0f && bounds.bottom <= height.toFloat(), "$key clipped: $bounds")
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                assertTrue(!layouts.single().hasVisualOverflow, "$key overflows at 200%")
            }

            fun touchCopy() {
                val button = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "trip-copy-dates" }
                val target = button.touchBoundsInRoot
                assertTrue(target.width >= 44f && target.height >= 44f && target.left >= 0f && target.top >= 0f &&
                    target.right <= width.toFloat() && target.bottom <= height.toFloat(), "Copy target clipped or undersized: $target")
                val center = button.boundsInRoot.center
                scene.sendPointerEvent(PointerEventType.Press, center, type = PointerType.Touch)
                scene.sendPointerEvent(PointerEventType.Release, center, type = PointerType.Touch)
            }

            scene.render(0L).close()
            scene.render(32_000_000L).close()
            assertReadable("road.copy_dates")
            touchCopy()
            scene.render(64_000_000L).close()
            assertReadable("road.dates_copy_failed")
            assertEquals("previous contents", stored.text)

            reject = false
            touchCopy()
            scene.render(96_000_000L).close()
            assertReadable("road.dates_copied")
            assertEquals(dates, stored.text)
        } finally {
            scene.close()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

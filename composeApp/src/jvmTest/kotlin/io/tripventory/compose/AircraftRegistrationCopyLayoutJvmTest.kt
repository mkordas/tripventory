package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
@Suppress("DEPRECATION")
class AircraftRegistrationCopyLayoutJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `registration itself remains readable and copyable at 200 percent Polish text`() {
        val width = 360
        val height = 220
        val strings = UiStrings(UiLanguages.fromTag("pl"))
        val action = strings.text(UiTextAviation.FLIGHTD_PLANE_COPY_REGISTRATION)
        val label = strings.text(UiTextAviation.FLIGHTD_PLANE_REGISTRATION)
        val registration = "D-AIZX"
        val clipboard = object : ClipboardManager {
            private var content: AnnotatedString? = null

            override fun setText(annotatedString: AnnotatedString) {
                content = annotatedString
            }

            override fun getText(): AnnotatedString? = content
        }
        val density = Density(1f, 2f)
        val scene = ImageComposeScene(width = width, height = height, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalClipboardManager provides clipboard) {
                    FlightAircraftRegistrationCopyRow(registration, strings, Modifier.fillMaxWidth().padding(16.dp)) { value, action ->
                        Column {
                            Text(label, style = MaterialTheme.typography.labelSmall)
                            Text(value, modifier = action, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            val button = nodes.single {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(action) == true
            }
            val control = button.boundsInRoot
            val target = button.touchBoundsInRoot
            val labelBounds = nodes.single {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
            }.boundsInRoot
            val valueBounds = nodes.single {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == registration } == true
            }.boundsInRoot

            assertTrue(target.width >= 44f && target.height >= 44f, "Copy touch target is undersized: $target")
            assertTrue(target.left >= 0f && target.top >= 0f &&
                target.right <= width.toFloat() && target.bottom <= height.toFloat(), "Copy touch target is clipped: $target")
            assertTrue(labelBounds.bottom <= valueBounds.top, "The label overlaps the copyable registration")
            assertEquals(valueBounds, control, "The registration itself is the copy target")

            scene.sendPointerEvent(PointerEventType.Press, control.center, timeMillis = 1_000L, type = PointerType.Touch)
            scene.sendPointerEvent(PointerEventType.Release, control.center, timeMillis = 1_800L, type = PointerType.Touch)
            scene.render(64_000_000L).close()
            assertEquals(registration, clipboard.getText()?.text)
        } finally {
            scene.close()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}

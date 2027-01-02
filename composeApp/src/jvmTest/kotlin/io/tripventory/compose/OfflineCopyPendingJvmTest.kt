package io.tripventory.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import io.tripventory.shared.offline.DateOnlyReceiptState
import io.tripventory.shared.offline.DateOnlyReceiptStatus
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@ExtendWith(ComposeSceneOnEdt::class)
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class OfflineCopyPendingJvmTest {
    @BeforeTest
    fun initSkiko() { registerSkikoComposeImplementation() }

    @AfterTest
    fun cleanupSkiko() { clearSkikoComposeImplementation() }

    @Test
    fun `saving a copy neither moves the page nor takes its taps and a warning still has its row`() {
        val status = OfflineCopyStatus(diagnostic = null)
        var page = Rect.Zero
        var pill = Rect.Zero
        var taps = 0
        val scene = ImageComposeScene(width = 390, height = 600) {
            TripventoryTheme {
                SelectionContainer {
                    Column {
                        OfflineCopyNotice(status)
                        Box(Modifier.weight(1f)) {
                            Box(Modifier.fillMaxSize().onGloballyPositioned { page = it.boundsInRoot() }.clickable { taps++ })
                            OfflineCopyPending(status, Modifier.align(Alignment.BottomCenter).onGloballyPositioned { pill = it.boundsInRoot() })
                        }
                    }
                }
            }
        }
        try {
            var time = 0L
            fun frames() = repeat(4) { scene.render(time); time += 16_000_000L }
            fun receipt(value: DateOnlyReceiptStatus) { status.recordDateOnlyReceipt(DateOnlyReceiptState(1, value)); frames() }
            fun tap(at: Offset) {
                scene.sendPointerEvent(PointerEventType.Move, at)
                scene.sendPointerEvent(PointerEventType.Press, at, button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, at, button = PointerButton.Primary)
                frames()
            }
            frames()
            val quiet = page
            receipt(DateOnlyReceiptStatus.Pending)
            assertEquals(quiet, page)
            assertTrue(pill.width > 0f && pill.height > 0f, "The saving note is not shown")
            tap(pill.center)
            assertEquals(1, taps)
            receipt(DateOnlyReceiptStatus.Unconfirmed)
            assertTrue(page.top > quiet.top, "A warning must keep a row of its own")
        } finally {
            scene.close()
        }
    }
}

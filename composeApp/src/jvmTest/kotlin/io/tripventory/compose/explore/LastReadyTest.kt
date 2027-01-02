package io.tripventory.compose.explore

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.tripventory.compose.explore.map.OneThread
import kotlin.test.Test
import kotlin.test.assertEquals

class LastReadyTest {
    @Test
    fun cardsStayWhileNewOnesAreReadButNeverForAnotherAccount() {
        var value by mutableStateOf<String?>(null)
        var account by mutableStateOf("first")
        var shown: String? = null
        val thread = OneThread()
        val scene = ImageComposeScene(10, 10, Density(1f), coroutineContext = thread) { shown = lastReady(value, account) }
        var time = 0L
        fun expect(text: String?) {
            repeat(3) {
                thread.run()
                scene.render(time++ * 16_000_000L).close()
            }
            assertEquals(text, shown)
        }
        try {
            expect(null)
            value = "old cards"
            expect("old cards")
            value = null
            expect("old cards")
            value = "new cards"
            expect("new cards")
            value = null
            account = "second"
            expect(null)
        } finally {
            scene.close()
        }
    }
}

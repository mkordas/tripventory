package io.tripventory.compose.explore

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.compose.explore.map.OneThread
import io.tripventory.compose.privateAirportHistoryKeys
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LastReadyTest {
    @Test
    fun cardsStayWhileNewOnesAreReadButNeverForAnotherAccount() {
        var value by mutableStateOf<String?>(null)
        var account by mutableStateOf("first")
        var shown: String? = null
        val thread = OneThread()
        val scene = ImageComposeScene(10, 10, Density(1f), coroutineContext = thread) { shown = lastReady(value, true, account) }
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

    @Test
    fun retainedShelfRespectsActualAuthorizationEpochDenialAndInputReplacement() = runTest {
        val settings = MapSettings()
        var account by mutableStateOf("shelf-first")
        var cache by mutableStateOf(OfflineReadCache(settings, account))
        var outbox by mutableStateOf(OfflineOutbox(settings, account))
        val timeline = OfflineReadCache.KEY_VISIT_TIMELINE
        var value by mutableStateOf<List<String>?>(null)
        var shown: List<String>? = null
        val thread = OneThread()
        val scene = ImageComposeScene(10, 10, Density(1f), coroutineContext = thread) {
            val frame = privateHistoryFrame(cache, privateAirportHistoryKeys)
            shown = lastReady(value, !frame.denied, account, cache, outbox, frame.key)
        }
        var time = 0L
        fun expect(cards: List<String>?) {
            repeat(3) {
                thread.run()
                scene.render(time++ * 16_000_000L).close()
            }
            assertEquals(cards, shown)
        }
        val old = listOf("private visited airport")
        val public = listOf("public catalogue only")
        try {
            expect(null)
            value = old
            expect(old)
            value = null // Same account, same authorization: catalogue refresh in progress.
            expect(old)

            // A completed unknown/public-only result must replace old private data (not retain it).
            value = public
            expect(public)
            value = null
            expect(public)
            value = emptyList()
            expect(emptyList())
            value = null
            expect(emptyList())

            // Revocation cannot resurrect previously rendered private data, even if no frame
            // was rendered between the denial and a fresh authorization grant.
            value = old
            expect(old)
            value = null
            assertTrue(cache.resolvePrivateRead(timeline, cache.beginPrivateRead(timeline), false, listOf(timeline)))
            assertTrue(cache.grantVisitTimeline(cache.beginPrivateRead(timeline), emptyList()))
            expect(null)

            value = old
            expect(old)
            value = null
            assertTrue(cache.resolvePrivateRead(timeline, cache.beginPrivateRead(timeline), false, listOf(timeline)))
            expect(null)
            value = public
            expect(public)
            value = null // Even a public ready result must not be carried forward on the denied frame.
            expect(null)
            assertTrue(cache.grantVisitTimeline(cache.beginPrivateRead(timeline), emptyList()))
            expect(null)

            value = old
            expect(old)
            value = null
            outbox = OfflineOutbox(MapSettings(), account)
            expect(null)
            value = old
            expect(old)
            value = null
            cache = OfflineReadCache(MapSettings(), account)
            expect(null)
            value = old
            expect(old)
            value = null
            cache.clearAll()
            expect(null)
            value = old
            expect(old)
            value = null
            account = "shelf-second"
            expect(null)
        } finally {
            scene.close()
        }
    }
}

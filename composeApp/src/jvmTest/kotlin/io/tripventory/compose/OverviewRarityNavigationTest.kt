package io.tripventory.compose

import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.api.RarestFindsDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewRarityNavigationTest {
    @Test
    fun `durable refusal consumes one explicit retry generation but never an ordinary refresh`() {
        val gate = RarestFindsRetryGate(3)
        assertFalse(gate.mayRead(true, 3))
        assertTrue(gate.mayRead(true, 4))
        assertFalse(gate.mayRead(true, 4))
        assertFalse(gate.mayRead(true, 3))
        assertTrue(gate.mayRead(false, 4))
        assertFalse(gate.mayRead(true, 4))
        assertTrue(gate.mayRead(true, 5))
        // Recreated screen with a preexisting denial must not replay old approval.
        assertFalse(RarestFindsRetryGate(5).mayRead(true, 5))
    }

    @Test
    fun `late widget insertion cannot recapture a retired manual scroll`() {
        assertTrue(mayReanchorOverviewWidget(false, false, 5, 5, false, false))
        assertTrue(mayReanchorOverviewWidget(false, true, 5, 6, false, false))
        assertFalse(mayReanchorOverviewWidget(true, true, 5, 6, false, false))
        assertFalse(mayReanchorOverviewWidget(false, true, 5, 6, true, false))
        assertFalse(mayReanchorOverviewWidget(false, true, 5, 6, false, true))
    }

    @Test
    fun `durable refusal consumes one explicit retry generation but never an ordinary refresh`() {
        val gate = RarestFindsRetryGate(3)
        assertFalse(gate.mayRead(true, 3))
        assertTrue(gate.mayRead(true, 4))
        assertFalse(gate.mayRead(true, 4))
        assertFalse(gate.mayRead(true, 3))
        assertTrue(gate.mayRead(false, 4))
        assertFalse(gate.mayRead(true, 4))
        assertTrue(gate.mayRead(true, 5))
        // Recreated screen with a preexisting denial must not replay old approval.
        assertFalse(RarestFindsRetryGate(5).mayRead(true, 5))
    }

    @Test
    fun `a late loading predecessor suspends drift correction until ready unless the anchor moved`() = runTest {
        val ready = mutableStateOf(true)
        val framed = mutableStateOf(true)
        val offset = mutableStateOf(400)
        fun watch() = async {
            awaitOverviewRarityDrift({ offset.value == 400 }, { ready.value }, { framed.value })
        }
        val waiting = watch()
        runCurrent()
        Snapshot.withMutableSnapshot { ready.value = false; framed.value = false }
        runCurrent()
        assertFalse(waiting.isCompleted)
        Snapshot.withMutableSnapshot { ready.value = true }
        assertTrue(waiting.await())
        Snapshot.withMutableSnapshot { ready.value = false }
        val retired = watch()
        runCurrent()
        Snapshot.withMutableSnapshot { offset.value = 401; ready.value = true }
        assertFalse(retired.await())
    }

    @Test
    fun `return ignores a stale ready frame while the dashboard remounts`() = runTest {
        val ready = mutableStateOf(true)
        var frames = 0
        val waiting = async {
            awaitOverviewRarityLayout({ ready.value }, { true }) {
                if (++frames == 1) Snapshot.withMutableSnapshot { ready.value = false }
            }
        }
        runCurrent()
        assertFalse(waiting.isCompleted)
        Snapshot.withMutableSnapshot { ready.value = true }
        assertTrue(waiting.await())
        var live = true
        assertFalse(awaitOverviewRarityLayout({ true }, { live }) { live = false })
    }

    @Test
    fun `confirmed mirror mismatch publishes two opposite real scrolls and preserves the shelf`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var current = shelf
        var position = OverviewRarityScrollPosition(5, 120)
        var stale = true
        val moves = mutableListOf<Float>()
        val restored = refreshOverviewRarityScrollMirror(
            current = { true }, frame = { current }, position = { position },
            mirrorNeedsRefresh = { stale }, pulsePx = 2f,
            move = { delta ->
                moves += delta
                current = current.copy(offset = current.offset - delta.toInt())
                position = position.copy(offset = position.offset + delta.toInt())
                stale = false
                delta
            },
            nextFrame = {},
        )
        assertTrue(restored)
        assertEquals(listOf(2f, -2f), moves)
        assertEquals(shelf, current)
        assertEquals(OverviewRarityScrollPosition(5, 120), position)
    }

    @Test
    fun `already aligned mirror never moves and user gesture retires a started refresh`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var current = shelf
        var position = OverviewRarityScrollPosition(5, 120)
        assertTrue(refreshOverviewRarityScrollMirror(
            current = { true }, frame = { shelf }, position = { position },
            mirrorNeedsRefresh = { false }, pulsePx = 2f,
            move = { error("An aligned accessibility mirror must not move") }, nextFrame = {},
        ))
        var live = true
        val moves = mutableListOf<Float>()
        assertFalse(refreshOverviewRarityScrollMirror(
            current = { live }, frame = { current }, position = { position },
            mirrorNeedsRefresh = { true }, pulsePx = 2f,
            move = { delta ->
                moves += delta
                current = current.copy(offset = current.offset - delta.toInt())
                position = position.copy(offset = position.offset + delta.toInt())
                live = false
                delta
            },
            nextFrame = {},
        ))
        assertEquals(listOf(2f), moves, "No restore may override new gesture, owner or route")
    }

    @Test
    fun `unmounted native mirror is not alignment and a late mismatch is repaired`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var current = shelf
        var position = OverviewRarityScrollPosition(5, 120)
        var frames = 0
        var stale = true
        val moves = mutableListOf<Float>()
        assertTrue(settleOverviewRarityScrollMirror(
            current = { true }, frame = { current }, position = { position },
            mirrorNeedsRefresh = { if (frames < 5) null else stale }, pulsePx = 2f,
            move = { delta ->
                moves += delta
                current = current.copy(offset = current.offset - delta.toInt())
                position = position.copy(offset = position.offset + delta.toInt())
                stale = false
                delta
            }, nextFrame = { frames++ },
        ))
        assertEquals(listOf(2f, -2f), moves)
        assertEquals(shelf, current)
    }

    @Test
    fun `confirmed stale native origin is reconciled without moving the real list`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var stale = true
        var repairs = 0
        assertTrue(settleOverviewRarityScrollMirror(
            current = { true }, frame = { shelf }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { stale }, pulsePx = 2f,
            move = { error("Correct canvas placement must not move") }, nextFrame = {},
            repairMirror = {
                assertEquals(shelf, it)
                repairs++
                stale = false
                true
            },
        ))
        assertEquals(1, repairs)
    }

    @Test
    fun `native mirror repair takes priority and delayed alignment does not move the canvas`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var stale = true
        var repairs = 0
        assertTrue(settleOverviewRarityScrollMirror(
            current = { true }, frame = { shelf }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { stale }, pulsePx = 2f,
            move = { error("A correctly framed canvas cannot move") },
            nextFrame = { if (repairs > 0) stale = false },
            repairMirror = { assertEquals(shelf, it); repairs++; false },
        ))
        assertEquals(1, repairs)
    }

    @Test
    fun `persistent native mismatch permits at most two reversible pulses after one repair`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var current = shelf
        var position = OverviewRarityScrollPosition(5, 120)
        var repairs = 0
        val moves = mutableListOf<Float>()
        assertFalse(settleOverviewRarityScrollMirror(
            current = { true }, frame = { current }, position = { position },
            mirrorNeedsRefresh = { true }, pulsePx = 2f,
            move = { delta ->
                moves += delta
                current = current.copy(offset = current.offset - delta.toInt())
                position = position.copy(offset = position.offset + delta.toInt())
                delta
            }, nextFrame = {},
            repairMirror = { assertEquals(shelf, it); repairs++; false },
        ))
        assertEquals(1, repairs)
        assertEquals(listOf(2f, -2f, 2f, -2f), moves)
        assertEquals(shelf, current)
        assertEquals(OverviewRarityScrollPosition(5, 120), position)
    }

    @Test
    fun `changed real frame is reobserved before any native repair or pulse`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        val moved = shelf.copy(offset = 621)
        var current = shelf
        var stale = true
        var observations = 0
        var repairs = 0
        assertTrue(settleOverviewRarityScrollMirror(
            current = { true }, frame = { current }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = {
                if (observations++ == 0) current = moved
                stale
            }, pulsePx = 2f,
            move = { error("The native repair should use the fresh frame, not move the canvas") },
            nextFrame = {},
            repairMirror = { assertEquals(moved, it); repairs++; stale = false; true },
        ))
        assertEquals(1, repairs)
    }

    @Test
    fun `pulse refuses stale physical shelf geometry after mirror check`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var current = shelf
        assertFalse(refreshOverviewRarityScrollMirror(
            current = { true }, frame = { current }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { current = shelf.copy(offset = 590); true }, pulsePx = 2f,
            move = { error("A stale physical frame must not authorize movement") }, nextFrame = {},
        ))
    }

    @Test
    fun `retirement during native repair prevents any fallback correction`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var live = true
        assertFalse(settleOverviewRarityScrollMirror(
            current = { live }, frame = { shelf }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { true }, pulsePx = 2f,
            move = { error("Retired restoration must not move") }, nextFrame = {},
            repairMirror = { live = false; false },
        ))
    }

    @Test
    fun `native mirror repair is never authorized after the route or gesture changes`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var live = true
        assertFalse(settleOverviewRarityScrollMirror(
            current = { live }, frame = { shelf }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { live = false; true }, pulsePx = 2f,
            move = { error("Retired restoration must not move") }, nextFrame = {},
            repairMirror = { error("Retired restoration must not repair") },
        ))
    }

    @Test
    fun `unmounted mirror never moves after owner or gesture changes`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var frames = 0
        assertFalse(settleOverviewRarityScrollMirror(
            current = { frames < 5 }, frame = { shelf }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { null }, pulsePx = 2f, move = { error("No proven mirror mismatch") },
            nextFrame = { frames++ },
        ))
    }

    @Test
    fun `desktop native accessibility does not need the browser shelf rebind`() {
        assertFalse(platformNeedsOverviewSemanticsRebind())
    }

    @Test
    fun `return detects a shelf clipped by late atlas growth but preserves a fully visible shelf`() {
        assertFalse(overviewRarityClipped(484, 150, 0, 880))
        assertTrue(overviewRarityClipped(780, 150, 0, 880))
        assertTrue(overviewRarityClipped(-21, 150, -20, 880))
        assertFalse(overviewRarityClipped(-100, 1100, 0, 880))
    }

    @Test
    fun `transient reattachment scroll waits for idle but a user gesture retires it`() = runTest {
        val mounted = mutableStateOf(false)
        val scrolling = mutableStateOf(true)
        val gesture = mutableStateOf(0L)
        val waiting = async { awaitOverviewRarityLayout({ mounted.value && !scrolling.value }, { gesture.value == 0L }) }
        runCurrent()
        Snapshot.withMutableSnapshot { mounted.value = true }
        runCurrent()
        assertFalse(waiting.isCompleted)
        Snapshot.withMutableSnapshot { scrolling.value = false }
        assertTrue(waiting.await())
        Snapshot.withMutableSnapshot { scrolling.value = true }
        val superseded = async { awaitOverviewRarityLayout({ mounted.value && !scrolling.value }, { gesture.value == 0L }) }
        runCurrent()
        Snapshot.withMutableSnapshot { gesture.value++; scrolling.value = false }
        assertFalse(superseded.await())
    }

    @Test
    fun `settled visible shelf can rebind without granting movement after automatic remeasurement`() = runTest {
        val expected = OverviewRarityScrollPosition(5, 120)
        val actual = OverviewRarityScrollPosition(6, 0)
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        assertFalse(mayRestoreOverviewRarity(true, false, expected, actual))
        var frames = 0
        assertEquals(shelf, settledOverviewRarityFrame({ true }, { shelf }) { frames++ })
        assertEquals(2, frames)
    }

    @Test
    fun `semantics rebind rejects changed placement or owner after a frame`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var frame: OverviewRarityFrame? = shelf
        var live = true
        assertNull(settledOverviewRarityFrame({ live }, { frame }) { frame = shelf.copy(offset = 621) })
        frame = shelf
        assertNull(settledOverviewRarityFrame({ live }, { frame }) { live = false })
        live = true
        frame = null
        assertNull(settledOverviewRarityFrame({ live }, { frame }) { error("Unframed shelf must not await a rebind") })
    }

    @Test
    fun `passive rebind waits through missing and changing placement without scrolling`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var frame: OverviewRarityFrame? = null
        var frames = 0
        val result = awaitSettledOverviewRarityFrame({ true }, { frame }) {
            frames++
            if (frames == 1) frame = shelf.copy(offset = 621)
            if (frames == 2) frame = shelf
        }
        assertEquals(shelf, result)
        assertEquals(5, frames)
    }

    @Test
    fun `passive rebind retires immediately on user intent or revocation before placement`() = runTest {
        var active = true
        var frames = 0
        assertNull(awaitSettledOverviewRarityFrame({ active }, { null }) {
            frames++
            active = false
        })
        assertEquals(1, frames)
    }

    @Test
    fun `pulse refuses stale physical shelf geometry after mirror check`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var current = shelf
        assertFalse(refreshOverviewRarityScrollMirror(
            current = { true }, frame = { current }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { current = shelf.copy(offset = 590); true }, pulsePx = 2f,
            move = { error("A stale physical frame must not authorize movement") }, nextFrame = {},
        ))
    }

    @Test
    fun `unrepaired native origin tries one canonical repair and at most two bounded pulses`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var repairs = 0
        var pulses = 0
        assertFalse(settleOverviewRarityScrollMirror(
            current = { true }, frame = { shelf }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { true }, pulsePx = 2f,
            move = { pulses++; assertEquals(2f, kotlin.math.abs(it)); 0f }, nextFrame = {},
            repairMirror = { assertEquals(shelf, it); repairs++; false },
        ))
        assertEquals(1, repairs)
        assertEquals(2, pulses)
    }

    @Test
    fun `reflow after native mismatch observation never repairs the stale frame`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var actual = shelf
        var first = true
        assertTrue(settleOverviewRarityScrollMirror(
            current = { true }, frame = { actual }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = {
                if (first) {
                    first = false
                    actual = shelf.copy(offset = 600)
                    true
                } else false
            }, pulsePx = 2f,
            move = { error("Already aligned new frame must not move") }, nextFrame = {},
            repairMirror = { error("Obsolete frame must not authorize native repair") },
        ))
        assertEquals(600, actual.offset)
    }

    @Test
    fun `a gesture after canonical native repair retires the round trip before any canvas pulse`() = runTest {
        val shelf = OverviewRarityFrame(7, 620, 150, 0, 880)
        var current = true
        var repairs = 0
        assertFalse(settleOverviewRarityScrollMirror(
            current = { current }, frame = { shelf }, position = { OverviewRarityScrollPosition(5, 120) },
            mirrorNeedsRefresh = { true }, pulsePx = 2f,
            move = { error("Retired return must leave the canvas still") }, nextFrame = {},
            repairMirror = { repairs++; current = false; true },
        ))
        assertEquals(1, repairs)
    }

    @Test
    fun `only the same authorized round trip can be rearmed by Forward while its payload reloads`() {
        // Forward retains only an inert location witness. The payload is checked
        // separately by the navigation effect before moving or acknowledging.
        assertTrue(mayRearmOverviewRarity(true, true, currentOwnerStamp = true, sameGesture = true))
        assertFalse(mayRearmOverviewRarity(false, true, true, true))
        assertFalse(mayRearmOverviewRarity(true, false, true, true))
        assertFalse(mayRearmOverviewRarity(true, true, false, true))
        assertFalse(mayRearmOverviewRarity(true, true, true, false))
        assertTrue(overviewRarityClipped(0, 0, 0, 500))
        assertTrue(overviewRarityClipped(0, 200, 0, 0))
    }

    @Test
    fun `forward witness during receipt loading is inert until the same authorized payload returns`() = runTest {
        val store = MemoryStore()
        val cache = OfflineReadCache(store, "return-owner")
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val witness = OverviewRarityAnchor("same-root", 5, 120, cache, cache.privateReadRevocations.value)
        val loading = RarestFindsState()
        assertTrue(mayRearmOverviewRarity(true, true, witness.currentFor(cache), true))
        assertFalse(mayAcknowledgeOverviewRarity(true, true, witness.currentFor(cache),
            loading.payloadCurrent(cache), false))
        val data = RarestFindsCache("en", "2020-05-01T10:00:00Z",
            RarestFindsDto(listOf(RarestFindDto("same-root", RarestFindKind.COUNTRY, "Example", RarityTier.MYTHIC))))
        val ready = assertNotNull(stampedRarestFinds(cache, data, cache.privateReadRevocations.value, fresh = true))
        assertTrue(mayAcknowledgeOverviewRarity(true, true, witness.currentFor(cache), ready.payloadCurrent(cache),
            ready.cached?.result?.items?.any { it.geoEntityId == witness.root } == true))
        assertFalse(mayAcknowledgeOverviewRarity(true, true, witness.currentFor(cache), ready.payloadCurrent(cache), false))
        assertFalse(mayAcknowledgeOverviewRarity(false, true, witness.currentFor(cache), ready.payloadCurrent(cache), true))
        // Revocation and regrant must never reactivate the old witness.
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(cache.grantRarestFinds(cache.beginPrivateRead(key), data))
        assertFalse(witness.currentFor(cache))
        assertFalse(mayRearmOverviewRarity(true, true, witness.currentFor(cache), true))
        assertFalse(mayAcknowledgeOverviewRarity(true, true, witness.currentFor(cache), true, true))
    }

    private class MemoryStore : OfflineCacheStorage {
        private val values = mutableMapOf<String, String>()
        var failRarityPayload = false
        var onRarityWrite: (() -> Unit)? = null
        fun hasPhysicalRarity(): Boolean = values.keys.any { it.contains(OfflineReadCache.KEY_RAREST_FINDS) }
        private fun checkAvailable(key: String) {
            check(!failRarityPayload || !key.contains(OfflineReadCache.KEY_RAREST_FINDS)) { "storage unavailable" }
        }
        override fun getStringOrNull(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            checkAvailable(key)
            values[key] = value
            if (key.contains(OfflineReadCache.KEY_RAREST_FINDS)) onRarityWrite?.invoke()
        }
        override fun remove(key: String) { checkAvailable(key); values.remove(key) }
    }

    @Test
    fun `retired rarity recovery cannot clear the durable denial`() = runTest {
        val storage = MemoryStore()
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val cache = OfflineReadCache(storage, "retired-rarity")
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        val fresh = RarestFindsCache("en", "2020-05-01T10:00:00Z", RarestFindsDto(emptyList()))
        var current = true
        storage.onRarityWrite = { current = false }
        assertFalse(cache.grantRarestFinds(cache.beginPrivateRead(key), fresh) { current })
        assertFalse(current, "Retire the owner at the real typed payload write")
        assertTrue(cache.privateReadDenied(key))
        assertTrue(OfflineReadCache(storage, "retired-rarity").privateReadDenied(key))
        assertNull(loadRarestFindsCache(cache, "en"))

        storage.onRarityWrite = null
        assertTrue(cache.grantRarestFinds(cache.beginPrivateRead(key), fresh) { true })
        assertFalse(OfflineReadCache(storage, "retired-rarity").privateReadDenied(key))
    }

    @Test
    fun `a coalesced refusal and fresh grant cannot restore the old anchor`() = runTest {
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val cache = OfflineReadCache(MemoryStore(), "rarity-owner")
        val anchor = OverviewRarityAnchor("root", 5, 120, cache, cache.privateReadRevocations.value)
        assertTrue(anchor.currentFor(cache))

        // No composition occurs between these actual authorization transitions.
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(cache.grantRarestFinds(cache.beginPrivateRead(key),
            RarestFindsCache("en", "2020-05-01T10:00:00Z", RarestFindsDto(emptyList()))))
        assertFalse(cache.privateReadDenied(key))
        assertFalse(anchor.currentFor(cache))
        assertFalse(mayOpenOverviewRarity(true, false, true, anchor.currentFor(cache)))

        val fresh = OverviewRarityAnchor("root", 5, 120, cache, cache.privateReadRevocations.value)
        assertTrue(fresh.currentFor(cache))
        assertFalse(fresh.currentFor(OfflineReadCache(MemoryStore(), "rarity-owner")))
        cache.clearAll()
        assertFalse(fresh.currentFor(cache))
    }

    @Test
    fun `old rarest payload cannot be restamped after coalesced regrant of the same root`() = runTest {
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val storage = MemoryStore()
        val cache = OfflineReadCache(storage, "rarity-payload")
        fun payload(name: String) = RarestFindsCache("en", "2020-05-01T10:00:00Z",
            RarestFindsDto(listOf(RarestFindDto("same-root", RarestFindKind.COUNTRY, name, RarityTier.MYTHIC))))
        val old = payload("Old evidence")
        cache.save(key, RarestFindsCache.serializer(), old)
        val rendered = assertNotNull(loadRarestFindsCache(cache, "en"))
        assertTrue(rendered.payloadCurrent(cache))
        assertEquals("Old evidence", rendered.cached?.result?.items?.single()?.name)

        // Keep the old chunks physically present and reject their replacement.
        storage.failRarityPayload = true
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(storage.hasPhysicalRarity(), "The injected deletion failure must leave older bytes physically present")
        assertFalse(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), true, listOf(key)))
        assertFalse(cache.grantRarestFinds(cache.beginPrivateRead(key), payload("Fresh evidence")))
        val reopenedDenied = OfflineReadCache(storage, "rarity-payload")
        assertTrue(reopenedDenied.privateReadDenied(key))
        assertNull(reopenedDenied.load(key, RarestFindsCache.serializer()))
        assertNull(loadRarestFindsCache(reopenedDenied, "en"))

        storage.failRarityPayload = false
        val freshData = payload("Fresh evidence")
        assertTrue(cache.grantRarestFinds(cache.beginPrivateRead(key), freshData))
        assertFalse(cache.privateReadDenied(key))
        assertFalse(rendered.payloadCurrent(cache))
        assertNull(rendered.visibleFor(cache).cached)
        assertNull(loadRarestFindsCache(cache, "en"))
        assertFalse(mayOpenOverviewRarity(true, false, true, rendered.payloadCurrent(cache)))

        val fresh = assertNotNull(stampedRarestFinds(cache, freshData, cache.privateReadRevocations.value, fresh = true))
        assertEquals("Fresh evidence", fresh.visibleFor(cache).cached?.result?.items?.single()?.name)
        assertTrue(mayOpenOverviewRarity(true, false, true, fresh.payloadCurrent(cache)))
        val reopened = OfflineReadCache(storage, "rarity-payload")
        assertFalse(reopened.privateReadDenied(key))
        assertEquals(freshData, loadRarestFindsCache(reopened, "en")?.cached)
    }

    @Test
    fun `a stale private trophy cannot navigate after denial or owner retirement`() {
        assertTrue(mayOpenOverviewRarity(true, false, true, true))
        assertFalse(mayOpenOverviewRarity(false, false, true, true))
        assertFalse(mayOpenOverviewRarity(true, true, true, true))
        assertFalse(mayOpenOverviewRarity(true, false, false, true))
        assertFalse(mayOpenOverviewRarity(true, false, true, false))
    }

    @Test
    fun `return waits for real mount despite detached geometry changing but user gesture retires it`() = runTest {
        val mounted = mutableStateOf(false)
        val oldPosition = mutableStateOf(OverviewRarityScrollPosition(5, 120))
        val gesture = mutableStateOf(0L)
        val authorized = mutableStateOf(true)
        val waiting = async { awaitOverviewRarityLayout({ mounted.value }, { authorized.value && gesture.value == 0L }) }
        runCurrent()
        Snapshot.withMutableSnapshot { oldPosition.value = OverviewRarityScrollPosition(0, 0) }
        runCurrent()
        assertFalse(waiting.isCompleted, "Detached geometry changes are not a mounted layout or user gesture")
        Snapshot.withMutableSnapshot { mounted.value = true }
        assertTrue(waiting.await())
        assertEquals(OverviewRarityScrollPosition(0, 0), oldPosition.value)

        Snapshot.withMutableSnapshot { mounted.value = false }
        val userMoved = async { awaitOverviewRarityLayout({ mounted.value }, { authorized.value && gesture.value == 0L }) }
        runCurrent()
        Snapshot.withMutableSnapshot { gesture.value++ }
        assertFalse(userMoved.await())
        Snapshot.withMutableSnapshot { mounted.value = true }
        assertFalse(awaitOverviewRarityLayout({ mounted.value }, { gesture.value == 0L }))

        Snapshot.withMutableSnapshot { mounted.value = false; gesture.value = 0L }
        val keyboard = async { awaitOverviewRarityLayout({ mounted.value }, { authorized.value && gesture.value == 0L }) }
        runCurrent()
        assertTrue(overviewRarityScrollKey(Key.PageDown, KeyEventType.KeyDown))
        assertTrue(overviewRarityScrollKey(Key.MoveHome, KeyEventType.KeyDown))
        assertTrue(overviewRarityScrollKey(Key.MoveEnd, KeyEventType.KeyDown))
        assertTrue(overviewRarityScrollKey(Key.DirectionUp, KeyEventType.KeyDown))
        assertTrue(overviewRarityScrollKey(Key.Tab, KeyEventType.KeyDown))
        assertFalse(overviewRarityScrollKey(Key.Tab, KeyEventType.KeyUp))
        assertFalse(overviewRarityScrollKey(Key.PageDown, KeyEventType.KeyUp))
        Snapshot.withMutableSnapshot { if (overviewRarityScrollKey(Key.PageDown, KeyEventType.KeyDown)) gesture.value++ }
        assertFalse(keyboard.await())

        Snapshot.withMutableSnapshot { mounted.value = false; gesture.value = 0L }
        val revoked = async { awaitOverviewRarityLayout({ mounted.value }, { authorized.value }) }
        runCurrent()
        Snapshot.withMutableSnapshot { authorized.value = false }
        assertFalse(revoked.await())
    }

    @Test
    fun `saved shelf offset stays visible when the pane changes size`() {
        assertEquals(800, overviewRarityOffset(800, 0, 968, 150))
        assertEquals(550, overviewRarityOffset(800, 0, 700, 150))
        assertEquals(-150, overviewRarityOffset(-200, 0, 700, 850))
        assertEquals(0, overviewRarityOffset(20, 0, 700, 850))
    }

    @Test
    fun `restore checks current ownership and actual movement after each suspension`() {
        val start = OverviewRarityScrollPosition(5, 120)
        assertTrue(mayRestoreOverviewRarity(true, false, start, start))
        assertFalse(mayRestoreOverviewRarity(false, false, start, start))
        assertFalse(mayRestoreOverviewRarity(true, true, start, start))
        assertFalse(mayRestoreOverviewRarity(true, false, start, OverviewRarityScrollPosition(5, 121)))
        assertFalse(mayRestoreOverviewRarity(true, false, start, OverviewRarityScrollPosition(6, 0)))
        // A not-yet-mounted list has no position to compare, but still needs current ownership.
        assertTrue(mayRestoreOverviewRarity(true, false, null, start))
        assertFalse(mayRestoreOverviewRarity(false, false, null, start))
    }
}

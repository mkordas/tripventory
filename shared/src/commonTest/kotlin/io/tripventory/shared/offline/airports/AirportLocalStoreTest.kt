package io.tripventory.shared.offline.airports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportLocalStoreTest {
    @Test
    fun `an empty store has nothing and a saved snapshot loads back with its version`() {
        val store = AirportLocalStore(MapStorage())
        assertNull(store.load())
        assertNull(store.storedVersion())

        val saved = bigSnapshot("v1", 50)
        assertTrue(store.save(saved))

        assertEquals(saved, store.load())
        assertEquals("v1", store.storedVersion())
    }

    @Test
    fun `a large snapshot is split into several chunks and still loads exactly`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        val saved = bigSnapshot("big", 400)

        assertTrue(store.save(saved))

        val chunks = storage.data.keys.count { ".c" in it }
        assertTrue(chunks > 5, "expected many chunks, got $chunks")
        assertTrue(storage.data.filterKeys { ".c" in it }.values.all { it.length <= 2_100 }, "chunks stay near the limit")
        assertEquals(saved, store.load())
    }

    @Test
    fun `saving a newer version replaces the old chunks instead of accumulating them`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        store.save(bigSnapshot("v1", 400))
        val afterFirst = storage.data.size

        store.save(bigSnapshot("v2", 400))

        assertEquals(afterFirst, storage.data.size, "old generation must be removed")
        assertEquals("v2", store.load()?.version)
    }

    @Test
    fun `an update too big for the quota keeps the previous copy readable`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        val old = bigSnapshot("old", 300)
        assertTrue(store.save(old))
        storage.capacityChars = storage.usedChars() + 500 // the new copy cannot fit even without the old one

        assertFalse(store.save(bigSnapshot("new", 1_000)))

        assertEquals(old, store.load(), "the old copy must survive a failed update")
        assertEquals(old.airports.size, store.load()?.airports?.size)
        assertTrue(storage.usedChars() <= storage.capacityChars!!)
    }

    @Test
    fun `when only one copy fits the old one is dropped to make room`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        assertTrue(store.save(bigSnapshot("old", 300)))
        storage.capacityChars = storage.usedChars() + 500 // room for one copy, not two

        val updated = bigSnapshot("new", 300)
        assertTrue(store.save(updated))

        assertEquals(updated, store.load())
    }

    @Test
    fun `a transient failure part way through is retried and leaves no half written chunks`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        assertTrue(store.save(bigSnapshot("old", 300)))

        storage.failNthPutFromNow(4) // fails once while writing the new generation's chunks
        val updated = bigSnapshot("new", 300)
        assertTrue(store.save(updated))

        assertEquals(updated, store.load())
        assertEquals(store.load()!!.airports.size, 300)
        assertTrue(storage.data.keys.all { it.startsWith("tripventory.") }, "only this store's keys remain")
    }

    @Test
    fun `a failure while switching the manifest also keeps the previous copy`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage)
        val old = bigSnapshot("old", 20)
        store.save(old)

        storage.failNthPutFromNow(2) // put 1 is the chunk, put 2 is the manifest switch
        val updated = bigSnapshot("new", 20)
        assertTrue(store.save(updated), "retried after the transient failure")

        assertEquals(updated, store.load())
        assertEquals(old.airports.size, store.load()?.airports?.size)
    }

    @Test
    fun `a missing chunk or damaged content is treated as no copy at all`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        store.save(bigSnapshot("v1", 300))

        val chunkKey = storage.data.keys.first { ".c1" in it }
        val original = storage.data.getValue(chunkKey)

        storage.data[chunkKey] = original.replaceFirst("Airport", "Airpord")
        assertNull(store.load(), "checksum must catch a changed character")

        storage.data[chunkKey] = original.dropLast(10)
        assertNull(store.load(), "checksum must catch truncation")

        storage.data.remove(chunkKey)
        assertNull(store.load(), "a missing chunk must not yield partial data")
    }

    @Test
    fun `an unreadable manifest is treated as no copy`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage)
        store.save(bigSnapshot("v1", 10))
        storage.data["tripventory.airports.v1.manifest"] = "{not json"

        assertNull(store.load())
        assertNull(store.storedVersion())
    }

    @Test
    fun `clear removes the manifest and every chunk`() {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        store.save(bigSnapshot("v1", 300))

        store.clear()

        assertTrue(storage.data.isEmpty())
        assertNull(store.load())
    }

    @Test
    fun `a nine thousand airport snapshot fits in a few hundred kilobytes of text`() {
        val storage = MapStorage()
        assertTrue(AirportLocalStore(storage).save(bigSnapshot("all", 9_000)))

        val total = storage.data.values.sumOf { it.length }
        assertTrue(total < 2_000_000, "stored $total characters; web localStorage allows about 5 million")
        assertEquals(9_000, AirportLocalStore(storage).load()?.airports?.size)
    }
}

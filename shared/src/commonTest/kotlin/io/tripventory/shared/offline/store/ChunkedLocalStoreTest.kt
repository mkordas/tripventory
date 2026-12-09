package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.airports.MapStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChunkedLocalStoreTest {
    private fun text(lines: Int, tag: String) = (1..lines).joinToString("\n") { "$tag line $it with some padding text" }

    @Test
    fun `an empty store reads nothing and a written text reads back exactly`() {
        val store = ChunkedLocalStore(MapStorage(), "tripventory.test.a", maxChunkChars = 1_000)
        assertNull(store.read())

        assertEquals(LocalWriteResult.Stored, store.write(text(10, "a"), label = "v1"))

        assertEquals(text(10, "a"), store.read())
        assertEquals("v1", store.storedLabel())
    }

    @Test
    fun `a value larger than one chunk is split and reassembled exactly`() {
        val storage = MapStorage()
        val store = ChunkedLocalStore(storage, "tripventory.test.big", maxChunkChars = 1_000)
        val big = text(400, "big")

        assertEquals(LocalWriteResult.Stored, store.write(big))

        assertTrue(storage.data.keys.count { ".c" in it } > 5, "several chunks were written")
        assertEquals(big, store.read())
    }

    @Test
    fun `a rewrite replaces the previous generation instead of accumulating chunks`() {
        val storage = MapStorage()
        val store = ChunkedLocalStore(storage, "tripventory.test.rewrite", maxChunkChars = 1_000)
        store.write(text(400, "first"))
        val chunksAfterFirst = storage.data.size

        store.write(text(400, "second"))

        assertEquals(chunksAfterFirst, storage.data.size)
        assertEquals(text(400, "second"), store.read())
    }

    @Test
    fun `keys differ between prefixes so partitions never share data`() {
        val storage = MapStorage()
        ChunkedLocalStore(storage, "tripventory.test.acct-a").write("alpha")
        ChunkedLocalStore(storage, "tripventory.test.acct-b").write("beta")

        assertEquals("alpha", ChunkedLocalStore(storage, "tripventory.test.acct-a").read())
        assertEquals("beta", ChunkedLocalStore(storage, "tripventory.test.acct-b").read())
    }

    @Test
    fun `a write that does not fit reports QuotaExceeded and keeps the previous copy readable`() {
        val storage = MapStorage()
        val store = ChunkedLocalStore(storage, "tripventory.test.quota", maxChunkChars = 1_000)
        val small = text(20, "small")
        assertEquals(LocalWriteResult.Stored, store.write(small, label = "small"))

        // Room for the old copy only: the new one cannot fit even after the old copy is dropped.
        storage.capacityChars = storage.usedChars() + 10
        val result = store.write(text(400, "huge"), label = "huge")

        assertIs<LocalWriteResult.QuotaExceeded>(result)
        assertEquals(small, store.read())
        assertEquals("small", store.storedLabel())
    }

    @Test
    fun `an update that only fits once the old copy is dropped is still stored`() {
        val storage = MapStorage()
        val store = ChunkedLocalStore(storage, "tripventory.test.fallback", maxChunkChars = 1_000)
        store.write(text(200, "old"))
        storage.capacityChars = storage.usedChars() + 50

        assertEquals(LocalWriteResult.Stored, store.write(text(200, "new")))
        assertEquals(text(200, "new"), store.read())
    }

    @Test
    fun `a damaged chunk is treated as no copy`() {
        val storage = MapStorage()
        val store = ChunkedLocalStore(storage, "tripventory.test.damaged", maxChunkChars = 1_000)
        store.write(text(400, "x"))
        val chunkKey = storage.data.keys.first { ".c" in it }
        storage.data[chunkKey] = "tampered"

        assertNull(store.read())
    }

    @Test
    fun `clear removes the manifest and every chunk`() {
        val storage = MapStorage()
        val store = ChunkedLocalStore(storage, "tripventory.test.clear", maxChunkChars = 1_000)
        store.write(text(400, "x"))

        store.clear()

        assertNull(store.read())
        assertTrue(storage.data.isEmpty())
    }
}

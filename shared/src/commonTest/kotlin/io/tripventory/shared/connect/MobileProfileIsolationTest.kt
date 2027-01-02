package io.tripventory.shared.connect

import io.tripventory.shared.offline.InMemoryCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.serializer
import kotlin.test.*

class MobileProfileIsolationTest {
    @Test fun simChoiceIsLocalAndClearedWithTheAccount() {
        val storage = InMemoryCacheStorage()
        val key = OfflineReadCache.KEY_DATA_SIM
        val codec = String.serializer()
        val a = OfflineReadCache(storage, "SYNTH-A")
        val b = OfflineReadCache(storage, "SYNTH-B")
        a.save(key, codec, "POL")
        assertNull(b.load(key, codec))
        b.save(key, codec, "GBR")
        assertEquals("POL", OfflineReadCache(storage, "SYNTH-A").load(key, codec))
        a.clearAll()
        assertNull(OfflineReadCache(storage, "SYNTH-A").load(key, codec))
        assertEquals("GBR", b.load(key, codec))
        b.remove(key)
        assertNull(b.load(key, codec))
    }
}

package io.tripventory.shared.offline.airports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirportLegacyManifestTest {
    private val manifestKey = "tripventory.airports.v1.manifest"

    /** Rewrites the stored manifest into the shape the pre-TV-260 AirportLocalStore wrote. */
    private fun rewriteAsLegacyManifest(storage: MapStorage, version: String, count: Int) {
        val current = Json.parseToJsonElement(storage.data.getValue(manifestKey)).jsonObject
        val legacy = JsonObject(
            mapOf(
                "generation" to current.getValue("generation"),
                "version" to JsonPrimitive(version),
                "count" to JsonPrimitive(count),
                "chunks" to current.getValue("chunks"),
                "checksum" to current.getValue("checksum"),
            )
        )
        storage.data[manifestKey] = legacy.toString()
    }

    @Test
    fun `a copy stored by the previous airport manifest format still loads without a re-download`() {
        val storage = MapStorage()
        val original = bigSnapshot("v1", 300)
        assertEquals(true, AirportLocalStore(storage, maxChunkChars = 2_000).save(original))
        rewriteAsLegacyManifest(storage, version = "v1", count = 300)

        val store = AirportLocalStore(storage, maxChunkChars = 2_000)
        assertEquals("v1", store.storedVersion())
        assertEquals(original, store.load())
    }

    @Test
    fun `a copy saved by this code records its count in the manifest label`() {
        val storage = MapStorage()
        AirportLocalStore(storage, maxChunkChars = 2_000).save(bigSnapshot("v2", 300))

        val label = Json.parseToJsonElement(storage.data.getValue(manifestKey)).jsonObject.getValue("label").jsonPrimitive.content
        assertEquals("v2|300", label)
        assertEquals("v2", AirportLocalStore(storage, maxChunkChars = 2_000).storedVersion())
        assertNull(AirportLocalStore(MapStorage()).storedVersion())
    }
}

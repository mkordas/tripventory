package io.tripventory.compose.explore.map

import io.tripventory.compose.map.WorldMapRing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineRegionPlanTest {
    @Test
    fun indexFollowsPlanOrderAndRejectsTilesOutside() {
        val plan = TilePlan(listOf(TileRun(3, 2, 1, 3), TileRun(3, 2, 6, 7), TileRun(4, 5, 0, 1)))
        assertEquals(7, plan.size)
        plan.keys().forEachIndexed { index, key -> assertEquals(index, plan.indexOf(key)) }
        assertEquals(-1, plan.indexOf(TileKey(3, 4, 2)))
        assertEquals(-1, plan.indexOf(TileKey(4, 1, 2)))
        // Cutting the finest level keeps every remaining position.
        val shorter = plan.through(3)
        assertEquals(5, shorter.size)
        shorter.keys().forEach { assertEquals(plan.indexOf(it), shorter.indexOf(it)) }
    }

    /** The bytes `scripts/map-tiles/pack.py` writes; its test checks the same example. */
    @Test
    fun headerSaysWhereEachTileStarts() {
        val json = """{"runs":[[3,2,4,5],[4,5,9,9]],"sizes":[10,20,30]}"""
        val bytes = "TVP1".encodeToByteArray() + byteArrayOf(0, 0, 0, json.length.toByte()) + json.encodeToByteArray()
        val head = assertNotNull(OfflinePackHead.decode(bytes))
        assertEquals(listOf(TileKey(3, 4, 2), TileKey(3, 5, 2), TileKey(4, 9, 5)), head.plan.keys())
        assertEquals(listOf(0L, 10L, 30L, 60L), (0..3).map { head.start(it) - bytes.size })
        assertEquals(listOf(0..1, 2..2), head.batches(listOf(0, 1, 2), target = 30))
        assertEquals(listOf(0..0, 2..2), head.batches(listOf(0, 2), target = 100)) // never re-reads a saved tile
        assertEquals(listOf(0..0, 1..1, 2..2), head.batches(listOf(0, 1, 2), target = 1)) // a large tile goes alone
        assertNull(OfflinePackHead.decode(bytes.copyOf(bytes.size - 1)))
        assertNull(OfflinePackHead.decode("<html>not found</html>".encodeToByteArray()))
        assertNull(OfflinePackHead.decode(bytes.decodeToString().replace("20,30]", "20]  ").encodeToByteArray()))
    }

    @Test
    fun indexIsEmptyUntilAnEditionIsPublished() {
        assertNull(OfflineCountryCatalogue.decode("""{"baseUrl":null,"countries":{}}"""))
        assertNull(OfflineCountryCatalogue.decode("""{"baseUrl":"http://plain.example/x","countries":{"POL":{"head":99,"levels":[[3,1,9]]}}}"""))
        val hash = "f".repeat(64)
        val text = """{"baseUrl":"https://storage.googleapis.com/maps-example/countries/20261231","approvedBucket":"maps-example","countries":{"POL":""" +
            """{"head":13808,"headSha256":"$hash","packSha256":"$hash","packBytes":112808,"edition":"20261231","levels":[[3,1,3000],[4,2,6000],[5,4,90000]],"base":4,"cities":["Warszawa"],"cityCount":15}}}"""
        val catalogue = assertNotNull(OfflineCountryCatalogue.decode(text))
        assertTrue(catalogue.edition.startsWith("20261231:"))
        assertNull(OfflineCountryCatalogue.decode(text.replace("maps-example/countries", "other-bucket/countries")))
        val pack = catalogue.packs.getValue("POL")
        assertEquals(15, pack.cityCount)
        assertEquals(5, pack.detailFor(1_000_000))
        assertEquals(4, pack.detailFor(50_000)) // whole levels only
        assertNull(pack.detailFor(1_000))
        assertTrue(pack.storedBytes(4) in 9_000L..9_200L) // the images and a short header each, nothing re-encoded
    }

    private fun box(west: Float, south: Float, east: Float, north: Float) =
        WorldMapRing("SYNTH", floatArrayOf(west, south, east, south, east, north, west, north), west, east, south, north)

    @Test
    fun outlineKeepsTheMainlandLargeAndJoinsTheAntimeridian() {
        val split = countryOutline(listOf(box(170f, -5f, 180f, 5f), box(-180f, -5f, -175f, 5f)))
        assertEquals(2, split.size)
        assertEquals(0f, split.flatten().minOf { it.x }, 0.01f)
        assertEquals(1f, split.flatten().maxOf { it.x }, 0.01f)
        assertEquals(split[0].maxOf { it.x }, split[1].minOf { it.x }, 0.01f)
        assertEquals(1, countryOutline(listOf(box(0f, 40f, 10f, 50f), box(-60f, 3f, -59f, 4f))).size)
        assertTrue(countryOutline(emptyList()).isEmpty())
    }
}

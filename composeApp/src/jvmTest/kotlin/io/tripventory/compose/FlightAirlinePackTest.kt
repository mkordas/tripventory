package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FlightAirlinePackTest {
    @Test
    fun packagedIdentitiesAndActualVectorsAreUsable() = runTest {
        val identities = parseFlightAirlineIdentities(readBundledResourceBytes(AIRLINE_IDENTITY_PACK).decodeToString())
        val brands = parseAirlineBrands(readBundledResourceBytes("files/catalogue/airline-brand-icons.tsv").decodeToString())
        val rasters = parseAirlineRasters(readBundledResourceBytes(AIRLINE_RASTER_PACK).decodeToString())
        assertEquals(233, identities.carriers.size)
        assertEquals(194, identities.carriers.map { it.markSha }.distinct().size)
        assertEquals(setOf("AF", "AY", "DL", "KL", "LO", "LX", "U2"), brands.keys)
        assertEquals(64, brands.getValue("LO").viewport)
        assertEquals(2, brands.getValue("DL").paths.size)
        val date = assertNotNull(airlineDepartureDate("2026-12-14"))
        brands.forEach { (code, brand) ->
            assertNotNull(airlineBrandFor(brands, assertNotNull(identities.resolve(code, "", date)), date))
            assertEquals(brand.viewport.toFloat(), brand.vector().viewportWidth)
        }
        rasters.values.forEach { raster ->
            assertTrue(identities.carriers.any { it.slug == raster.slug && it.markSha == raster.sha })
            val png = readBundledResourceBytes(raster.path)
            assertTrue(png.size > 24)
            assertEquals(listOf(137, 80, 78, 71, 13, 10, 26, 10), png.take(8).map { it.toInt() and 255 })
        }
    }
}

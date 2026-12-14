package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FlightAirlinePackTest {
    @Test
    fun fullBundledCatalogueAndPilotVectorsAreUsable() = runTest {
        val identities = parseFlightAirlineIdentities(readBundledResourceBytes(AIRLINE_IDENTITY_PACK).decodeToString())
        val brands = parseAirlineBrands(readBundledResourceBytes("files/catalogue/airline-brand-icons.tsv").decodeToString())
        val rasters = parseAirlineRasters(readBundledResourceBytes(AIRLINE_RASTER_PACK).decodeToString())
        assertEquals(233, identities.carriers.size)
        assertEquals(194, identities.carriers.map { it.markSha }.distinct().size)
        assertEquals(setOf("air-france", "finnair", "delta-air-lines", "klm", "lot-polish-airlines", "swiss-international-air-lines", "easyjet"), brands.keys)
        assertEquals(64, brands.getValue("lot-polish-airlines").viewport)
        assertEquals(2, brands.getValue("delta-air-lines").paths.size)
        val date = assertNotNull(airlineDepartureDate("2026-12-14"))
        brands.forEach { (slug, brand) ->
            val identity = identities.carriers.single { it.slug == slug }
            assertNotNull(airlineBrandFor(brands, assertNotNull(identities.resolve(identity.icao, "", date)), date))
            assertEquals(brand.viewport.toFloat(), brand.vector().viewportWidth)
        }
        assertEquals(identities.carriers.map { it.slug }.toSet(), rasters.keys)
        assertEquals(194, rasters.values.map { it.sha }.distinct().size)
        val ink = parseAirlineInkBounds(readBundledResourceBytes(AIRLINE_INK_PACK).decodeToString())
        assertEquals(rasters.values.map { it.sha }.toSet(), ink.keys)
        val lhDate = assertNotNull(airlineDepartureDate("2020-05-01"))
        val lufthansa = assertNotNull(identities.resolve("LH", "LH1363", lhDate))
        assertNotNull(airlineRasterFor(rasters, lufthansa, lhDate))
        rasters.values.forEach { raster ->
            assertTrue(identities.carriers.any { it.slug == raster.slug && it.markSha == raster.sha })
        }
        rasters.values.distinctBy { it.sha }.forEach { raster ->
            val png = readBundledResourceBytes(raster.path)
            assertTrue(png.size > 24)
            assertEquals(listOf(137, 80, 78, 71, 13, 10, 26, 10), png.take(8).map { it.toInt() and 255 })
        }
    }
}

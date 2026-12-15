package io.tripventory.compose

import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FlightAirlinePackTest {
    @Test
    fun fullBundledCatalogueAndPrimaryArtworkAreUsable() = runTest {
        val identities = parseFlightAirlineIdentities(readBundledResourceBytes(AIRLINE_IDENTITY_PACK).decodeToString())
        val rasters = parseAirlineRasters(readBundledResourceBytes(AIRLINE_RASTER_PACK).decodeToString())
        assertEquals(233, identities.carriers.size)
        val extra = parseFlightAirlineIdentities(readBundledResourceBytes("files/catalogue/airline-brand-extra-identities.tsv").decodeToString())
        val combined = FlightAirlineIdentities(identities.carriers + extra.carriers)
        assertEquals(combined.carriers.size, combined.carriers.map { it.slug }.distinct().size)
        assertEquals(194, identities.carriers.map { it.markSha }.distinct().size)
        assertEquals(combined.carriers.map { it.slug }.toSet(), rasters.keys)
        assertEquals(combined.carriers.map { it.markSha }.toSet(), rasters.values.map { it.sha }.toSet())
        extra.carriers.forEach { identity ->
            val markDate = rasters.getValue(identity.slug).from
            val resolved = assertNotNull(combined.resolve(identity.icao, "", markDate))
            assertEquals(identity.slug, resolved.identity?.slug)
            assertNotNull(airlineRasterFor(rasters, resolved, markDate))
        }
        val market = parseMarketCarriers(readBundledResourceBytes("files/catalogue/airline-polish-market.tsv").decodeToString()) +
            parseMarketCarriers(readBundledResourceBytes("files/catalogue/airline-remote-market.tsv").decodeToString())
        val marketCatalogue = FlightAirlineIdentities(combined.carriers, market)
        val marketDate = assertNotNull(airlineDepartureDate("2026-12-15"))
        market.forEach { carrier ->
            val resolved = assertNotNull(marketCatalogue.resolve(carrier.icao, "", marketDate))
            assertEquals(carrier.name, resolved.name)
        }
        val ink = parseAirlineInkBounds(readBundledResourceBytes(AIRLINE_INK_PACK).decodeToString())
        assertEquals(rasters.values.map { it.sha }.toSet(), ink.keys)
        val excluded = parseNonPassengerSlugs(readBundledResourceBytes("files/catalogue/airline-non-passenger-slugs.txt").decodeToString())
        val passengerShas = rasters.values.filter { it.slug !in excluded }.map { it.sha }.toSet()
        assertTrue(excluded.all { it in rasters })
        val quality = parseAirlineQuality(readBundledResourceBytes(AIRLINE_QUALITY_PACK).decodeToString())
        assertEquals(ink.keys, quality.keys)
        quality.values.filter { it.sha in passengerShas }.forEach { q ->
            if (q.vectorHash != null) {
                val vector = parseAirlineVector(readBundledResourceBytes(q.vectorPath).decodeToString())
                assertTrue(vector.viewportWidth > 0 && vector.viewportHeight > 0)
            }
            else if (q.rasterHash != null) assertTrue(readBundledResourceBytes(q.rasterPath).size > 24)
        }
        val tones = parseAirlineMarkTones(readBundledResourceBytes(AIRLINE_TONE_PACK).decodeToString())
        assertEquals(ink.keys, tones.keys)
        assertTrue(tones.values.any { it.dark == AirlineMatte.NONE })
        assertTrue(tones.values.any { it.dark == AirlineMatte.LIGHT })
        assertTrue(tones.values.any { it.light == AirlineMatte.DARK })
        assertEquals(1, tones.values.count { it.circular })
        val overrides = parseAirlineBadgeOverrides(readBundledResourceBytes("files/catalogue/airline-badge-overrides.tsv").decodeToString())
        assertTrue(overrides.keys.all { it in passengerShas })
        fun style(sha: String) = airlineBadgeStyle(ink.getValue(sha).aspect, quality.getValue(sha).vectorHash != null,
            tones.getValue(sha).dark, overrides[sha], true)
        assertEquals(AirlineBadgeStyle(108f, 48f, 5f, androidx.compose.ui.graphics.Color(0xFFF7E8F0)),
            style("c82fc285e5f0853f5090ca6679d873b9a3e1710a"))
        assertEquals(AirlineBadgeStyle(112f, 48f, 5f, androidx.compose.ui.graphics.Color(0xFF9BAAC0)),
            style("6b8802236273dbc36ab2cf9169137fd8e62043b1"))
        assertEquals(AirlineBadgeStyle(128f, 40f, 5f, androidx.compose.ui.graphics.Color(0xFFE0E7F0)),
            style("21ec06a60c9c02e7aa1d987cf5813d067446ee5a"))
        assertEquals(AirlineBadgeStyle(100f, 40f, 5f, androidx.compose.ui.graphics.Color.White),
            style("244cfe08f893ab373d623fc1ce1bb96fb0210da5"))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFDCE3ED), style("220df903291006f6913b9915f50e75aec55880a8").background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF1F3F7), style("201f69278f64daabd88517b8cca230e83844af61").background)
        val lhDate = assertNotNull(airlineDepartureDate("2020-05-01"))
        val lufthansa = assertNotNull(identities.resolve("LH", "LH1363", lhDate))
        assertNotNull(airlineRasterFor(rasters, lufthansa, lhDate))
        rasters.values.forEach { raster ->
            assertTrue(combined.carriers.any { it.slug == raster.slug && it.markSha == raster.sha })
        }
        rasters.values.filter { it.sha in passengerShas }.distinctBy { it.sha }.filter { quality.getValue(it.sha).let { q -> q.vectorHash == null && q.rasterHash == null } }.forEach { raster ->
            val png = readBundledResourceBytes(raster.path)
            assertTrue(png.size > 24)
            assertEquals(listOf(137, 80, 78, 71, 13, 10, 26, 10), png.take(8).map { it.toInt() and 255 })
        }
    }
}

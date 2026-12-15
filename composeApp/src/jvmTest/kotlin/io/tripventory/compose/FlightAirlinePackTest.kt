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
        val combined = parseFlightAirlineIdentities(readBundledResourceBytes(AIRLINE_IDENTITY_PACK).decodeToString())
        val base = combined.carriers.filterNot { it.slug.startsWith("extra-") }
        val extra = combined.carriers.filter { it.slug.startsWith("extra-") }
        assertEquals(233, base.size)
        assertEquals(194, base.map { it.markSha }.distinct().size)
        assertEquals(combined.carriers.size, combined.carriers.map { it.slug }.distinct().size)
        extra.forEach { identity ->
            val markDate = identity.approval?.from ?: return@forEach
            val resolved = assertNotNull(combined.resolve(identity.icao, "", markDate))
            assertEquals(identity.slug, resolved.identity?.slug)
            assertNotNull(airlineRasterFor(resolved, markDate))
        }
        val market = parseMarketCarriers(readBundledResourceBytes("files/catalogue/airline-polish-market.tsv").decodeToString()) +
            parseMarketCarriers(readBundledResourceBytes("files/catalogue/airline-remote-market.tsv").decodeToString())
        val marketCatalogue = FlightAirlineIdentities(combined.carriers, market)
        val marketDate = assertNotNull(airlineDepartureDate("2026-12-15"))
        market.forEach { carrier ->
            val resolved = assertNotNull(marketCatalogue.resolve(carrier.icao, "", marketDate))
            assertEquals(carrier.name, resolved.name)
        }
        val passengerShas = combined.carriers.mapNotNull { it.approval?.sha }.toSet()
        assertTrue(combined.carriers.any { it.approval == null })
        val marks = parseAirlineArtwork(readBundledResourceBytes(AIRLINE_ARTWORK_PACK).decodeToString())
        assertEquals(passengerShas, marks.keys)
        marks.values.forEach { mark ->
            val bytes = readBundledResourceBytes(mark.path)
            if (mark.format == AirlineMarkFormat.V) {
                val vector = parseAirlineVector(bytes.decodeToString())
                assertTrue(vector.viewportWidth > 0 && vector.viewportHeight > 0)
            } else {
                assertTrue(bytes.size > 24)
                assertEquals(listOf(137, 80, 78, 71, 13, 10, 26, 10), bytes.take(8).map { it.toInt() and 255 })
            }
        }
        assertTrue(marks.values.any { it.darkBackground == androidx.compose.ui.graphics.Color.Transparent })
        assertTrue(marks.values.any { it.darkBackground == androidx.compose.ui.graphics.Color(0xFFB8C2D0) })
        assertEquals(1, marks.values.count { it.circular })
        fun badge(sha: String) = marks.getValue(sha).badge(true)
        assertEquals(AirlineBadgeStyle(108f, 48f, 5f, androidx.compose.ui.graphics.Color(0xFFF7E8F0)),
            badge("c82fc285e5f0853f5090ca6679d873b9a3e1710a"))
        assertEquals(AirlineBadgeStyle(112f, 48f, 5f, androidx.compose.ui.graphics.Color(0xFF9BAAC0)),
            badge("6b8802236273dbc36ab2cf9169137fd8e62043b1"))
        assertEquals(AirlineBadgeStyle(128f, 40f, 5f, androidx.compose.ui.graphics.Color(0xFFE0E7F0)),
            badge("21ec06a60c9c02e7aa1d987cf5813d067446ee5a"))
        assertEquals(AirlineBadgeStyle(100f, 40f, 5f, androidx.compose.ui.graphics.Color.White),
            badge("244cfe08f893ab373d623fc1ce1bb96fb0210da5"))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFDCE3ED), badge("220df903291006f6913b9915f50e75aec55880a8").background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF1F3F7), badge("201f69278f64daabd88517b8cca230e83844af61").background)
        val lhDate = assertNotNull(airlineDepartureDate("2020-05-01"))
        val lufthansa = assertNotNull(combined.resolve("LH", "LH1363", lhDate))
        assertNotNull(airlineRasterFor(lufthansa, lhDate))
    }
}

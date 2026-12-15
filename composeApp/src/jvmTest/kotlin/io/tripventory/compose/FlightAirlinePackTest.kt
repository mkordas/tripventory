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
        val names = parseAirlineNameExceptions(readBundledResourceBytes(AIRLINE_NAME_PACK).decodeToString(), combined.carriers)
        assertTrue(names.legacy.size >= 215)
        val market = names.market
        assertTrue(market.size >= 72)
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
        assertTrue(marks.values.none { it.darkBackground == androidx.compose.ui.graphics.Color(0xFFB8C2D0) })
        assertEquals(1, marks.values.count { it.circular })
        fun badge(sha: String) = marks.getValue(sha).badge(true)
        assertEquals(AirlineBadgeStyle(112f, 56f, 4f, androidx.compose.ui.graphics.Color(0xFFFFF8FC)),
            badge("c82fc285e5f0853f5090ca6679d873b9a3e1710a"))
        assertEquals(AirlineBadgeStyle(128f, 48f, 4f, androidx.compose.ui.graphics.Color(0xFFF1F3F7)),
            badge("6b8802236273dbc36ab2cf9169137fd8e62043b1"))
        assertEquals(AirlineBadgeStyle(128f, 40f, 5f, androidx.compose.ui.graphics.Color(0xFFE0E7F0)),
            badge("21ec06a60c9c02e7aa1d987cf5813d067446ee5a"))
        assertEquals(AirlineBadgeStyle(100f, 40f, 5f, androidx.compose.ui.graphics.Color.White),
            badge("244cfe08f893ab373d623fc1ce1bb96fb0210da5"))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFDCE3ED), badge("220df903291006f6913b9915f50e75aec55880a8").background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF1F3F7), badge("201f69278f64daabd88517b8cca230e83844af61").background)
        val brightNeutral = androidx.compose.ui.graphics.Color(0xFFF1F3F7)
        listOf("087b8b898e3875b841d7b3ab79426dc8b8187b15", "bfd80712a7dff1d5bd8c806c7668fff93c2fff4d",
            "b120b5eb1f69a30c31b1b552a087259a0f836134").forEach { sha ->
            assertEquals(brightNeutral, badge(sha).background)
        }
        assertEquals(AirlineBadgeStyle(128f, 40f, 5f, brightNeutral), badge("8c9d852737c8b8559cc10e38fa8c88d2b454e742"))
        assertEquals(AirlineBadgeStyle(144f, 40f, 5f, brightNeutral), badge("61141a19b20bdc8ddde2f30abf14a59e3848a186"))
        assertEquals(AirlineBadgeStyle(56f, 48f, 5f, brightNeutral), badge("a6360975ede82f8b392a49598059295e68d4e023"))
        assertEquals(AirlineBadgeStyle(112f, 48f, 4f, brightNeutral), badge("9b2b24bc3ac3423aef889ed68d776b27df0024af"))
        assertEquals(AirlineBadgeStyle(128f, 48f, 4f, brightNeutral), badge("daa2f4556139f58df7f3baa502bdd8f2776fc66d"))
        assertEquals(AirlineBadgeStyle(128f, 48f, 4f, brightNeutral), badge("030f901e671c8e0c35c00a6761e3f8447a02b6a7"))
        listOf("a08a0830b229a90a3bee55977091b0965fce494f", "8ef48ac9e71b1700ed5edbcab6c19d0ac3cf9c96").forEach { sha ->
            assertEquals(AirlineBadgeStyle(80f, 56f, 4f, brightNeutral), badge(sha))
        }
        listOf("8d16205a8020bba00a934b17e73f65917784ee54", "6d53b7806208b3ae43f65cb1d08792dcfe4d474a").forEach { sha ->
            assertEquals(AirlineBadgeStyle(144f, 40f, 4f, brightNeutral), badge(sha))
        }
        listOf("15c01c91c72eb480be5555bbf7738adf1421120e", "465c6c27b22ade533c31293ce11d7e76d088b9e7").forEach { sha ->
            assertEquals(androidx.compose.ui.graphics.Color.White, badge(sha).background)
        }
        val lhDate = assertNotNull(airlineDepartureDate("2020-05-01"))
        val lufthansa = assertNotNull(combined.resolve("LH", "LH1363", lhDate))
        assertNotNull(airlineRasterFor(lufthansa, lhDate))
    }
}

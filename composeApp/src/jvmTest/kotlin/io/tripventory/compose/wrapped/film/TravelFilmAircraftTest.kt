package io.tripventory.compose.wrapped.film

import io.tripventory.compose.motion.host.TravelFilmFrameSource
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TravelFilmAircraftTest {
    private val film = TravelFilmFixture.withAircraft(TravelFilmFixture.year)
    private val script = TravelFilmScript(film)

    private fun source(film: io.tripventory.shared.domain.wrapped.TravelFilmData = this.film) =
        TravelFilmFrameSource(TravelFilmFile(locale = "en", film = film, output = TravelFilmOutput(motionBlur = false)), 180, 320)

    @Test
    fun genericPicturesRemainAvailableForModelAndLegacyFlightsAsWellAsFerries() {
        val typed = film.legs.first { it.aircraft != null }
        val fallback = typed.copy(aircraft = null, aircraftType = typed.aircraft!!.type)
        val ferries = film.legs.filter { it.kind == io.tripventory.shared.domain.wrapped.TravelFilmKind.FERRY }
        val mixed = TravelFilmScript(film.copy(legs = listOf(typed, fallback) + ferries))
        assertTrue(mixed.vehicles.any { it.second == typed.aircraft!!.type })
        assertTrue(ferries.isNotEmpty())
        assertTrue(mixed.vehicles.any { it.first in setOf(io.tripventory.compose.globe.GlobeTravellerKind.BOAT,
            io.tripventory.compose.globe.GlobeTravellerKind.CATAMARAN, io.tripventory.compose.globe.GlobeTravellerKind.SHIP) })
    }

    @Test
    fun severalAircraftGiveTheSameFramesInEveryOrderAndFromEveryRenderer() {
        fun frame(source: TravelFilmFrameSource, n: Int) = ByteArray(180 * 320 * 4).also { source.frame(n, it) }
        source().use { one ->
            source().use { two ->
                val picked = (0 until one.frameCount step one.frameCount / 14).toList()
                val first = picked.map { frame(one, it) }
                val again = picked.reversed().map { frame(two, it) }.reversed()
                for (i in picked.indices) assertContentEquals(first[i], again[i], "Frame ${picked[i]}")
                source(TravelFilmFixture.year).use { plain -> assertTrue(picked.indices.any { !frame(plain, picked[it]).contentEquals(first[it]) }, "The aircraft are missing") }
            }
        }
    }

    @Test
    fun aTurnBanksGentlyAndTheNoseNeverJumps() {
        val step = 1_000_000L / 60
        var before = script.layerAt(0, false).traveller
        var most = 0f
        val seen = LinkedHashSet<String>()
        var at = 0L
        val end = script.timeline.beats.last().endMicros + 400_000
        while (at < end) {
            val now = script.layerAt(at, false).traveller
            if (now?.aircraft != null) {
                seen += now.aircraft!!
                assertTrue(abs(now.bank) <= 25f, "Bank ${now.bank}")
                most = maxOf(most, abs(now.bank))
                val last = before
                // Compared only while one and the same aircraft stays in view.
                if (last?.aircraft == now.aircraft && last!!.alpha > 0.5f && now.alpha > 0.5f && (last.position - now.position).length < 0.05) {
                    assertTrue((last.direction.normalized() dot now.direction.normalized()) > 0.9, "The nose jumps at $at")
                    assertTrue(abs(last.bank - now.bank) < 4f, "The wings jump at $at from ${last.bank} to ${now.bank}")
                }
            } else if (now != null) assertEquals(0f, now.bank)
            before = now
            at += step
        }
        assertEquals(7, seen.size, "Every aircraft of the year appears")
        assertFalse(most.isNaN())
    }
}

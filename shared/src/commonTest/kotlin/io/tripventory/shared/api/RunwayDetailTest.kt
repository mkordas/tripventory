package io.tripventory.shared.api

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RunwayDetailTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private fun profile(runways: String? = null): String {
        val tail = if (runways == null) "" else ""","runways":$runways"""
        return """{"airport":{"geoEntityId":"a1","name":"Test Airport","lifecycleStatus":"ACTIVE"}$tail}"""
    }

    private val goodRow = """{"runwayId":"r1","sourceEdition":"2026-12","lengthMeters":2550.0,"widthMeters":45.0,"surface":"ASP","lighted":true,"closed":false,
        "le":{"designator":"07","latitude":50.07,"longitude":19.78,"trueHeadingDegrees":70.5},
        "he":{"designator":"25","latitude":50.08,"longitude":19.82,"trueHeadingDegrees":250.5}}"""

    @Test
    fun `old response without runways stays usable`() {
        val dto = json.decodeFromString<AirportProfileDto>(profile())
        assertNull(dto.runways)
        assertEquals("Test Airport", dto.airport.name)
    }

    @Test
    fun `valid pair keeps both ends and the edition`() {
        val runways = json.decodeFromString<AirportProfileDto>(profile("[$goodRow]")).runways
        val row = runways!!.single()
        assertEquals("2026-12", row.sourceEdition)
        assertEquals("07", row.le.designator)
        assertEquals("25", row.he.designator)
        assertEquals(19.82, row.he.longitude)
    }

    @Test
    fun `corrupt pair is dropped and the profile survives`() {
        val missingEnd = """{"runwayId":"r2","sourceEdition":"2026-12","le":{"designator":"09"}}"""
        val badEnd = """{"runwayId":"r3","sourceEdition":"2026-12","le":{"designator":"09"},"he":"oops"}"""
        val notObject = "42"
        val wrongType = """{"runwayId":"r4","sourceEdition":"2026-12","lengthMeters":"long","le":{},"he":{}}"""
        val dto = json.decodeFromString<AirportProfileDto>(profile("[$missingEnd,$badEnd,$notObject,$wrongType,$goodRow]"))
        assertEquals(listOf("r1"), dto.runways!!.map { it.runwayId })
        assertEquals("Test Airport", dto.airport.name)
    }

    @Test
    fun `non array runways decodes as absent`() {
        assertNull(json.decodeFromString<AirportProfileDto>(profile("\"corrupt\"")).runways)
        assertNull(json.decodeFromString<AirportProfileDto>(profile("null")).runways)
    }

    @Test
    fun `unsupported kind is dropped`() {
        fun row(kind: String) = """{"runwayId":"k$kind","sourceEdition":"e","kind":"$kind","le":{},"he":{}}"""
        val dto = json.decodeFromString<AirportProfileDto>(profile("[${row("WATER")},${row("HELIPAD")},${row("LAND_RUNWAY")}]"))
        assertEquals(listOf("kLAND_RUNWAY"), dto.runways!!.map { it.runwayId })
    }

    @Test
    fun `half coordinates and out of range values are never fabricated`() {
        val row = """{"runwayId":"r5","sourceEdition":"e","lengthMeters":-5.0,
            "le":{"designator":"01","latitude":50.0,"trueHeadingDegrees":400.0},
            "he":{"designator":"19","latitude":95.0,"longitude":10.0,"trueHeadingDegrees":180.0}}"""
        val r = json.decodeFromString<AirportProfileDto>(profile("[$row]")).runways!!.single()
        assertNull(r.lengthMeters)
        assertNull(r.le.latitude)
        assertNull(r.le.longitude)
        assertNull(r.le.trueHeadingDegrees)
        assertNull(r.he.latitude)
        assertEquals(180.0, r.he.trueHeadingDegrees)
    }

    @Test
    fun `offline reread retains the last valid edition`() {
        val previous = json.decodeFromString<AirportProfileDto>(profile("[$goodRow]")).runways
        val corrupt = json.decodeFromString<AirportProfileDto>(profile("[42]")).runways
        assertEquals(previous, AirportRunwayDetail.retain(previous, corrupt))
        assertEquals(previous, AirportRunwayDetail.retain(previous, null))
        val newer = goodRow.replace("2026-12", "2027-01")
        val incoming = json.decodeFromString<AirportProfileDto>(profile("[$newer]")).runways
        assertEquals(incoming, AirportRunwayDetail.retain(previous, incoming))
    }

    @Test
    fun `round trip through encoding keeps rows`() {
        val dto = json.decodeFromString<AirportProfileDto>(profile("[$goodRow]"))
        val again = json.decodeFromString<AirportProfileDto>(json.encodeToString(dto))
        assertNotNull(again.runways)
        assertEquals(dto.runways, again.runways)
    }
}

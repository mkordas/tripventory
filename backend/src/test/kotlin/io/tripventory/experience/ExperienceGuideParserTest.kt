package io.tripventory.experience

import io.tripventory.experience.application.ExperienceGuideParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Pure grammar tests for Experience Intelligence shards (TV-1035): synthetic fixtures, no resources, no database. */
class ExperienceGuideParserTest {
    private val today = LocalDate.of(2026, 12, 20)
    private val header = ExperienceGuideParser.HEADER

    /** 15 columns: id, 12 data fields, source, verified_on. */
    private fun row(
        id: String = "fixture-place",
        bestMonths: String = "",
        avoidMonths: String = "",
        timeOfDay: String = "",
        duration: String = "",
        signature: String = "",
        conditions: String = "",
        weather: String = "",
        crowd: String = "",
        reservation: String = "",
        access: String = "",
        detour: String = "",
        photoTip: String = "",
        source: String = "https://example.test/source",
        verifiedOn: String = "2026-06-01",
    ) = listOf(
        id, bestMonths, avoidMonths, timeOfDay, duration, signature, conditions, weather, crowd,
        reservation, access, detour, photoTip, source, verifiedOn,
    ).joinToString("\t")

    private fun parse(vararg rows: String, shard: String = "anchors") =
        ExperienceGuideParser.parse(mapOf(shard to (listOf(header) + rows).joinToString("\n")), today)

    @Test
    fun `a valid row keeps every field and wrap months are accepted`() {
        val record = parse(
            row(
                bestMonths = "11-2,6", avoidMonths = "7-8", timeOfDay = "GOLDEN_HOUR", duration = "60-120",
                signature = "fixture.signature", conditions = "CLEAR_SKY|SUN_ANGLE", weather = "HIGH",
                crowd = "MEDIUM", reservation = "RECOMMENDED", access = "STEEP|STEPS", detour = "WORTH_A_DETOUR",
                photoTip = "fixture.tip",
            ),
        ).getValue("fixture-place")
        assertEquals("11-2,6", record.bestMonths)
        assertEquals(listOf("CLEAR_SKY", "SUN_ANGLE"), record.signatureConditions)
        assertEquals(listOf("STEEP", "STEPS"), record.access)
        assertEquals("fixture.signature", record.signatureExperienceKey)
        assertEquals(LocalDate.of(2026, 6, 1), record.verifiedOn)
        assertEquals(listOf("https://example.test/source"), record.sourceUrls)
    }

    @Test
    fun `a row with no data field is skipped so the place stays unknown`() {
        assertEquals(emptyMap<String, Any>(), parse(row()).mapValues { it.value })
    }

    @Test
    fun `an empty cell is unknown and never defaulted`() {
        val record = parse(row(weather = "LOW")).getValue("fixture-place")
        assertNull(record.bestMonths)
        assertNull(record.access)
        assertNull(record.signatureExperienceKey)
    }

    @Test
    fun `a header that differs from the contract fails`() {
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceGuideParser.parse(mapOf("anchors" to "wrong\theader\n" + row(weather = "LOW")), today)
        }
    }

    @Test
    fun `overlapping month ranges fail`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(bestMonths = "4-6,6")) }
    }

    @Test
    fun `a month outside 1-12 fails`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(avoidMonths = "13")) }
    }

    @Test
    fun `a duration beyond 1440 minutes or with start after end fails`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(duration = "30-1441")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(duration = "90-30")) }
    }

    @Test
    fun `an unknown enum value fails`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(weather = "EXTREME")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(reservation = "NONE|REQUIRED")) }
    }

    @Test
    fun `an enum set that is not sorted or repeats fails`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(access = "STEPS|BOAT")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(access = "BOAT|BOAT")) }
    }

    @Test
    fun `a source that is not an https URL fails`() {
        assertThrows(IllegalArgumentException::class.java) {
            parse(row(bestMonths = "5", source = "http://example.test/plain"))
        }
    }

    @Test
    fun `data without a source or verified date fails`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(bestMonths = "5", source = "")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(bestMonths = "5", verifiedOn = "")) }
    }

    @Test
    fun `a verified date in the future fails`() {
        assertThrows(IllegalArgumentException::class.java) {
            parse(row(bestMonths = "5", verifiedOn = "2027-01-01"))
        }
    }

    @Test
    fun `the same place in two shards names both shards`() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            ExperienceGuideParser.parse(
                mapOf(
                    "anchors" to listOf(header, row(bestMonths = "5")).joinToString("\n"),
                    "top-001-060" to listOf(header, row(bestMonths = "6")).joinToString("\n"),
                ),
                today,
            )
        }
        assertTrue(error.message!!.contains("anchors.tsv") && error.message!!.contains("top-001-060.tsv"))
    }

    @Test
    fun `a shard over 512 KB fails`() {
        val big = listOf(header) + (1..9000).map { "place-$it\t5\t\t\t\t\t\t\t\t\t\t\t\thttps://example.test/$it\t2026-06-01" }
        assertThrows(IllegalArgumentException::class.java) {
            ExperienceGuideParser.parse(mapOf("big" to big.joinToString("\n")), today)
        }
    }

    @Test
    fun `contradictory seasons and conditions fail`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(bestMonths = "11-2", avoidMonths = "2-4")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(conditions = "CLEAR_SKY|NONE")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(conditions = "HIGH_WATER|LOW_WATER")) }
    }

    @Test
    fun `every source needs a valid https host`() {
        listOf("https://?", "https:///path", "https://u@host.org", "https://example.test:99999").forEach { url ->
            assertThrows(IllegalArgumentException::class.java) {
                parse(row(weather = "LOW", source = "https://example.test/ok|$url"))
            }
        }
    }

    @Test
    fun `bad keys dates identifiers and truncated rows fail`() {
        assertThrows(IllegalArgumentException::class.java) { parse(row(signature = "bad key")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(weather = "LOW", verifiedOn = "2026-02-30")) }
        assertThrows(IllegalArgumentException::class.java) { parse(row(id = "bad id", weather = "LOW")) }
        assertThrows(IllegalArgumentException::class.java) { parse("place") }
    }
}

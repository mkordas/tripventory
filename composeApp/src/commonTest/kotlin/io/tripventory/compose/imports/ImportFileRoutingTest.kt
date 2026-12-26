package io.tripventory.compose.imports

import io.tripventory.compose.exceedsTextLimit
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.CsvImportTimePrecision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImportFileRoutingTest {

    private fun row(state: String, dateOnly: Boolean = false, n: Int = 1) = CsvImportRowDto(
        rowNumber = n,
        originalRow = "row $n",
        state = state,
        timePrecision = if (dateOnly) CsvImportTimePrecision.DATE_ONLY else CsvImportTimePrecision.EXACT_INSTANT
    )

    @Test
    fun routesCalendarContentToIcsRegardlessOfLeadingNoise() {
        assertEquals(ImportSourceKind.ICS, routeImportText("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nEND:VEVENT\r\nEND:VCALENDAR"))
        assertEquals(ImportSourceKind.ICS, routeImportText("﻿  begin:vcalendar\nVERSION:2.0"))
        assertEquals(ImportSourceKind.ICS, routeImportText("PRODID:x\nBEGIN:VCALENDAR\n"))
    }

    @Test
    fun routesEverythingElseToCsv() {
        assertEquals(ImportSourceKind.CSV, routeImportText("date,flight\n2026-01-01,LO123\n"))
        assertEquals(ImportSourceKind.CSV, routeImportText("﻿date,flight\r\n"))
        assertEquals(ImportSourceKind.CSV, routeImportText(""))
    }

    @Test
    fun encodedFileLimitMatchesUtf16BeforeDecoding() {
        for (text in listOf("ASCII", "Łódź", "飛行機", "🛫", "\uFEFFa\r\n")) {
            val bytes = text.encodeToByteArray()
            assertFalse(bytes.exceedsTextLimit(text.length))
            assertTrue(bytes.exceedsTextLimit(text.length - 1))
        }
        assertTrue(ByteArray(MAX_IMPORT_TEXT_CHARS + 1) { 65 }.exceedsTextLimit(MAX_IMPORT_TEXT_CHARS))
    }

    @Test
    fun acceptsTextAtTheLimitAndRejectsAboveIt() {
        assertFalse(isOversizedImport("a".repeat(MAX_IMPORT_TEXT_CHARS)))
        assertTrue(isOversizedImport("a".repeat(MAX_IMPORT_TEXT_CHARS + 1)))
    }

    @Test
    fun committedDateOnlyRowsAreCompletedFacts() {
        val outcome = importOutcomeOf(listOf(row("COMMITTED", dateOnly = true, n = 1), row("READY", dateOnly = true, n = 2)))
        assertEquals(1, outcome.completedDateOnly)
        assertEquals(1, outcome.readyToCommit)
        assertEquals(0, outcome.awaitingConfirmation)
    }

    @Test
    fun restoredTimedFlightsUseCurrentStatus() {
        val outcome = importOutcomeOf(listOf(
            row("COMMITTED").copy(flightStatus = "COMPLETED"),
            row("COMMITTED", n = 2).copy(flightStatus = "UNCONFIRMED"),
            row("COMMITTED", n = 3).copy(flightStatus = "CANCELLED"),
        ))
        assertEquals(1, outcome.completedTimed)
        assertEquals(1, outcome.awaitingConfirmation)
        assertEquals(1, outcome.unresolved)
    }

    @Test
    fun timedRowsAwaitConfirmationAndNeverCountAsCompleted() {
        val outcome = importOutcomeOf(listOf(row("READY", n = 1), row("COMMITTED", n = 2)))
        assertEquals(0, outcome.completedDateOnly)
        assertEquals(2, outcome.awaitingConfirmation)
    }

    @Test
    fun everyRowLandsInExactlyOneBucket() {
        val rows = listOf(
            row("COMMITTED", dateOnly = true, n = 1),
            row("READY", dateOnly = true, n = 2),
            row("READY", n = 3),
            row("REQUIRES_REVIEW", n = 4),
            row("INVALID", n = 5),
            row("DUPLICATE", n = 6),
            row("SKIPPED", n = 7),
            row("SOMETHING_NEW", n = 8)
        )
        val o = importOutcomeOf(rows)
        val sum = o.completedDateOnly + o.readyToCommit + o.awaitingConfirmation + o.needsReview +
            o.unresolved + o.duplicates + o.excluded
        assertEquals(rows.size, o.total)
        assertEquals(rows.size, sum)
        assertEquals(1, o.needsReview)
        assertEquals(2, o.unresolved)
        assertEquals(1, o.duplicates)
        assertEquals(1, o.excluded)
    }

    @Test
    fun timedOnlyBatchHasZeroCompletedAndHonestPendingCount() {
        val o = importOutcomeOf(listOf(row("READY", n = 1), row("READY", n = 2)))
        assertEquals(0, o.completedDateOnly)
        assertEquals(2, o.awaitingConfirmation)
    }

    @Test
    fun largeMixedBatchesKeepEveryRowInOneBucket() {
        val states = listOf("COMMITTED", "READY", "REQUIRES_REVIEW", "INVALID", "DUPLICATE", "SKIPPED")
        for (size in listOf(100, 5_000)) {
            val rows = (1..size).map { n ->
                row(states[n % states.size], dateOnly = n % 3 == 0, n = n)
            }
            val o = importOutcomeOf(rows)
            val sum = o.completedDateOnly + o.readyToCommit + o.awaitingConfirmation + o.needsReview +
                o.unresolved + o.duplicates + o.excluded
            assertEquals(size, o.total)
            assertEquals(size, sum)
        }
    }

    @Test
    fun duplicateOnlyBatchHasNothingToCommit() {
        val o = importOutcomeOf((1..4).map { row("DUPLICATE", dateOnly = it % 2 == 0, n = it) })
        assertEquals(4, o.duplicates)
        assertEquals(0, o.completedDateOnly + o.readyToCommit + o.awaitingConfirmation)
    }

    @Test
    fun partialBatchCountsEachBucketSeparately() {
        val o = importOutcomeOf(
            listOf(
                row("COMMITTED", dateOnly = true, n = 1),
                row("REQUIRES_REVIEW", n = 2),
                row("SKIPPED", n = 3),
                row("READY", n = 4)
            )
        )
        assertEquals(4, o.total)
        assertEquals(1, o.completedDateOnly)
        assertEquals(1, o.needsReview)
        assertEquals(1, o.excluded)
        assertEquals(1, o.awaitingConfirmation)
    }

    @Test
    fun emptyBatchIsAllZero() {
        val o = importOutcomeOf(emptyList())
        assertEquals(0, o.total)
        assertEquals(0, o.completedDateOnly + o.readyToCommit + o.awaitingConfirmation + o.needsReview + o.unresolved + o.duplicates + o.excluded)
    }

    @Test
    fun byteThresholdNeverRefusesAFileThatFitsTheCharacterLimit() {
        // Any string whose UTF-8 size exceeds the pre-decode threshold must also exceed the character limit.
        val samples = listOf(
            "a".repeat(MAX_IMPORT_TEXT_CHARS),
            "\u4e2d".repeat(MAX_IMPORT_TEXT_CHARS),
            "\uD83D\uDE00".repeat(MAX_IMPORT_TEXT_CHARS / 2),
            "\uFEFF" + "x".repeat(MAX_IMPORT_TEXT_CHARS - 1)
        )
        for (text in samples) {
            val bytes = text.encodeToByteArray().size.toLong()
            if (bytes > MAX_IMPORT_BYTES_BEFORE_DECODE) {
                assertTrue(text.length > MAX_IMPORT_TEXT_CHARS, "bytes=$bytes chars=${text.length}")
            }
        }
        assertFalse(MAX_IMPORT_BYTES_BEFORE_DECODE <= MAX_IMPORT_TEXT_CHARS.toLong())
    }
}

package io.tripventory.compose.imports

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
}

package io.tripventory.compose.imports

import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.CsvImportTimePrecision

/** Largest import text accepted from a picked file; mirrors the server's limit (`TV-329`). */
const val MAX_IMPORT_TEXT_CHARS = 5_000_000

/** Which preview endpoint a picked file belongs to. */
enum class ImportSourceKind { ICS, CSV }

/**
 * Byte count above which a file is certainly over [MAX_IMPORT_TEXT_CHARS] once decoded, so it can be refused
 * without reading it. UTF-8 uses at most 3 bytes per UTF-16 code unit (what `String.length` counts), so
 * `bytes > 3 * MAX` implies `chars > MAX`.
 */
const val MAX_IMPORT_BYTES_BEFORE_DECODE = 3L * MAX_IMPORT_TEXT_CHARS

/** True when [text] is longer than the server accepts and must be rejected before it is sent. */
fun isOversizedImport(text: String): Boolean = text.length > MAX_IMPORT_TEXT_CHARS

/**
 * Routes picked file contents by what they contain, not by file name: a `BEGIN:VCALENDAR` block
 * (case-insensitive, after an optional UTF-8 BOM and leading whitespace) is an ICS calendar; everything else is CSV.
 */
fun routeImportText(text: String): ImportSourceKind {
    val head = text.removePrefix("﻿").trimStart()
    return if (head.startsWith("BEGIN:VCALENDAR", ignoreCase = true) ||
        head.contains("\nBEGIN:VCALENDAR", ignoreCase = true)
    ) {
        ImportSourceKind.ICS
    } else {
        ImportSourceKind.CSV
    }
}

/**
 * Honest breakdown of one import batch. Each row lands in exactly one bucket, so the counts add up to [total].
 *
 * - [completedDateOnly]: committed `DATE_ONLY` rows, shown as completed facts.
 * - [awaitingConfirmation]: timed rows (`EXACT_INSTANT`) that are not yet confirmed; they never count as completed.
 * - [needsReview], [unresolved], [duplicates], [excluded]: rows that need a decision or were left out.
 */
data class ImportOutcome(
    val total: Int,
    val completedDateOnly: Int,
    val readyToCommit: Int,
    val awaitingConfirmation: Int,
    val needsReview: Int,
    val unresolved: Int,
    val duplicates: Int,
    val excluded: Int,
    val completedTimed: Int = 0
)

/** Buckets [rows] into an [ImportOutcome]; unknown row states are counted as [ImportOutcome.unresolved]. */
fun importOutcomeOf(rows: List<CsvImportRowDto>): ImportOutcome {
    var completed = 0
    var completedTimed = 0
    var readyDateOnly = 0
    var awaiting = 0
    var review = 0
    var unresolved = 0
    var duplicates = 0
    var excluded = 0
    for (row in rows) {
        val dateOnly = row.timePrecision != CsvImportTimePrecision.EXACT_INSTANT
        when (row.state) {
            "COMMITTED" -> when {
                dateOnly -> completed++
                row.flightStatus == "COMPLETED" -> completedTimed++
                row.flightStatus == null || row.flightStatus == "UNCONFIRMED" -> awaiting++
                else -> unresolved++
            }
            "READY" -> if (dateOnly) readyDateOnly++ else awaiting++
            "REQUIRES_REVIEW" -> review++
            "DUPLICATE" -> duplicates++
            "SKIPPED" -> excluded++
            else -> unresolved++
        }
    }
    return ImportOutcome(
        total = rows.size,
        completedDateOnly = completed,
        readyToCommit = readyDateOnly,
        awaitingConfirmation = awaiting,
        needsReview = review,
        unresolved = unresolved,
        duplicates = duplicates,
        excluded = excluded,
        completedTimed = completedTimed
    )
}

/** A picked file's text waiting for the card that owns its source kind to load and preview it. */
data class PendingImportText(val kind: ImportSourceKind, val text: String)

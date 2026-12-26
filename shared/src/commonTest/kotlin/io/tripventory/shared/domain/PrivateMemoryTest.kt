package io.tripventory.shared.domain

import io.tripventory.shared.api.ArchiveAccountSummaryDto
import io.tripventory.shared.api.PersonalArchiveDto
import io.tripventory.shared.api.PrivateMemoriesDto
import io.tripventory.shared.api.PrivateMemoryContentDto
import io.tripventory.shared.api.PrivateMemoryDto
import io.tripventory.shared.api.SavePrivateMemoryDto
import io.tripventory.shared.offline.PrivateMemorySession
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrivateMemoryTest {
    private val note = PrivateMemoryContentDto("SYNTH-hidden", "SYNTH-list")
    private val entry = PrivateMemoryDto("11111111-2222-4333-8444-555555555555", 1, false, note)
    private val sealedEntry = entry.copy(
        locked = true, content = null, unlockOn = "2030-01-01", unlockZone = "Europe/Warsaw",
        unlockAt = "2029-12-31T23:00:00Z"
    )

    @Test
    fun precisionPreservesOnlyKnownParts() {
        fun valid(precision: String, start: String? = null, end: String? = null) =
            PrivateMemoryPolicy.validContent(note.copy(precision = precision, startsOn = start, endsOn = end))

        assertTrue(valid("UNKNOWN"))
        assertTrue(valid("YEAR", "2024"))
        assertTrue(valid("MONTH", "2024-02"))
        assertTrue(valid("EXACT_DAY", "2024-02-29"))
        assertTrue(valid("DATE_RANGE", "2024-02-29", "2024-03-01"))
        assertFalse(valid("UNKNOWN", "2024"))
        assertFalse(valid("YEAR", "0000"))
        assertFalse(valid("MONTH", "2024-13"))
        assertFalse(valid("MONTH", "2024-02-01"))
        assertFalse(valid("EXACT_DAY", "2025-02-29"))
        assertFalse(valid("DATE_RANGE", "2024-03-01", "2024-02-29"))
        assertFalse(valid("DATE_RANGE", "2024-03-01"))
        assertFalse(valid("approximate"))
        listOf("", "   ", "x".repeat(16_385), "abc\u0000").forEach {
            assertFalse(PrivateMemoryPolicy.validContent(note.copy(text = it)))
        }
        assertFalse(PrivateMemoryPolicy.validContent(note.copy(listName = " ")))
    }

    @Test
    fun archiveRejectsEarlyDisclosureAndMalformedEntriesWithoutEchoingText() {
        val archive = PersonalArchiveDto(
            exportedAt = "2029-12-31T22:59:59Z", account = ArchiveAccountSummaryDto("A"),
            privateMemories = listOf(sealedEntry)
        )
        assertTrue(PersonalArchiveValidator.validate(archive).valid)
        for (invalid in listOf(
            listOf(sealedEntry, sealedEntry), listOf(sealedEntry.copy(content = note)),
            listOf(sealedEntry.copy(content = note, locked = false)), listOf(entry.copy(version = 0))
        )) {
            val result = PersonalArchiveValidator.validate(archive.copy(privateMemories = invalid))
            assertFalse(result.valid)
            assertFalse(result.errors.toString().contains("SYNTH"))
        }
        val raw = PersonalArchiveValidator.encodeJson(archive.copy(privateMemories = listOf(entry)))
        val malformed = """{"private\u004demories":[{"id":"SYNTH-hidden","version":!}]}"""
        for (invalid in listOf(raw.dropLast(4), malformed)) {
            val error = PersonalArchiveValidator.validateJson(invalid).errors.single()
            assertEquals("INVALID_JSON", error.code)
            assertEquals("Could not parse archive JSON.", error.message)
        }
        assertFalse(listOf(note, entry, SavePrivateMemoryDto(0, note), PrivateMemoriesDto("A", listOf(entry)))
            .toString().contains("SYNTH"))
    }

    @Test
    fun offlineSnapshotIsSessionBoundAndLateResponsesCannotRepopulateIt() = runTest {
        val session = PrivateMemorySession()
        val a = PrivateMemoriesDto("A", listOf(entry))
        val b = PrivateMemoriesDto("B", listOf(sealedEntry))
        assertTrue(session.refresh("A") { a })
        assertEquals(a.entries, session.offline("A"))
        assertTrue(session.offline("B").isEmpty())
        assertFalse(session.refresh("A") {
            assertTrue(session.refresh("B") { b })
            a
        })
        assertTrue(session.offline("A").isEmpty())
        assertEquals(b.entries, session.offline("B"))
        assertFalse(session.refresh("B") { a })
        assertTrue(session.offline("B").isEmpty())
        assertFalse(session.refresh("A") { session.clear(); a })
        assertTrue(session.offline("A").isEmpty())
        assertFalse(session.refresh("B") { b.copy(entries = listOf(sealedEntry.copy(content = note))) })
    }

    @Test
    fun cancelledRefreshCannotPublishACompletedResponse() = runTest {
        val session = PrivateMemorySession()
        val initial = PrivateMemoriesDto("A", listOf(sealedEntry))
        assertTrue(session.refresh("A") { initial })
        launch {
            session.refresh("A") {
                // A transport may finish synchronously after cancellation.
                currentCoroutineContext().cancel()
                PrivateMemoriesDto("A", listOf(entry))
            }
        }.join()
        assertEquals(initial.entries, session.offline("A"))
        assertTrue(session.refresh("A") { PrivateMemoriesDto("A", listOf(entry)) })
        assertEquals(listOf(entry), session.offline("A"))
    }

}

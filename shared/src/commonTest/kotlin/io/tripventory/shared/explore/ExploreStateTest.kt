@file:OptIn(io.kotest.common.ExperimentalKotest::class)

package io.tripventory.shared.explore

import io.kotest.core.spec.style.FunSpec
import io.kotest.property.PropTestConfig
import io.kotest.property.checkAll
import kotlinx.datetime.LocalDate
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreStateTest : FunSpec({

    test("beenIds lists visited places without removed visits and wishes") {
        val visit = PlaceEvidence(
            evidenceId = "e", placeId = "nile", precision = EvidencePrecision.EXACT_DAY,
            startDate = LocalDate(2024, 5, 1), endDate = LocalDate(2024, 5, 1),
        )
        val state = ExploreState(
            footprintBeenIds = setOf("thames", "vistula"),
            evidencesByPlace = mapOf("nile" to listOf(visit), "vistula" to listOf(visit.copy(evidenceId = "f", placeId = "vistula", active = false))),
            wantEpisodesByPlace = mapOf("amazon" to listOf(WantEpisode("w", "amazon", wantedOn = LocalDate(2026, 6, 10)))),
        )
        assertEquals(setOf("thames", "nile"), state.beenIds)
    }

    test("historical import after Want does NOT fulfil the Want and projects GO_AGAIN") {
        // User tapped Want on 2026-06-10, then later imported a historical visit from 2024-05-01.
        val state = ExploreState(
            footprintBeenIds = setOf("p1"),
            evidencesByPlace = mapOf(
                "p1" to listOf(
                    PlaceEvidence(
                        evidenceId = "ev-hist",
                        placeId = "p1",
                        precision = EvidencePrecision.EXACT_DAY,
                        startDate = LocalDate(2024, 5, 1),
                        endDate = LocalDate(2024, 5, 1),
                    )
                )
            ),
            wantEpisodesByPlace = mapOf(
                "p1" to listOf(WantEpisode("w1", "p1", wantedOn = LocalDate(2026, 6, 10)))
            ),
        )

        val proj = state.project("p1")
        assertEquals(InkState.GO_AGAIN, proj.inkState)
        assertTrue(proj.isBeen)
        assertTrue(proj.hasOpenWant)
        val open = assertIs<FulfilmentStatus.Open>(proj.fulfilment)
        assertFalse(open.hasIndeterminateEvidence)
    }

    test("same-day DATE_ONLY, boundary-crossing month/year, and unknown dates leave Want open as indeterminate") {
        val wantDate = LocalDate(2026, 6, 10)
        val cases = listOf(
            "same-day" to PlaceEvidence("e1", "p", EvidencePrecision.EXACT_DAY, wantDate, wantDate),
            "crossing-month" to PlaceEvidence("e2", "p", EvidencePrecision.MONTH, LocalDate(2026, 6, 1), LocalDate(2026, 6, 30)),
            "crossing-year" to PlaceEvidence("e3", "p", EvidencePrecision.YEAR, LocalDate(2026, 1, 1), LocalDate(2026, 12, 31)),
            "crossing-range" to PlaceEvidence("e4", "p", EvidencePrecision.DATE_RANGE, LocalDate(2026, 6, 5), LocalDate(2026, 6, 15)),
            "unknown" to PlaceEvidence("e5", "p", EvidencePrecision.UNKNOWN),
        )

        for ((label, ev) in cases) {
            val state = ExploreState(
                evidencesByPlace = mapOf("p" to listOf(ev)),
                wantEpisodesByPlace = mapOf("p" to listOf(WantEpisode("w1", "p", wantedOn = wantDate))),
            )
            val proj = state.project("p")
            assertEquals(InkState.GO_AGAIN, proj.inkState, "Case $label must keep intent open (GO_AGAIN)")
            val open = assertIs<FulfilmentStatus.Open>(proj.fulfilment)
            assertTrue(open.hasIndeterminateEvidence, "Case $label must flag indeterminate evidence")
        }
    }

    test("explicit manual fulfilment resolves indeterminate chronology and invalidates on removal or earlier correction") {
        val sameDay = PlaceEvidence("ev-same", "p1", EvidencePrecision.EXACT_DAY, LocalDate(2026, 6, 10), LocalDate(2026, 6, 10))
        val wantLinked = WantEpisode(
            episodeId = "w1",
            placeId = "p1",
            wantedOn = LocalDate(2026, 6, 10),
            explicitFulfilmentEvidenceId = "ev-same",
        )

        // 1. Valid explicit link on same-day evidence -> fulfilled, INKED, 0-day duration.
        val linkedState = ExploreState(
            evidencesByPlace = mapOf("p1" to listOf(sameDay)),
            wantEpisodesByPlace = mapOf("p1" to listOf(wantLinked)),
        )
        val linkedProj = linkedState.project("p1")
        assertEquals(InkState.INKED, linkedProj.inkState)
        val fulfilled = assertIs<FulfilmentStatus.Fulfilled>(linkedProj.fulfilment)
        assertTrue(fulfilled.explicit)
        assertEquals("ev-same", fulfilled.evidenceId)
        assertEquals(0, fulfilled.durationDays)

        // 2. Explicit link on UNKNOWN evidence -> fulfilled, but durationDays is null (never fabricated).
        val undated = PlaceEvidence("ev-unk", "p1", EvidencePrecision.UNKNOWN)
        val undatedState = ExploreState(
            evidencesByPlace = mapOf("p1" to listOf(undated)),
            wantEpisodesByPlace = mapOf("p1" to listOf(wantLinked.copy(explicitFulfilmentEvidenceId = "ev-unk"))),
        )
        val undatedFulfilled = assertIs<FulfilmentStatus.Fulfilled>(undatedState.project("p1").fulfilment)
        assertNull(undatedFulfilled.durationDays)
        assertNull(undatedFulfilled.fulfilledOn)

        // 3. Linked evidence soft-deleted -> invalidated; reverts to WANT.
        val deletedState = linkedState.copy(evidencesByPlace = mapOf("p1" to listOf(sameDay.copy(active = false))))
        assertEquals(InkState.WANT, deletedState.project("p1").inkState)

        // 4. Linked evidence corrected to a date definitely BEFORE Want -> invalidated; reverts to GO_AGAIN.
        val correctedEarlier = sameDay.copy(startDate = LocalDate(2025, 1, 1), endDate = LocalDate(2025, 1, 1))
        val correctedState = linkedState.copy(evidencesByPlace = mapOf("p1" to listOf(correctedEarlier)))
        assertEquals(InkState.GO_AGAIN, correctedState.project("p1").inkState)
    }

    test("repeat visit fulfils Go Again; undo/correction recomputes while preserving surviving Been evidence") {
        val firstVisit = PlaceEvidence("ev-1", "p1", EvidencePrecision.EXACT_DAY, LocalDate(2022, 4, 1), LocalDate(2022, 4, 1))
        val want = WantEpisode("w1", "p1", wantedOn = LocalDate(2026, 6, 1))
        val repeatVisit = PlaceEvidence("ev-2", "p1", EvidencePrecision.EXACT_DAY, LocalDate(2026, 6, 21), LocalDate(2026, 6, 21))

        // Before repeat visit: Been + open Want = GO_AGAIN.
        val beforeRepeat = ExploreState(
            evidencesByPlace = mapOf("p1" to listOf(firstVisit)),
            wantEpisodesByPlace = mapOf("p1" to listOf(want)),
        )
        assertEquals(InkState.GO_AGAIN, beforeRepeat.project("p1").inkState)

        // After repeat visit: fulfilled automatically -> INKED, 20-day duration.
        val afterRepeat = beforeRepeat.copy(evidencesByPlace = mapOf("p1" to listOf(firstVisit, repeatVisit)))
        val projAfter = afterRepeat.project("p1")
        assertEquals(InkState.INKED, projAfter.inkState)
        val fulfilled = assertIs<FulfilmentStatus.Fulfilled>(projAfter.fulfilment)
        assertFalse(fulfilled.explicit)
        assertEquals("ev-2", fulfilled.evidenceId)
        assertEquals(20, fulfilled.durationDays)

        // Pending removal of repeatVisit: firstVisit survives -> still Been, Want reopens -> GO_AGAIN.
        val undoRepeat = afterRepeat.copy(
            evidencesByPlace = mapOf("p1" to listOf(firstVisit, repeatVisit.copy(active = false)))
        )
        val projUndo = undoRepeat.project("p1")
        assertEquals(InkState.GO_AGAIN, projUndo.inkState)
        assertTrue(projUndo.isBeen)
        assertEquals(1, projUndo.activeEvidenceCount)

        // Pending removal of both visits -> not Been, Want remains -> WANT.
        val undoBoth = afterRepeat.copy(
            evidencesByPlace = mapOf("p1" to listOf(firstVisit.copy(active = false), repeatVisit.copy(active = false)))
        )
        assertEquals(InkState.WANT, undoBoth.project("p1").inkState)
    }

    test("Time Machine historical projection separates uncertain/undated evidence and reconciles at final cutoff") {
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "p-2022" to listOf(PlaceEvidence("e1", "p-2022", EvidencePrecision.EXACT_DAY, LocalDate(2022, 8, 1), LocalDate(2022, 8, 1))),
                "p-2025" to listOf(PlaceEvidence("e2", "p-2025", EvidencePrecision.EXACT_DAY, LocalDate(2025, 3, 15), LocalDate(2025, 3, 15))),
                "p-cross" to listOf(PlaceEvidence("e3", "p-cross", EvidencePrecision.DATE_RANGE, LocalDate(2023, 12, 20), LocalDate(2024, 1, 5))),
                "p-unk" to listOf(PlaceEvidence("e4", "p-unk", EvidencePrecision.UNKNOWN)),
            )
        )

        val at2023 = state.projectAt(LocalDate(2023, 12, 31))
        assertEquals(InkState.INKED, at2023.state.inkStateOf("p-2022"))
        assertEquals(InkState.GHOST, at2023.state.inkStateOf("p-2025"))
        assertEquals(InkState.GHOST, at2023.state.inkStateOf("p-cross"))
        assertEquals(InkState.GHOST, at2023.state.inkStateOf("p-unk"))
        assertEquals(setOf("p-cross", "p-unk"), at2023.uncertainBeenPlaceIds)

        // At final cutoff (after all dated visits), definite Been + uncertain Been == current Been.
        val at2026 = state.projectAt(LocalDate(2026, 12, 31))
        assertEquals(setOf("p-2022", "p-2025", "p-cross"), at2026.state.footprintBeenIds)
        assertEquals(setOf("p-unk"), at2026.uncertainBeenPlaceIds)
        assertEquals(4, at2026.state.footprintBeenIds.size + at2026.uncertainBeenPlaceIds.size)
    }

    test("property: InkState always matches (isBeen, hasOpenWant) and final cutoff reconciles with current Been") {
        checkAll<Long>(200, PropTestConfig(seed = 80599)) { rawSeed ->
            val rng = Random(rawSeed)
            val placeIds = List(12) { "p-$it" }
            val evidences = HashMap<String, List<PlaceEvidence>>()
            val wants = HashMap<String, List<WantEpisode>>()

            for (id in placeIds) {
                val evCount = rng.nextInt(0, 4)
                if (evCount > 0) {
                    evidences[id] = List(evCount) { idx ->
                        val precision = EvidencePrecision.entries[rng.nextInt(EvidencePrecision.entries.size)]
                        val active = rng.nextInt(5) != 0
                        if (precision == EvidencePrecision.UNKNOWN) {
                            PlaceEvidence("e-$id-$idx", id, precision, active = active)
                        } else {
                            val year = 2018 + rng.nextInt(9)
                            val month = 1 + rng.nextInt(12)
                            val start = LocalDate(year, month, 1)
                            val end = LocalDate(year, month, 20)
                            PlaceEvidence("e-$id-$idx", id, precision, start, end, active = active)
                        }
                    }
                }
                if (rng.nextBoolean()) {
                    val wantDate = LocalDate(2020 + rng.nextInt(7), 1 + rng.nextInt(12), 10)
                    wants[id] = listOf(WantEpisode("w-$id", id, wantedOn = wantDate))
                }
            }

            val state = ExploreState(evidencesByPlace = evidences, wantEpisodesByPlace = wants)
            var currentBeenCount = 0
            for (id in placeIds) {
                val p = state.project(id)
                if (p.isBeen) currentBeenCount++
                val expectedInk = when {
                    p.isBeen && p.hasOpenWant -> InkState.GO_AGAIN
                    p.isBeen && !p.hasOpenWant -> InkState.INKED
                    !p.isBeen && p.hasOpenWant -> InkState.WANT
                    else -> InkState.GHOST
                }
                assertEquals(expectedInk, p.inkState)
                assertEquals(expectedInk, state.inkStateOf(id))
            }

            val finalProj = state.projectAt(LocalDate(2030, 12, 31))
            val reconciled = finalProj.state.footprintBeenIds.size + finalProj.uncertainBeenPlaceIds.size
            assertEquals(currentBeenCount, reconciled)
        }
    }
})

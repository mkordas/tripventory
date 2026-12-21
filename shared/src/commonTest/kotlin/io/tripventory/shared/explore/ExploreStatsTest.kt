@file:OptIn(io.kotest.common.ExperimentalKotest::class)

package io.tripventory.shared.explore

import io.kotest.core.spec.style.FunSpec
import io.kotest.property.PropTestConfig
import io.kotest.property.checkAll
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.analytics.AnalyticsEntityItem
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreStatsTest : FunSpec({

    fun place(
        id: String,
        name: String = id,
        category: String? = "LANDMARK",
        unesco: UnescoKind? = null,
        rarity: RarityTier? = RarityTier.COMMON,
        prominence: Int = 10,
        countries: List<String> = listOf("FRA"),
        continents: List<String> = listOf("EU"),
        sets: List<String> = listOf("WORLD_ICONS_250"),
    ) = ExplorePlace(
        id = id,
        name = name,
        lat = 48.85,
        lon = 2.29,
        categoryCode = category,
        unescoKind = unesco,
        rarity = rarity,
        prominence = prominence,
        countryIso3 = countries,
        setCodes = sets,
        artKey = "sight-$id",
        componentCount = 1,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.OFF,
        continentCodes = continents,
    )

    test("AppRoutes parses #/explore/ledger and round-trips to hash") {
        assertEquals(AppRoute.Explore("ledger"), AppRoutes.parse("#/explore/ledger"))
        assertEquals("#/explore/ledger", AppRoutes.toHash(AppRoute.Explore("ledger")))
    }

    test("historical import after Want does not fulfil dream and preserves GO_AGAIN") {
        val p1 = place("p1", rarity = RarityTier.EPIC)
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "p1" to listOf(
                    PlaceEvidence("ev-hist", "p1", EvidencePrecision.EXACT_DAY, LocalDate(2021, 5, 1), LocalDate(2021, 5, 1))
                )
            ),
            wantEpisodesByPlace = mapOf(
                "p1" to listOf(WantEpisode("w1", "p1", wantedOn = LocalDate(2025, 4, 10)))
            ),
        )

        val ledger = ExploreStats.snapshot(listOf(p1), state, asOfDate = LocalDate(2025, 4, 20))
        assertEquals(setOf("p1"), ledger.inkedPlaceIds)
        assertEquals(setOf("p1"), ledger.openWantPlaceIds)
        assertTrue(ledger.fulfilledDreams.isEmpty())
        val longest = ledger.longestOpenDream
        assertEquals("w1", longest?.episodeId)
        assertEquals(10, longest?.waitingDays)
        assertTrue(longest?.isGoAgain == true)
        assertEquals(listOf(2021, 2025), ExploreStats.eraYears(listOf(p1), state))
    }

    test("partial month/year, straddling date range, and unknown dates stay separate at cutoff") {
        val pMonth = place("month")
        val pYear = place("year")
        val pStraddle = place("straddle")
        val pUnknown = place("unknown")
        val pExact = place("exact")
        val catalogue = listOf(pMonth, pYear, pStraddle, pUnknown, pExact)

        val state = ExploreState(
            evidencesByPlace = mapOf(
                "month" to listOf(PlaceEvidence("e-m", "month", EvidencePrecision.MONTH, LocalDate(2023, 6, 1), LocalDate(2023, 6, 30))),
                "year" to listOf(PlaceEvidence("e-y", "year", EvidencePrecision.YEAR, LocalDate(2024, 1, 1), LocalDate(2024, 12, 31))),
                "straddle" to listOf(PlaceEvidence("e-s", "straddle", EvidencePrecision.DATE_RANGE, LocalDate(2023, 12, 28), LocalDate(2024, 1, 3))),
                "unknown" to listOf(PlaceEvidence("e-u", "unknown", EvidencePrecision.UNKNOWN)),
                "exact" to listOf(PlaceEvidence("e-x", "exact", EvidencePrecision.EXACT_DAY, LocalDate(2023, 3, 12), LocalDate(2023, 3, 12))),
            )
        )

        val at2023 = ExploreStats.snapshot(catalogue, state, throughYear = 2023)
        assertEquals(setOf("month", "exact"), at2023.inkedPlaceIds)
        assertEquals(setOf("straddle", "unknown"), at2023.uncertainBeenPlaceIds)

        val at2024 = ExploreStats.snapshot(catalogue, state, throughYear = 2024)
        assertEquals(setOf("month", "year", "straddle", "exact"), at2024.inkedPlaceIds)
        assertEquals(setOf("unknown"), at2024.uncertainBeenPlaceIds)

        // Final cutoff reconciles exactly with All-Time Been when adding uncertain bucket.
        val allTime = ExploreStats.snapshot(catalogue, state)
        assertEquals(allTime.inkedCount, at2024.inkedCount + at2024.uncertainBeenPlaceIds.size)
        assertTrue(allTime.uncertainBeenPlaceIds.isEmpty())
    }

    test("repeat visits, soft delete, date correction, and restore recompute ledger cleanly") {
        val p1 = place("p1", rarity = RarityTier.LEGENDARY)
        val first = PlaceEvidence("v1", "p1", EvidencePrecision.EXACT_DAY, LocalDate(2020, 7, 1), LocalDate(2020, 7, 1))
        val second = PlaceEvidence("v2", "p1", EvidencePrecision.EXACT_DAY, LocalDate(2024, 8, 10), LocalDate(2024, 8, 10))
        val base = ExploreState(evidencesByPlace = mapOf("p1" to listOf(first, second)))

        assertEquals(setOf("p1"), ExploreStats.snapshot(listOf(p1), base, throughYear = 2020).inkedPlaceIds)
        assertEquals(setOf("p1"), ExploreStats.snapshot(listOf(p1), base, throughYear = 2024).inkedPlaceIds)

        // Soft-delete first visit -> disappears from 2020 cutoff but stays inked in 2024.
        val deletedFirst = base.copy(evidencesByPlace = mapOf("p1" to listOf(first.copy(active = false), second)))
        assertTrue(ExploreStats.snapshot(listOf(p1), deletedFirst, throughYear = 2020).inkedPlaceIds.isEmpty())
        assertEquals(setOf("p1"), ExploreStats.snapshot(listOf(p1), deletedFirst, throughYear = 2024).inkedPlaceIds)

        // Restore first visit and correct date to 2022 -> appears at 2022, not 2020.
        val corrected = base.copy(
            evidencesByPlace = mapOf("p1" to listOf(first.copy(startDate = LocalDate(2022, 5, 5), endDate = LocalDate(2022, 5, 5)), second))
        )
        assertTrue(ExploreStats.snapshot(listOf(p1), corrected, throughYear = 2020).inkedPlaceIds.isEmpty())
        assertEquals(setOf("p1"), ExploreStats.snapshot(listOf(p1), corrected, throughYear = 2022).inkedPlaceIds)
    }

    test("same-day Want stays open unless explicitly linked; fulfilled-then-re-want and history removal reconcile") {
        val pSame = place("same")
        val pRewant = place("rewant")
        val pCleared = place("cleared")
        val pUndated = place("undated")
        val catalogue = listOf(pSame, pRewant, pCleared, pUndated)

        val sameEv = PlaceEvidence("ev-s", "same", EvidencePrecision.EXACT_DAY, LocalDate(2024, 6, 10), LocalDate(2024, 6, 10))
        val rewantVisit = PlaceEvidence("ev-r", "rewant", EvidencePrecision.EXACT_DAY, LocalDate(2023, 5, 10), LocalDate(2023, 5, 10))
        val undatedEv = PlaceEvidence("ev-u", "undated", EvidencePrecision.UNKNOWN)

        val state = ExploreState(
            evidencesByPlace = mapOf(
                "same" to listOf(sameEv),
                "rewant" to listOf(rewantVisit),
                "undated" to listOf(undatedEv),
            ),
            wantEpisodesByPlace = mapOf(
                "same" to listOf(WantEpisode("w-same", "same", wantedOn = LocalDate(2024, 6, 10))),
                // First episode fulfilled in 2023, then user re-wanted in 2025 -> both historical fulfilment AND open dream appear.
                "rewant" to listOf(
                    WantEpisode("w-r1", "rewant", wantedOn = LocalDate(2023, 5, 1), closedOn = LocalDate(2025, 1, 1)),
                    WantEpisode("w-r2", "rewant", wantedOn = LocalDate(2025, 1, 1)),
                ),
                // Cleared without any visit -> neither fulfilled nor open.
                "cleared" to listOf(WantEpisode("w-c", "cleared", wantedOn = LocalDate(2022, 1, 1), closedOn = LocalDate(2022, 3, 1))),
                // Explicit link to undated evidence -> fulfilled with null duration, isolated as uncertain at cutoff.
                "undated" to listOf(WantEpisode("w-u", "undated", wantedOn = LocalDate(2024, 1, 1), explicitFulfilmentEvidenceId = "ev-u")),
            ),
        )

        val allTime = ExploreStats.snapshot(catalogue, state, asOfDate = LocalDate(2025, 2, 1))
        assertEquals(setOf("w-r1", "w-u"), allTime.fulfilledDreams.map { it.episodeId }.toSet())
        val r1 = allTime.fulfilledDreams.first { it.episodeId == "w-r1" }
        assertEquals(9, r1.durationDays)
        val u1 = allTime.fulfilledDreams.first { it.episodeId == "w-u" }
        assertNull(u1.durationDays)
        assertNull(u1.fulfilledOn)
        assertEquals(setOf("same", "rewant"), allTime.openWantPlaceIds)
        assertTrue(allTime.openDreams.first { it.episodeId == "w-same" }.hasIndeterminateEvidence)

        // At 2024 cutoff: w-r1 fulfilled, w-r2 has not started yet, w-u is in uncertainFulfilledDreamEpisodeIds.
        val at2024 = ExploreStats.snapshot(catalogue, state, throughYear = 2024)
        assertEquals(setOf("w-r1"), at2024.fulfilledDreams.map { it.episodeId }.toSet())
        assertEquals(setOf("w-u"), at2024.uncertainFulfilledDreamEpisodeIds)
        assertEquals(setOf("same", "undated"), at2024.openWantPlaceIds)

        // Explicit link on same-day Want resolves fulfilment cleanly.
        val linkedSame = state.copy(
            wantEpisodesByPlace = state.wantEpisodesByPlace + (
                "same" to listOf(WantEpisode("w-same", "same", wantedOn = LocalDate(2024, 6, 10), explicitFulfilmentEvidenceId = "ev-s"))
                )
        )
        val afterLink = ExploreStats.snapshot(catalogue, linkedSame)
        assertEquals(setOf("w-same", "w-r1", "w-u"), afterLink.fulfilledDreams.map { it.episodeId }.toSet())
        assertEquals(0, afterLink.fulfilledDreams.first { it.episodeId == "w-same" }.durationDays)
        assertEquals(setOf("rewant"), afterLink.openWantPlaceIds)

        // History removal of w-r1 removes it from fulfilledDreams without touching Been or w-r2.
        val afterDelete = linkedSame.copy(
            wantEpisodesByPlace = linkedSame.wantEpisodesByPlace + (
                "rewant" to listOf(WantEpisode("w-r2", "rewant", wantedOn = LocalDate(2025, 1, 1)))
                )
        )
        val deletedLedger = ExploreStats.snapshot(catalogue, afterDelete)
        assertEquals(setOf("w-same", "w-u"), deletedLedger.fulfilledDreams.map { it.episodeId }.toSet())
        assertTrue("rewant" in deletedLedger.inkedPlaceIds)
        assertTrue("rewant" in deletedLedger.openWantPlaceIds)
    }

    test("transboundary/multi-set canonical deduplication, unclassified exclusion, and rarest tie-break") {
        val transboundary = place(
            id = "p-tb",
            name = "Victoria Falls",
            category = "WATERFALL",
            unesco = UnescoKind.NATURAL,
            rarity = RarityTier.EPIC,
            prominence = 5,
            countries = listOf("ZMB", "ZWE"),
            continents = listOf("AF", "AS"),
            sets = listOf("WORLD_ICONS_250", "WORLD_WATERFALLS_CAVES_DESERTS"),
        )
        val equalRarity = place(
            id = "p-eq",
            name = "Alpha Site",
            category = null,
            unesco = null,
            rarity = RarityTier.EPIC,
            prominence = 20,
            continents = listOf("AF"),
            sets = listOf("WORLD_ICONS_250"),
        )
        val noRarity = place(
            id = "p-nr",
            name = "Unrated",
            category = "LANDMARK",
            unesco = UnescoKind.CULTURAL,
            rarity = null,
            continents = listOf("EU"),
            sets = emptyList(),
        )
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "p-tb" to listOf(PlaceEvidence("e1", "p-tb", EvidencePrecision.EXACT_DAY, LocalDate(2024, 1, 10), LocalDate(2024, 1, 10))),
                "p-eq" to listOf(PlaceEvidence("e2", "p-eq", EvidencePrecision.EXACT_DAY, LocalDate(2024, 2, 10), LocalDate(2024, 2, 10))),
            )
        )
        val ledger = ExploreStats.snapshot(listOf(transboundary, equalRarity, noRarity), state)
        assertEquals(2, ledger.inkedCount)
        assertEquals(3, ledger.totalPlaces)
        assertEquals(1, ledger.unclassifiedCategoryCount)
        assertEquals(1, ledger.unclassifiedRarityCount)
        // Same rarity -> lower prominence wins.
        assertEquals("p-tb", ledger.rarestInked?.id)
        // Multi-set place counts in both sets and both continents, once in totals.
        assertEquals(1, ledger.bySet.first { it.code == "WORLD_WATERFALLS_CAVES_DESERTS" }.inked)
        assertEquals(2, ledger.bySet.first { it.code == "WORLD_ICONS_250" }.inked)
        assertEquals(2, ledger.byContinent.first { it.code == "AF" }.inked)
        assertEquals(1, ledger.byContinent.first { it.code == "AS" }.inked)
        assertEquals(1, ledger.byUnescoKind.first { it.code == "NATURAL" }.inked)
        assertEquals(0, ledger.byUnescoKind.first { it.code == "CULTURAL" }.inked)
        assertFalse(ledger.byCategory.any { it.code == "UNKNOWN" })
    }

    test("periodSummary matches ExploreStats snapshot for a single year and isolates straddling evidence") {
        val pPrior = place("prior", rarity = RarityTier.RARE)
        val pNew = place("new", rarity = RarityTier.MYTHIC)
        val pRepeat = place("repeat", rarity = RarityTier.UNCOMMON)
        val pStraddle = place("straddle", rarity = RarityTier.LEGENDARY)
        val catalogue = listOf(pPrior, pNew, pRepeat, pStraddle)

        val state = ExploreState(
            evidencesByPlace = mapOf(
                "prior" to listOf(PlaceEvidence("e-p", "prior", EvidencePrecision.EXACT_DAY, LocalDate(2022, 5, 1), LocalDate(2022, 5, 1))),
                "new" to listOf(PlaceEvidence("e-n", "new", EvidencePrecision.EXACT_DAY, LocalDate(2024, 3, 15), LocalDate(2024, 3, 15))),
                "repeat" to listOf(
                    PlaceEvidence("e-r1", "repeat", EvidencePrecision.EXACT_DAY, LocalDate(2021, 1, 1), LocalDate(2021, 1, 1)),
                    PlaceEvidence("e-r2", "repeat", EvidencePrecision.EXACT_DAY, LocalDate(2024, 9, 10), LocalDate(2024, 9, 10)),
                ),
                "straddle" to listOf(PlaceEvidence("e-s", "straddle", EvidencePrecision.DATE_RANGE, LocalDate(2024, 12, 29), LocalDate(2025, 1, 4))),
            ),
            wantEpisodesByPlace = mapOf(
                "new" to listOf(WantEpisode("w-new", "new", wantedOn = LocalDate(2024, 1, 1))),
            ),
        )

        val period2024 = ExploreStats.periodSummary(catalogue, state, LocalDate(2024, 1, 1), LocalDate(2024, 12, 31))
        val ledger2024 = ExploreStats.snapshot(catalogue, state, throughYear = 2024)
        val ledger2023 = ExploreStats.snapshot(catalogue, state, throughYear = 2023)

        assertEquals(setOf("new", "repeat"), period2024.visitedPlaceIds)
        assertEquals(setOf("new"), period2024.newlyInkedPlaceIds)
        assertEquals(setOf("straddle"), period2024.uncertainPlaceIds)
        assertEquals("new", period2024.rarestInked?.id)
        assertEquals(ledger2024.inkedCount - ledger2023.inkedCount, period2024.newlyInkedPlaceIds.size)
        assertEquals(ledger2024.fulfilledDreams.map { it.episodeId }, period2024.fulfilledDreams.map { it.episodeId })
    }

    test("period buckets match Analytics for overlapping sources, undated evidence and a definite revisit") {
        val places = listOf("same", "independent", "undated", "revisit", "possible", "unknown").map { place(it) }
        val period = AnalyticsPeriod.Year(2024)
        val start = LocalDate(2024, 1, 1)
        val end = LocalDate(2024, 12, 31)
        val prior = LocalDate(2023, 12, 30)
        val inside = LocalDate(2024, 1, 20)
        fun hit(id: String, source: String, lower: LocalDate?, upper: LocalDate?) = PlaceEvidence(
            source,
            id,
            when {
                lower == null -> EvidencePrecision.UNKNOWN
                lower == upper -> EvidencePrecision.EXACT_DAY
                else -> EvidencePrecision.DATE_RANGE
            },
            lower,
            upper,
        )
        val rows = listOf(
            hit("same", "same-source", prior, inside),
            hit("same", "same-source", inside, inside),
            hit("independent", "crossing", prior, inside),
            hit("independent", "certain", inside, inside),
            hit("undated", "undated-source", null, null),
            hit("undated", "recorded", inside, inside),
            hit("revisit", "before", prior, prior),
            hit("revisit", "again", inside, inside),
            hit("possible", "crossing-only", prior, inside),
            hit("unknown", "unknown-only", null, null),
        )
        val ledger = ExploreStats.periodSummary(places, ExploreState(evidencesByPlace = rows.groupBy { it.placeId }), start, end)
        val facts = AnalyticsFacts(evidence = rows.map {
            val lower = it.startDate
            val upper = it.endDate
            AnalyticsEvidence(
                it.placeId,
                AnalyticsKind.SIGHT,
                if (lower != null && upper != null) WrappedSpan(lower, upper) else null,
                lower != null && lower == upper,
                AnalyticsSource(AnalyticsKind.SIGHT, it.evidenceId),
            )
        })
        fun analytics(status: AnalyticsStatus) = TravelAnalytics.items(facts, period, AnalyticsKind.SIGHT, status)
            .filterIsInstance<AnalyticsEntityItem>().mapTo(linkedSetOf()) { it.entityId }

        assertEquals(setOf("same", "undated"), ledger.newlyInkedPlaceIds)
        assertEquals(analytics(AnalyticsStatus.NEW), ledger.newlyInkedPlaceIds)
        assertEquals(setOf("independent"), ledger.firstUnknownPlaceIds)
        assertEquals(analytics(AnalyticsStatus.FIRST_UNKNOWN), ledger.firstUnknownPlaceIds)
        assertEquals(setOf("revisit"), ledger.revisitedPlaceIds)
        assertEquals(analytics(AnalyticsStatus.REVISITED), ledger.revisitedPlaceIds)
        assertEquals(analytics(AnalyticsStatus.ALL), ledger.visitedPlaceIds)
        assertEquals(analytics(AnalyticsStatus.POSSIBLE) + "unknown", ledger.uncertainPlaceIds)
    }

    test("partial footprint with an empty evidence list stays uncertain in the period") {
        val place = place("partial")
        val partial = ExploreState(
            footprintBeenIds = setOf(place.id),
            evidencesByPlace = mapOf(place.id to emptyList()),
            isPartial = true,
        )
        val from = LocalDate(2024, 1, 1)
        val to = LocalDate(2024, 12, 31)

        val summary = ExploreStats.periodSummary(listOf(place), partial, from, to)
        assertEquals(setOf(place.id), partial.projectAt(to).uncertainBeenPlaceIds)
        assertEquals(setOf(place.id), summary.uncertainPlaceIds)
        assertTrue(summary.visitedPlaceIds.isEmpty())
        assertTrue(summary.newlyInkedPlaceIds.isEmpty())
        val complete = ExploreStats.periodSummary(listOf(place), partial.copy(isPartial = false), from, to)
        assertTrue(complete.uncertainPlaceIds.isEmpty())
    }

    test("period summary agrees with historical projection when exact day is recorded only as end date") {
        val places = listOf(place("last-bound"), place("before"), place("undated"))
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "last-bound" to listOf(PlaceEvidence("e-l", "last-bound", EvidencePrecision.EXACT_DAY, endDate = LocalDate(2024, 12, 31))),
                "before" to listOf(PlaceEvidence("e-b", "before", EvidencePrecision.EXACT_DAY, endDate = LocalDate(2023, 12, 31))),
                "undated" to listOf(PlaceEvidence("e-u", "undated", EvidencePrecision.UNKNOWN, endDate = LocalDate(2024, 5, 1))),
            ),
        )

        val period = ExploreStats.periodSummary(places, state, LocalDate(2024, 1, 1), LocalDate(2024, 12, 31))
        assertEquals(setOf("last-bound"), period.visitedPlaceIds)
        assertEquals(setOf("last-bound"), period.newlyInkedPlaceIds)
        assertEquals(setOf("undated"), period.uncertainPlaceIds)
        assertEquals(2, ExploreStats.snapshot(places, state, throughYear = 2024).inkedCount)
    }

    test("footprint-only place stays in uncertain bucket and future explicit link blocks earlier auto fulfilment") {
        val pFootprint = place("fp")
        val pLinked = place("linked")
        val state = ExploreState(
            footprintBeenIds = setOf("fp"),
            evidencesByPlace = mapOf(
                "linked" to listOf(
                    PlaceEvidence("e-auto", "linked", EvidencePrecision.EXACT_DAY, LocalDate(2023, 5, 10), LocalDate(2023, 5, 10)),
                    PlaceEvidence("e-link", "linked", EvidencePrecision.EXACT_DAY, LocalDate(2024, 5, 10), LocalDate(2024, 5, 10)),
                )
            ),
            wantEpisodesByPlace = mapOf(
                "linked" to listOf(
                    WantEpisode("w-link", "linked", wantedOn = LocalDate(2023, 1, 1), explicitFulfilmentEvidenceId = "e-link")
                )
            ),
        )
        val period = ExploreStats.periodSummary(listOf(pFootprint, pLinked), state, LocalDate(2024, 1, 1), LocalDate(2024, 12, 31))
        assertEquals(setOf("fp"), period.uncertainPlaceIds)
        assertEquals(setOf("w-link"), period.fulfilledDreams.map { it.episodeId }.toSet())

        val at2023 = ExploreStats.snapshot(listOf(pFootprint, pLinked), state, throughYear = 2023)
        assertEquals(setOf("fp"), at2023.uncertainBeenPlaceIds)
        assertTrue(at2023.fulfilledDreams.isEmpty(), "Earlier e-auto must not substitute for linked e-link occurring in 2024")
    }

    test("property: final cutoff reconciles inked places and fulfilled dreams with All-Time") {
        checkAll<Long>(150, PropTestConfig(seed = 88701)) { rawSeed ->
            val rng = Random(rawSeed)
            val catalogue = List(10) { idx ->
                place(
                    id = "p-$idx",
                    rarity = if (rng.nextInt(5) == 0) null else RarityTier.entries[rng.nextInt(RarityTier.entries.size)],
                    continents = listOf(listOf("EU", "AS", "AF")[rng.nextInt(3)]),
                )
            }
            val evidences = HashMap<String, List<PlaceEvidence>>()
            val wants = HashMap<String, List<WantEpisode>>()
            for (p in catalogue) {
                val n = rng.nextInt(0, 4)
                if (n > 0) {
                    evidences[p.id] = List(n) { i ->
                        val precision = EvidencePrecision.entries[rng.nextInt(EvidencePrecision.entries.size)]
                        val active = rng.nextInt(4) != 0
                        if (precision == EvidencePrecision.UNKNOWN) {
                            PlaceEvidence("e-${p.id}-$i", p.id, precision, active = active)
                        } else {
                            val y = 2019 + rng.nextInt(7)
                            val m = 1 + rng.nextInt(12)
                            PlaceEvidence("e-${p.id}-$i", p.id, precision, LocalDate(y, m, 1), LocalDate(y, m, 20), active = active)
                        }
                    }
                }
                val wCount = rng.nextInt(0, 3)
                if (wCount > 0) {
                    wants[p.id] = List(wCount) { i ->
                        val y = 2019 + rng.nextInt(7)
                        val m = 1 + rng.nextInt(12)
                        val start = LocalDate(y, m, 5)
                        val closed = if (i < wCount - 1) LocalDate(y + 1, m, 5) else null
                        WantEpisode("w-${p.id}-$i", p.id, wantedOn = start, closedOn = closed, version = i + 1L)
                    }
                }
            }
            val state = ExploreState(evidencesByPlace = evidences, wantEpisodesByPlace = wants)
            val allTime = ExploreStats.snapshot(catalogue, state)
            val years = ExploreStats.eraYears(catalogue, state)
            val finalYear = (years.lastOrNull() ?: 2026) + 1
            val finalSnap = ExploreStats.snapshot(catalogue, state, throughYear = finalYear)

            assertEquals(allTime.inkedCount, finalSnap.inkedCount + finalSnap.uncertainBeenPlaceIds.size)
            assertEquals(
                allTime.fulfilledDreams.size,
                finalSnap.fulfilledDreams.size + finalSnap.uncertainFulfilledDreamEpisodeIds.size,
            )
            // Every classified breakdown row never exceeds total places.
            assertTrue(allTime.byRarity.all { it.inked <= it.total })
            assertTrue(allTime.byContinent.all { it.inked <= it.total })
            assertTrue(allTime.byCategory.all { it.inked <= it.total })
        }
    }
})

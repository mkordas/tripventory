package io.tripventory.shared.explore

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import io.tripventory.shared.domain.analytics.Placement
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.shared.domain.analytics.classifyPeriodPlacement
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate

/** One classified row in an Atlas ledger breakdown. Unknowns never enter classified subtotals. */
data class LedgerBreakdownRow(
    val code: String,
    val inked: Int,
    val total: Int,
    val uncertain: Int = 0,
) {
    val sharePercent: Double
        get() = if (total == 0) 0.0 else (inked * 100.0) / total
}

/** One Want episode (open or closed) that was fulfilled by an active qualifying evidence. */
data class FulfilledDream(
    val episodeId: String,
    val place: ExplorePlace,
    val wantedOn: LocalDate?,
    val fulfilledOn: LocalDate?,
    val precision: EvidencePrecision,
    /** Exact waiting duration in days only when actual dates support it; never fabricated. */
    val durationDays: Int?,
    val explicit: Boolean,
)

/** One open Want / Go-again episode with a known start date. */
data class OpenDream(
    val episodeId: String,
    val place: ExplorePlace,
    val wantedOn: LocalDate,
    val waitingDays: Int?,
    val isGoAgain: Boolean,
    val hasIndeterminateEvidence: Boolean,
)

/**
 * Pure retrospective snapshot of the Atlas ledger at either All-Time (`cutoff == null`) or a
 * Time Machine year cutoff (`cutoff == LocalDate(year, 12, 31)`).
 */
data class ExploreLedgerSnapshot(
    val cutoff: LocalDate?,
    val effectiveState: ExploreState,
    val totalPlaces: Int,
    val inkedPlaceIds: Set<String>,
    val uncertainBeenPlaceIds: Set<String>,
    val openWantPlaceIds: Set<String>,
    val uncertainWantPlaceIds: Set<String>,
    val rarestInked: ExplorePlace?,
    val fulfilledDreams: List<FulfilledDream>,
    val uncertainFulfilledDreamEpisodeIds: Set<String>,
    val openDreams: List<OpenDream>,
    val byRarity: List<LedgerBreakdownRow>,
    val byContinent: List<LedgerBreakdownRow>,
    val byCategory: List<LedgerBreakdownRow>,
    val bySet: List<LedgerBreakdownRow>,
    val byUnescoKind: List<LedgerBreakdownRow>,
    val unclassifiedCategoryCount: Int,
    val unclassifiedRarityCount: Int,
) {
    val inkedCount: Int get() = inkedPlaceIds.size
    val inkedSharePercent: Double
        get() = if (totalPlaces == 0) 0.0 else (inkedCount * 100.0) / totalPlaces
    val longestOpenDream: OpenDream? get() = openDreams.firstOrNull()
}

/**
 * Pure period summary over an inclusive `[from, to]` date range (reused by period exports / Wrapped),
 * built with the same evidence interval and fulfilment predicates as [ExploreLedgerSnapshot].
 */
data class ExplorePeriodSummary(
    val from: LocalDate,
    val to: LocalDate,
    val visitedPlaceIds: Set<String>,
    val newlyInkedPlaceIds: Set<String>,
    /** No confirmed visit in this period, but partial or undated evidence may place it here. */
    val uncertainPlaceIds: Set<String>,
    val rarestInked: ExplorePlace?,
    val fulfilledDreams: List<FulfilledDream>,
    val uncertainFulfilledDreamEpisodeIds: Set<String>,
    val byRarity: List<LedgerBreakdownRow>,
    val byContinent: List<LedgerBreakdownRow>,
    val byCategory: List<LedgerBreakdownRow>,
    val bySet: List<LedgerBreakdownRow>,
    val byUnescoKind: List<LedgerBreakdownRow>,
    val revisitedPlaceIds: Set<String> = emptySet(),
    /** Confirmed in-period visit; independent evidence may place the first visit before the period. */
    val firstUnknownPlaceIds: Set<String> = emptySet(),
)

/**
 * Pure KMP aggregation and historical projection engine for the Atlas ledger and Time Machine
 * (`TV-887`, `EXPLORE_LIVING_ATLAS.md#after-the-trip`, `EXPLORE_ARCHITECTURE.md#historical-projection`).
 *
 * Reuses [ExploreState.projectAt], [ExploreState.evaluateFulfilment] and actual occurrence
 * intervals — never record creation/import time and never fabricated durations.
 */
object ExploreStats {

    /**
     * Distinct sorted years present in active dated evidence or dated Want episodes for [places].
     * The final year is always >= every definite evidence upper bound and every dated Want episode year.
     */
    fun eraYears(places: List<ExplorePlace>, state: ExploreState): List<Int> {
        val placeIds = places.mapTo(HashSet(places.size * 2)) { it.id }
        val years = HashSet<Int>()
        for (placeId in placeIds) {
            for (ev in state.evidencesByPlace[placeId].orEmpty()) {
                if (!ev.active || ev.placeId != placeId || ev.precision == EvidencePrecision.UNKNOWN) continue
                val upper = ev.endDate ?: ev.startDate ?: continue
                years.add(upper.year)
                val lower = ev.startDate
                if (lower != null && lower.year != upper.year) {
                    years.add(lower.year)
                }
            }
            for (ep in state.wantEpisodesByPlace[placeId].orEmpty()) {
                if (ep.placeId != placeId || ep.wantedAtUncertain) continue
                years.add(ep.wantedOn.year)
                ep.closedOn?.let { years.add(it.year) }
            }
        }
        return years.sorted()
    }

    /**
     * Computes the Atlas ledger snapshot across [places].
     *
     * When [throughYear] is null, computes All-Time state over the current corrected record.
     * When [throughYear] is non-null, projects definitely occurred visits and supported Want/fulfilment
     * history at `LocalDate(throughYear, 12, 31)`, isolating undated or boundary-crossing evidence.
     */
    fun snapshot(
        places: List<ExplorePlace>,
        state: ExploreState,
        throughYear: Int? = null,
        asOfDate: LocalDate? = null,
    ): ExploreLedgerSnapshot {
        val catalogue = places.distinctBy { it.id }
        val catalogueById = catalogue.associateBy { it.id }

        if (throughYear == null) {
            val inkedIds = LinkedHashSet<String>()
            val openWantIds = LinkedHashSet<String>()
            val uncertainWantIds = LinkedHashSet<String>()
            val fulfilled = ArrayList<FulfilledDream>()
            val openDreams = ArrayList<OpenDream>()

            for (place in catalogue) {
                val projection = state.project(place.id)
                if (projection.isBeen) inkedIds.add(place.id)
                if (projection.hasOpenWant) openWantIds.add(place.id)

                val activeEvidences = activeEvidencesFor(state, place.id)
                val episodes = state.wantEpisodesByPlace[place.id].orEmpty().filter { it.placeId == place.id }
                for (ep in episodes) {
                    val status = ExploreState.evaluateFulfilment(ep, activeEvidences)
                    if (status is FulfilmentStatus.Fulfilled) {
                        fulfilled.add(toFulfilledDream(place, ep, status))
                    }
                }

                if (projection.hasOpenWant) {
                    val openEp = latestOpenEpisode(episodes)
                    if (openEp != null) {
                        if (openEp.wantedAtUncertain) {
                            uncertainWantIds.add(place.id)
                        } else {
                            val waitingDays = asOfDate?.let { today ->
                                if (today >= openEp.wantedOn) (today.toEpochDays() - openEp.wantedOn.toEpochDays()).toInt() else null
                            }
                            openDreams.add(
                                OpenDream(
                                    episodeId = openEp.episodeId,
                                    place = place,
                                    wantedOn = openEp.wantedOn,
                                    waitingDays = waitingDays,
                                    isGoAgain = projection.isBeen,
                                    hasIndeterminateEvidence = (projection.fulfilment as? FulfilmentStatus.Open)?.hasIndeterminateEvidence == true,
                                )
                            )
                        }
                    }
                }
            }

            val breakdowns = buildBreakdowns(catalogue, inkedIds, emptySet())
            return ExploreLedgerSnapshot(
                cutoff = null,
                effectiveState = state,
                totalPlaces = catalogue.size,
                inkedPlaceIds = inkedIds,
                uncertainBeenPlaceIds = emptySet(),
                openWantPlaceIds = openWantIds,
                uncertainWantPlaceIds = uncertainWantIds,
                rarestInked = pickRarest(catalogue, inkedIds),
                fulfilledDreams = fulfilled.sortedWith(fulfilledOrder),
                uncertainFulfilledDreamEpisodeIds = emptySet(),
                openDreams = openDreams.sortedWith(openDreamOrder),
                byRarity = breakdowns.byRarity,
                byContinent = breakdowns.byContinent,
                byCategory = breakdowns.byCategory,
                bySet = breakdowns.bySet,
                byUnescoKind = breakdowns.byUnescoKind,
                unclassifiedCategoryCount = breakdowns.unclassifiedCategoryCount,
                unclassifiedRarityCount = breakdowns.unclassifiedRarityCount,
            )
        }

        val cutoff = LocalDate(throughYear, 12, 31)
        val historical = state.projectAt(cutoff)
        val effective = historical.state
        val refDate = if (asOfDate != null && asOfDate < cutoff) asOfDate else cutoff

        val inkedIds = LinkedHashSet<String>()
        val openWantIds = LinkedHashSet<String>()
        val uncertainBeenIds = historical.uncertainBeenPlaceIds.filterTo(LinkedHashSet()) { it in catalogueById }
        val uncertainWantIds = historical.uncertainWantPlaceIds.filterTo(LinkedHashSet()) { it in catalogueById }
        val fulfilled = ArrayList<FulfilledDream>()
        val uncertainFulfilledIds = LinkedHashSet<String>()
        val openDreams = ArrayList<OpenDream>()

        for (place in catalogue) {
            val projection = effective.project(place.id)
            if (projection.isBeen) inkedIds.add(place.id)
            if (projection.hasOpenWant) openWantIds.add(place.id)

            val allActiveEvidences = activeEvidencesFor(state, place.id)
            val definiteEvidences = activeEvidencesFor(effective, place.id)
            val allEpisodes = state.wantEpisodesByPlace[place.id].orEmpty().filter { it.placeId == place.id }

            for (ep in allEpisodes) {
                val allTimeStatus = ExploreState.evaluateFulfilment(ep, allActiveEvidences)
                if (ep.wantedAtUncertain || (ep.closedOn == null && ep.closedAtEpochMs != null)) {
                    if (allTimeStatus is FulfilmentStatus.Fulfilled) {
                        uncertainFulfilledIds.add(ep.episodeId)
                    }
                    continue
                }
                if (ep.wantedOn > cutoff) continue

                val adjustedExplicitId = ep.explicitFulfilmentEvidenceId?.takeIf { linkedId ->
                    allActiveEvidences.any { it.evidenceId == linkedId && it.isDefinitelyOnOrBefore(cutoff) }
                }
                val epAtCutoff = if (ep.closedOn != null && ep.closedOn > cutoff) {
                    ep.copy(closedOn = null, closedAtEpochMs = null, explicitFulfilmentEvidenceId = adjustedExplicitId)
                } else {
                    ep.copy(explicitFulfilmentEvidenceId = adjustedExplicitId)
                }

                // Do not let an earlier auto-fulfilling visit substitute for a linked evidence occurring later.
                val hadExplicitLink = ep.explicitFulfilmentEvidenceId != null
                val statusAtCutoff = if (hadExplicitLink && adjustedExplicitId == null) {
                    FulfilmentStatus.Open(ep.episodeId, hasIndeterminateEvidence = false)
                } else {
                    ExploreState.evaluateFulfilment(epAtCutoff, definiteEvidences)
                }
                if (statusAtCutoff is FulfilmentStatus.Fulfilled) {
                    fulfilled.add(toFulfilledDream(place, epAtCutoff, statusAtCutoff))
                } else if (allTimeStatus is FulfilmentStatus.Fulfilled) {
                    val ev = allActiveEvidences.firstOrNull { it.evidenceId == allTimeStatus.evidenceId }
                    if (ev != null && ev.isUncertainAt(cutoff)) {
                        uncertainFulfilledIds.add(ep.episodeId)
                    }
                }
            }

            if (projection.hasOpenWant) {
                val openEp = latestOpenEpisode(effective.wantEpisodesByPlace[place.id].orEmpty().filter { it.placeId == place.id })
                if (openEp != null && !openEp.wantedAtUncertain) {
                    val waitingDays = if (refDate >= openEp.wantedOn) {
                        (refDate.toEpochDays() - openEp.wantedOn.toEpochDays()).toInt()
                    } else null
                    openDreams.add(
                        OpenDream(
                            episodeId = openEp.episodeId,
                            place = place,
                            wantedOn = openEp.wantedOn,
                            waitingDays = waitingDays,
                            isGoAgain = projection.isBeen,
                            hasIndeterminateEvidence = (projection.fulfilment as? FulfilmentStatus.Open)?.hasIndeterminateEvidence == true,
                        )
                    )
                }
            }
        }

        val breakdowns = buildBreakdowns(catalogue, inkedIds, uncertainBeenIds)
        return ExploreLedgerSnapshot(
            cutoff = cutoff,
            effectiveState = effective,
            totalPlaces = catalogue.size,
            inkedPlaceIds = inkedIds,
            uncertainBeenPlaceIds = uncertainBeenIds,
            openWantPlaceIds = openWantIds,
            uncertainWantPlaceIds = uncertainWantIds,
            rarestInked = pickRarest(catalogue, inkedIds),
            fulfilledDreams = fulfilled.sortedWith(fulfilledOrder),
            uncertainFulfilledDreamEpisodeIds = uncertainFulfilledIds,
            openDreams = openDreams.sortedWith(openDreamOrder),
            byRarity = breakdowns.byRarity,
            byContinent = breakdowns.byContinent,
            byCategory = breakdowns.byCategory,
            bySet = breakdowns.bySet,
            byUnescoKind = breakdowns.byUnescoKind,
            unclassifiedCategoryCount = breakdowns.unclassifiedCategoryCount,
            unclassifiedRarityCount = breakdowns.unclassifiedRarityCount,
        )
    }

    /**
     * Computes a period summary for the inclusive range `[from, to]` using the exact same
     * evidence interval checks, fulfilment rules, rarity tie-breaker, and breakdown aggregation
     * as [snapshot] so period exports reconcile with the Atlas ledger.
     */
    fun periodSummary(
        places: List<ExplorePlace>,
        state: ExploreState,
        from: LocalDate,
        to: LocalDate,
    ): ExplorePeriodSummary {
        require(from <= to) { "Reversed period dates: $from > $to" }
        val catalogue = places.distinctBy { it.id }
        val range = WrappedRange(from, to)

        val visitedIds = LinkedHashSet<String>()
        val newlyInkedIds = LinkedHashSet<String>()
        val revisitedIds = LinkedHashSet<String>()
        val firstUnknownIds = LinkedHashSet<String>()
        val uncertainIds = LinkedHashSet<String>()
        val fulfilled = ArrayList<FulfilledDream>()
        val uncertainFulfilledIds = LinkedHashSet<String>()

        for (place in catalogue) {
            val rawEvidences = state.evidencesByPlace[place.id]
            val activeEvidences = activeEvidencesFor(state, place.id)
            val hasUnplacedFootprint = place.id in state.footprintBeenIds &&
                (rawEvidences == null || (state.isPartial && activeEvidences.isEmpty()))

            val kind = if (place.unescoKind == null) AnalyticsKind.SIGHT else AnalyticsKind.UNESCO
            val analyticsEvidence = activeEvidences.map { it.asAnalyticsEvidence(kind) }
            when (TravelAnalytics.boundedEntityStatus(analyticsEvidence, range)) {
                AnalyticsStatus.NEW -> {
                    visitedIds.add(place.id)
                    newlyInkedIds.add(place.id)
                }
                AnalyticsStatus.REVISITED -> {
                    visitedIds.add(place.id)
                    revisitedIds.add(place.id)
                }
                AnalyticsStatus.FIRST_UNKNOWN -> {
                    visitedIds.add(place.id)
                    firstUnknownIds.add(place.id)
                }
                AnalyticsStatus.POSSIBLE -> uncertainIds.add(place.id)
                null -> {
                    // The ledger separately calls out unplaced footprint and undated records
                    // without assigning a visit to a bounded analytics period.
                    if (hasUnplacedFootprint || analyticsEvidence.any { it.span == null }) {
                        uncertainIds.add(place.id)
                    }
                }
                AnalyticsStatus.ALL -> error("A bounded classification cannot be lifetime")
            }

            val episodes = state.wantEpisodesByPlace[place.id].orEmpty().filter { it.placeId == place.id }
            for (ep in episodes) {
                if (ep.wantedAtUncertain) {
                    val status = ExploreState.evaluateFulfilment(ep, activeEvidences)
                    if (status is FulfilmentStatus.Fulfilled) {
                        uncertainFulfilledIds.add(ep.episodeId)
                    }
                    continue
                }
                val status = ExploreState.evaluateFulfilment(ep, activeEvidences)
                if (status is FulfilmentStatus.Fulfilled) {
                    val ev = activeEvidences.firstOrNull { it.evidenceId == status.evidenceId }
                    if (ev != null) {
                        when (periodPlacement(ev, from, to)) {
                            Placement.INSIDE -> fulfilled.add(toFulfilledDream(place, ep, status))
                            Placement.CROSSING, Placement.UNDATED -> uncertainFulfilledIds.add(ep.episodeId)
                            Placement.OUTSIDE -> Unit
                        }
                    }
                }
            }
        }

        val breakdowns = buildBreakdowns(catalogue, visitedIds, uncertainIds)
        return ExplorePeriodSummary(
            from = from,
            to = to,
            visitedPlaceIds = visitedIds,
            newlyInkedPlaceIds = newlyInkedIds,
            uncertainPlaceIds = uncertainIds,
            revisitedPlaceIds = revisitedIds,
            firstUnknownPlaceIds = firstUnknownIds,
            rarestInked = pickRarest(catalogue, visitedIds),
            fulfilledDreams = fulfilled.sortedWith(fulfilledOrder),
            uncertainFulfilledDreamEpisodeIds = uncertainFulfilledIds,
            byRarity = breakdowns.byRarity,
            byContinent = breakdowns.byContinent,
            byCategory = breakdowns.byCategory,
            bySet = breakdowns.bySet,
            byUnescoKind = breakdowns.byUnescoKind,
        )
    }

    private fun activeEvidencesFor(state: ExploreState, placeId: String): List<PlaceEvidence> =
        state.evidencesByPlace[placeId].orEmpty().filter { it.active && it.placeId == placeId }

    private fun latestOpenEpisode(episodes: List<WantEpisode>): WantEpisode? =
        episodes.filter { it.isOpen }
            .maxWithOrNull(
                compareBy<WantEpisode> { it.wantedOn }
                    .thenBy { it.wantedAtEpochMs ?: Long.MIN_VALUE }
                    .thenBy { it.version }
                    .thenBy { it.episodeId }
            )

    private fun periodPlacement(ev: PlaceEvidence, from: LocalDate, to: LocalDate): Placement =
        classifyPeriodPlacement(ev.earliestKnownDate, ev.latestKnownDate, from, to)

    private fun PlaceEvidence.asAnalyticsEvidence(kind: AnalyticsKind): AnalyticsEvidence {
        val lower = earliestKnownDate
        val upper = latestKnownDate
        return AnalyticsEvidence(
            entityId = placeId,
            kind = kind,
            span = if (lower != null && upper != null) WrappedSpan(lower, upper) else null,
            exactDays = precision == EvidencePrecision.EXACT_DAY || precision == EvidencePrecision.EXACT_INSTANT,
            source = AnalyticsSource(kind, evidenceId),
        )
    }

    private fun toFulfilledDream(
        place: ExplorePlace,
        episode: WantEpisode,
        status: FulfilmentStatus.Fulfilled,
    ): FulfilledDream = FulfilledDream(
        episodeId = episode.episodeId,
        place = place,
        wantedOn = episode.wantedOn.takeUnless { episode.wantedAtUncertain },
        fulfilledOn = status.fulfilledOn,
        precision = status.precision,
        durationDays = status.durationDays,
        explicit = status.explicit,
    )

    private fun pickRarest(catalogue: List<ExplorePlace>, includedIds: Set<String>): ExplorePlace? =
        catalogue.asSequence()
            .filter { it.id in includedIds && it.rarity != null }
            .maxWithOrNull { a, b ->
                val r = a.rarity!!.ordinal.compareTo(b.rarity!!.ordinal)
                if (r != 0) return@maxWithOrNull r
                val p = b.prominence.compareTo(a.prominence)
                if (p != 0) return@maxWithOrNull p
                val n = b.name.lowercase().compareTo(a.name.lowercase())
                if (n != 0) return@maxWithOrNull n
                b.id.compareTo(a.id)
            }

    private data class Breakdowns(
        val byRarity: List<LedgerBreakdownRow>,
        val byContinent: List<LedgerBreakdownRow>,
        val byCategory: List<LedgerBreakdownRow>,
        val bySet: List<LedgerBreakdownRow>,
        val byUnescoKind: List<LedgerBreakdownRow>,
        val unclassifiedCategoryCount: Int,
        val unclassifiedRarityCount: Int,
    )

    private fun buildBreakdowns(
        catalogue: List<ExplorePlace>,
        inkedIds: Set<String>,
        uncertainIds: Set<String>,
    ): Breakdowns {
        var unclassifiedCategory = 0
        var unclassifiedRarity = 0

        val rarityCounts = LinkedHashMap<String, IntArray>()
        val continentCounts = LinkedHashMap<String, IntArray>()
        val categoryCounts = LinkedHashMap<String, IntArray>()
        val setCounts = LinkedHashMap<String, IntArray>()
        val unescoCounts = LinkedHashMap<String, IntArray>()

        fun bump(map: MutableMap<String, IntArray>, code: String, inked: Boolean, uncertain: Boolean) {
            val slot = map.getOrPut(code) { IntArray(3) }
            slot[0] += 1
            if (inked) slot[1] += 1
            if (uncertain) slot[2] += 1
        }

        for (place in catalogue) {
            val inked = place.id in inkedIds
            val uncertain = !inked && place.id in uncertainIds

            val rarity = place.rarity
            if (rarity == null) {
                unclassifiedRarity += 1
            } else {
                bump(rarityCounts, rarity.name, inked, uncertain)
            }

            val category = place.categoryCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
            if (category == null) {
                unclassifiedCategory += 1
            } else {
                bump(categoryCounts, category, inked, uncertain)
            }

            place.unescoKind?.let { kind ->
                bump(unescoCounts, kind.name, inked, uncertain)
            }

            for (continent in place.continentCodes.map { it.trim().uppercase() }.filter(String::isNotEmpty).distinct()) {
                bump(continentCounts, continent, inked, uncertain)
            }

            for (setCode in place.setCodes.map { it.trim().uppercase() }.filter(String::isNotEmpty).distinct()) {
                bump(setCounts, setCode, inked, uncertain)
            }
        }

        val byRarity = RarityTier.entries.reversed().mapNotNull { tier ->
            val slot = rarityCounts[tier.name] ?: return@mapNotNull null
            LedgerBreakdownRow(code = tier.name, total = slot[0], inked = slot[1], uncertain = slot[2])
        }
        val byUnesco = UnescoKind.entries.mapNotNull { kind ->
            val slot = unescoCounts[kind.name] ?: return@mapNotNull null
            LedgerBreakdownRow(code = kind.name, total = slot[0], inked = slot[1], uncertain = slot[2])
        }

        fun toSortedRows(map: Map<String, IntArray>): List<LedgerBreakdownRow> =
            map.entries
                .map { (code, slot) -> LedgerBreakdownRow(code = code, total = slot[0], inked = slot[1], uncertain = slot[2]) }
                .sortedWith(compareByDescending<LedgerBreakdownRow> { it.inked }.thenByDescending { it.total }.thenBy { it.code })

        return Breakdowns(
            byRarity = byRarity,
            byContinent = toSortedRows(continentCounts),
            byCategory = toSortedRows(categoryCounts),
            bySet = toSortedRows(setCounts),
            byUnescoKind = byUnesco,
            unclassifiedCategoryCount = unclassifiedCategory,
            unclassifiedRarityCount = unclassifiedRarity,
        )
    }

    private val fulfilledOrder = compareByDescending<FulfilledDream> { it.fulfilledOn?.toEpochDays() ?: Long.MIN_VALUE }
        .thenBy { it.place.prominence }
        .thenBy { it.place.id }
        .thenBy { it.episodeId }

    private val openDreamOrder = compareBy<OpenDream> { it.wantedOn.toEpochDays() }
        .thenBy { it.place.prominence }
        .thenBy { it.place.id }
        .thenBy { it.episodeId }
}

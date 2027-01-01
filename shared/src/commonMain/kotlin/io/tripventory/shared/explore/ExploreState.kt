package io.tripventory.shared.explore

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

/**
 * Precision of an active qualifying visit or non-transit stop's actual occurrence interval
 * (`EXPLORE_ARCHITECTURE.md#explore-state`). Never inferred from ingestion or edit time.
 */
enum class EvidencePrecision {
    /** Exact UTC instant known. */
    EXACT_INSTANT,
    /** Exact calendar day (`startDate == endDate`). */
    EXACT_DAY,
    /** Explicit calendar date range (`startDate..endDate`). */
    DATE_RANGE,
    /** Calendar month (`YYYY-MM-01..YYYY-MM-last`). */
    MONTH,
    /** Calendar year (`YYYY-01-01..YYYY-12-31`). */
    YEAR,
    /** Undated / unknown occurrence (Tier E: never fabricated). */
    UNKNOWN,
}

/**
 * Summary of one active qualifying visit or completed non-transit stop for a place.
 *
 * Only actual occurrence bounds ([startDate]/[endDate]/[startEpochMs]/[endEpochMs]) are
 * ever compared against Want episodes or historical cutoffs — never creation/import time.
 */
data class PlaceEvidence(
    val evidenceId: String,
    val placeId: String,
    val precision: EvidencePrecision,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val startEpochMs: Long? = null,
    val endEpochMs: Long? = null,
    /** False when soft-deleted, non-qualifying, or pending removal in the offline outbox. */
    val active: Boolean = true,
) {
    init {
        require(startDate == null || endDate == null || startDate <= endDate) { "Reversed evidence dates" }
        require(startEpochMs == null || endEpochMs == null || startEpochMs <= endEpochMs) { "Reversed evidence timestamps" }
    }

    /** Latest known civil date of the occurrence, or null when undated. */
    val latestKnownDate: LocalDate?
        get() = if (precision == EvidencePrecision.UNKNOWN) null else (endDate ?: startDate)

    /** Earliest known civil date of the occurrence, or null when undated. */
    val earliestKnownDate: LocalDate?
        get() = if (precision == EvidencePrecision.UNKNOWN) null else (startDate ?: endDate)

    /** True iff this evidence's actual occurrence is definitely on or before [cutoff]. */
    fun isDefinitelyOnOrBefore(cutoff: LocalDate): Boolean {
        if (!active || precision == EvidencePrecision.UNKNOWN) return false
        val upper = endDate ?: startDate ?: return false
        return upper <= cutoff
    }

    /** True iff this evidence's actual occurrence is definitely after [cutoff]. */
    fun isDefinitelyAfter(cutoff: LocalDate): Boolean {
        if (!active || precision == EvidencePrecision.UNKNOWN) return false
        val lower = startDate ?: endDate ?: return false
        return lower > cutoff
    }

    /** True iff this active evidence is undated or its interval crosses [cutoff]. */
    fun isUncertainAt(cutoff: LocalDate): Boolean =
        active && !isDefinitelyOnOrBefore(cutoff) && !isDefinitelyAfter(cutoff)
}

/**
 * One private Want intent episode for a place (`EXPLORE_ARCHITECTURE.md#want`).
 *
 * A new Want after an earlier fulfilled or cleared intent closes the previous open episode
 * and starts a new one. Want never writes a visit, activity, TP, or footprint.
 */
@Serializable
data class WantEpisode(
    val episodeId: String,
    val placeId: String,
    val wantedOn: LocalDate,
    val wantedAtEpochMs: Long? = null,
    /** True when the client-recorded timestamp is untrusted/uncertain (e.g. offline clock). */
    val wantedAtUncertain: Boolean = false,
    val closedOn: LocalDate? = null,
    val closedAtEpochMs: Long? = null,
    /** Optional explicit owner confirmation linking an active qualifying evidence ID. */
    val explicitFulfilmentEvidenceId: String? = null,
    val version: Long = 1L,
) {
    init {
        require(closedOn == null || closedOn >= wantedOn) { "Want closes before it starts" }
        require(wantedAtEpochMs == null || closedAtEpochMs == null || wantedAtEpochMs <= closedAtEpochMs) { "Reversed Want timestamps" }
    }

    val isOpen: Boolean
        get() = closedOn == null && closedAtEpochMs == null
}

/** Result of comparing one active [PlaceEvidence] against one [WantEpisode]'s bounds. */
enum class EvidenceChronology {
    /** Occurrence is definitely after Want start and before explicit end (if any). */
    FULFILS_AUTOMATICALLY,
    /** Occurrence is definitely before Want start or definitely after explicit end. */
    DOES_NOT_FULFIL,
    /** Undated, uncertain Want timestamp, same-day `EXACT_DAY`, or interval crossing boundary. */
    INDETERMINATE,
}

/** Derived fulfilment state of a place's current Want episode. */
sealed interface FulfilmentStatus {
    data object None : FulfilmentStatus

    data class Open(
        val episodeId: String,
        /** True when at least one active evidence has indeterminate chronology with this Want. */
        val hasIndeterminateEvidence: Boolean,
    ) : FulfilmentStatus

    data class Fulfilled(
        val episodeId: String,
        val evidenceId: String,
        val explicit: Boolean,
        val precision: EvidencePrecision,
        /** Supported fulfilment date when known; null for undated explicit fulfilment. */
        val fulfilledOn: LocalDate?,
        /** Exact waiting duration in days only when actual dates support it; never fabricated. */
        val durationDays: Int?,
    ) : FulfilmentStatus
}

/** Derived per-place projection computed purely from footprint, evidence summaries and Want episodes. */
data class PlaceProjection(
    val placeId: String,
    val inkState: InkState,
    val isBeen: Boolean,
    val hasOpenWant: Boolean,
    val activeEvidenceCount: Int,
    val latestInkedDate: LocalDate?,
    val openWantedOn: LocalDate?,
    val fulfilment: FulfilmentStatus,
    /** A partial snapshot cannot establish whether a last known visit was removed. */
    val isBeenUncertain: Boolean = false,
)

/**
 * Retrospective Time Machine projection at a cutoff date (`EXPLORE_ARCHITECTURE.md#historical-projection`).
 *
 * [state] can be passed directly into [ExploreIndex.query] and [ExploreIndex.nodes].
 * Undated or boundary-crossing evidence stays in [uncertainBeenPlaceIds] and
 * [uncertainFulfilmentPlaceIds] rather than being arbitrarily placed at a year.
 */
data class HistoricalExploreProjection(
    val cutoff: LocalDate,
    val state: ExploreState,
    val uncertainBeenPlaceIds: Set<String>,
    val uncertainFulfilmentPlaceIds: Set<String>,
    val uncertainWantPlaceIds: Set<String> = emptySet(),
)

/**
 * Pure client-side Explore state combining the existing footprint (`been`), active evidence
 * summaries, and private Want episodes.
 *
 * No duplicate visit ledger or second footprint evaluator is introduced: [footprintBeenIds]
 * accepts the existing `FootprintResult.places.keys`, while [evidencesByPlace] supplies the
 * surviving evidence intervals for fulfilment, undo/correction recomputation, and Time Machine.
 */
data class ExploreState(
    val footprintBeenIds: Set<String> = emptySet(),
    val evidencesByPlace: Map<String, List<PlaceEvidence>> = emptyMap(),
    val wantEpisodesByPlace: Map<String, List<WantEpisode>> = emptyMap(),
    val catalogueEdition: String? = null,
    val revision: Long = 0L,
    val isPartial: Boolean = false,
    val isStale: Boolean = false,
) {
    private val footprintSnapshot = footprintBeenIds.toSet()
    private val evidenceSnapshot = evidencesByPlace.mapValues { (_, rows) -> rows.toList() }
    private val wantSnapshot = wantEpisodesByPlace.mapValues { (_, rows) -> rows.toList() }

    private val inkStateCache: Map<String, InkState> by lazy {
        val touched = HashSet<String>(footprintSnapshot.size + evidenceSnapshot.size + wantSnapshot.size)
        touched.addAll(footprintSnapshot)
        touched.addAll(evidenceSnapshot.keys)
        touched.addAll(wantSnapshot.keys)
        if (touched.isEmpty()) {
            emptyMap()
        } else {
            val map = HashMap<String, InkState>(touched.size * 2)
            for (id in touched) {
                val ink = project(id).inkState
                if (ink != InkState.GHOST) {
                    map[id] = ink
                }
            }
            map
        }
    }

    /** Every place the traveller has been to. */
    val beenIds: Set<String> by lazy {
        (footprintSnapshot + evidenceSnapshot.keys).filterTo(LinkedHashSet()) { project(it).isBeen }
    }

    /** Fast derived [InkState] lookup in O(1) without per-call allocations. */
    fun inkStateOf(placeId: String): InkState = inkStateCache[placeId] ?: InkState.GHOST

    /** Full derived projection for [placeId]. */
    fun project(placeId: String): PlaceProjection {
        val rawEvidences = evidenceSnapshot[placeId]
        val activeEvidences = rawEvidences?.filter { it.active && it.placeId == placeId } ?: emptyList()
        val isBeenUncertain = isPartial && rawEvidences != null && activeEvidences.isEmpty() && placeId in footprintSnapshot
        val isBeen = if (rawEvidences != null) {
            // When evidence rows are present for this place, Been holds iff at least one survives.
            activeEvidences.isNotEmpty() || isBeenUncertain
        } else {
            placeId in footprintSnapshot
        }

        val episodes = wantSnapshot[placeId].orEmpty()
        val openEpisode = episodes
            .filter { it.isOpen && it.placeId == placeId }
            .maxWithOrNull(compareBy<WantEpisode> { it.wantedOn }.thenBy { it.wantedAtEpochMs ?: Long.MIN_VALUE }.thenBy { it.version }.thenBy { it.episodeId })

        val latestInkedDate = activeEvidences
            .mapNotNull { it.latestKnownDate }
            .maxOrNull()

        if (openEpisode == null) {
            return PlaceProjection(
                placeId = placeId,
                inkState = if (isBeen) InkState.INKED else InkState.GHOST,
                isBeen = isBeen,
                hasOpenWant = false,
                activeEvidenceCount = activeEvidences.size,
                latestInkedDate = latestInkedDate,
                openWantedOn = null,
                fulfilment = FulfilmentStatus.None,
                isBeenUncertain = isBeenUncertain,
            )
        }

        val fulfilment = evaluateFulfilment(openEpisode, activeEvidences)
        val hasOpenWant = fulfilment !is FulfilmentStatus.Fulfilled
        val inkState = when {
            isBeen && hasOpenWant -> InkState.GO_AGAIN
            isBeen && !hasOpenWant -> InkState.INKED
            !isBeen && hasOpenWant -> InkState.WANT
            else -> InkState.GHOST
        }

        return PlaceProjection(
            placeId = placeId,
            inkState = inkState,
            isBeen = isBeen,
            hasOpenWant = hasOpenWant,
            activeEvidenceCount = activeEvidences.size,
            latestInkedDate = latestInkedDate,
            openWantedOn = if (hasOpenWant && !openEpisode.wantedAtUncertain) openEpisode.wantedOn else null,
            fulfilment = fulfilment,
            isBeenUncertain = isBeenUncertain,
        )
    }

    /**
     * Retrospective Time Machine projection at [cutoff] (e.g. `YYYY-12-31`).
     *
     * Marks a place Been only if an active qualifying evidence is definitely on or before [cutoff].
     * Undated or boundary-crossing evidence is isolated in [HistoricalExploreProjection.uncertainBeenPlaceIds].
     */
    fun projectAt(cutoff: LocalDate): HistoricalExploreProjection {
        val definiteEvidencesByPlace = HashMap<String, List<PlaceEvidence>>()
        val uncertainBeen = LinkedHashSet<String>()
        val uncertainFulfilment = LinkedHashSet<String>()
        val uncertainWant = LinkedHashSet<String>()

        val allPlacesWithBeen = LinkedHashSet<String>()
        allPlacesWithBeen.addAll(evidenceSnapshot.keys)
        allPlacesWithBeen.addAll(footprintSnapshot)

        for (placeId in allPlacesWithBeen) {
            val raw = evidenceSnapshot[placeId]
            if (raw == null) {
                // Footprint-only Been without dated evidence cannot be placed at a specific cutoff.
                if (placeId in footprintSnapshot) {
                    uncertainBeen.add(placeId)
                }
                continue
            }
            val active = raw.filter { it.active && it.placeId == placeId }
            if (active.isEmpty()) {
                if (isPartial && placeId in footprintSnapshot) uncertainBeen.add(placeId)
                continue
            }

            val definite = active.filter { it.isDefinitelyOnOrBefore(cutoff) }
            if (definite.isNotEmpty()) {
                definiteEvidencesByPlace[placeId] = definite
            } else if (active.any { it.isUncertainAt(cutoff) }) {
                uncertainBeen.add(placeId)
            }
        }

        val historicalWantsByPlace = HashMap<String, List<WantEpisode>>()
        for ((placeId, episodes) in wantSnapshot) {
            val activeAtCutoff = ArrayList<WantEpisode>()
            val allActiveEvidences = evidenceSnapshot[placeId]?.filter { it.active && it.placeId == placeId }.orEmpty()
            val definiteEvidences = definiteEvidencesByPlace[placeId].orEmpty()

            for (ep in episodes) {
                if (ep.placeId != placeId) continue
                if (ep.wantedAtUncertain || (ep.closedOn == null && ep.closedAtEpochMs != null)) {
                    uncertainWant.add(placeId)
                    continue
                }
                if (ep.wantedOn > cutoff) continue
                if (ep.closedOn != null && ep.closedOn <= cutoff) continue


                // If explicit fulfilment points to an evidence whose occurrence is uncertain at cutoff,
                // record it in uncertainFulfilment rather than fabricating a historical placement.
                var adjustedExplicitId = ep.explicitFulfilmentEvidenceId
                if (adjustedExplicitId != null) {
                    val linked = allActiveEvidences.firstOrNull { it.evidenceId == adjustedExplicitId }
                    if (linked == null || linked.isDefinitelyAfter(cutoff)) {
                        adjustedExplicitId = null
                    } else if (linked.isUncertainAt(cutoff)) {
                        uncertainFulfilment.add(placeId)
                        adjustedExplicitId = null
                    } else if (definiteEvidences.none { it.evidenceId == adjustedExplicitId }) {
                        adjustedExplicitId = null
                    }
                }

                val historicalEpisode = ep.copy(
                    closedOn = null,
                    closedAtEpochMs = null,
                    explicitFulfilmentEvidenceId = adjustedExplicitId,
                )
                if (evaluateFulfilment(historicalEpisode, definiteEvidences) !is FulfilmentStatus.Fulfilled &&
                    allActiveEvidences.any {
                        !it.isDefinitelyAfter(cutoff) &&
                            evaluateChronology(it, ep) != EvidenceChronology.DOES_NOT_FULFIL &&
                            (it.isUncertainAt(cutoff) || evaluateChronology(it, ep) == EvidenceChronology.INDETERMINATE)
                    }
                ) {
                    uncertainFulfilment.add(placeId)
                }
                activeAtCutoff.add(historicalEpisode)
            }
            if (activeAtCutoff.isNotEmpty()) {
                historicalWantsByPlace[placeId] = activeAtCutoff
            }
        }

        return HistoricalExploreProjection(
            cutoff = cutoff,
            state = ExploreState(
                footprintBeenIds = definiteEvidencesByPlace.keys,
                evidencesByPlace = definiteEvidencesByPlace,
                wantEpisodesByPlace = historicalWantsByPlace,
                catalogueEdition = catalogueEdition,
                revision = revision,
                isPartial = isPartial,
                isStale = isStale,
            ),
            uncertainBeenPlaceIds = uncertainBeen,
            uncertainFulfilmentPlaceIds = uncertainFulfilment,
            uncertainWantPlaceIds = uncertainWant,
        )
    }

    companion object {
        val EMPTY = ExploreState()

        /**
         * Compares [evidence]'s actual occurrence interval against [want]'s bounds.
         *
         * - Definitely after start (and before explicit end, if any) -> [EvidenceChronology.FULFILS_AUTOMATICALLY].
         * - Definitely before start or after explicit end -> [EvidenceChronology.DOES_NOT_FULFIL].
         * - Undated, uncertain Want timestamp, same-day `EXACT_DAY`, or interval crossing boundary -> [EvidenceChronology.INDETERMINATE].
         */
        fun evaluateChronology(evidence: PlaceEvidence, want: WantEpisode): EvidenceChronology {
            if (!evidence.active || evidence.placeId != want.placeId) return EvidenceChronology.DOES_NOT_FULFIL
            if (want.wantedAtUncertain) return EvidenceChronology.INDETERMINATE
            if (evidence.precision == EvidencePrecision.UNKNOWN) return EvidenceChronology.INDETERMINATE

            // 1. Lower bound: must be definitely after Want start
            if (evidence.precision == EvidencePrecision.EXACT_INSTANT &&
                evidence.startEpochMs != null &&
                want.wantedAtEpochMs != null
            ) {
                val evStartMs = evidence.startEpochMs
                val evEndMs = evidence.endEpochMs ?: evStartMs
                if (evEndMs < want.wantedAtEpochMs) return EvidenceChronology.DOES_NOT_FULFIL
                if (evStartMs <= want.wantedAtEpochMs) return EvidenceChronology.INDETERMINATE
            } else {
                val evStart = evidence.startDate ?: return EvidenceChronology.INDETERMINATE
                val evEnd = evidence.endDate ?: evStart
                if (evEnd < want.wantedOn) return EvidenceChronology.DOES_NOT_FULFIL
                if (evStart <= want.wantedOn) return EvidenceChronology.INDETERMINATE
            }

            // 2. Upper bound: if Want has an explicit close, must be definitely before it
            if (want.closedAtEpochMs != null &&
                evidence.precision == EvidencePrecision.EXACT_INSTANT &&
                evidence.startEpochMs != null
            ) {
                val evStartMs = evidence.startEpochMs
                val evEndMs = evidence.endEpochMs ?: evStartMs
                if (evStartMs > want.closedAtEpochMs) return EvidenceChronology.DOES_NOT_FULFIL
                if (evEndMs >= want.closedAtEpochMs) return EvidenceChronology.INDETERMINATE
            } else if (want.closedOn != null) {
                val evStart = evidence.startDate ?: return EvidenceChronology.INDETERMINATE
                val evEnd = evidence.endDate ?: evStart
                if (evStart > want.closedOn) return EvidenceChronology.DOES_NOT_FULFIL
                if (evEnd >= want.closedOn) return EvidenceChronology.INDETERMINATE
            } else if (want.closedAtEpochMs != null) {
                return EvidenceChronology.INDETERMINATE
            }

            return EvidenceChronology.FULFILS_AUTOMATICALLY
        }

        /** Evaluates whether [want] is fulfilled by [activeEvidences] (explicit link or automatic). */
        fun evaluateFulfilment(want: WantEpisode, activeEvidences: List<PlaceEvidence>): FulfilmentStatus {
            val active = activeEvidences.filter { it.active && it.placeId == want.placeId }

            // 1. Explicit owner fulfilment link (valid only while that evidence is active and not definitely excluded).
            val explicitId = want.explicitFulfilmentEvidenceId
            if (explicitId != null) {
                val linked = active.firstOrNull { it.evidenceId == explicitId }
                if (linked != null && evaluateChronology(linked, want) != EvidenceChronology.DOES_NOT_FULFIL) {
                    return buildFulfilled(want, linked, explicit = true)
                }
            }

            // 2. Automatic fulfilment from active evidence definitely after Want start.
            var hasIndeterminate = false
            var bestAuto: PlaceEvidence? = null
            for (ev in active) {
                when (evaluateChronology(ev, want)) {
                    EvidenceChronology.FULFILS_AUTOMATICALLY -> {
                        if (bestAuto == null || compareEvidenceOrder(ev, bestAuto) < 0) {
                            bestAuto = ev
                        }
                    }
                    EvidenceChronology.INDETERMINATE -> hasIndeterminate = true
                    EvidenceChronology.DOES_NOT_FULFIL -> Unit
                }
            }

            return if (bestAuto != null) {
                buildFulfilled(want, bestAuto, explicit = false)
            } else {
                FulfilmentStatus.Open(
                    episodeId = want.episodeId,
                    hasIndeterminateEvidence = hasIndeterminate,
                )
            }
        }

        private fun buildFulfilled(
            want: WantEpisode,
            evidence: PlaceEvidence,
            explicit: Boolean,
        ): FulfilmentStatus.Fulfilled {
            val exactDay = when (evidence.precision) {
                EvidencePrecision.EXACT_DAY, EvidencePrecision.EXACT_INSTANT -> evidence.startDate
                else -> null
            }
            val durationDays = if (!want.wantedAtUncertain && exactDay != null && exactDay >= want.wantedOn) {
                (exactDay.toEpochDays() - want.wantedOn.toEpochDays()).toInt()
            } else {
                null
            }
            return FulfilmentStatus.Fulfilled(
                episodeId = want.episodeId,
                evidenceId = evidence.evidenceId,
                explicit = explicit,
                precision = evidence.precision,
                fulfilledOn = evidence.latestKnownDate,
                durationDays = durationDays,
            )
        }

        private fun compareEvidenceOrder(a: PlaceEvidence, b: PlaceEvidence): Int {
            val da = a.earliestKnownDate
            val db = b.earliestKnownDate
            if (da != null && db != null) {
                val cmp = da.compareTo(db)
                if (cmp != 0) return cmp
            } else if (da != null) {
                return -1
            } else if (db != null) {
                return 1
            }
            val ta = a.startEpochMs
            val tb = b.startEpochMs
            if (ta != null && tb != null) {
                val cmp = ta.compareTo(tb)
                if (cmp != 0) return cmp
            }
            return a.evidenceId.compareTo(b.evidenceId)
        }
    }
}

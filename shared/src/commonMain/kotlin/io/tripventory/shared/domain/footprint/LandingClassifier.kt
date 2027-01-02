package io.tripventory.shared.domain.footprint

/** Outcome of [LandingClassifier.decide]: the class plus the same-airport stay it was based on, when timed. */
data class LandingDecision(
    val landingClass: LandingClass,
    val stayMillis: Long? = null,
    /** Exact onward segment that proves the measured duration, not merely an equal clock. */
    val onwardFlightId: String? = null,
)

/**
 * The one pure landing classifier (`TV-371`, `RV-02`, `FP-02`), shared by the footprint, country reader/count, scenarios and offline.
 *
 * `COUNT`/`TRANSIT` override first. A timed landing at X looks at the user's chronologically next departure from any airport
 * (order: local date, UTC instant, ID) leaving at or after the arrival; none, or one from elsewhere, is a `STAY`; one from X
 * compares the stay with the threshold. If the landing or that onward flight has no instant, any other departure from X on
 * the arrival's local date is `TRANSIT`, otherwise `STAY`. Nothing is fabricated for missing times.
 *
 * Build once over the onward candidates (COMPLETED, DIVERTED and PLANNED flights; callers classify only the landed ones); each decision is then `O(log n)` plus a scan of
 * same-date departures.
 */
class LandingClassifier(candidates: List<FlightSegmentFact>, private val transitThresholdMinutes: Int) {
    // Coarse MONTH/YEAR flights have no exact day or clock time, so they never act as onward-departure evidence.
    private val departures = candidates.filterTo(ArrayList()) {
        it.precision == FlightPrecision.TIMED || it.precision == FlightPrecision.DATE_ONLY
    }
    private val origins = departures.mapTo(hashSetOf()) { it.departureAirportId }
    private val sorted by lazy { departures.apply { sortWith(onwardOrder) } }

    fun classify(f: FlightSegmentFact): LandingClass = decide(f).landingClass

    /** The class (override first) plus the measured same-airport stay, which is kept even when an override decides the class. */
    fun decide(f: FlightSegmentFact): LandingDecision {
        val natural = naturalDecision(f)
        return when (f.landingOverride) {
            LandingOverride.COUNT -> natural.copy(landingClass = LandingClass.STAY)
            LandingOverride.TRANSIT -> natural.copy(landingClass = LandingClass.TRANSIT)
            null -> natural
        }
    }

    private fun naturalDecision(f: FlightSegmentFact): LandingDecision {
        // Coarse historical flights (MONTH/YEAR) credit their airports, never a country without an explicit COUNT override or other qualifying stay evidence.
        if (f.precision == FlightPrecision.MONTH || f.precision == FlightPrecision.YEAR) {
            return LandingDecision(LandingClass.TRANSIT, stayMillis = null)
        }
        // Both timed and date-only transit require a departure from this airport.
        // If none exists, there is no measured stay either. Otherwise retain the
        // global order: an intervening departure elsewhere can change the result.
        if (f.arrivalAirportId !in origins) return LandingDecision(LandingClass.STAY)
        val sorted = this.sorted
        val start = firstOnOrAfter(sorted, f.arriveLocalDate)
        // This is a per-flight hot path: skip the same ordered candidates without
        // allocating a range sequence, mapper and iterator for each landing.
        var next = start
        while (next < sorted.size && (sorted[next].id == f.id || leavesBefore(sorted[next], f))) next++
        if (next == sorted.size) return LandingDecision(LandingClass.STAY)
        val onward = sorted[next]
        val arrive = f.arriveInstant()
        val depart = onward.departInstant()
        if (arrive != null && depart != null) {
            if (onward.departureAirportId != f.arrivalAirportId) return LandingDecision(LandingClass.STAY)
            val stay = depart - arrive
            val cls = if (stay >= transitThresholdMinutes * MILLIS_PER_MINUTE) LandingClass.STAY else LandingClass.TRANSIT
            return LandingDecision(cls, stay, onward.id)
        }
        var i = start
        while (i < sorted.size && sorted[i].departLocalDate == f.arriveLocalDate) {
            val g = sorted[i++]
            if (g.id != f.id && g.departureAirportId == f.arrivalAirportId && !leavesBefore(g, f)) return LandingDecision(LandingClass.TRANSIT)
        }
        return LandingDecision(LandingClass.STAY)
    }

    private fun firstOnOrAfter(sorted: List<FlightSegmentFact>, date: kotlinx.datetime.LocalDate): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid].departLocalDate < date) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun leavesBefore(g: FlightSegmentFact, f: FlightSegmentFact): Boolean {
        val d = g.departInstant()
        val a = f.arriveInstant()
        return d != null && a != null && d < a
    }

    private fun FlightSegmentFact.departInstant() = departUtcMs
    private fun FlightSegmentFact.arriveInstant() = arriveUtcMs

    companion object {
        private const val MILLIS_PER_MINUTE = 60_000L
        private val onwardOrder = compareBy<FlightSegmentFact>({ it.departLocalDate }, { it.departUtcMs ?: Long.MAX_VALUE }, { it.id })
    }
}

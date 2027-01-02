package io.tripventory.shared.domain.timeline

/** Three answers, never a percentage: the evidence is not calibrated as a probability. */
enum class TimelineEvidence { STRONG, REVIEW, SKIPPED }

enum class TimelineReason {
    LONG_STAY, SHORT_STOP, FROM_TRACE, FEW_POSITIONS, AIRPORT_TRANSIT, AIRPORT_ONLY, ON_BOARD, PORT_CALL, NEAR_BORDER, GPS_JUMP,
    SOURCES_DISAGREE, LOW_CONFIDENCE, AT_SEA,
    /** Claims about a place rather than a stay. */
    IN_CITY, ON_ISLAND, NEAR_ISLAND, NEAR_POINT, NEIGHBOUR, CONFIRMED, REJECTED,
}

enum class TimelineOrigin { VISIT, TRACE }

/** Why a place never appears by itself: no camera, name, route or picture points there. */
enum class TimelinePrivacy { HOME, WORK, ROUTINE, RECENT }

/**
 * One stay after everything Google wrote about it has been joined. [id] comes from the time and place, so it is the same
 * whichever file or order the stay came from. Country and places are worked out separately: an unsure sight does not make
 * the country unsure.
 */
data class TimelineStay(
    val id: String, val start: TimelineMoment, val end: TimelineMoment, val lat: Double, val lon: Double,
    val origin: TimelineOrigin, val evidence: TimelineEvidence, val reasons: Set<TimelineReason>,
    val positions: Int, val country: String?, val countryCertain: Boolean, val shore: Int?,
    val privacy: TimelinePrivacy? = null, val sources: Set<Int> = setOf(0),
    /** Smaller places Google saw inside this stay. */
    val inside: List<Pair<Double, Double>> = emptyList(),
) {
    val minutes: Int get() = ((end.epoch - start.epoch) / 60).toInt()
    val month: Int? get() = start.month
}

/** One ride, walk or crossing with its interruptions joined. [mode] is null when the class did not hold up. */
data class TimelineLeg(
    val id: String, val start: TimelineMoment, val end: TimelineMoment, val mode: TimelineMode?, val claimed: TimelineMode?,
    val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double, val sources: Set<Int> = setOf(0),
) {
    val meters: Double get() = TimelineGeo.meters(fromLat, fromLon, toLat, toLon)
}

enum class TimelineCoverage { DETAILED, VISITS, WEAK, NONE }
data class TimelineCoverageMonth(val month: Int, val coverage: TimelineCoverage)

/** A circle nothing may come near. Home, work and places the person draws. */
data class TimelineZone(val lat: Double, val lon: Double, val meters: Double, val privacy: TimelinePrivacy? = null) {
    fun holds(lat: Double, lon: Double, margin: Double = 0.0) = TimelineGeo.within(this.lat, this.lon, lat, lon, meters + margin)
}

/** The single result of reading: the film, the list and the import are views of it, and none of them reads the file again. */
class TimelineHistory(
    val stays: List<TimelineStay>, val legs: List<TimelineLeg>, val samples: TimelineSamples, val hints: List<TimelineTripHint>,
    val coverage: List<TimelineCoverageMonth>, val zones: List<TimelineZone>, val homeCountries: Set<String>,
    val rejected: Map<TimelineReject, Int>, val records: Int, val visitsRead: Int, val sourceCount: Int, val atlasVersion: String,
    /** Latest decoded visit, movement or raw position across all input files, not just inferred stays. */
    val latestRawEpoch: Long? = null,
) {
    val first: TimelineMoment? = (stays.map { it.start } + legs.map { it.start }).minOrNull()
    val last: TimelineMoment? = (stays.map { it.end } + legs.map { it.end }).maxByOrNull { it.epoch }
    val privacyCutoffEpoch: Long? = (latestRawEpoch ?: listOfNotNull(last?.epoch, samples.takeIf { it.size > 0 }?.let { it.epoch(it.size - 1) }).maxOrNull())?.minus(48 * TimelineMoment.HOUR)
    private val byId = stays.associateBy { it.id }
    fun stay(id: String) = byId[id]
    val legById = legs.associateBy { it.id }
    /** Stays Google did not list and the positions alone revealed. */
    val recovered: List<TimelineStay> get() = stays.filter { it.origin == TimelineOrigin.TRACE && it.evidence != TimelineEvidence.SKIPPED }
}

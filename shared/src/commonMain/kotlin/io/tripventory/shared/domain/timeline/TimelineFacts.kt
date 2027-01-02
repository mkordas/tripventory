package io.tripventory.shared.domain.timeline

/** One catalogue place and the stays that speak for it. */
data class TimelineClaim(
    val place: TimelinePlace, val evidence: TimelineEvidence, val reasons: Set<TimelineReason>, val stays: List<TimelineStay>, val meters: Int,
) { val id: String get() = place.id; val kind: TimelinePlaceKind get() = place.kind }

data class TimelineCountry(val key: String, val evidence: TimelineEvidence, val stays: List<TimelineStay>, val home: Boolean) {
    val first: TimelineStay get() = stays.first()
}

/** One journey: the stays between two returns to the base, or between two long breaks when there is no base. */
data class TimelineChapter(val id: String, val stays: List<TimelineStay>, val countries: List<String>, val places: List<String>) {
    val start: TimelineMoment get() = stays.first().start
    val end: TimelineMoment get() = stays.maxOf { it.end }
}

/**
 * Everything that may be shown and counted after the decisions of the person, worked out from nothing but the history and
 * those decisions. The film, its figures, its covers and the lists read the same object, so their sums cannot differ.
 */
class TimelineFacts(val history: TimelineHistory, private val atlas: TimelineAtlas, val edits: TimelineEdits) {
    private fun answer(id: String) = edits.answers[id]
    private val nearby = HashMap<String, List<TimelinePlaceHit>>()

    /** Places a stay may speak for, over all smaller places Google saw inside it. */
    private fun hits(stay: TimelineStay): List<TimelinePlaceHit> = nearby.getOrPut(stay.id) {
        (listOf(stay.lat to stay.lon) + stay.inside).flatMap { (lat, lon) -> TimelinePlaceKind.entries.flatMap { atlas.near(lat, lon, it) } }
            .groupBy { it.place.id }.map { (_, same) -> same.minBy { it.meters } }.sortedWith(compareBy({ it.meters }, { it.place.id }))
    }

    private fun inRange(at: TimelineMoment): Boolean {
        val month = at.month ?: TimelineMoment.monthAt(at.epoch)
        return (edits.from == null || month >= edits.from) && (edits.to == null || month <= edits.to)
    }

    private fun silent(from: TimelineMoment, to: TimelineMoment) = edits.hiddenMonths.isNotEmpty() &&
        ((from.month ?: TimelineMoment.monthAt(from.epoch))..(to.month ?: TimelineMoment.monthAt(to.epoch))).any { it in edits.hiddenMonths }

    /** What a position can prove about one place. Being near a point of a World Heritage property is a hint, never a visit. */
    private fun judge(stay: TimelineStay, hit: TimelinePlaceHit, all: List<TimelinePlaceHit>): Pair<TimelineEvidence, TimelineReason> {
        val rival = all.filter { it.place.kind == hit.place.kind && it.place.id != hit.place.id }.minOfOrNull { it.meters }
        return when (hit.place.kind) {
            TimelinePlaceKind.CITY -> if (rival != null && rival < hit.meters) TimelineEvidence.SKIPPED to TimelineReason.NEIGHBOUR else TimelineEvidence.STRONG to TimelineReason.IN_CITY
            // The outlines leave small islands out. With no land drawn around, the only island in reach is where the person stood.
            TimelinePlaceKind.ISLAND -> if (rival == null && stay.shore == null) TimelineEvidence.STRONG to TimelineReason.ON_ISLAND else TimelineEvidence.REVIEW to TimelineReason.NEAR_ISLAND
            else -> TimelineEvidence.REVIEW to if (rival != null && rival < hit.meters * 2) TimelineReason.NEIGHBOUR else TimelineReason.NEAR_POINT
        }
    }

    /** Land masses small enough to be an island of the catalogue, by the shore its point stands on. */
    private val islands: Map<Int, List<TimelinePlace>> by lazy { atlas.islands().mapNotNull { p -> atlas.shore(p.lat, p.lon)?.let { it to p } }.groupBy({ it.first }, { it.second }).filterValues { it.size == 1 } }

    /** Stays in the range that did not turn out to be a flight, a change of planes or an error. Corrections count, hiding does not. */
    val considered: List<TimelineStay> = history.stays.filter { inRange(it.start) && answer(it.id) != false && (it.evidence != TimelineEvidence.SKIPPED || answer(it.id) == true) }
        .map { if (answer(it.id) == true) it.copy(evidence = TimelineEvidence.STRONG, reasons = it.reasons + TimelineReason.CONFIRMED) else it }

    val claims: List<TimelineClaim> = run {
        class Found(val place: TimelinePlace, var evidence: TimelineEvidence, val reasons: MutableSet<TimelineReason>, val stays: MutableList<TimelineStay>, var meters: Double)
        val found = LinkedHashMap<String, Found>()
        for (stay in considered) {
            val all = hits(stay)
            val onIsland = stay.shore?.let { islands[it] }?.single()
            val rows = all.filter { it.place.id != onIsland?.id }.map { Triple(it.place, it.meters, judge(stay, it, all)) } +
                listOfNotNull(onIsland?.let { Triple(it, 0.0, TimelineEvidence.STRONG to TimelineReason.ON_ISLAND) })
            for ((place, meters, verdict) in rows) {
                val answered = answer(place.id)
                if (answered == false || verdict.first == TimelineEvidence.SKIPPED && answered != true) continue
                val evidence = if (answered == true) TimelineEvidence.STRONG else maxOf(verdict.first, stay.evidence)
                val f = found.getOrPut(place.id) { Found(place, evidence, linkedSetOf(), mutableListOf(), meters) }
                f.evidence = minOf(f.evidence, evidence); f.meters = minOf(f.meters, meters); f.stays += stay
                f.reasons += verdict.second
                if (answered == true) f.reasons += TimelineReason.CONFIRMED
            }
        }
        found.values.map { TimelineClaim(it.place, it.evidence, it.reasons, it.stays, it.meters.toInt()) }
    }

    /** Close to a border the nearest known city, or a place the person confirmed, tells the side. */
    private fun countryOf(stay: TimelineStay): Pair<String?, Boolean> {
        val confirmed = hits(stay).firstOrNull { answer(it.place.id) == true && it.place.countries.size == 1 }
        if (confirmed != null) return confirmed.place.countries.single() to true
        val key = stay.country ?: return null to false
        if (stay.countryCertain) return key to true
        val city = hits(stay).filter { it.place.kind == TimelinePlaceKind.CITY && it.meters < 2_500 }.let { c -> c.singleOrNull() ?: c.takeIf { it.size > 1 && it[0].meters * 2 < it[1].meters }?.first() }
        if (city != null && city.place.countries.size == 1) return city.place.countries.single() to true
        return key to false
    }
    private val located: Map<String, Pair<String?, Boolean>> = considered.associate { it.id to countryOf(it) }

    /** Countries with the evidence for each, before anything is hidden. */
    val allCountries: List<TimelineCountry> = considered.mapNotNull { s -> located.getValue(s.id).first?.let { it to s } }.groupBy({ it.first }, { it.second })
        .mapNotNull { (key, stays) ->
            val answered = answer(COUNTRY + key)
            if (answered == false) return@mapNotNull null
            val proof = stays.filter { s -> located.getValue(s.id).second && (s.evidence == TimelineEvidence.STRONG || hits(s).any { answer(it.place.id) == true }) }
            val strong = answered == true || proof.isNotEmpty()
            TimelineCountry(key, if (strong) TimelineEvidence.STRONG else TimelineEvidence.REVIEW, if (proof.isNotEmpty()) proof else stays, key in history.homeCountries)
        }.sortedWith(compareBy({ it.first.start.epoch }, { it.key }))

    private fun recent(stay: TimelineStay) = stay.privacy == TimelinePrivacy.RECENT ||
        history.privacyCutoffEpoch?.let { stay.end.epoch >= it } == true

    private fun hidden(stay: TimelineStay) = recent(stay) || stay.id in edits.hiddenStays || located[stay.id]?.first in edits.hiddenCountries ||
        edits.hiddenZones.any { zone -> zone.holds(stay.lat, stay.lon) || stay.inside.any { zone.holds(it.first, it.second) } } ||
        silent(stay.start, stay.end) ||
        // Hiding a city or island must suppress other claims attached to that same stay too.
        edits.hiddenPlaces.isNotEmpty() && hits(stay).any { it.place.id in edits.hiddenPlaces }

    /** Stays the film may come close to. */
    val open: List<TimelineStay> = considered.filter { it.evidence == TimelineEvidence.STRONG && it.privacy == null && !hidden(it) && it.inside.none { p -> private(p.first, p.second) } }
    private val base = considered.filter { it.privacy == TimelinePrivacy.HOME }

    val chapters: List<TimelineChapter>
    /** The chapter of each stay, for the lists and the import. */
    val chapterOf: Map<String, String>

    init {
        val away = considered.filter { it.evidence == TimelineEvidence.STRONG && it.privacy != TimelinePrivacy.HOME && it.privacy != TimelinePrivacy.WORK && it.privacy != TimelinePrivacy.ROUTINE && !aroundHome(it) }
        val groups = mutableListOf<MutableList<TimelineStay>>()
        var b = 0
        away.forEach { s ->
            val last = groups.lastOrNull()?.last()
            var home = false
            while (b < base.size && base[b].start.epoch < s.start.epoch) { if (last != null && base[b].end.epoch > last.end.epoch && base[b].minutes >= 240) home = true; b++ }
            val pause = last?.let { s.start.epoch - it.end.epoch } ?: 0
            val apart = last != null && !TimelineGeo.within(last.lat, last.lon, s.lat, s.lon, 300_000.0)
            val hinted = last != null && history.hints.any { it.start.epoch <= last.end.epoch && it.end.epoch >= s.start.epoch }
            val cut = last != null && (home || pause > 10 * TimelineMoment.DAY || pause > 4 * TimelineMoment.DAY && apart && !hinted ||
                // Without a base a long stay ends one journey and the move after it begins the next.
                base.isEmpty() && apart && last.minutes > 14 * 24 * 60)
            if (last == null || s.id in edits.splits || cut && s.id !in edits.joins) groups += mutableListOf(s) else groups.last() += s
        }
        val byStay = claims.flatMap { c -> c.stays.map { it.id to c } }.groupBy({ it.first }, { it.second })
        chapters = groups.map { g -> TimelineChapter(g.first().id, g, g.mapNotNull { located.getValue(it.id).first }.distinct(),
            g.flatMap { s -> byStay[s.id].orEmpty().filter { it.evidence == TimelineEvidence.STRONG } }.groupingBy { it.id }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key }) }
        chapterOf = chapters.flatMap { c -> c.stays.map { it.id to c.id } }.toMap()
    }

    private fun aroundHome(stay: TimelineStay) = history.zones.any { it.privacy == TimelinePrivacy.HOME && it.holds(stay.lat, stay.lon, 30_000.0) }

    val chapter: TimelineChapter? = edits.chapter?.let { id -> chapters.firstOrNull { it.id == id } }
    private val inChapter: Set<String>? = chapter?.stays?.mapTo(hashSetOf()) { it.id }
    private fun chosen(stay: TimelineStay) = inChapter == null || stay.id in inChapter

    /** What the film counts and colours. Only proven countries; the home country counts and is never approached. */
    val countries: List<TimelineCountry> = allCountries.filter { it.evidence == TimelineEvidence.STRONG && it.key !in edits.hiddenCountries }
        .mapNotNull { c -> c.stays.filter { chosen(it) && !hidden(it) }.takeIf { it.isNotEmpty() }?.let { c.copy(stays = it) } }.sortedWith(compareBy({ it.first.start.epoch }, { it.key }))
    val countryKeys: Set<String> = countries.mapTo(hashSetOf()) { it.key }
    val filmStays: List<TimelineStay> = open.filter { chosen(it) && located.getValue(it.id).first in countryKeys }
    private val filmIds = filmStays.mapTo(hashSetOf()) { it.id }

    /** An older ambiguous stay does not become proof just because a recent stay proved the same place. */
    internal fun provenAt(claim: TimelineClaim, stay: TimelineStay): Boolean {
        if (answer(claim.id) == true) return true
        if (stay.evidence != TimelineEvidence.STRONG) return false
        if (stay.shore?.let { islands[it] }?.single()?.id == claim.id) return true
        val all = hits(stay)
        return all.firstOrNull { it.place.id == claim.id }?.let { judge(stay, it, all).first == TimelineEvidence.STRONG } == true
    }

    /** Places the film may name, each with the independently proven stays that remain. */
    val places: List<TimelineClaim> = if (edits.countriesOnly) emptyList() else claims.filter { c ->
        c.evidence == TimelineEvidence.STRONG && c.id !in edits.hiddenPlaces &&
            c.place.lats.indices.none { i -> private(c.place.lats[i], c.place.lons[i]) }
    }.mapNotNull { c -> c.stays.filter { it.id in filmIds && provenAt(c, it) }.takeIf { it.isNotEmpty() }?.let { c.copy(stays = it) } }
    /** Counted places include routine ones of the person: a number points nowhere. */
    fun count(kind: TimelinePlaceKind): Int = if (edits.countriesOnly) 0 else claims.count { c ->
        c.kind == kind && c.evidence == TimelineEvidence.STRONG && c.id !in edits.hiddenPlaces &&
            c.stays.any { chosen(it) && !hidden(it) && provenAt(c, it) }
    }

    fun isCountry(place: TimelinePlace) = atlas.isCountry(place)
    fun countryKey(stay: TimelineStay): String? = located[stay.id]?.first

    private fun private(lat: Double, lon: Double, margin: Double = 400.0) = history.zones.any { it.holds(lat, lon, margin) } || edits.hiddenZones.any { it.holds(lat, lon, margin) }

    // There is no exact boundary for a hidden country or place in this offline
    // analysis. A route may cross it even with safe endpoints. Withdraw movement
    // geometry whenever the user explicitly hides a spatial item.
    private val spatialRedaction = edits.hiddenCountries.isNotEmpty() || edits.hiddenPlaces.isNotEmpty() ||
        edits.hiddenStays.isNotEmpty() || edits.hiddenZones.isNotEmpty()

    /**
     * Conservative proof that a geographic path cannot enter a private circle.
     * Each point along a geographic segment is within the latitude+longitude
     * upper bound of one endpoint (triangle inequality). Ambiguous seam paths
     * are withheld. No exact private point leaves the analysis.
     */
    fun safePath(points: List<Pair<Double, Double>>): Boolean {
        if (points.isEmpty() || points.any { private(it.first, it.second, 600.0) }) return false
        if (points.size == 1) return true
        if (spatialRedaction) return false
        val zones = history.zones
        return points.zipWithNext().all { (a, b) ->
            val lon = kotlin.math.abs(a.second - b.second)
            if (lon >= 180.0) return@all false
            val bound = (kotlin.math.abs(a.first - b.first) + lon) * 112_000.0
            zones.all { z ->
                val nearest = minOf(TimelineGeo.meters(z.lat, z.lon, a.first, a.second), TimelineGeo.meters(z.lat, z.lon, b.first, b.second))
                nearest > z.meters + 600.0 + bound
            }
        }
    }

    /**
     * The renderer joins projected points rather than drawing an exact geographic
     * segment. Its latitude is monotonic between the endpoints; if a private
     * circle intersects that latitude band, exact exclusion is unproven, so
     * withhold the line (or a marker drawn at its projected midpoint).
     */
    fun safeDrawnLine(points: List<Pair<Double, Double>>): Boolean = safePath(points) &&
        points.zipWithNext().all { (a, b) ->
            history.zones.all { z ->
                val margin = (z.meters + 600.0) / 110_000.0
                z.lat + margin < minOf(a.first, b.first) || z.lat - margin > maxOf(a.first, b.first)
            }
        }

    /** Rides between two places that may be shown, with the icon the person chose. */
    val legs: List<TimelineLeg> = if (edits.countriesOnly || spatialRedaction) emptyList() else history.legs.filter { l ->
        inRange(l.start) && !silent(l.start, l.end) && answer(l.id) != false && safePath(listOf(l.fromLat to l.fromLon, l.toLat to l.toLon)) &&
            (chapter == null || l.start.epoch >= chapter.start.epoch - TimelineMoment.DAY && l.end.epoch <= chapter.end.epoch + TimelineMoment.DAY) &&
            listOf(atlas.country(l.fromLat, l.fromLon)?.key, atlas.country(l.toLat, l.toLon)?.key).none { it != null && it in edits.hiddenCountries } &&
            // The way to where the person is now says where that is.
            (history.privacyCutoffEpoch?.let { l.end.epoch < it } ?: true)
    }.map { l -> l.copy(mode = if (answer(l.id) == true) l.mode ?: l.claimed else l.mode) }
    /** The icon shown for a leg; null draws none. The fact behind it stays as it is. */
    fun icon(leg: TimelineLeg): TimelineMode? = if (!edits.transport) null else if (leg.id in edits.icons) edits.icons[leg.id] else leg.mode

    /** The recorded line of a leg, already cut near private places and at both of its ends. Empty when a gap breaks it. */
    fun trail(leg: TimelineLeg): List<Pair<Double, Double>> {
        val s = history.samples
        val line = ArrayList<Pair<Double, Double>>()
        var before = 0L
        var i = s.from(leg.start.epoch)
        while (i < s.size && s.epoch(i) <= leg.end.epoch) {
            if ((s.accuracy(i) ?: 0) <= 60) {
                if (line.isNotEmpty() && s.epoch(i) - before > 6 * 60) return emptyList()
                before = s.epoch(i)
                if (line.isEmpty() || !TimelineGeo.within(line.last().first, line.last().second, s.lat(i), s.lon(i), 8.0)) line += s.lat(i) to s.lon(i)
            }
            i++
        }
        if (line.size < 12 || !safeDrawnLine(line)) return emptyList()
        // The first and last 250 m are left out before anything is simplified.
        fun trim(from: List<Pair<Double, Double>>) = from.dropWhile { TimelineGeo.within(from.first().first, from.first().second, it.first, it.second, 250.0) }
        return trim(trim(line).reversed().takeIf { it.isNotEmpty() } ?: return emptyList()).reversed().takeIf { it.size >= 8 && safeDrawnLine(it) } ?: emptyList()
    }

    /** Months for the range title. A night at home on New Year's Eve does not make the film a film of two years. */
    val months: List<Int> get() = countries.flatMap { it.stays }.let { all -> all.filter { it.privacy == null }.ifEmpty { all } }.map { it.month ?: TimelineMoment.monthAt(it.start.epoch) }
    val years: IntRange? get() = months.ifEmpty { null }?.let { it.min() / 12..it.max() / 12 }

    companion object { const val COUNTRY = "country:" }
}

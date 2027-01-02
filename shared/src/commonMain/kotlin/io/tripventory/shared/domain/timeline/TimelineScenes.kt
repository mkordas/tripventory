package io.tripventory.shared.domain.timeline

enum class TimelineSceneKind { PLACE, CROSSING, DAY, RETURN, TRAIL, RECORD }

/** Superlatives that are worked out exactly on the visited places, and only said for the chosen range. */
enum class TimelineRecordKind { FARTHEST_PAIR, NORTHERNMOST, COUNTRIES_WEEK, MODES_DAY, LONGEST_RETURN, HERITAGE_TRIP }

/** The reason for a scene, for people: "the only ferry of this journey". */
enum class TimelineWhy { ONLY_CROSSING, CROSSING, ISLAND, HERITAGE, LONGEST_STAY, MANY_MODES, CAME_BACK, WELL_RECORDED, RECORD, PINNED }

/**
 * One thing worth showing, with what it says and where it points. [points] are the only positions the painter ever gets:
 * they have passed the privacy rules, and a place is given by its catalogue point and not by where the person stood.
 */
data class TimelineScene(
    val id: String, val kind: TimelineSceneKind, val at: Long, val month: Int?, val score: Double, val why: TimelineWhy,
    val countries: List<String>, val place: String? = null, val chapter: String? = null,
    val modes: List<TimelineMode> = emptyList(), val points: List<Pair<Double, Double>> = emptyList(),
    /** [points] are a recorded way, not just its two ends. Without it nothing moves along the map. */
    val traced: Boolean = false,
    val record: TimelineRecordKind? = null, val value: Int = 0, val monthBefore: Int? = null,
    /** Catalogue places at the two ends of a crossing, as far as they are known. */
    val ends: List<String> = emptyList(),
    /** Stays and legs behind the scene. They stay in the analysis and are never part of the plan. */
    val proof: List<String> = emptyList(),
)

/** The first two seconds. The number is never one that the last picture gives away. */
enum class TimelineHookKind { TRANSFER, FARTHEST, ISLANDS, MODES_DAY, COUNTRIES_DAYS, RETURN, MAP }
data class TimelineHook(val kind: TimelineHookKind, val a: Int = 0, val b: Int = 0, val modes: List<TimelineMode> = emptyList(), val countries: List<String> = emptyList(), val points: List<Pair<Double, Double>> = emptyList())

/** Finds what can honestly be said about a history. Every claim here is checked against the same [TimelineFacts]. */
class TimelineSceneFinder(private val facts: TimelineFacts) {
    private val stays = facts.filmStays
    private val byStay = facts.places.flatMap { c -> c.stays.map { it.id to c } }.groupBy({ it.first }, { it.second })
    private fun point(c: TimelineClaim): Pair<Double, Double> = c.stays.first().let { s -> c.place.lats.indices.minBy { TimelineGeo.meters(s.lat, s.lon, c.place.lats[it], c.place.lons[it]) }.let { c.place.lats[it] to c.place.lons[it] } }
    /** On an island the dot stands in the town of the stay, not in the middle of the island. */
    private fun spot(c: TimelineClaim): Pair<Double, Double> = if (c.kind != TimelinePlaceKind.ISLAND) point(c) else
        c.stays.flatMap { byStay[it.id].orEmpty() }.firstOrNull { it.kind == TimelinePlaceKind.CITY }?.let(::point) ?: point(c)
    private fun country(c: TimelineClaim) = facts.countryKey(c.stays.first())
    private fun months(s: TimelineStay) = s.month

    private val scenes0: List<TimelineScene> by lazy { if (facts.edits.countriesOnly) emptyList() else places() + crossings() + days() + returns() + trails() + records() }
    val scenes: List<TimelineScene> by lazy { scenes0.distinctBy { it.id }.sortedWith(compareBy({ it.at }, { it.id })) }

    private fun places(): List<TimelineScene> = facts.places.mapNotNull { c ->
        val first = c.stays.first()
        val key = country(c) ?: return@mapNotNull null
        val minutes = c.stays.sumOf { it.minutes.coerceAtMost(3 * 24 * 60) }
        val base = when (c.kind) { TimelinePlaceKind.ISLAND -> if (facts.isCountry(c.place)) 1.2 else 3.2; TimelinePlaceKind.UNESCO -> 3.0; TimelinePlaceKind.PARK -> 2.6; TimelinePlaceKind.SIGHT -> 2.4; TimelinePlaceKind.CITY -> 1.6 }
        TimelineScene("p:${c.id}", TimelineSceneKind.PLACE, first.start.epoch, months(first), base + minOf(1.0, minutes / 2_880.0),
            when (c.kind) { TimelinePlaceKind.ISLAND -> TimelineWhy.ISLAND; TimelinePlaceKind.UNESCO -> TimelineWhy.HERITAGE; else -> TimelineWhy.LONGEST_STAY },
            listOf(key), c.id, facts.chapterOf[first.id], points = listOf(spot(c)), proof = c.stays.map { it.id })
    }

    /** What is shown of the ends of a ride: the nearest catalogue place, never the recorded position. */
    private fun anchor(lat: Double, lon: Double): Pair<Double, Double> = ((lat * 50).toInt() / 50.0) to ((lon * 50).toInt() / 50.0)

    private fun chapterAt(epoch: Long) = facts.chapters.firstOrNull { epoch >= it.start.epoch - TimelineMoment.DAY && epoch <= it.end.epoch + TimelineMoment.DAY }?.id

    private fun crossings(): List<TimelineScene> {
        val ferries = facts.legs.filter { it.mode == TimelineMode.FERRY && it.meters > 1_500 }
        val perTrip = ferries.groupingBy { chapterAt(it.start.epoch) }.eachCount()
        // A line to the island and back is one crossing.
        return ferries.distinctBy { l -> listOf(anchor(l.fromLat, l.fromLon), anchor(l.toLat, l.toLon)).sortedWith(compareBy({ it.first }, { it.second })) }.mapNotNull { l ->
            val keys = keysOf(l) ?: return@mapNotNull null
            val chapter = chapterAt(l.start.epoch)
            val way = facts.trail(l).ifEmpty { null }
            val points = way ?: listOf(anchor(l.fromLat, l.fromLon), anchor(l.toLat, l.toLon))
            if (!facts.safeDrawnLine(points)) return@mapNotNull null
            TimelineScene("c:${l.id}", TimelineSceneKind.CROSSING, l.start.epoch, l.start.month, 2.5 + minOf(1.0, l.meters / 150_000), if (perTrip[chapter] == 1) TimelineWhy.ONLY_CROSSING else TimelineWhy.CROSSING,
                keys, chapter = chapter, modes = listOfNotNull(facts.icon(l)), points = points, traced = way != null,
                ends = listOfNotNull(end(l.fromLat, l.fromLon), end(l.toLat, l.toLon)).distinct(), proof = listOf(l.id))
        }
    }

    /** The place of the nearest stay by a port. An island says more about a crossing than its town. */
    private fun end(lat: Double, lon: Double): String? = stays.filter { TimelineGeo.within(it.lat, it.lon, lat, lon, 40_000.0) }.sortedBy { TimelineGeo.meters(it.lat, it.lon, lat, lon) }
        .firstNotNullOfOrNull { s -> byStay[s.id].orEmpty().filter { !facts.isCountry(it.place) }.minByOrNull { if (it.kind == TimelinePlaceKind.ISLAND) 0 else if (it.kind == TimelinePlaceKind.CITY) 1 else 2 }?.id }

    private fun keysOf(l: TimelineLeg): List<String>? = listOf(l.fromLat to l.fromLon, l.toLat to l.toLon).mapNotNull { (a, b) -> stays.filter { TimelineGeo.within(it.lat, it.lon, a, b, 60_000.0) }.minByOrNull { TimelineGeo.meters(it.lat, it.lon, a, b) }?.let(facts::countryKey) }
        .distinct().filter { it in facts.countryKeys }.ifEmpty { null }

    /** Rides that follow each other without a break and in the same places. */
    private val chains: List<List<TimelineLeg>> by lazy {
        val out = mutableListOf<MutableList<TimelineLeg>>()
        facts.legs.filter { it.mode != null }.forEach { l ->
            val last = out.lastOrNull()?.last()
            if (last != null && l.start.epoch - last.end.epoch in -120..75 * 60 && TimelineGeo.within(last.toLat, last.toLon, l.fromLat, l.fromLon, 1_500.0)) out.last() += l else out += mutableListOf(l)
        }
        out
    }

    private fun days(): List<TimelineScene> {
        val perDay = chains.flatMap { chain -> chain.groupBy { it.start.day }.mapNotNull { (day, legs) -> if (day == null || legs.any { it.end.day != day }) null else day to legs } }
        return perDay.mapNotNull { (_, legs) ->
            val modes = legs.mapNotNull { facts.icon(it) }.fold(mutableListOf<TimelineMode>()) { list, m -> if (list.lastOrNull() != m) list += m; list }
            val kinds = modes.toSet()
            // Walking to the car is not a journey, and neither is the way to work.
            if (kinds.size < 3 || kinds.none { it != TimelineMode.CAR && it != TimelineMode.WALK } || legs.sumOf { it.meters } < 15_000) return@mapNotNull null
            val keys = legs.flatMap { keysOf(it).orEmpty() }.distinct().ifEmpty { return@mapNotNull null }
            val points = (listOf(legs.first().let { anchor(it.fromLat, it.fromLon) }) + legs.map { anchor(it.toLat, it.toLon) }).distinct()
            if (!facts.safePath(points)) return@mapNotNull null
            TimelineScene("d:${legs.first().id}", TimelineSceneKind.DAY, legs.first().start.epoch, legs.first().start.month, 3.0 + kinds.size * .35, TimelineWhy.MANY_MODES, keys,
                chapter = chapterAt(legs.first().start.epoch), modes = modes.take(7), points = points, value = kinds.size, proof = legs.map { it.id })
        }.sortedByDescending { it.score }.take(12)
    }

    /** Two separate journeys to the same place, with known days on both sides. */
    private fun returns(): List<TimelineScene> {
        if (!facts.edits.returns) return emptyList()
        fun visits(list: List<TimelineStay>) = list.groupBy { facts.chapterOf[it.id] }.filterKeys { it != null }.values.sortedBy { it.first().start.epoch }
        val cities = facts.places.filter { it.kind == TimelinePlaceKind.CITY || it.kind == TimelinePlaceKind.ISLAND }.mapNotNull { c -> pair(visits(c.stays))?.let { (a, b, n) -> scene("r:${c.id}", listOfNotNull(country(c)), c.id, point(c), a, b, n) } }
        val countries = facts.countries.filter { !it.home }.mapNotNull { c -> pair(visits(c.stays.filter { it.privacy == null }))?.let { (a, b, n) -> scene("r:${c.key}", listOf(c.key), null, null, a, b, n) } }
        return cities + countries.filter { c -> cities.none { it.countries == c.countries } }
    }

    private fun pair(visits: List<List<TimelineStay>>): Triple<TimelineStay, TimelineStay, Int>? = visits.zipWithNext().mapNotNull { (a, b) ->
        val last = a.maxBy { it.end.epoch }; val next = b.first()
        val days = (next.start.day ?: return@mapNotNull null) - (last.end.day ?: return@mapNotNull null)
        if (days < 14) null else Triple(last, next, days)
    }.maxByOrNull { it.third }

    private fun scene(id: String, keys: List<String>, place: String?, at: Pair<Double, Double>?, a: TimelineStay, b: TimelineStay, days: Int) =
        TimelineScene(id, TimelineSceneKind.RETURN, b.start.epoch, b.month, 2.0 + minOf(1.0, days / 365.0), TimelineWhy.CAME_BACK, keys, place, facts.chapterOf[b.id], points = listOfNotNull(at), value = days, monthBefore = a.month, proof = listOf(a.id, b.id))

    private fun trails(): List<TimelineScene> = facts.legs.asSequence().filter { it.mode in setOf(TimelineMode.WALK, TimelineMode.BIKE, TimelineMode.SKI, TimelineMode.RUN, TimelineMode.FERRY) && it.end.epoch - it.start.epoch > 20 * 60 }
        .sortedWith(compareBy({ -(it.end.epoch - it.start.epoch) }, { it.id })).take(60).mapNotNull { l ->
            val line = facts.trail(l)
            val meters = line.zipWithNext().sumOf { (a, b) -> TimelineGeo.meters(a.first, a.second, b.first, b.second) }
            if (line.isEmpty() || meters < 2_000) return@mapNotNull null
            val keys = keysOf(l) ?: return@mapNotNull null
            TimelineScene("t:${l.id}", TimelineSceneKind.TRAIL, l.start.epoch, l.start.month, 2.2 + minOf(1.2, line.size / 200.0), TimelineWhy.WELL_RECORDED, keys, chapter = chapterAt(l.start.epoch),
                modes = listOfNotNull(facts.icon(l)), points = line, traced = true, value = (meters / 1000 + .5).toInt(), proof = listOf(l.id))
        }.toList().sortedByDescending { it.score }.take(6)

    private fun record(kind: TimelineRecordKind, at: TimelineMoment, score: Double, countries: List<String>, points: List<Pair<Double, Double>>, value: Int, place: String? = null, proof: List<String>, modes: List<TimelineMode> = emptyList()) =
        TimelineScene("x:${kind.name}", TimelineSceneKind.RECORD, at.epoch, at.month, score, TimelineWhy.RECORD, countries, place, record = kind, points = points, value = value, modes = modes, proof = proof)

    private fun records(): List<TimelineScene> = buildList {
        val cities = facts.places.filter { it.kind != TimelinePlaceKind.ISLAND }
        // Exact, and only between places: never between the positions of the trace.
        if (cities.size in 2..1_500) {
            var best: Triple<TimelineClaim, TimelineClaim, Double>? = null
            for (i in cities.indices) for (j in i + 1 until cities.size) {
                val d = TimelineGeo.meters(cities[i].place.lat, cities[i].place.lon, cities[j].place.lat, cities[j].place.lon)
                if (d > (best?.third ?: 800_000.0) && facts.safeDrawnLine(listOf(point(cities[i]), point(cities[j])))) best = Triple(cities[i], cities[j], d)
            }
            best?.let { (a, b, d) -> add(record(TimelineRecordKind.FARTHEST_PAIR, maxOf(a.stays.first().start, b.stays.first().start), 2.1 + minOf(.9, d / 1.5e7), listOfNotNull(country(a), country(b)).distinct(), listOf(point(a), point(b)), (d / 1000 + .5).toInt(), "${a.id} ${b.id}", a.stays.map { it.id } + b.stays.map { it.id })) }
        }
        if (cities.size >= 3) cities.maxBy { it.place.lat }.let { c -> if (c.place.lat > 50) add(record(TimelineRecordKind.NORTHERNMOST, c.stays.first().start, 1.9 + (c.place.lat - 50) / 40, listOfNotNull(country(c)), listOf(point(c)), (c.place.lat + .5).toInt(), c.id, c.stays.map { it.id })) }
        week()?.let { (n, days, list) -> add(record(TimelineRecordKind.COUNTRIES_WEEK, list.first().start, 2.0 + n * .15, list.mapNotNull(facts::countryKey).distinct(), emptyList(), n, proof = list.map { it.id }, modes = emptyList()).copy(monthBefore = days)) }
        returns().maxByOrNull { it.value }?.takeIf { it.value >= 200 }?.let { add(record(TimelineRecordKind.LONGEST_RETURN, TimelineMoment(it.at), 2.0, it.countries, it.points, it.value, it.place, it.proof).copy(month = it.month, monthBefore = it.monthBefore)) }
        facts.chapters.map { c -> c to facts.places.filter { p -> p.kind == TimelinePlaceKind.UNESCO && p.stays.any { facts.chapterOf[it.id] == c.id } } }.maxByOrNull { it.second.size }?.takeIf { it.second.size >= 3 }
            ?.let { (c, sites) -> add(record(TimelineRecordKind.HERITAGE_TRIP, c.start, 2.3, sites.mapNotNull(::country).distinct(), sites.map(::point), sites.size, proof = sites.flatMap { s -> s.stays.map { it.id } })) }
    }

    /** Most countries in at most seven days in a row, by local days only. */
    private fun week(): Triple<Int, Int, List<TimelineStay>>? {
        val dated = stays.filter { it.start.day != null }
        var best: Triple<Int, Int, List<TimelineStay>>? = null
        dated.forEachIndexed { i, first ->
            val window = dated.drop(i).takeWhile { it.start.day!! - first.start.day!! < 7 }.distinctBy(facts::countryKey)
            if (window.size >= 3 && window.size > (best?.first ?: 0)) best = Triple(window.size, window.last().start.day!! - first.start.day!! + 1, window)
        }
        return best
    }

    /** Most islands within the fewest days, counted once each. */
    private fun islands(): Triple<Int, Int, List<TimelineClaim>>? {
        val visits = facts.places.filter { it.kind == TimelinePlaceKind.ISLAND }.flatMap { c -> c.stays.mapNotNull { s -> s.start.day?.let { it to c } } }.sortedWith(compareBy({ it.first }, { it.second.id }))
        var best: Triple<Int, Int, List<TimelineClaim>>? = null
        visits.forEachIndexed { i, (day, _) ->
            val window = visits.drop(i).takeWhile { it.first - day < 21 }.distinctBy { it.second.id }
            if (window.size >= 2 && window.size > (best?.first ?: 0)) best = Triple(window.size, window.last().first - day + 1, window.map { it.second })
        }
        return best
    }

    /** "From the train straight to the ferry": nothing but a short walk in between. */
    private fun transfer(): Pair<TimelineLeg, TimelineLeg>? {
        val rank = listOf(TimelineMode.TRAIN to TimelineMode.FERRY, TimelineMode.FERRY to TimelineMode.TRAIN, TimelineMode.FLIGHT to TimelineMode.FERRY, TimelineMode.BUS to TimelineMode.FERRY, TimelineMode.FERRY to TimelineMode.BUS, TimelineMode.FERRY to TimelineMode.BIKE, TimelineMode.FLIGHT to TimelineMode.TRAIN)
        val found = chains.flatMap { chain -> chain.filter { facts.icon(it) != TimelineMode.WALK }.zipWithNext().filter { (a, b) -> b.start.epoch - a.end.epoch in -120..75 * 60 && a.meters + b.meters > 20_000 } }
        return found.filter { (a, b) -> (facts.icon(a) to facts.icon(b)) in rank }.minWithOrNull(compareBy({ (a, b) -> rank.indexOf(facts.icon(a) to facts.icon(b)) }, { it.first.start.epoch }))
    }

    /** Up to three openings: an unusual way, a special day, a number. The best is first, and the plain map fills in for what cannot be proven. */
    val hooks: List<TimelineHook> by lazy {
        val total = facts.countries.size
        val route = (if (facts.edits.countriesOnly) null else transfer())?.let { (a, b) ->
            val points = listOf(anchor(a.fromLat, a.fromLon), anchor(a.toLat, a.toLon), anchor(b.toLat, b.toLon))
            if (!facts.safePath(points)) null else TimelineHook(TimelineHookKind.TRANSFER, modes = listOfNotNull(facts.icon(a), facts.icon(b)), countries = (keysOf(a).orEmpty() + keysOf(b).orEmpty()).distinct(), points = points)
        }
            ?: scenes.firstOrNull { it.record == TimelineRecordKind.FARTHEST_PAIR }?.let { TimelineHook(TimelineHookKind.FARTHEST, it.value, countries = it.countries, points = it.points) }
        val day = scenes.filter { it.kind == TimelineSceneKind.DAY }.maxWithOrNull(compareBy({ it.value }, { it.score }, { -it.at }))?.let { TimelineHook(TimelineHookKind.MODES_DAY, it.value, modes = it.modes, countries = it.countries, points = it.points) }
        val isles = if (facts.edits.countriesOnly) null else islands()
        val shownIslands = TimelinePlanner.figures(facts).any { it.kind == TimelineFigureKind.ISLANDS && it.value == isles?.first }
        val number = isles?.takeIf { !shownIslands }?.let { (n, d, list) -> TimelineHook(TimelineHookKind.ISLANDS, n, d, countries = list.mapNotNull(::country).distinct(), points = list.map(::point)) }
            ?: week()?.takeIf { it.first != total }?.let { (n, d, list) -> TimelineHook(TimelineHookKind.COUNTRIES_DAYS, n, d, countries = list.mapNotNull(facts::countryKey).distinct()) }
            ?: scenes.filter { it.kind == TimelineSceneKind.RETURN }.maxByOrNull { it.value }?.let { TimelineHook(TimelineHookKind.RETURN, it.value, countries = it.countries, points = it.points) }
        listOfNotNull(number?.takeIf { it.kind == TimelineHookKind.ISLANDS }, route, day, number?.takeIf { it.kind != TimelineHookKind.ISLANDS }).take(3)
            .let { found -> if (found.size == 3) found else found + TimelineHook(TimelineHookKind.MAP, countries = facts.countries.filter { !it.home }.take(1).map { it.key }) }
    }
}

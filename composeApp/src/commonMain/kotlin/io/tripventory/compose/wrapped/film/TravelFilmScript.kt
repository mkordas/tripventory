package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Size
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.countNounForm
import io.tripventory.compose.aircraft.AircraftFlights
import io.tripventory.compose.globe.GlobeArc
import io.tripventory.compose.globe.GlobeFilmLayer
import io.tripventory.compose.globe.GlobePulse
import io.tripventory.compose.globe.GlobeTheme
import io.tripventory.compose.globe.GlobeTraveller
import io.tripventory.compose.globe.GlobeTravellerKind
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.globe.GlobeView
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.shared.domain.wrapped.TravelFilmBeat
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmCraft
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmStats
import io.tripventory.shared.domain.wrapped.TravelFilmTimeline
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/** Localized words of a film. Country names come from the point's own country, never from the camera. */
internal class TravelFilmWords(private val strings: UiStrings) {
    val locale: String get() = strings.language.code
    fun text(key: String, vararg args: Any?): String = strings.text(key, *args)
    /** The noun that belongs to [n]. */
    fun count(key: String, n: Int): String = text(key + countNounForm(locale, n.toLong()))
    /** The stories of the highlights are written in Polish and English only. Every other language tells them in English, months included, instead of mixing two languages. */
    private val narrator: UiStrings = if (locale == "pl" || locale == "en") strings else UiStrings(UiLanguages.fromTag("en"))
    fun story(key: String, vararg args: Any?): String = narrator.text(key, *args)
    fun storyCount(key: String, n: Int): String = story(key + countNounForm(narrator.language.code, n.toLong()))
    fun month(month: Int): String = narrator.monthName(month)
    fun date(isoDate: String): String = narrator.date(isoDate)
    fun decimal(value: Double): String = strings.decimal(value)
    /** Whether the stories are written in the person's own language. */
    val ownStory: Boolean get() = narrator === strings
    /** Why a leg has no line, or null when it has one. */
    fun noRoute(leg: TravelFilmLeg): String? = when {
        leg.hasRoute -> null
        leg.hasPositions -> text(UiTextTravelFilm.ROUTE_CLOSED)
        else -> text(UiTextTravelFilm.ROUTE_UNKNOWN)
    }
    fun country(point: TravelFilmPoint): String? =
        point.countryKey?.let { key -> TerritoryNames.nameFor(key, strings.language).takeUnless { it == key } } ?: point.country
}

/** Everything about one film that does not depend on a screen: the axis, the camera and the geometry of every leg. */
internal class TravelFilmScript(val film: TravelFilmData) {
    val timeline = TravelFilmTimeline(film)
    private val arcs: List<GlobeArc?> = arcs()
    val camera = TravelFilmCamera(timeline, arcs)
    val stats = TravelFilmStats.of(film)
    private val finished: List<GlobeArc> = arcs.filterNotNull()
    private val finishedBefore = IntArray(arcs.size + 1).also { n -> arcs.forEachIndexed { i, arc -> n[i + 1] = n[i] + if (arc == null) 0 else 1 } }

    /** Places in the order in which the film reaches them, with how often a leg starts or ends there. */
    val nodes: List<Node>
    private val nodesAtStart = IntArray(arcs.size)
    private val nodesAtEnd = IntArray(arcs.size)

    class Node(val position: GlobeVector, val point: TravelFilmPoint, var visits: Int = 0)

    init {
        val found = LinkedHashMap<Pair<Long, Long>, Node>()
        fun touch(point: TravelFilmPoint) {
            val at = point.coordinate ?: return
            found.getOrPut((at.latitude * 1_000).toLong() to (at.longitude * 1_000).toLong()) { Node(GlobeVector.of(at), point) }.visits++
        }
        film.legs.forEachIndexed { i, leg ->
            touch(leg.from)
            nodesAtStart[i] = found.size
            touch(leg.to)
            nodesAtEnd[i] = found.size
        }
        nodes = found.values.toList()
    }

    private val lights = nodes.map { it.position }

    private fun arcs(): List<GlobeArc?> {
        val seen = HashMap<Set<GlobeVector>, Int>()
        return film.legs.map { leg ->
            val from = leg.from.vector()
            val to = leg.to.vector()
            if (from == null || to == null || leg.routeWithheld || (GlobeVector.angle(from, to) < 1e-6 && leg.track.size < 2)) return@map null
            if (leg.track.size >= 2 && leg.kind != TravelFilmKind.FLIGHT) return@map GlobeArc.recorded(leg.track.map { GlobeVector.of(it.latitude, it.longitude) })
            val repeat = seen.getOrElse(setOf(from, to)) { 0 }
            seen[setOf(from, to)] = repeat + 1
            val lift = 1 + 0.16 * (repeat % 5)
            if (leg.track.size >= 2) GlobeArc.along(leg.track.map { GlobeVector.of(it.latitude, it.longitude) }, lift)
            else GlobeArc.between(from, to, if (leg.kind.onRoad) 0.0 else lift, dashed = leg.kind.onSurface)
        }
    }

    fun layerAt(micros: Long, reduced: Boolean): GlobeFilmLayer {
        val beat = timeline.beatAt(micros)
        if (beat == null) {
            val first = timeline.beats.firstOrNull() ?: return GlobeFilmLayer(emptyList())
            val lead = ((micros - (first.startMicros - 300_000)) / 300_000f).coerceIn(0f, 1f)
            return GlobeFilmLayer(emptyList(), nodes = if (lead > 0f) lights.take(nodesAtStart[0]) else emptyList(),
                traveller = traveller(first, 0.0, lead)?.turning(micros).takeUnless { reduced })
        }
        // Reduced motion shows every journey complete at once, without a moving vehicle or opening rings.
        val travelling = micros < beat.endMicros && !reduced
        val done = finishedBefore[if (travelling) beat.index else beat.index + 1]
        return GlobeFilmLayer(
            arcs = finished.subList(0, done),
            active = arcs[beat.index].takeIf { travelling },
            progress = TravelFilmCamera.progress(beat, micros),
            nodes = lights.subList(0, if (travelling) nodesAtStart[beat.index] else nodesAtEnd[beat.index]),
            pulses = if (reduced) emptyList() else pulses(beat, micros),
            traveller = if (reduced) null else travellerAt(beat, micros)?.turning(micros),
            seconds = if (reduced) null else micros / 1e6,
        )
    }

    private fun pulses(beat: TravelFilmBeat, micros: Long): List<GlobePulse> = buildList {
        fun ring(point: TravelFilmPoint, start: Long) {
            val age = (micros - start) / PULSE_MICROS
            if (age in 0f..1f) point.vector()?.let { add(GlobePulse(it, age)) }
        }
        if (beat.index == 0 || beat.repositioned) ring(beat.leg.from, beat.startMicros)
        ring(beat.leg.to, beat.endMicros - 40_000)
        timeline.beats.getOrNull(beat.index - 1)?.let { ring(it.leg.to, it.endMicros - 40_000) }
    }

    private fun traveller(beat: TravelFilmBeat, progress: Double, alpha: Float): GlobeTraveller? {
        val arc = arcs[beat.index] ?: return null
        val aircraft = beat.leg.aircraft?.let(AircraftFlights::key)
        return GlobeTraveller(arc.at(progress), if (aircraft != null) course(arc, progress) else arc.direction(progress),
            travellerKind(beat.leg), alpha, route = arc.angle, aircraft = aircraft,
            bank = if (aircraft != null) bank(arc, progress) else 0f, type = beat.leg.pictureAircraftType)
    }

    /** The nose comes round a corner of the route instead of snapping to the new course. On a great circle this is the course itself. */
    private fun course(arc: GlobeArc, progress: Double): GlobeVector {
        // The same way ahead and behind, so the course is exact at both ends.
        val reach = minOf(COURSE_REACH, progress, 1 - progress)
        if (reach <= 0) return arc.direction(progress)
        var sum = arc.direction(progress).normalized()
        for (i in 1..5) {
            val share = i / 6.0
            sum = sum + (arc.direction(progress - reach * share).normalized() + arc.direction(progress + reach * share).normalized()) * (1 - share)
        }
        return sum.normalized()
    }

    /**
     * An aircraft leans into the bends of a route that leads around closed airspace. A great circle has none. Such a route has sharp corners,
     * so nearby ones count in proportion to their distance: the wings start to tilt before a corner and come back after it.
     */
    private fun bank(arc: GlobeArc, progress: Double): Float {
        val up = arc.at(progress).normalized()
        var bend = 0.0
        var from = arc.direction((progress - BANK_REACH).coerceIn(0.0, 1.0))
        for (i in 1..BANK_STEPS) {
            val share = 2.0 * i / BANK_STEPS - 1
            val to = arc.direction((progress + share * BANK_REACH).coerceIn(0.0, 1.0))
            bend += atan2((from cross to) dot up, from dot to) * (1 - kotlin.math.abs(share - 1.0 / BANK_STEPS))
            from = to
        }
        // Level at both ends, where a turn on the spot may follow.
        val open = (progress * (1 - progress) / 0.12).coerceIn(0.0, 1.0)
        val lean = bend * 180 / PI * 0.8
        return (lean / (1 + kotlin.math.abs(lean) / MOST_BANK) * open).toFloat()
    }

    /** Every vehicle of the film, for loading its pictures before the first frame. */
    val vehicles: Set<Pair<GlobeTravellerKind, String?>> get() = film.legs.mapTo(LinkedHashSet()) { travellerKind(it) to it.pictureAircraftType }

    private fun travellerKind(leg: TravelFilmLeg): GlobeTravellerKind = when (leg.kind) {
        TravelFilmKind.FLIGHT -> when (leg.drawnCraft) {
            TravelFilmCraft.LIGHT_AIRCRAFT -> GlobeTravellerKind.LIGHT_PLANE
            TravelFilmCraft.TURBOPROP -> GlobeTravellerKind.TURBOPROP
            TravelFilmCraft.WIDE_BODY -> GlobeTravellerKind.WIDE_PLANE
            else -> GlobeTravellerKind.PLANE
        }
        TravelFilmKind.FERRY -> when (leg.drawnCraft) {
            TravelFilmCraft.BOAT -> GlobeTravellerKind.BOAT
            TravelFilmCraft.CATAMARAN -> GlobeTravellerKind.CATAMARAN
            else -> GlobeTravellerKind.SHIP
        }
        TravelFilmKind.CAR -> GlobeTravellerKind.CAR
        TravelFilmKind.MOTORCYCLE -> GlobeTravellerKind.MOTORCYCLE
        TravelFilmKind.HELICOPTER -> GlobeTravellerKind.HELICOPTER
    }

    /** The rotor depends only on the moment, so the preview and the file show the same blades. */
    private fun GlobeTraveller.turning(micros: Long) = if (kind == GlobeTravellerKind.HELICOPTER || aircraft != null) copy(rotor = (micros / 1e6 * ROTOR_TURNS % 1.0 * 2 * PI).toFloat()) else this

    private fun travellerAt(beat: TravelFilmBeat, micros: Long): GlobeTraveller? {
        if (micros < beat.endMicros) return traveller(beat, TravelFilmCamera.progress(beat, micros), 1f)
        val here = traveller(beat, 1.0, 1f)
        val next = timeline.beats.getOrNull(beat.index + 1)
        val since = micros - beat.endMicros
        if (next == null) return here?.copy(alpha = (1 - since / 350_000f).coerceIn(0f, 1f))
        val gap = (next.startMicros - beat.endMicros).toFloat()
        val there = traveller(next, 0.0, 1f)
        if (here != null && there != null && here.kind == there.kind && here.type == there.type &&
            here.aircraft == there.aircraft && GlobeVector.angle(here.position, there.position) < SAME_PLACE) {
            // The same vehicle turns on the spot towards its next route.
            val up = here.position.normalized()
            val angle = atan2((here.direction cross there.direction) dot up, here.direction dot there.direction)
            val t = since / gap
            val lean = if (here.aircraft != null) sin(PI * t) * (angle * 16).coerceIn(-MOST_BANK, MOST_BANK) else 0.0
            return here.copy(direction = GlobeVector.rotate(here.direction, up, angle * (t * t * (3 - 2 * t))), bank = lean.toFloat())
        }
        // Different places or vehicles are never joined by a movement: one leaves, the other appears.
        val fade = minOf(gap / 2, 120_000f)
        return if (since < gap - fade) here?.copy(alpha = (1 - since / fade).coerceIn(0f, 1f)) else there?.copy(alpha = ((since - (gap - fade)) / fade).coerceIn(0f, 1f))
    }

    private val kmBefore = DoubleArray(film.legs.size + 1).also { sum -> film.legs.forEachIndexed { i, leg -> sum[i + 1] = sum[i] + counted(leg) } }

    /** Air and sea are never added up: the figure runs for the flights, and for the ferries only in a year without flights. */
    private fun counted(leg: TravelFilmLeg): Double = leg.distanceKm?.takeIf { leg.kind == if (stats.air != null) TravelFilmKind.FLIGHT else TravelFilmKind.FERRY } ?: 0.0

    /** Kilometres of the running figure up to [micros]. */
    fun kmAt(micros: Long): Double {
        val beat = timeline.beatAt(micros) ?: return 0.0
        return kmBefore[beat.index] + counted(film.legs[beat.index]) * TravelFilmCamera.progress(beat, micros)
    }

    /** Flight on which each new airport was first touched, and whether the flight started there. */
    private val arrivals: List<Pair<Int, Boolean>> = film.highlight?.places.orEmpty().map { place ->
        val i = film.legs.indexOfFirst { it.from.code == place.code || it.to.code == place.code }
        i to (i >= 0 && film.legs[i].from.code == place.code)
    }

    /** New airports reached up to [micros]. */
    fun newPlacesAt(micros: Long): Int = arrivals.count { (i, origin) -> timeline.beats.getOrNull(i)?.let { micros >= if (origin) it.startMicros else it.endMicros } == true }

    /** Spoken and visible description of a leg; the film itself is a picture. */
    fun describe(beat: TravelFilmBeat, words: TravelFilmWords): String {
        val leg = beat.leg
        fun name(p: TravelFilmPoint) = listOfNotNull(p.name, words.country(p)).joinToString(", ").ifEmpty { "?" }
        val distance = leg.shownKm?.let { travelFilmKm(it, leg.distanceEstimated, words.locale) } ?: words.text(UiTextTravelFilm.DISTANCE_UNKNOWN).takeIf { leg.distanceKm == null }
        return listOfNotNull("${beat.index + 1}/${film.legs.size}", "${name(leg.from)} – ${name(leg.to)}", distance,
            words.text(UiTextTravelFilm.ROUTE_ESTIMATED).takeIf { leg.kind != TravelFilmKind.FLIGHT && leg.hasRoute && leg.track.size < 2 },
            words.noRoute(leg)).joinToString(" · ")
    }

    fun view(size: Size, micros: Long, reduced: Boolean): GlobeView = camera.view(size, micros, reduced)

    /**
     * The staged Sun. At night every story has its own: it stands behind the Earth, so cities glow and the morning burns on the horizon, and wanders a little during the
     * film. It ends where it began. It is stage light and says nothing about the hour of a flight.
     */
    fun sunAt(view: GlobeView, micros: Long, reduced: Boolean, theme: GlobeTheme = GlobeTheme.NIGHT): GlobeVector {
        val turn = if (reduced) 0.0 else sin(2 * PI * micros / timeline.totalMicros)
        if (theme !== GlobeTheme.NIGHT) return theme.sun(view, turn)
        val (x, y, z) = when (film.highlight?.kind) {
            null -> Triple(0.42 + 0.35 * turn, 0.56, -0.70)
            TravelFilmHighlightKind.PEAK_MONTH -> Triple(-0.45 + 0.35 * turn, 0.55, -0.70)
            // One long night, and the Sun rises over the destination.
            TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT -> Triple(-0.55 + 1.1 * (if (reduced) 1.0 else (micros.toDouble() / timeline.finaleMicros).coerceIn(0.0, 1.0)), 0.52, -0.70)
            TravelFilmHighlightKind.NEW_PLACES -> Triple(0.55 + 0.25 * turn, 0.50, -0.66)
            TravelFilmHighlightKind.TOP_AIRPORT -> Triple(0.30 + 0.20 * turn, 0.60, -0.74)
            TravelFilmHighlightKind.TOP_ROUTE -> Triple(0.46 + 0.15 * turn, 0.42, -0.84)
            TravelFilmHighlightKind.DISTANCE -> Triple(0.62 * cos(PI * turn), 0.55, -0.60)
        }
        return (view.right * x + view.up * y - view.look * z).normalized()
    }

    /** The running figure in the shape of the answer, so at the end the one becomes the other. */
    fun counter(story: TravelFilmStory, micros: Long, words: TravelFilmWords): String {
        val flights = (timeline.beatAt(micros)?.index ?: -1) + 1
        return when (film.highlight?.kind) {
            null -> if (stats.air == null && stats.sea == null) whole(flights, words) else whole(kmAt(micros).roundToLong(), words)
            TravelFilmHighlightKind.PEAK_MONTH -> whole(flights, words)
            TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT -> whole(kmAt(micros).roundToLong(), words)
            TravelFilmHighlightKind.NEW_PLACES -> whole(newPlacesAt(micros), words)
            TravelFilmHighlightKind.TOP_AIRPORT -> story.hero
            TravelFilmHighlightKind.TOP_ROUTE -> "${whole(flights, words)}×"
            TravelFilmHighlightKind.DISTANCE -> TravelFilmStory.laps(kmAt(micros), stats.air?.km ?: 0.0, words)
        }
    }

    /** What [counter] counts. */
    fun caption(story: TravelFilmStory, micros: Long, words: TravelFilmWords): String {
        val n = when (film.highlight?.kind) {
            TravelFilmHighlightKind.NEW_PLACES -> newPlacesAt(micros)
            null -> if (stats.air == null && stats.sea == null) (timeline.beatAt(micros)?.index ?: -1) + 1 else null
            TravelFilmHighlightKind.PEAK_MONTH, TravelFilmHighlightKind.TOP_AIRPORT -> (timeline.beatAt(micros)?.index ?: -1) + 1
            else -> null
        } ?: return story.lines.first()
        return when (film.highlight?.kind) {
            null -> story.lines.first()
            TravelFilmHighlightKind.NEW_PLACES -> words.storyCount(UiTextTravelFilm.STAT_NEW_AIRPORTS, n)
            TravelFilmHighlightKind.TOP_AIRPORT -> "${whole(n, words)} ${words.storyCount(UiTextTravelFilm.STAT_FLIGHTS, n)}"
            else -> words.storyCount(UiTextTravelFilm.STAT_FLIGHTS, n)
        }
    }

    private fun whole(n: Number, words: TravelFilmWords) = MotionNumberFormat.format(n.toLong(), words.locale)

    /** Where a sharper picture of the city lights is worth its download: only films that stay close to one place. */
    /** True when a leg needs the drawn coasts of [io.tripventory.compose.globe.GlobeCoasts]. */
    val nearGround: Boolean get() = camera.low
    val closeUp: GlobeVector? get() = camera.finalePose.takeIf { it.range < 1.0 }?.target

    private companion object {
        /** Degrees. */
        const val MOST_BANK = 22.0
        /** Share of the route on either side that decides how far an aircraft leans. */
        const val BANK_REACH = 0.25
        const val BANK_STEPS = 24
        const val COURSE_REACH = 0.12
        const val ROTOR_TURNS = 2.3
        const val PULSE_MICROS = 480_000f
        /** About three kilometres. */
        const val SAME_PLACE = 0.0005
    }
}

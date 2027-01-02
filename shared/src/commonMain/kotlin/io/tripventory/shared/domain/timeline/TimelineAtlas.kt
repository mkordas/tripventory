package io.tripventory.shared.domain.timeline

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Kinds of places the offline index knows. Each has its own rule for what a position can prove. */
enum class TimelinePlaceKind(val code: Char, val reachMeters: Double) {
    CITY('C', 4_000.0), ISLAND('I', 12_000.0), UNESCO('U', 450.0), PARK('P', 3_000.0), SIGHT('S', 450.0);
    companion object { fun of(code: Char) = entries.firstOrNull { it.code == code } }
}

/** One catalogue entry with its points. A serial UNESCO property has many points and is still one entry. */
class TimelinePlace(val id: String, val kind: TimelinePlaceKind, val countries: List<String>, val lats: DoubleArray, val lons: DoubleArray) {
    val lat get() = lats[0]
    val lon get() = lons[0]
}

data class TimelinePlaceHit(val place: TimelinePlace, val meters: Double)

/** A country under a position. [certain] is false within reach of a border, where the outline cannot tell the sides apart. */
data class TimelineCountryHit(val key: String, val certain: Boolean)

/** The geography the analysis needs. It is answered from files on the device; no position is ever sent anywhere. */
interface TimelineAtlas {
    val version: String
    fun country(lat: Double, lon: Double): TimelineCountryHit?
    /**
     * A point lookup (even a "certain" one) does not certify a complete segment
     * against simplified, possibly incomplete borders. Unknown must fail closed.
     */
    fun certifiesCountryAvoidance(aLat: Double, aLon: Double, bLat: Double, bLon: Double, hidden: Set<String>): Boolean =
        hidden.isEmpty()
    /** Land mass under a position: equal numbers mean the same shore. Null at sea. */
    fun shore(lat: Double, lon: Double): Int?
    /** Open water, exactly under the position. */
    fun water(lat: Double, lon: Double): Boolean
    fun near(lat: Double, lon: Double, kind: TimelinePlaceKind): List<TimelinePlaceHit>
    fun place(id: String): TimelinePlace?
    /** Names for the film. Null where they are not loaded. */
    fun towns(): TimelineTowns? = null
    /** Every island of the catalogue. */
    fun islands(): List<TimelinePlace>
    /** An island that is a whole country says nothing that the country did not. */
    fun isCountry(place: TimelinePlace): Boolean = false
}

object TimelineGeo {
    private const val RADIUS = 6_371_008.8
    fun meters(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = (bLat - aLat) * PI / 180; val dLon = (bLon - aLon) * PI / 180
        val h = sin(dLat / 2).let { it * it } + cos(aLat * PI / 180) * cos(bLat * PI / 180) * sin(dLon / 2).let { it * it }
        return 2 * RADIUS * asin(min(1.0, sqrt(h)))
    }
    /** Cheap upper test before the exact distance. */
    fun within(aLat: Double, aLon: Double, bLat: Double, bLon: Double, meters: Double): Boolean =
        kotlin.math.abs(aLat - bLat) * 110_000 <= meters && meters(aLat, aLon, bLat, bLon) <= meters
}

/** Places by one-degree cells, so a position is compared with a few neighbours and not with the whole catalogue. */
class TimelinePlaceIndex(places: List<TimelinePlace>) {
    private val cells = HashMap<Int, MutableList<Pair<TimelinePlace, Int>>>()
    private val byId = places.associateBy { it.id }
    init { places.forEach { p -> p.lats.indices.forEach { i -> cells.getOrPut(cell(floor(p.lats[i]), floor(p.lons[i]))) { mutableListOf() } += p to i } } }

    fun place(id: String) = byId[id]
    val all: Collection<TimelinePlace> get() = byId.values

    /** Nearest point of every place of [kind] in its reach, nearest first. */
    fun near(lat: Double, lon: Double, kind: TimelinePlaceKind, reach: Double = kind.reachMeters): List<TimelinePlaceHit> {
        val best = LinkedHashMap<String, TimelinePlaceHit>()
        val rows = reach / 110_000
        val columns = (reach / (111_000 * cos(lat * PI / 180).coerceAtLeast(.02))).coerceAtMost(179.0)
        for (y in floor(lat - rows)..floor(lat + rows)) for (x in floor(lon - columns)..floor(lon + columns)) {
            cells[cell(y, x)]?.forEach { (p, i) ->
                if (p.kind != kind) return@forEach
                val d = TimelineGeo.meters(lat, lon, p.lats[i], p.lons[i])
                if (d <= reach && d < (best[p.id]?.meters ?: Double.MAX_VALUE)) best[p.id] = TimelinePlaceHit(p, d)
            }
        }
        return best.values.sortedWith(compareBy({ it.meters }, { it.place.id }))
    }

    private fun floor(v: Double) = kotlin.math.floor(v).toInt()
    private fun cell(y: Int, x: Int) = (y + 90) * 360 + (x + 180).mod(360)

    companion object {
        /** `id kind countries lat,lon;lat,lon` per line, tab separated. */
        fun parse(text: String): TimelinePlaceIndex = TimelinePlaceIndex(text.lineSequence().filter { it.isNotBlank() && it[0] != '#' }.mapNotNull { line ->
            val f = line.split('\t')
            val points = f[3].split(';').map { p -> p.split(',').let { it[0].toDouble() to it[1].toDouble() } }
            TimelinePlaceKind.of(f[1][0])?.let { TimelinePlace(f[0], it, f[2].split(',', ';', '|').filter(String::isNotBlank), DoubleArray(points.size) { i -> points[i].first }, DoubleArray(points.size) { i -> points[i].second }) }
        }.toList())
    }
}

package io.tripventory.compose.timelinefilm

import io.tripventory.compose.UiLanguage
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.domain.timeline.TimelineAtlas
import io.tripventory.shared.domain.timeline.TimelineCountryHit
import io.tripventory.shared.domain.timeline.TimelineGeo
import io.tripventory.shared.domain.timeline.TimelinePlace
import io.tripventory.shared.domain.timeline.TimelinePlaceHit
import io.tripventory.shared.domain.timeline.TimelinePlaceIndex
import io.tripventory.shared.domain.timeline.TimelinePlaceKind
import io.tripventory.shared.domain.timeline.TimelineTowns
import io.tripventory.shared.domain.timeline.TimelineVector
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The app's own world outlines and the bundled catalogue index, asked on the device. The outlines are simplified, so a
 * position within [BORDER_KM] of another country is not certain and one just off a coast still belongs to it.
 */
internal class TimelineWorldAtlas(rings: List<WorldMapRing>, private val index: TimelinePlaceIndex, private val towns: TimelineTowns? = null) : TimelineAtlas {
    val places: Collection<TimelinePlace> get() = index.all
    private val rings = WorldMapData.visibleRings(sourceRings = rings)
    private val small = this.rings.groupBy { it.countryKey }.filterValues { r -> r.maxOf { it.spanDegrees } < .35f }.keys
    private val cells = HashMap<Int, MutableList<Int>>()

    init {
        this.rings.forEachIndexed { i, r ->
            for (y in floor(r.minLat).toInt()..floor(r.maxLat).toInt()) for (x in floor(r.minLon).toInt()..floor(r.maxLon).toInt()) cells.getOrPut(cell(y, x)) { mutableListOf() } += i
        }
    }

    override val version = VERSION
    override fun towns() = towns
    private fun cell(y: Int, x: Int) = (y + 91) * 400 + (x + 180).mod(360)

    private fun ring(lat: Double, lon: Double): Int? {
        val all = cells[cell(floor(lat).toInt(), floor(lon).toInt())] ?: return null
        var best: Int? = null
        for (i in all) if (inside(rings[i], lon, lat)) { if (rings[i].countryKey in WorldMapData.PRIORITY_OVERLAY_KEYS) return i; if (best == null) best = i }
        return best
    }

    private inline fun around(lat: Double, lon: Double, km: Double, seen: (Int) -> Unit) {
        val dLat = km / 111.2
        val dLon = dLat / cos(lat * PI / 180).coerceAtLeast(.05)
        for (k in 0 until 12) { val a = k * PI / 6; ring((lat + dLat * sin(a)).coerceIn(-90.0, 90.0), (lon + dLon * cos(a) + 540).mod(360.0) - 180)?.let(seen) }
    }

    override fun country(lat: Double, lon: Double): TimelineCountryHit? {
        val here = ring(lat, lon)?.let { rings[it].countryKey }
        val near = linkedSetOf<String>()
        around(lat, lon, 1.0) { near += rings[it].countryKey }
        around(lat, lon, BORDER_KM) { val key = rings[it].countryKey; if (key !in small || here == null) near += key }
        if (here != null) return TimelineCountryHit(here, near.all { it == here })
        for (km in COAST) { if (near.isNotEmpty()) break; around(lat, lon, km) { near += rings[it].countryKey } }
        near.firstOrNull()?.let { return TimelineCountryHit(it, near.size == 1) }
        // Small islands are missing from the outlines. There a catalogue place within its reach tells the country.
        val listed = TimelinePlaceKind.entries.flatMap { index.near(lat, lon, it) }.filter { it.place.countries.size == 1 }.map { it.place.countries.single() }.distinct()
        return listed.firstOrNull()?.let { TimelineCountryHit(it, listed.size == 1) }
    }

    /** Asks the outlines all along the shortest way, closer together than any country is wide. */
    override fun certifiesCountryAvoidance(aLat: Double, aLon: Double, bLat: Double, bLon: Double, hidden: Set<String>): Boolean {
        if (hidden.isEmpty()) return true
        val a = TimelineVector.of(aLat, aLon); val b = TimelineVector.of(bLat, bLon)
        val steps = (TimelineGeo.meters(aLat, aLon, bLat, bLon) / 1_000).toInt() + 1
        return (0..steps).all { i ->
            val p = if (i == 0) a else if (i == steps) b else (a * (1 - i / steps.toDouble()) + b * (i / steps.toDouble())).unit()
            country(asin(p.z.coerceIn(-1.0, 1.0)) * 180 / PI, atan2(p.y, p.x) * 180 / PI)?.key !in hidden
        }
    }

    override fun shore(lat: Double, lon: Double): Int? {
        ring(lat, lon)?.let { return it }
        for (km in listOf(1.0, 2.5, 5.0)) { val near = linkedSetOf<Int>(); around(lat, lon, km) { near += it }; if (near.isNotEmpty()) return near.singleOrNull() }
        return null
    }

    override fun water(lat: Double, lon: Double) = ring(lat, lon) == null
    override fun near(lat: Double, lon: Double, kind: TimelinePlaceKind): List<TimelinePlaceHit> = index.near(lat, lon, kind)
    override fun place(id: String): TimelinePlace? = index.place(id)

    /** An island whose point stands on a mainland, because the outlines join them, can only be a hint. */
    private val islands by lazy { index.all.filter { it.kind == TimelinePlaceKind.ISLAND && ring(it.lat, it.lon)?.let { r -> rings[r].spanDegrees <= 21f && largest[rings[r].countryKey] != r || rings[r].countryKey in ISLAND_COUNTRIES } == true } }
    private val largest by lazy { this.rings.indices.groupBy { this.rings[it].countryKey }.mapValues { (_, all) -> all.maxBy { this.rings[it].spanDegrees } } }
    override fun islands() = islands
    override fun isCountry(place: TimelinePlace) = place.kind == TimelinePlaceKind.ISLAND && place.countries.singleOrNull() in ISLAND_COUNTRIES

    companion object {
        const val VERSION = "places-1"
        private const val BORDER_KM = 3.0
        private val COAST = listOf(6.0, 12.0)
        /** Countries that are one island of the catalogue, so their largest outline is that island. */
        private val ISLAND_COUNTRIES = setOf("MLT", "CYP", "ISL", "GRL", "LKA", "MDG", "MUS", "CUB", "JAM", "LCA")
        private const val INDEX = "files/timeline/places.tsv"
        private const val TOWNS = "files/timeline/towns.tsv"

        private fun inside(ring: WorldMapRing, lon: Double, lat: Double): Boolean {
            if (lon < ring.minLon || lon > ring.maxLon || lat < ring.minLat || lat > ring.maxLat) return false
            val p = ring.coordinates
            var odd = false
            var j = p.size - 2
            for (i in p.indices step 2) {
                if ((p[i + 1] > lat) != (p[j + 1] > lat) && lon < (p[j].toDouble() - p[i]) * (lat - p[i + 1]) / (p[j + 1].toDouble() - p[i + 1]) + p[i]) odd = !odd
                j = i
            }
            return odd
        }

        suspend fun load(): TimelineWorldAtlas = TimelineWorldAtlas(WorldMapData.ensureLoaded(), TimelinePlaceIndex.parse(readBundledResourceBytes(INDEX).decodeToString()),
            TimelineTowns.parse(readBundledResourceBytes(TOWNS).decodeToString()))
    }
}

/** Names of the places in the language of the film; English where the catalogue has no other. */
internal class TimelinePlaceNames(private val names: Map<String, String>) {
    fun name(id: String): String = names[id] ?: id

    companion object {
        suspend fun load(language: UiLanguage): TimelinePlaceNames = TimelinePlaceNames(buildMap {
            for (code in listOf("en", language.code).distinct()) readBundledResourceBytes("files/timeline/names-$code.tsv").decodeToString().lineSequence().forEach { line ->
                val tab = line.indexOf('\t'); if (tab > 0) put(line.substring(0, tab), line.substring(tab + 1))
            }
        })
    }
}

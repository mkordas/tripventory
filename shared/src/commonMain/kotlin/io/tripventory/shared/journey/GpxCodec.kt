package io.tripventory.shared.journey

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.time.Instant

/** One GPX track or route point. [timeMillis] is the UTC instant, null when the file carries no (or an unreadable) time. */
data class GpxPoint(val latitude: Double, val longitude: Double, val timeMillis: Long? = null, val elevationMeters: Double? = null, val discontinuityBefore: Boolean = false)

/** A parsed GPX file: the points in file order plus the reasons anything was skipped (never silently dropped). */
data class GpxParseResult(val points: List<GpxPoint>, val warnings: List<String> = emptyList())

enum class GpxSuggestionKind { START, END, DWELL }

/**
 * A place on the track worth offering the user as a stop. It is only a proposal (Tier C): confirming it is what creates a
 * stop, and the raw GPS points never imply a visit by themselves.
 */
data class GpxStopSuggestion(
    val kind: GpxSuggestionKind,
    val latitude: Double,
    val longitude: Double,
    val arrivedAtMillis: Long?,
    val departedAtMillis: Long?
) {
    val dwellMinutes: Long? get() = if (arrivedAtMillis != null && departedAtMillis != null) (departedAtMillis - arrivedAtMillis) / 60_000L else null
}

/** One GPX 1.1 waypoint for saved places (e.g. Dream Map or Been export). */
data class GpxWaypoint(
    val latitude: Double,
    val longitude: Double,
    val name: String,
    val description: String? = null,
    val type: String? = null,
    val symbol: String? = null,
)

/** Parsed GPX 1.1 waypoints in file order plus any warnings for skipped entries. */
data class GpxWaypointParseResult(
    val waypoints: List<GpxWaypoint>,
    val warnings: List<String> = emptyList(),
)

/** GPX 1.1 reading and writing without an XML library, so it behaves the same on every Kotlin target. */
object GpxCodec {
    const val MAX_POINTS = 20_000
    const val MAX_XML_CHARS = 5_000_000
    const val DWELL_MIN_MINUTES = 20L
    const val DWELL_RADIUS_KM = 3.0

    private val pointTag = Regex("""<((?:[A-Za-z_][\w.-]*:)?)?(trkpt|rtept)\b([^>]*?)(/?)>""")
    private val runTag = Regex("""<(?:[A-Za-z_][\w.-]*:)?(?:trkseg|trk|rte)\b[^>]*>""")
    private val waypointTag = Regex("""<((?:[A-Za-z_][\w.-]*:)?)?wpt\b([^>]*?)(/?)>""")
    private val latAttr = attrRegex("lat")
    private val lonAttr = attrRegex("lon")
    private val timeElement = elementRegex("time")
    private val eleElement = elementRegex("ele")
    private val nameElement = elementRegex("name")
    private val descElement = elementRegex("desc")
    private val typeElement = elementRegex("type")
    private val symElement = elementRegex("sym")
    

    fun write(name: String, points: List<GpxPoint>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<gpx version="1.1" creator="Tripventory" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        append("  <trk>\n    <name>").append(escape(name)).append("</name>\n    <trkseg>\n")
        for ((index, p) in points.withIndex()) {
            if (index > 0 && p.discontinuityBefore) append("    </trkseg>\n    <trkseg>\n")
            append("      <trkpt lat=\"").append(p.latitude).append("\" lon=\"").append(p.longitude).append("\">")
            p.elevationMeters?.let { append("<ele>").append(it).append("</ele>") }
            p.timeMillis?.let { append("<time>").append(Instant.fromEpochMilliseconds(it)).append("</time>") }
            append("</trkpt>\n")
        }
        append("    </trkseg>\n  </trk>\n</gpx>\n")
    }

    fun parse(xml: String): GpxParseResult {
        // Entity and DTD tricks have no place in a track file; refuse rather than half-read.
        require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true)) { "GPX files with a DOCTYPE are not accepted" }
        require(Regex("""<(?:[A-Za-z_][\w.-]*:)?gpx\b""", RegexOption.IGNORE_CASE).containsMatchIn(xml)) { "Not a GPX file" }
        val hasTrack = Regex("""<(?:[A-Za-z_][\w.-]*:)?trkpt\b""").containsMatchIn(xml)
        val points = ArrayList<GpxPoint>()
        val warnings = ArrayList<String>()
        var skipped = 0
        val boundaries = runTag.findAll(xml).iterator()
        var boundary = if (boundaries.hasNext()) boundaries.next() else null
        var beginsRun = false
        for (match in pointTag.findAll(xml)) {
            val prefix = match.groupValues[1].orEmpty()
            val tag = match.groupValues[2]
            if (hasTrack && tag == "rtept") continue // a file holding both a track and a route is read by its track
            while (boundary != null && boundary.range.first < match.range.first) {
                beginsRun = true
                boundary = if (boundaries.hasNext()) boundaries.next() else null
            }
            val attrs = match.groupValues[3]
            val lat = attr(attrs, latAttr)?.toDoubleOrNull()
            val lon = attr(attrs, lonAttr)?.toDoubleOrNull()
            if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) { skipped++; continue }
            var time: Long? = null
            var ele: Double? = null
            if (match.groupValues[4].isEmpty()) {
                val end = xml.indexOf("</$prefix$tag>", match.range.last)
                if (end > 0) {
                    val body = xml.substring(match.range.last + 1, end)
                    time = element(body, timeElement)?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
                    ele = element(body, eleElement)?.toDoubleOrNull()?.takeIf { it.isFinite() }
                }
            }
            require(points.size < MAX_POINTS) { "The GPX file has more than $MAX_POINTS points; split or thin it first" }
            points += GpxPoint(lat, lon, time, ele, beginsRun && points.isNotEmpty())
            beginsRun = false
        }
        if (skipped > 0) warnings += "$skipped points had no valid coordinates and were skipped"
        require(points.isNotEmpty()) { "The GPX file has no track points" }
        return GpxParseResult(points, warnings)
    }

    /** Start, end and every stay of more than [DWELL_MIN_MINUTES] minutes within [DWELL_RADIUS_KM] km of where it began. */
    fun suggestStops(points: List<GpxPoint>): List<GpxStopSuggestion> {
        if (points.isEmpty()) return emptyList()
        val first = points.first()
        val last = points.last()
        val result = ArrayList<GpxStopSuggestion>()
        val startSlot = result.size
        result += GpxStopSuggestion(GpxSuggestionKind.START, first.latitude, first.longitude, first.timeMillis, first.timeMillis)
        var endsAtLast = false
        val minimumDwellMillis = DWELL_MIN_MINUTES * 60_000L
        var timedRunEnd = 0
        var latestRunTime = 0L
        var canSkipByTime = false
        var i = 0
        while (i < points.size) {
            val anchor = points[i]
            val anchorTime = anchor.timeMillis
            if (anchorTime == null) { i++; continue }
            if (i >= timedRunEnd) {
                // A missing timestamp already stops the distance scan. Scan each timed run only once, even
                // for dense short tracks where testing every distance for each anchor would be quadratic.
                timedRunEnd = i
                var earliestRunTime: Long = anchorTime
                latestRunTime = anchorTime
                var validCoordinates = true
                while (timedRunEnd < points.size) {
                    val point = points[timedRunEnd]
                    if (timedRunEnd > i && point.discontinuityBefore) break
                    val time = point.timeMillis ?: break
                    earliestRunTime = minOf(earliestRunTime, time)
                    latestRunTime = maxOf(latestRunTime, time)
                    validCoordinates = validCoordinates && point.latitude in -90.0..90.0 && point.longitude in -180.0..180.0
                    timedRunEnd++
                }
                // Do not change the original distance/subtraction path for invalid coordinates or extreme ranges.
                canSkipByTime = validCoordinates && (earliestRunTime >= 0L || latestRunTime <= Long.MAX_VALUE + earliestRunTime)
            }
            if (canSkipByTime && latestRunTime - anchorTime <= minimumDwellMillis) {
                i++
                continue
            }
            var j = i
            while (j + 1 < points.size && !points[j + 1].discontinuityBefore && points[j + 1].timeMillis != null && km(anchor, points[j + 1]) <= DWELL_RADIUS_KM) j++
            val leftAt = points[j].timeMillis ?: anchorTime
            if (j > i && leftAt - anchorTime > minimumDwellMillis) {
                val cluster = points.subList(i, j + 1)
                result += GpxStopSuggestion(GpxSuggestionKind.DWELL, cluster.map { it.latitude }.average(), cluster.map { it.longitude }.average(), anchorTime, leftAt)
                if (i == 0) result.removeAt(startSlot)
                if (j == points.size - 1) endsAtLast = true
                i = j + 1
            } else i++
        }
        if (points.size > 1 && !endsAtLast) result += GpxStopSuggestion(GpxSuggestionKind.END, last.latitude, last.longitude, last.timeMillis, last.timeMillis)
        return result
    }

    /** Writes GPX 1.1 waypoints (`<wpt>`) with safe XML 1.0 escaping and decimal-degree coordinates. */
    fun writeWaypoints(name: String, waypoints: List<GpxWaypoint>, decimals: Int = 6): String {
        require(waypoints.size <= MAX_POINTS) { "Too many waypoints to export (max $MAX_POINTS)" }
        require(decimals in 0..8) { "Coordinate decimals must be between 0 and 8" }
        return buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
            append("""<gpx version="1.1" creator="Tripventory" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
            append("  <metadata>\n    <name>").append(escapeXml(name)).append("</name>\n  </metadata>\n")
            for (w in waypoints) {
                require(w.latitude.isFinite() && w.longitude.isFinite() && w.latitude in -90.0..90.0 && w.longitude in -180.0..180.0) {
                    "Invalid waypoint coordinates"
                }
                append("  <wpt lat=\"").append(formatCoordinate(w.latitude, decimals))
                    .append("\" lon=\"").append(formatCoordinate(w.longitude, decimals)).append("\">\n")
                append("    <name>").append(escapeXml(w.name)).append("</name>\n")
                w.description?.takeIf { it.isNotBlank() }?.let {
                    append("    <desc>").append(escapeXml(it)).append("</desc>\n")
                }
                w.symbol?.takeIf { it.isNotBlank() }?.let {
                    append("    <sym>").append(escapeXml(it)).append("</sym>\n")
                }
                w.type?.takeIf { it.isNotBlank() }?.let {
                    append("    <type>").append(escapeXml(it)).append("</type>\n")
                }
                append("  </wpt>\n")
            }
            append("</gpx>\n")
        }
    }

    /** Parses GPX 1.1 `<wpt>` elements, refusing DTD/ENTITY payloads and oversized XML. */
    fun parseWaypoints(xml: String, maxChars: Int = MAX_XML_CHARS): GpxWaypointParseResult {
        require(xml.length <= maxChars) { "The GPX file exceeds the maximum supported size" }
        require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true)) {
            "GPX files with a DOCTYPE or ENTITY are not accepted"
        }
        require(Regex("""<(?:[A-Za-z_][\w.-]*:)?gpx\b""", RegexOption.IGNORE_CASE).containsMatchIn(xml)) {
            "Not a GPX file"
        }
        val waypoints = ArrayList<GpxWaypoint>()
        val warnings = ArrayList<String>()
        var skipped = 0
        for (match in waypointTag.findAll(xml)) {
            val prefix = match.groupValues[1]
            val attrs = match.groupValues[2]
            val lat = attr(attrs, latAttr)?.toDoubleOrNull()
            val lon = attr(attrs, lonAttr)?.toDoubleOrNull()
            if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                skipped++
                continue
            }
            var wName = ""
            var wDesc: String? = null
            var wType: String? = null
            var wSym: String? = null
            if (match.groupValues[3].isEmpty()) {
                val end = xml.indexOf("</${prefix}wpt>", match.range.last)
                if (end > 0) {
                    val body = xml.substring(match.range.last + 1, end)
                    wName = element(body, nameElement)?.let(::unescapeXml).orEmpty()
                    wDesc = element(body, descElement)?.let(::unescapeXml)
                    wType = element(body, typeElement)?.let(::unescapeXml)
                    wSym = element(body, symElement)?.let(::unescapeXml)
                }
            }
            require(waypoints.size < MAX_POINTS) { "The GPX file has more than $MAX_POINTS waypoints" }
            waypoints += GpxWaypoint(lat, lon, wName, wDesc, wType, wSym)
        }
        if (skipped > 0) warnings += "$skipped waypoints had no valid coordinates and were skipped"
        return GpxWaypointParseResult(waypoints, warnings)
    }

    /** Escapes XML 1.0 text and strips illegal control characters. */
    fun escapeXml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when {
                ch == '&' -> append("&amp;")
                ch == '<' -> append("&lt;")
                ch == '>' -> append("&gt;")
                ch == '"' -> append("&quot;")
                ch == '\'' -> append("&apos;")
                ch == '\t' || ch == '\n' || ch == '\r' -> append(ch)
                ch.code < 0x20 || ch == '\uFFFE' || ch == '\uFFFF' -> Unit // strip illegal XML 1.0 chars
                else -> append(ch)
            }
        }
    }

    /** Unescapes the five predefined XML 1.0 character entities. */
    fun unescapeXml(text: String): String = text
        .replace("&apos;", "'")
        .replace("&quot;", "\"")
        .replace("&gt;", ">")
        .replace("&lt;", "<")
        .replace("&amp;", "&")

    /** Decimal degrees with at most [decimals] places, always using a dot and never scientific notation. */
    fun formatCoordinate(value: Double, decimals: Int = 6): String {
        require(value.isFinite()) { "Coordinate must be finite" }
        var scale = 1L
        repeat(decimals) { scale *= 10L }
        val scaled = kotlin.math.round(kotlin.math.abs(value) * scale).toLong()
        val whole = scaled / scale
        val fraction = if (decimals == 0) "" else (scaled % scale).toString().padStart(decimals, '0').trimEnd('0')
        val sign = if (value < 0.0 && scaled != 0L) "-" else ""
        return sign + whole + if (fraction.isEmpty()) "" else ".$fraction"
    }

    private fun km(a: GpxPoint, b: GpxPoint) = FlightDistanceCalculator.greatCircleKm(GeoCoordinate(a.latitude, a.longitude), GeoCoordinate(b.latitude, b.longitude))

    private fun attrRegex(name: String) = Regex("(?<=\\s)" + name + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")
    private fun elementRegex(name: String) = Regex("<(?:[A-Za-z_][\\w.-]*:)?" + name + ">\\s*([^<]*?)\\s*</(?:[A-Za-z_][\\w.-]*:)?" + name + ">")

    private fun attr(attrs: String, regex: Regex): String? = regex.find(attrs)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }

    private fun element(body: String, regex: Regex): String? = regex.find(body)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }

    private fun escape(text: String) = escapeXml(text)
}

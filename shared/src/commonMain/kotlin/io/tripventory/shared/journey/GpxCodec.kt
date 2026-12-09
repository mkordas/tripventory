package io.tripventory.shared.journey

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.time.Instant

/** One GPX track or route point. [timeMillis] is the UTC instant, null when the file carries no (or an unreadable) time. */
data class GpxPoint(val latitude: Double, val longitude: Double, val timeMillis: Long? = null, val elevationMeters: Double? = null)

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

/** GPX 1.1 reading and writing without an XML library, so it behaves the same on every Kotlin target. */
object GpxCodec {
    const val MAX_POINTS = 20_000
    const val DWELL_MIN_MINUTES = 20L
    const val DWELL_RADIUS_KM = 3.0

    private val pointTag = Regex("""<(trkpt|rtept)\b([^>]*?)(/?)>""")
    private val closeTags = mapOf("trkpt" to "</trkpt>", "rtept" to "</rtept>")

    fun write(name: String, points: List<GpxPoint>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<gpx version="1.1" creator="Tripventory" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        append("  <trk>\n    <name>").append(escape(name)).append("</name>\n    <trkseg>\n")
        for (p in points) {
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
        require(xml.contains("<gpx", ignoreCase = true)) { "Not a GPX file" }
        val hasTrack = xml.contains("<trkpt")
        val points = ArrayList<GpxPoint>()
        val warnings = ArrayList<String>()
        var skipped = 0
        for (match in pointTag.findAll(xml)) {
            val tag = match.groupValues[1]
            if (hasTrack && tag == "rtept") continue // a file holding both a track and a route is read by its track
            val attrs = match.groupValues[2]
            val lat = attr(attrs, "lat")?.toDoubleOrNull()
            val lon = attr(attrs, "lon")?.toDoubleOrNull()
            if (lat == null || lon == null || !lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) { skipped++; continue }
            var time: Long? = null
            var ele: Double? = null
            if (match.groupValues[3].isEmpty()) {
                val end = xml.indexOf(closeTags.getValue(tag), match.range.last)
                if (end > 0) {
                    val body = xml.substring(match.range.last + 1, end)
                    time = element(body, "time")?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
                    ele = element(body, "ele")?.toDoubleOrNull()?.takeIf { it.isFinite() }
                }
            }
            if (points.size >= MAX_POINTS) { warnings += "Only the first $MAX_POINTS points were read"; break }
            points += GpxPoint(lat, lon, time, ele)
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
        result += GpxStopSuggestion(GpxSuggestionKind.START, first.latitude, first.longitude, first.timeMillis, first.timeMillis)
        var i = 0
        while (i < points.size) {
            val anchor = points[i]
            val anchorTime = anchor.timeMillis
            if (anchorTime == null) { i++; continue }
            var j = i
            while (j + 1 < points.size && points[j + 1].timeMillis != null && km(anchor, points[j + 1]) <= DWELL_RADIUS_KM) j++
            val leftAt = points[j].timeMillis ?: anchorTime
            if (j > i && leftAt - anchorTime > DWELL_MIN_MINUTES * 60_000L) {
                val cluster = points.subList(i, j + 1)
                result += GpxStopSuggestion(GpxSuggestionKind.DWELL, cluster.map { it.latitude }.average(), cluster.map { it.longitude }.average(), anchorTime, leftAt)
                i = j + 1
            } else i++
        }
        if (points.size > 1) result += GpxStopSuggestion(GpxSuggestionKind.END, last.latitude, last.longitude, last.timeMillis, last.timeMillis)
        return result
    }

    private fun km(a: GpxPoint, b: GpxPoint) = FlightDistanceCalculator.greatCircleKm(GeoCoordinate(a.latitude, a.longitude), GeoCoordinate(b.latitude, b.longitude))

    private fun attr(attrs: String, name: String): String? =
        Regex("""\b$name\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(attrs)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }

    private fun element(body: String, name: String): String? =
        Regex("""<$name>\s*([^<]*?)\s*</$name>""").find(body)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

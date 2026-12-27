package io.tripventory.exchange

import io.tripventory.shared.api.*
import kotlinx.serialization.json.*
import org.w3c.dom.Element
import java.time.*
import javax.xml.parsers.DocumentBuilderFactory

private fun Element.nodes(tag: String): List<Element> {
    val nodes = getElementsByTagNameNS("*", tag)
    require(nodes.length <= 100000)
    return List(nodes.length) { nodes.item(it) as Element }
}

private fun Element.value(tag: String) = nodes(tag).firstOrNull()?.textContent?.trim()

/**
 * Location formats often store an observation instant, not the traveller's local visit date.
 * An explicit calendar date or non-zero source offset carries a usable local day. A UTC
 * instant (including numeric zero offset) or a floating clock without a documented local
 * zone does not: retain the place but leave the visit date unknown. Malformed input still fails.
 */
internal fun locationDate(value: String?): String? {
    val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (raw.matches(Regex("(?:[0-9]{4}(?:-[0-9]{2}(?:-[0-9]{2})?)?|--[0-9]{2})"))) {
        date(raw) // Keep the shared strict date validation and precision.
        return raw
    }
    val offset = try {
        OffsetDateTime.parse(raw, java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    } catch (_: java.time.format.DateTimeParseException) { null }
    if (offset != null) {
        require(offset.year in 1..9999)
        return offset.toLocalDate().toString().takeIf { offset.offset.totalSeconds != 0 }
    }
    val local = LocalDateTime.parse(raw, java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    require(local.year in 1..9999)
    return null
}

/** An observed track coordinate is not itself proof of a visit. Review is opt-in. */
private fun endpointCandidate(
    key: String, latitude: Double, longitude: Double, time: StoryTimeDto = StoryTimeDto()
): StoryVisitDraftDto = visit(key, null, lat = latitude, lon = longitude).copy(
    time = time, included = false, needsResolution = true, provenanceNote = "TRACK_ENDPOINT_CANDIDATE"
)

internal fun endpoints(points: List<Pair<Double,Double>>, title: String): List<StoryJourneyDraftDto> {
    require(points.isNotEmpty())
    return listOf(journey(title, listOf(points.first(),points.last()).distinct().mapIndexed { i,p ->
        endpointCandidate("p$i", p.first, p.second)
    }))
}

internal fun readXml(bytes: ByteArray): List<StoryJourneyDraftDto> {
    val factory = DocumentBuilderFactory.newNSInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", 64)
        isXIncludeAware = false
        isExpandEntityReferences = false
    }
    val root = factory.newDocumentBuilder().parse(bytes.inputStream()).documentElement
    fun coords(s: String) = s.trim().split(Regex("\\s+")).map {
        val fields = it.split(',')
        fields[1].toDouble() to fields[0].toDouble()
    }
    return when (root.localName.lowercase()) {
        "kml" -> root.nodes("Placemark").mapIndexedNotNull { i,p ->
            val title = p.value("name") ?: "KML"
            val points = p.nodes("Point").mapIndexed { k,point ->
                val xy = coords(requireNotNull(point.value("coordinates"))).single()
                visit("v$i-$k",p.value("name"),locationDate(p.value("when")),lat = xy.first,lon = xy.second)
            }
            if (points.isNotEmpty()) journey(title,points) else p.nodes("LineString").firstOrNull()?.let {
                endpoints(coords(requireNotNull(it.value("coordinates"))), title).single()
            }
        }
        "gpx" -> {
            val places = (root.nodes("wpt") + root.nodes("rtept")).mapIndexed { i,p ->
                visit("p$i",p.value("name"),locationDate(p.value("time")),lat = p.getAttribute("lat").toDouble(),lon = p.getAttribute("lon").toDouble())
            }
            if (places.isEmpty()) endpoints(root.nodes("trkpt").map {
                it.getAttribute("lat").toDouble() to it.getAttribute("lon").toDouble()
            },"GPX") else listOf(journey("GPX",places))
        }
        "trainingcenterdatabase" -> endpoints(root.nodes("Position").map {
            requireNotNull(it.value("LatitudeDegrees")).toDouble() to requireNotNull(it.value("LongitudeDegrees")).toDouble()
        }, "TCX")
        else -> error("Unknown XML")
    }
}

internal fun readLocations(root: JsonElement): List<StoryJourneyDraftDto> {
    val doc = root as? JsonObject ?: JsonObject(emptyMap())
    if (doc.str("type") in setOf("FeatureCollection","Feature","Point","LineString","MultiPoint","MultiLineString")) {
        val features = if (doc.str("type") == "FeatureCollection") doc.rows("features") else listOf(doc)
        val groups = mutableMapOf<String,MutableList<StoryVisitDraftDto>>()
        features.forEachIndexed { i,f ->
            val geo = if ("geometry" in f) f.obj("geometry") else f
            val props = f.obj("properties")
            val title = props.str("journey") ?: "GeoJSON"
            val c = geo["coordinates"]?.jsonArray ?: return@forEachIndexed
            val points = when (geo.str("type")) {
                "Point" -> listOf(c)
                "MultiPoint" -> c.map { it.jsonArray }
                "LineString" -> listOf(c.first(), c.last()).distinct().map { it.jsonArray }
                "MultiLineString" -> c.flatMap { listOf(it.jsonArray.first(),it.jsonArray.last()).distinct().map { p -> p.jsonArray } }
                else -> error("Unsupported geometry")
            }
            val isTrack = geo.str("type") in setOf("LineString", "MultiLineString")
            points.forEachIndexed { k,xy ->
                val latitude = xy[1].jsonPrimitive.double
                val longitude = xy[0].jsonPrimitive.double
                groups.getOrPut(title) { mutableListOf() } += if (isTrack) {
                    // A route name, country or timestamp may describe the whole line, not either endpoint.
                    endpointCandidate("$i-$k", latitude, longitude)
                } else visit("$i-$k",props.str("name"),locationDate(props.str("date")),
                    props.str("country"),latitude,longitude)
            }
        }
        return groups.map { journey(it.key,it.value) }
    }
    val steps = doc.rows("steps").ifEmpty { doc.obj("trip").rows("steps") }.ifEmpty {
        doc.rows("trips").flatMap { it.rows("steps") }
    }
    val segments = if (root is JsonArray) root.map { it.jsonObject }
        else steps.ifEmpty { doc.rows("semanticSegments") }.ifEmpty { doc.rows("timelineObjects") }.ifEmpty { doc.rows("locations") }
    val places = segments.mapIndexedNotNull { i,row ->
        val old = row.obj("placeVisit")
        val top = row.obj("visit").obj("topCandidate")
        val location = listOf(old.obj("location"),row.obj("location"),top.obj("placeLocation"),row).first { it.isNotEmpty() || it === row }
        val geo = (location.str("latLng") ?: top.str("placeLocation"))?.removePrefix("geo:")?.replace("°","")?.split(',')
        fun coordinate(key: String, index: Int) = location.str(key)?.toDouble()
            ?: location.str(key + "E7")?.toDouble()?.div(1e7) ?: geo?.get(index)?.trim()?.toDouble()
        val lat = coordinate("latitude",0) ?: return@mapIndexedNotNull null
        val day = row.str("startTime") ?: row.str("timestamp") ?: old.obj("duration").str("startTimestamp")
            ?: old.obj("duration").str("startTimestampMs")?.toLongOrNull()?.let { Instant.ofEpochMilli(it).toString() }
            ?: row.str("start_time")?.toDoubleOrNull()?.toLong()?.let { Instant.ofEpochSecond(it).toString() }
        visit("p$i",row.str("name") ?: location.str("name"),locationDate(day),lat = lat,lon = coordinate("longitude",1))
    }
    if ("locations" in doc && places.isNotEmpty()) return listOf(journey("Timeline",
        listOf(places.first(),places.last()).distinctBy { it.latitude to it.longitude }.map { place ->
            endpointCandidate(place.clientKey, requireNotNull(place.latitude), requireNotNull(place.longitude), place.time)
        }))

    return listOf(journey(if (steps.isEmpty()) "Google Timeline" else "Polarsteps",places))
}

private fun unescape(s: String) = Regex("""\\(.)""").replace(s) { it.groupValues[1].let { c -> if (c.lowercase() == "n") "\n" else c } }

/** Supported calendar subset: current, non-recurring VEVENTs with local dates. */
internal fun readCalendar(raw: String): List<StoryJourneyDraftDto> {
    val recognized = setOf("UID", "SEQUENCE", "STATUS", "LOCATION", "SUMMARY", "DTSTART", "DTEND",
        "RRULE", "RDATE", "EXDATE", "RECURRENCE-ID", "DURATION")
    val unsupported = setOf("RRULE", "RDATE", "EXDATE", "RECURRENCE-ID", "DURATION")
    val events = mutableListOf<Map<String, String>>()
    val components = ArrayDeque<String>()
    var current: MutableMap<String, String>? = null
    var calendars = 0
    var method: String? = null

    fun contentSeparator(line: String): Int {
        var quoted = false
        for ((index, char) in line.withIndex()) {
            if (char == '"') quoted = !quoted
            if (char == ':' && !quoted) return index
        }
        return -1
    }
    val lines = raw.removePrefix("\uFEFF").replace(Regex("\\r?\\n[ \\t]"), "").lines()
    for (line in lines) {
        if (line.isBlank()) continue
        val split = contentSeparator(line)
        require(split > 0) { "Invalid calendar content line" }
        val property = line.substring(0, split).substringBefore(';').uppercase()
        val value = line.substring(split + 1)
        when (property) {
            "BEGIN" -> {
                val component = value.trim().uppercase()
                require(component.isNotBlank() && components.size < 16)
                if (component == "VCALENDAR") {
                    calendars += 1
                    require(components.isEmpty() && calendars == 1)
                } else require(components.isNotEmpty())
                if (component == "VEVENT") {
                    require(components.lastOrNull() == "VCALENDAR" && current == null)
                    current = linkedMapOf()
                }
                components.addLast(component)
            }
            "END" -> {
                val component = value.trim().uppercase()
                require(components.lastOrNull() == component)
                components.removeLast()
                if (component == "VEVENT") {
                    events += requireNotNull(current).toMap()
                    current = null
                    require(events.size <= 2000)
                }
            }
            else -> {
                require(components.isNotEmpty())
                when {
                    components.lastOrNull() == "VCALENDAR" && property == "METHOD" -> {
                        require(method == null)
                        method = value.trim().uppercase()
                    }
                    components.lastOrNull() == "VEVENT" && property in recognized -> {
                        require(property !in unsupported) { "Recurring or duration-based events require explicit conversion" }
                        val fields = requireNotNull(current)
                        require(!fields.containsKey(property)) { "Conflicting calendar property" }
                        fields[property] = if (property == "LOCATION" || property == "SUMMARY") unescape(value) else value.trim()
                    }
                    else -> Unit
                }
            }
        }
    }
    require(calendars == 1 && components.isEmpty() && current == null)
    if (method == "CANCEL") return emptyList()

    fun sequence(e: Map<String, String>): Int = e["SEQUENCE"]?.let {
        require(it.matches(Regex("[0-9]+")) && !e["UID"].isNullOrBlank())
        requireNotNull(it.toIntOrNull())
    } ?: 0

    val latest = events.withIndex().groupBy { (index, fields) ->
        fields["UID"]?.takeIf { it.isNotBlank() }?.let { "uid:$it" } ?: "anonymous:$index"
    }.values.map { revisions ->
        val highest = revisions.maxOf { sequence(it.value) }
        val winners = revisions.filter { sequence(it.value) == highest }.distinctBy { it.value }
        require(winners.size == 1) { "Conflicting calendar event revisions" }
        winners.single()
    }
    val localTime = java.time.format.DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")
        .withResolverStyle(java.time.format.ResolverStyle.STRICT)
    val dayPattern = Regex("[0-9]{8}")
    val datetimePattern = Regex("[0-9]{8}T[0-9]{6}")
    fun day(value: String): LocalDate {
        require(dayPattern.matches(value))
        return LocalDate.parse(value, java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
    }
    fun localMoment(value: String): LocalDateTime {
        // UTC event instants don't establish the local visit day without location-zone evidence.
        require(datetimePattern.matches(value))
        return LocalDateTime.parse(value, localTime)
    }
    return latest.mapNotNull { (i, fields) ->
        if (fields["STATUS"].equals("CANCELLED", true)) return@mapNotNull null
        val where = fields["LOCATION"]?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val startRaw = fields["DTSTART"] ?: error("Missing event start")
        val dateOnly = dayPattern.matches(startRaw)
        val start = if (dateOnly) day(startRaw) else localMoment(startRaw).toLocalDate()
        val place = visit("p$i", where, start.toString())
        val endRaw = fields["DTEND"]
        val until = if (endRaw != null && dateOnly) {
            day(endRaw).also { require(it.isAfter(start)) }.minusDays(1)
        } else {
            if (endRaw != null) require(localMoment(endRaw).isAfter(localMoment(startRaw)))
            null
        }
        val stay = if (until != null && until.isAfter(start)) place.copy(
            time = StoryTimeDto("DATE_RANGE", "DURATION", start.toString(), until.toString())
        ) else place
        journey(fields["SUMMARY"] ?: where, listOf(stay))
    }
}

internal fun calendar(points: List<StoryVisitDraftDto>): String {
    val events = points.filter { !it.time.approximate && it.time.startsOn != null && (it.time.precision == "EXACT_DAY" ||
        it.time.precision == "DATE_RANGE" && it.time.semantics == "DURATION") }
    require(events.isNotEmpty())
    fun escape(s: String) = s.replace("\\","\\\\").replace(",","\\,").replace(";","\\;").replace("\r","").replace("\n","\\n")
    val stamp = java.time.format.DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(Instant.now())
    return buildString {
        append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Tripventory//Past Trips//EN\r\n")
        events.forEach { v ->
            val start = LocalDate.parse(v.time.startsOn)
            val end = LocalDate.parse(v.time.endsOn ?: v.time.startsOn).plusDays(1)
            append("BEGIN:VEVENT\r\nUID:${v.clientKey}@tripventory\r\nDTSTAMP:$stamp\r\n")
            append("DTSTART;VALUE=DATE:${start.toString().replace("-","")}\r\nDTEND;VALUE=DATE:${end.toString().replace("-","")}\r\n")
            append("SUMMARY:${escape(v.rawMention)}\r\nLOCATION:${escape(v.rawMention)}\r\nEND:VEVENT\r\n")
        }
        append("END:VCALENDAR\r\n")
    }
}

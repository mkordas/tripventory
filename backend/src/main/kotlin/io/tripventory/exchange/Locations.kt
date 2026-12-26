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

internal fun endpoints(points: List<Pair<Double,Double>>, title: String): List<StoryJourneyDraftDto> {
    require(points.isNotEmpty())
    return listOf(journey(title, listOf(points.first(),points.last()).distinct().mapIndexed { i,p ->
        visit("p$i", null, lat = p.first, lon = p.second)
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
                visit("v$i-$k",p.value("name"),p.value("when"),lat = xy.first,lon = xy.second)
            }
            if (points.isNotEmpty()) journey(title,points) else p.nodes("LineString").firstOrNull()?.let {
                endpoints(coords(requireNotNull(it.value("coordinates"))), title).single()
            }
        }
        "gpx" -> {
            val places = (root.nodes("wpt") + root.nodes("rtept")).mapIndexed { i,p ->
                visit("p$i",p.value("name"),p.value("time"),lat = p.getAttribute("lat").toDouble(),lon = p.getAttribute("lon").toDouble())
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
            points.forEachIndexed { k,xy ->
                groups.getOrPut(title) { mutableListOf() } += visit("$i-$k",props.str("name"),props.str("date"),
                    props.str("country"),xy[1].jsonPrimitive.double,xy[0].jsonPrimitive.double)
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
        visit("p$i",row.str("name") ?: location.str("name"),day,lat = lat,lon = coordinate("longitude",1))
    }
    if ("locations" in doc && places.isNotEmpty()) return listOf(journey("Timeline", listOf(places.first(),places.last()).distinct()))
    return listOf(journey(if (steps.isEmpty()) "Google Timeline" else "Polarsteps",places))
}

private fun unescape(s: String) = Regex("""\\(.)""").replace(s) { it.groupValues[1].let { c -> if (c.lowercase() == "n") "\n" else c } }

internal fun readCalendar(raw: String): List<StoryJourneyDraftDto> =
    raw.replace(Regex("\\r?\\n[ \\t]"),"").split("BEGIN:VEVENT").drop(1).mapIndexedNotNull { i,block ->
        val fields = block.substringBefore("END:VEVENT").lines().associate {
            it.substringBefore(':').substringBefore(';').uppercase() to unescape(it.substringAfter(':',""))
        }
        val where = fields["LOCATION"]?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
        val day = fields["DTSTART"]?.take(8)?.let { LocalDate.parse(it, java.time.format.DateTimeFormatter.BASIC_ISO_DATE).toString() }
        val start = visit("p$i",where,day)
        val until = fields["DTEND"]?.takeIf { it.length == 8 }?.let {
            LocalDate.parse(it, java.time.format.DateTimeFormatter.BASIC_ISO_DATE).minusDays(1)
        }
        val place = if (until != null && day != null && until.isAfter(LocalDate.parse(day))) {
            start.copy(time = StoryTimeDto("DATE_RANGE","DURATION",day,until.toString()))
        } else start
        journey(fields["SUMMARY"] ?: where,listOf(place))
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

package io.tripventory.exchange

import io.tripventory.shared.api.*
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

private typealias Row = Map<String,String>
private fun Row.field(vararg names: String) = names.firstNotNullOfOrNull { get(it)?.trim()?.ifBlank { null } }

private fun table(text: String): List<Row> {
    val delimiter = listOf(',', ';', '\t').maxBy { d -> text.lineSequence().first().count { it == d } }
    val rows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    while (i <= text.length) {
        val c = text.getOrNull(i++) ?: '\n'
        when {
            c == '"' && quoted && text.getOrNull(i) == '"' -> { cell.append('"'); i++ }
            c == '"' -> quoted = !quoted
            quoted -> cell.append(c)
            c == delimiter || c == '\n' -> {
                row += cell.toString().trim()
                cell.clear()
                require(row.size <= 128)
                if (c == '\n') {
                    if (row.any(String::isNotBlank)) rows.add(row.toList())
                    require(rows.size <= 10001)
                    row.clear()
                }
            }
            c != '\r' -> cell.append(c)
        }
    }
    require(!quoted)
    if (rows.isEmpty()) return emptyList()
    val header = rows.first().map { it.lowercase().removePrefix("\uFEFF").replace(" ", "_") }
    val hasHeader = header.any { it in setOf("date","from","place","journey_id","city","origin","datum","source") }
    val keys = if (hasHeader) header else listOf("date","from","to","flight_number")
    return rows.drop(if (hasHeader) 1 else 0).map { keys.zip(it).toMap() }
}

private fun flight(row: Row, key: String): StoryFlightDraftDto {
    fun airport(vararg names: String): String {
        val raw = requireNotNull(row.field(*names)).uppercase()
        return Regex("""\(([A-Z]{3})\)""").find(raw)?.groupValues?.get(1) ?: raw.substringBefore(" ").also {
            require(it.matches(Regex("[A-Z0-9_-]{2,16}")))
        }
    }
    val raw = requireNotNull(row.field("departure_date","date","datum"))
    val day = when {
        '.' in raw -> LocalDate.parse(raw, DateTimeFormatter.ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT)).toString()
        '/' in raw -> LocalDate.parse(raw, DateTimeFormatter.ofPattern("M/d/uuuu").withResolverStyle(ResolverStyle.STRICT)).toString()
        else -> raw
    }
    val time = date(day)
    val departure = requireNotNull(time.startsOn)
    val precision = row.field("time_precision")?.uppercase() ?: if (time.precision == "EXACT_DAY") "DATE_ONLY" else time.precision
    require(precision in setOf("EXACT_INSTANT", "DATE_ONLY", "MONTH", "YEAR"))
    when (precision) {
        "EXACT_INSTANT", "DATE_ONLY" -> require(time.precision == "EXACT_DAY")
        "MONTH" -> require(time.precision == "MONTH" || (time.precision == "EXACT_DAY" && departure.endsWith("-01")))
        "YEAR" -> require(time.precision == "YEAR" || (time.precision == "EXACT_DAY" && departure.endsWith("-01-01")))
    }
    val status = row.field("status")?.uppercase() ?: "COMPLETED"
    require(status in setOf("COMPLETED", "DIVERTED", "CANCELLED", "PLANNED"))
    val facts = row.field("portable_flight")?.let {
        val rawFacts = json.parseToJsonElement(it).jsonObject
        validatePortableFlightFields(rawFacts)
        json.decodeFromJsonElement(StoryPortableFlightFactsDto.serializer(), rawFacts)
    }
    val arrivalDate = row.field("arrival_date")?.let { arrival ->
        require(arrival.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
        LocalDate.parse(arrival).toString()
    }
    return StoryFlightDraftDto(key, originIata = airport("from","origin","source","von"),
        destinationIata = airport("to","destination","nach"), departureDate = departure,
        arrivalDate = arrivalDate, departureTime = row.field("departure_time"), arrivalTime = row.field("arrival_time"),
        timePrecision = precision, status = status,
        portableFlight = facts ?: legacyPortableFlightFacts(status,precision,arrivalDate),
        flightNumber = row.field("flight_number","flight","flightnumber","flugnummer"),
        needsPassengerConfirmation = true)
}

internal fun readTables(files: Map<String,String>, lookup: PlaceLookup = { null }): List<StoryJourneyDraftDto> {
    data class GroupKey(val id: String, val standalone: Boolean = false)
    fun rows(file: String) = files[file]?.let(::table).orEmpty().mapIndexed { index, row ->
        val id = row.field("journey_id")
        val key = if (id != null) GroupKey(id) else {
            require(file == "visits.csv" || file == "flights.csv") { "A transport or order row requires an explicit journey identity" }
            GroupKey("$file:$index", standalone = true)
        }
        key to row
    }.groupBy({ it.first }, { it.second })
    val visits = rows("visits.csv")
    val legs = rows("legs.csv")
    val flights = rows("flights.csv")
    val edges = rows("order_edges.csv")
    val metadata = rows("journeys.csv")
    return (visits.keys + legs.keys + flights.keys + edges.keys + metadata.keys).map { group ->
        val (air, places) = visits[group].orEmpty().partition { it.field("from","origin","source","von") != null }
        val points = places.mapIndexed { i, row ->
            val year = row.field("year")
            val month = row.field("month")?.padStart(2, '0')
            val day = row.field("day")?.padStart(2, '0')
            require(day == null || month != null && year != null)
            val value = row.field("date") ?: when {
                month == null -> year
                else -> (year ?: "-") + "-$month" + (day?.let { "-$it" } ?: "")
            }
            val refs = row.field("place_external_ids")?.let { raw ->
                json.parseToJsonElement(raw).jsonObject.mapValues { (_, id) ->
                    require(id.jsonPrimitive.isString)
                    id.jsonPrimitive.content
                }
            }.orEmpty()
            val geoId = row.field("geo_entity_id")
            require(refs.isEmpty() || geoId == null)
            val resolvedId = if (refs.isNotEmpty()) requireNotNull(lookup(refs)) { "Unresolved portable place identity" } else geoId
            visit(row.field("visit_id") ?: "v$i", row.field("place","city"), value, row.field("country"),
                row.field("latitude")?.toDouble(), row.field("longitude")?.toDouble())
                .copy(orderRank = row.field("order")?.toInt(), notes = row.field("notes"),
                    geoEntityId = resolvedId, entityType = row.field("entity_type"),
                    countrySideCodes = row.field("country_side_codes")?.let { raw ->
                        json.parseToJsonElement(raw).jsonArray.map {
                            require(it.jsonPrimitive.isString)
                            it.jsonPrimitive.content.uppercase().also { code -> require(isPortableCountrySideCode(code)) }
                        }.also { require(it.distinct().size == it.size) }
                    }.orEmpty())
        }
        val ranked = points.filter { it.orderRank != null }.sortedBy { it.orderRank }
        require(ranked.distinctBy { it.orderRank }.size == ranked.size)
        val links = edges[group]?.map { StoryOrderEdgeDto(it.getValue("before"), it.getValue("after")) }
            ?: ranked.zipWithNext { a,b -> StoryOrderEdgeDto(a.clientKey,b.clientKey) }
        val meta = metadata[group]?.single()
        val standalone = group.standalone || when (meta?.field("standalone")?.lowercase()) {
            null, "false" -> false
            "true" -> true
            else -> error("Invalid standalone flag")
        }
        if (standalone) {
            require(points.size + air.size + flights[group].orEmpty().size == 1)
            require(legs[group].isNullOrEmpty() && links.isEmpty() && points.none { it.orderRank != null })
            require(meta?.field("order_mode").let { it == null || it == "UNORDERED" })
        }
        val mode = when {
            ranked.isNotEmpty() && ranked.size == points.size -> "ORDERED"
            links.isNotEmpty() || ranked.isNotEmpty() -> "PARTIAL"
            else -> "UNORDERED"
        }
        val importedFlights = (air + flights[group].orEmpty()).mapIndexed { i,r -> flight(r, r.field("flight_id") ?: "f$i") }
        val fallbackTitle = if (group.standalone) points.singleOrNull()?.rawMention
            ?: importedFlights.singleOrNull()?.let { "${it.originIata} – ${it.destinationIata}" } ?: "CSV"
            else group.id
        journey(meta?.field("title") ?: fallbackTitle, points, importedFlights)
            .copy(clientKey = if (standalone) "standalone-record" else "import",
            orderMode = meta?.field("order_mode") ?: mode, orderEdges = links,
            legs = legs[group].orEmpty().map { row ->
                StoryLegDraftDto(row.getValue("leg_id"), row.getValue("travel_mode"), row.getValue("direction"),
                    originLabel = row.field("origin"), destinationLabel = row.field("destination"),
                    time = row.field("date")?.let(::date))
            })
    }
}

private fun csv(header: String, rows: List<List<Any?>>): String = buildString {
    append(header).append("\r\n")
    rows.forEach { row ->
        append(row.joinToString(",") {
            val value = it?.toString().orEmpty()
            val prefix = if (it is String && value.trimStart().firstOrNull() in listOf('=', '+', '-', '@') &&
                !value.matches(Regex("--(0[1-9]|1[0-2])"))) "'" else ""
            "\"" + prefix + value.replace("\"", "\"\"") + "\""
        }).append("\r\n")
    }
}

internal fun visitsCsv(trips: List<StoryJourneyDraftDto>, externalIds: Map<String,ExternalIds>,
                       standaloneAsBlank: Boolean = false): String =
    csv("journey_id,visit_id,place,country,date,order,latitude,longitude,notes,entity_type,place_external_ids,geo_entity_id,country_side_codes",
        trips.flatMap { j ->
            j.visits.map {
                require(it.countrySideIds.isEmpty() || it.countrySideCodes.isNotEmpty())
                val refs = externalIds[it.geoEntityId]?.takeIf { ids -> ids.isNotEmpty() }
                val portableRefs = refs?.let { ids -> buildJsonObject { ids.forEach { (source,id) -> put(source,id) } }.toString() }
                val sides = buildJsonArray { it.countrySideCodes.forEach { code -> add(code) } }.toString()
                val journeyId = j.clientKey.takeUnless { standaloneAsBlank && it.startsWith("standalone-") }
                listOf(journeyId,it.clientKey,it.rawMention,it.countryCode,it.time.label(),it.orderRank,it.latitude,it.longitude,
                    it.notes,it.entityType,portableRefs,it.geoEntityId.takeIf { refs == null },sides)
            }
        })

internal fun tables(trips: List<StoryJourneyDraftDto>, externalIds: Map<String,ExternalIds> = emptyMap()): Map<String,String> {
    val files = linkedMapOf(
        "journeys.csv" to csv("journey_id,title,order_mode,standalone", trips.map {
            listOf(it.clientKey,it.title,it.orderMode,it.clientKey.startsWith("standalone-"))
        }),
        "visits.csv" to visitsCsv(trips, externalIds),
        "legs.csv" to csv("journey_id,leg_id,travel_mode,direction,origin,destination,date", trips.flatMap { j ->
            j.legs.map { listOf(j.clientKey,it.clientKey,it.travelMode,it.direction,it.originLabel,it.destinationLabel,it.time?.label()) }
        }),
        "flights.csv" to csv("journey_id,flight_id,date,from,to,flight_number,status,time_precision,departure_date,departure_time,arrival_date,arrival_time,portable_flight", trips.flatMap { j ->
            j.flights.map { f ->
                val portable = f.portableFlight?.takeUnless { it.legacyScheduledOnly }?.let { facts ->
                    json.encodeToString(StoryPortableFlightFactsDto.serializer(),
                        facts.copy(actualDestinationAirportId = null, actualDestinationOptions = emptyList(),
                            arrivalDateNeedsReview = false, arrivalDateOptions = emptyList()))
                }
                listOf(j.clientKey,f.clientKey,f.flightDate(),f.originIata,f.destinationIata,f.flightNumber,
                    f.status,f.timePrecision,f.departureDate,f.departureTime,f.arrivalDate,f.arrivalTime,portable)
            }
        }),
        "order_edges.csv" to csv("journey_id,before,after", trips.flatMap { j ->
            j.orderEdges.map { listOf(j.clientKey,it.beforeKey,it.afterKey) }
        })
    )
    files["datapackage.json"] = buildJsonObject {
        putJsonArray("resources") {
            files.keys.forEach { addJsonObject { put("name",it.substringBefore('.')); put("path",it) } }
        }
    }.toString()
    return files
}

internal fun StoryFlightDraftDto.flightDate() = departureDate?.take(when(timePrecision) {
    "YEAR" -> 4
    "MONTH" -> 7
    else -> 10
})

internal fun flightCsv(trips: List<StoryJourneyDraftDto>, memory: Boolean): String {
    val header = if (memory) "Date,From,To,Flight Number,Airline,Aircraft,Registration,Seat,Class,Reason"
        else "Date,From,To,Flight_Number,Airline,Distance,Duration,Seat,Seat_Type,Class,Reason,Plane,Registration,Trip,Note,From_OID,To_OID,Airline_OID,Plane_OID"
    val flights = trips.flatMap { it.flights }
    require(flights.isNotEmpty())
    return csv(header, flights.map { listOf(it.flightDate(),it.originIata,it.destinationIata,it.flightNumber) +
        List(header.count { c -> c == ',' } - 3) { "" } })
}

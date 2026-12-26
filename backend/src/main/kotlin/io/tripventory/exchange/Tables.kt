package io.tripventory.exchange

import io.tripventory.shared.api.*
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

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
            require(it.matches(Regex("[A-Z0-9]{3,4}")))
        }
    }
    val raw = requireNotNull(row.field("date","datum","departure_date")).substringBefore(" ")
    val day = when {
        '.' in raw -> LocalDate.parse(raw, DateTimeFormatter.ofPattern("d.M.uuuu")).toString()
        '/' in raw -> LocalDate.parse(raw, DateTimeFormatter.ofPattern("M/d/uuuu")).toString()
        else -> raw
    }
    val time = date(day)
    return StoryFlightDraftDto(key, originIata = airport("from","origin","source","von"),
        destinationIata = airport("to","destination","nach"), departureDate = requireNotNull(time.startsOn),
        timePrecision = if (time.precision == "EXACT_DAY") "DATE_ONLY" else time.precision,
        flightNumber = row.field("flight_number","flight","flightnumber","flugnummer"),
        needsPassengerConfirmation = true)
}

internal fun readTables(files: Map<String,String>): List<StoryJourneyDraftDto> {
    fun rows(file: String) = files[file]?.let(::table).orEmpty().groupBy { it.field("journey_id") ?: "CSV" }
    val visits = rows("visits.csv")
    val legs = rows("legs.csv")
    val flights = rows("flights.csv")
    val edges = rows("order_edges.csv")
    val metadata = rows("journeys.csv")
    return (visits.keys + legs.keys + flights.keys + edges.keys + metadata.keys).map { id ->
        val (air, places) = visits[id].orEmpty().partition { it.field("from","origin","source","von") != null }
        val points = places.mapIndexed { i, row ->
            val year = row.field("year")
            val month = row.field("month")?.padStart(2, '0')
            val day = row.field("day")?.padStart(2, '0')
            require(day == null || month != null && year != null)
            val value = row.field("date") ?: when {
                month == null -> year
                else -> (year ?: "-") + "-$month" + (day?.let { "-$it" } ?: "")
            }
            visit(row.field("visit_id") ?: "v$i", row.field("place","city"), value, row.field("country"),
                row.field("latitude")?.toDouble(), row.field("longitude")?.toDouble())
                .copy(orderRank = row.field("order")?.toInt(), notes = row.field("notes"))
        }
        val ranked = points.filter { it.orderRank != null }.sortedBy { it.orderRank }
        require(ranked.distinctBy { it.orderRank }.size == ranked.size)
        val links = edges[id]?.map { StoryOrderEdgeDto(it.getValue("before"), it.getValue("after")) }
            ?: ranked.zipWithNext { a,b -> StoryOrderEdgeDto(a.clientKey,b.clientKey) }
        val meta = metadata[id]?.single()
        val mode = when {
            links.isEmpty() -> "UNORDERED"
            ranked.size == points.size && ranked.isNotEmpty() -> "ORDERED"
            else -> "PARTIAL"
        }
        journey(meta?.field("title") ?: id, points, (air + flights[id].orEmpty()).mapIndexed { i,r ->
            flight(r, r.field("flight_id") ?: "f$i")
        }).copy(orderMode = meta?.field("order_mode") ?: mode, orderEdges = links,
            legs = legs[id].orEmpty().map { row ->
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

internal fun tables(trips: List<StoryJourneyDraftDto>): Map<String,String> {
    val files = linkedMapOf(
        "journeys.csv" to csv("journey_id,title,order_mode", trips.map { listOf(it.clientKey,it.title,it.orderMode) }),
        "visits.csv" to csv("journey_id,visit_id,place,country,date,order,latitude,longitude,notes", trips.flatMap { j ->
            j.visits.map { listOf(j.clientKey,it.clientKey,it.rawMention,it.countryCode,it.time.label(),it.orderRank,it.latitude,it.longitude,it.notes) }
        }),
        "legs.csv" to csv("journey_id,leg_id,travel_mode,direction,origin,destination,date", trips.flatMap { j ->
            j.legs.map { listOf(j.clientKey,it.clientKey,it.travelMode,it.direction,it.originLabel,it.destinationLabel,it.time?.label()) }
        }),
        "flights.csv" to csv("journey_id,flight_id,date,from,to,flight_number", trips.flatMap { j ->
            j.flights.map { listOf(j.clientKey,it.clientKey,it.flightDate(),it.originIata,it.destinationIata,it.flightNumber) }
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

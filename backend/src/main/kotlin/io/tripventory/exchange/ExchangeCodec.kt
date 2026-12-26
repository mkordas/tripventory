package io.tripventory.exchange

import io.tripventory.shared.api.*
import io.tripventory.shared.domain.story.OrderEdge
import io.tripventory.shared.domain.story.OrderGraph
import io.tripventory.shared.domain.story.OrderValidationResult
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.YearMonth
import io.tripventory.visits.domain.VisitDateRange
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitEpisode
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.io.ByteArrayOutputStream

internal const val LIMIT = 8 * 1024 * 1024
internal val json = Json { ignoreUnknownKeys = true }
internal fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.bool(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
internal fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.rows(key: String) = get(key)?.jsonArray?.map { it.jsonObject }.orEmpty()

internal fun date(value: String?): StoryTimeDto {
    val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return StoryTimeDto()
    val (start, end, precision) = when {
        raw.startsWith("--") -> {
            require(raw.length == 4 && raw.drop(2).toInt() in 1..12)
            return StoryTimeDto(semantics = "WINDOW", rawExpression = raw)
        }
        raw.length == 4 -> Triple(LocalDate.of(raw.toInt(), 1, 1), LocalDate.of(raw.toInt(), 12, 31), "YEAR")
        raw.length == 7 -> YearMonth.parse(raw).run { Triple(atDay(1), atEndOfMonth(), "MONTH") }
        else -> LocalDate.parse(raw.take(10)).let { Triple(it, it, "EXACT_DAY") }
    }
    val semantics = VisitEpisode.defaultSemantics(VisitDatePrecision.valueOf(precision)).name
    return StoryTimeDto(precision, semantics, start.toString(), end.toString())
}

internal fun StoryTimeDto.label() = when (precision) {
    "MONTH" -> startsOn?.take(7)
    "YEAR" -> startsOn?.take(4)
    "EXACT_DAY" -> startsOn?.takeUnless { approximate }
    "UNKNOWN" -> rawExpression?.takeIf { it.matches(Regex("--(0[1-9]|1[0-2])")) }
    else -> null
}

private fun JsonObject.time(): StoryTimeDto {
    val t = obj("time")
    val approx = t["approximate"]?.takeUnless { it is JsonNull }?.let {
        requireNotNull(t.bool("approximate")) { "approximate must be a JSON boolean" }
    }
    val value = t.str("value") ?: t.str("month")?.let {
        (t.str("year") ?: "-") + "-" + it.padStart(2, '0')
    }
    val normalized = value ?: t.str("year")?.takeIf { "startsOn" !in t }
    return if (normalized == null) json.decodeFromJsonElement<StoryTimeDto>(t)
        else date(normalized).copy(semantics = t.str("semantics") ?: if (value != null && value.startsWith("--")) "WINDOW" else date(normalized).semantics, approximate = approx ?: false)
}

internal fun journey(title: String, visits: List<StoryVisitDraftDto> = emptyList(),
                     flights: List<StoryFlightDraftDto> = emptyList()) =
    StoryJourneyDraftDto("import", title.take(160), visits = visits, flights = flights)

internal fun visit(id: String, name: String?, value: String? = null, country: String? = null,
                   lat: Double? = null, lon: Double? = null): StoryVisitDraftDto {
    require((lat == null && lon == null) || (lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0))
    val label = name?.trim()?.takeIf { it.isNotEmpty() } ?: "${requireNotNull(lat)}, $lon"
    return StoryVisitDraftDto(id, label.take(120), countryCode = country, latitude = lat, longitude = lon, time = date(value))
}

private fun StoryTimeDto.portable(): JsonObject {
    val fields = json.encodeToJsonElement(this).jsonObject
    val month = label()?.takeIf { it.startsWith("--") } ?: return fields
    return JsonObject(fields + ("month" to JsonPrimitive(month.drop(2).toInt())))
}

private fun JsonObject.event(): JsonObject = JsonObject(this - "clientKey" + ("id" to getValue("clientKey")))

internal typealias ExternalIds = Map<String,String>
internal typealias PlaceLookup = (ExternalIds) -> String?

internal fun tvx(journeys: List<StoryJourneyDraftDto>, externalIds: Map<String,ExternalIds>) = buildJsonObject {
    put("format", "tripventory")
    put("schemaVersion", "1.0")
    putJsonArray("journeys") {
        journeys.forEach { j ->
            addJsonObject {
                put("id", j.clientKey)
                if (j.clientKey.startsWith("standalone-")) put("standalone",true)
                put("title", j.title)
                put("orderMode", j.orderMode)
                put("time", j.time.portable())
                j.notes?.let { put("notes", it) }
                j.originLabel?.let { put("originLabel", it) }
                j.returnLabel?.let { put("returnLabel", it) }
                putJsonArray("visits") {
                    j.visits.forEach { v ->
                        addJsonObject {
                            put("id", v.clientKey)
                            putJsonObject("place") {
                                put("name", v.rawMention)
                                v.countryCode?.let { put("countryCode", it) }
                                v.entityType?.let { put("type", it) }
                                val references = externalIds[v.geoEntityId]
                                if (references != null) put("externalIds",json.encodeToJsonElement(references))
                                else v.geoEntityId?.let { put("geoEntityId",it) }
                                if (v.longitude != null && v.latitude != null) {
                                    putJsonObject("geometry") {
                                        put("type", "Point")
                                        putJsonArray("coordinates") { add(v.longitude!!); add(v.latitude!!) }
                                    }
                                }
                            }
                            put("time", v.time.portable())
                            v.orderRank?.let { put("orderRank", it) }
                            v.notes?.let { put("notes", it) }
                            v.groupLabel?.let { put("groupLabel", it) }
                            put("countrySideIds", json.encodeToJsonElement(v.countrySideIds))
                        }
                    }
                }
                putJsonArray("legs") {
                    j.legs.forEach { leg ->
                        val fields = json.encodeToJsonElement(leg.copy(originGeoEntityId = null, destinationGeoEntityId = null))
                            .jsonObject.event()
                        add(leg.time?.let { JsonObject(fields + ("time" to it.portable())) } ?: fields)
                    }
                }
                putJsonArray("flights") {
                    j.flights.forEach {
                        add(json.encodeToJsonElement(it.copy(originAirportId = null, destinationAirportId = null)).jsonObject.event())
                    }
                }
                putJsonArray("orderEdges") {
                    j.orderEdges.forEach { addJsonObject { put("before", it.beforeKey); put("after", it.afterKey) } }
                }
            }
        }
    }
}.toString()

private fun readTvx(root: JsonObject, lookup: PlaceLookup): List<StoryJourneyDraftDto> {
    require(root.str("format") == "tripventory" && root.str("schemaVersion") == "1.0")
    val journeys = root.rows("journeys")
    require(journeys.distinctBy { it.str("id") }.size == journeys.size)
    return journeys.map { j ->
        val rawVisits = j.rows("visits")
        require(rawVisits.size <= 2000)
        val visits = rawVisits.map { v ->
            val p = v.obj("place")
            val xy = p.obj("geometry")["coordinates"]?.jsonArray
            if (xy != null) require(xy.size == 2 && p.obj("geometry").str("type") == "Point")
            val external = p.obj("externalIds").mapValues { it.value.jsonPrimitive.content }
            val localId = if (external.isEmpty()) p.str("geoEntityId") else lookup(external)
            visit(v.getValue("id").jsonPrimitive.content, p.str("name"), country = p.str("countryCode"),
                lat = xy?.get(1)?.jsonPrimitive?.double, lon = xy?.get(0)?.jsonPrimitive?.double).copy(
                time = v.time(), geoEntityId = localId, entityType = p.str("type"),
                groupLabel = v.str("groupLabel"), notes = v.str("notes"), orderRank = v.str("orderRank")?.toInt(),
                countrySideIds = v["countrySideIds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty())
        }
        val rawLegs = j.rows("legs")
        val rawFlights = j.rows("flights")
        require(rawVisits.size + rawLegs.size + rawFlights.size <= 2000)
        val legs = rawLegs.map { l ->
            val key = requireNotNull(l.str("id") ?: l.str("clientKey"))
            val leg = json.decodeFromJsonElement<StoryLegDraftDto>(JsonObject(l + ("clientKey" to JsonPrimitive(key)) - "time"))
            leg.copy(originGeoEntityId = null, destinationGeoEntityId = null,
                originLabel = leg.originLabel ?: l.obj("origin").str("countryCode"),
                destinationLabel = leg.destinationLabel ?: l.obj("destination").str("countryCode"),
                time = if (l["time"] is JsonObject) l.time() else null)
        }
        val flights = rawFlights.map { f ->
            val key = requireNotNull(f.str("id") ?: f.str("clientKey"))
            json.decodeFromJsonElement<StoryFlightDraftDto>(JsonObject(f + ("clientKey" to JsonPrimitive(key))))
                .copy(originAirportId = null, destinationAirportId = null, included = true)
        }
        requireNotNull(j.str("id"))
        val standalone = j["standalone"]?.takeUnless { it is JsonNull }?.let {
            requireNotNull(j.bool("standalone")) { "standalone must be a JSON boolean" }
        } ?: false
        require(!standalone || visits.size + flights.size == 1 && legs.isEmpty())
        StoryJourneyDraftDto(if (standalone) "standalone-record" else "group", requireNotNull(j.str("title")), time = j.time(),
            orderMode = j.str("orderMode") ?: "UNORDERED", notes = j.str("notes"),
            originLabel = j.str("originLabel"), returnLabel = j.str("returnLabel"),
            visits = visits, legs = legs, flights = flights, orderEdges = j.rows("orderEdges").map {
                StoryOrderEdgeDto(requireNotNull(it.str("before")), requireNotNull(it.str("after")))
            })
    }
}

internal fun readExchange(name: String, bytes: ByteArray, lookup: PlaceLookup = { null }): List<StoryJourneyDraftDto> {
    require(bytes.size in 1..LIMIT)
    val ext = name.substringAfterLast('.').lowercase()
    val raw by lazy { bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").trim() }
    val trips = when (ext) {
        "fit" -> readFit(bytes)
        "zip", "kmz" -> {
            val files = mutableMapOf<String, ByteArray>()
            ZipInputStream(bytes.inputStream()).use { zip ->
                var budget = LIMIT
                var count = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= 128)
                    val data = zip.readNBytes(budget + 1)
                    budget -= data.size
                    require(budget >= 0)
                    if (!entry.isDirectory) {
                        val normalized = entry.name.replace('\\', '/')
                        val base = normalized.substringAfterLast('/')
                        if (!normalized.startsWith("__MACOSX/") && !base.startsWith("._") && base.isNotEmpty()) {
                            require(files.put(base, data) == null)
                        }
                    }
                }
            }
            val tableNames = setOf("journeys.csv", "visits.csv", "legs.csv", "flights.csv", "order_edges.csv")
            when {
                "history.tvx.json" in files -> readTvx(
                    json.parseToJsonElement(files.getValue("history.tvx.json").decodeToString(throwOnInvalidSequence = true)).jsonObject,
                    lookup
                )
                "visits.csv" in files -> readTables(
                    files.filterKeys { it in tableNames }.mapValues { it.value.decodeToString(throwOnInvalidSequence = true) }
                )
                else -> files.filter { (file, data) ->
                    val fileExt = file.substringAfterLast('.').lowercase()
                    file != "datapackage.json" && fileExt in setOf("kml","gpx","json","csv","ics","tcx","fit") &&
                        data.isNotEmpty() && (fileExt == "fit" || data.decodeToString(throwOnInvalidSequence = true).isNotBlank())
                }.flatMap { (file, data) -> readExchange(file, data, lookup) }
            }
        }
        "csv" -> readTables(mapOf("visits.csv" to raw))
        "ics" -> readCalendar(raw)
        "gpx", "xml", "kml", "tcx" -> readXml(bytes)
        "json", "geojson" -> {
            val root = json.parseToJsonElement(raw)
            if ((root as? JsonObject)?.str("format") == "tripventory") readTvx(root,lookup) else readLocations(root)
        }
        else -> error("Unsupported file")
    }
    require(trips.isNotEmpty() && trips.size <= 1000)
    require(trips.sumOf { it.visits.size + it.flights.size + it.legs.size } <= 2000)
    return trips.mapIndexed { i, j ->
        val ids = j.visits.map { it.clientKey } + j.flights.map { it.clientKey } + j.legs.map { it.clientKey }
        val keys = ids.mapIndexed { n, key -> key to "j$i-$n" }.toMap()
        require(ids.isNotEmpty() && keys.size == ids.size && ids.none { it.isBlank() })
        require(j.orderEdges.size <= 10000)
        require(j.title.isNotBlank() && j.orderMode in setOf("ORDERED", "PARTIAL", "UNORDERED"))
        require(j.orderMode != "UNORDERED" || j.orderEdges.isEmpty())
        val ranks = j.visits.mapNotNull { it.orderRank }
        require(j.orderMode != "UNORDERED" || ranks.isEmpty())
        if (j.orderMode == "ORDERED" && j.visits.size > 1) {
            require(ranks.distinct().size == j.visits.size)
        }
        j.visits.forEach { v ->
            VisitDateRange.normalize(VisitDatePrecision.valueOf(v.time.precision),
                v.time.startsOn?.let(LocalDate::parse),v.time.endsOn?.let(LocalDate::parse))
        }
        val rankEdges = if (j.orderMode == "ORDERED") j.visits.sortedBy { it.orderRank }.zipWithNext { a,b ->
            StoryOrderEdgeDto(a.clientKey,b.clientKey)
        } else emptyList()
        val edges = (j.orderEdges + rankEdges).distinct().map { StoryOrderEdgeDto(keys.getValue(it.beforeKey), keys.getValue(it.afterKey)) }
        require(OrderGraph.validate(keys.values, edges.map { OrderEdge(it.beforeKey, it.afterKey) }) is OrderValidationResult.Valid)
        j.copy(clientKey = if (j.clientKey.startsWith("standalone-")) "standalone-$i" else "j$i", visits = j.visits.map { it.copy(clientKey = keys.getValue(it.clientKey)) },
            legs = j.legs.map { it.copy(clientKey = keys.getValue(it.clientKey)) },
            flights = j.flights.map { it.copy(clientKey = keys.getValue(it.clientKey)) }, orderEdges = edges)
    }
}

internal fun pack(files: Map<String, String>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        files.forEach { (name, data) ->
            zip.putNextEntry(java.util.zip.ZipEntry(name))
            zip.write(data.toByteArray())
            zip.closeEntry()
        }
    }
    return output.toByteArray()
}

package io.tripventory.exchange

import io.tripventory.shared.api.*
import io.tripventory.shared.domain.TravelMode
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
        raw.matches(Regex("--(0[1-9]|1[0-2])")) ->
            return StoryTimeDto(semantics = "WINDOW", rawExpression = raw)
        raw.matches(Regex("[0-9]{4}")) ->
            Triple(LocalDate.of(raw.toInt(), 1, 1), LocalDate.of(raw.toInt(), 12, 31), "YEAR")
        raw.matches(Regex("[0-9]{4}-(0[1-9]|1[0-2])")) ->
            YearMonth.parse(raw).run { Triple(atDay(1), atEndOfMonth(), "MONTH") }
        raw.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) ->
            LocalDate.parse(raw).let { Triple(it, it, "EXACT_DAY") }
        else -> throw IllegalArgumentException("Invalid travel date")
    }
    require(start.year in 1..9999 && end.year in 1..9999)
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
    t["approximate"]?.takeUnless { it is JsonNull }?.let {
        requireNotNull(t.bool("approximate")) { "approximate must be a JSON boolean" }
    }
    val rawValue = t.str("value")
    val monthValue = t.str("month")?.let { (t.str("year") ?: "-") + "-" + it.padStart(2, '0') }
    require(rawValue == null || monthValue == null || rawValue == monthValue) {
        "Contradictory time values"
    }
    val normalized = rawValue ?: monthValue ?: t.str("year")?.takeIf { "startsOn" !in t }
    val typed = json.decodeFromJsonElement<StoryTimeDto>(t)
    if (normalized == null) return typed
    val date = date(normalized)
    require("precision" !in t || typed.precision == date.precision)
    require("startsOn" !in t || typed.startsOn == date.startsOn)
    require("endsOn" !in t || typed.endsOn == date.endsOn)
    return typed.copy(
        precision = date.precision,
        semantics = t.str("semantics") ?: date.semantics,
        startsOn = date.startsOn,
        endsOn = date.endsOn,
        rawExpression = typed.rawExpression ?: date.rawExpression,
    )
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

internal fun tvx(journeys: List<StoryJourneyDraftDto>, externalIds: Map<String,ExternalIds>,
                 metadata: Map<String, EndpointMetadata> = emptyMap()) = buildJsonObject {
    put("format", "tripventory")
    put("schemaVersion", "1.1")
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
                                putIdentity(v.geoEntityId, externalIds[v.geoEntityId])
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
                            if (v.countrySideCodes.isNotEmpty()) put("countrySideCodes", json.encodeToJsonElement(v.countrySideCodes))
                            else put("countrySideIds", json.encodeToJsonElement(v.countrySideIds))
                        }
                    }
                }
                putJsonArray("legs") {
                    j.legs.forEach { leg ->
                        val fields = json.encodeToJsonElement(leg.copy(originGeoEntityId = null, destinationGeoEntityId = null))
                            .jsonObject.event()
                        addJsonObject {
                            fields.forEach { (key, value) -> put(key, value) }
                            leg.time?.let { put("time", it.portable()) }
                            putEndpoint("origin", leg.originGeoEntityId, leg.originLabel, externalIds, metadata)
                            putEndpoint("destination", leg.destinationGeoEntityId, leg.destinationLabel, externalIds, metadata)
                        }
                    }
                }
                putJsonArray("flights") {
                    j.flights.forEach {
                        val fields = json.encodeToJsonElement(it.copy(
                            originAirportId = null, destinationAirportId = null,
                            originOptions = emptyList(), destinationOptions = emptyList(),
                            portableFlight = it.portableFlight?.takeUnless { facts -> facts.legacyScheduledOnly }?.copy(actualDestinationAirportId = null,
                                actualDestinationOptions = emptyList(), legacyScheduledOnly = false,
                                arrivalDateNeedsReview = false, arrivalDateOptions = emptyList())
                        )).jsonObject.event()
                        add(JsonObject(fields + ("timePrecision" to JsonPrimitive(it.timePrecision)) +
                            ("status" to JsonPrimitive(it.status))))
                    }
                }
                putJsonArray("orderEdges") {
                    j.orderEdges.forEach { addJsonObject { put("before", it.beforeKey); put("after", it.afterKey) } }
                }
            }
        }
    }
}.toString()

internal fun validatePortableFlightFields(facts: JsonObject) {
    require(facts.keys.all { it in setOf("scheduledDeparture","scheduledArrival","actualDeparture","actualArrival",
        "actualDestinationCode","departureSpanStart","departureSpanEnd","marketingCarrierCode","operatingCarrierCode") })
    for (field in listOf("scheduledDeparture","scheduledArrival","actualDeparture","actualArrival")) {
        facts[field]?.let { require(it.jsonObject.keys == setOf("localDateTime","timeZoneId","utcOffset","instant")) }
    }
}

internal fun legacyPortableFlightFacts(status: String, precision: String, arrivalDate: String?): StoryPortableFlightFactsDto? =
    if (status == "COMPLETED") StoryPortableFlightFactsDto(
        legacyScheduledOnly = true, arrivalDateNeedsReview = precision == "DATE_ONLY" && arrivalDate == null
    ) else null

private fun readTvx(root: JsonObject, lookup: PlaceLookup, endpoints: EndpointLookup): List<StoryJourneyDraftDto> {
    require(root.str("format") == "tripventory" && root.str("schemaVersion") in setOf("1.0", "1.1"))
    val journeys = root.rows("journeys")
    require(journeys.distinctBy { it.str("id") }.size == journeys.size)
    return journeys.map { j ->
        val rawVisits = j.rows("visits")
        require(rawVisits.size <= 2000)
        val visits = rawVisits.map { v ->
            val p = v.getValue("place").jsonObject.placeReference(lookup, endpoint = false)
            require(!("countrySideIds" in v && "countrySideCodes" in v)) { "Conflicting country side identity formats" }
            visit(v.getValue("id").jsonPrimitive.content, p.name, country = p.country,
                lat = p.latitude, lon = p.longitude).copy(
                time = v.time(), geoEntityId = p.id, entityType = p.type,
                groupLabel = v.str("groupLabel"), notes = v.str("notes"), orderRank = v.str("orderRank")?.toInt(),
                countrySideIds = v["countrySideIds"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                countrySideCodes = v["countrySideCodes"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty())
        }
        val rawLegs = j.rows("legs")
        val rawFlights = j.rows("flights")
        require(rawVisits.size + rawLegs.size + rawFlights.size <= 2000)
        val legs = rawLegs.map { l ->
            val key = requireNotNull(l.str("id") ?: l.str("clientKey"))
            val leg = json.decodeFromJsonElement<StoryLegDraftDto>(JsonObject(l + ("clientKey" to JsonPrimitive(key)) - "time"))
            val time = if (l["time"] is JsonObject) l.time() else null
            val span = time ?: j.time()
            fun endpoint(key: String, label: String?): Pair<String?, String?> {
                val place = l[key]?.jsonObject?.placeReference(lookup, endpoint = true)
                    ?: return null to label
                val id = endpoints(place, span)
                val display = place.name ?: place.iata ?: label ?: place.country
                return id to display
            }
            val (fromId, fromLabel) = endpoint("origin", leg.originLabel)
            val (toId, toLabel) = endpoint("destination", leg.destinationLabel)
            // Flat DTO IDs from untrusted files never bypass the endpoint resolver.
            leg.copy(originGeoEntityId = fromId, destinationGeoEntityId = toId,
                originLabel = fromLabel, destinationLabel = toLabel, time = time)
        }
        val flights = rawFlights.map { f ->
            val key = requireNotNull(f.str("id") ?: f.str("clientKey"))
            f["portableFlight"]?.let { validatePortableFlightFields(it.jsonObject) }
            val decoded = json.decodeFromJsonElement<StoryFlightDraftDto>(JsonObject(f + ("clientKey" to JsonPrimitive(key))))
            val portable = decoded.portableFlight?.also {
                require(!it.legacyScheduledOnly) { "Portable facts must not claim legacy inference" }
            }?.copy(actualDestinationAirportId = null, actualDestinationOptions = emptyList())
                ?: legacyPortableFlightFacts(decoded.status, decoded.timePrecision, decoded.arrivalDate)
            decoded.copy(originAirportId = null, destinationAirportId = null,
                originOptions = emptyList(), destinationOptions = emptyList(),
                portableFlight = portable, included = true)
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

internal fun readExchange(name: String, bytes: ByteArray, lookup: PlaceLookup = { null }): List<StoryJourneyDraftDto> =
    readExchangeWithEndpoints(name, bytes, { ref, _ ->
        require(ref.iata == null) { "IATA requires dated airport resolution" }
        ref.id
    }, lookup)

internal fun readExchangeWithEndpoints(
    name: String, bytes: ByteArray, endpoints: EndpointLookup, lookup: PlaceLookup,
): List<StoryJourneyDraftDto> {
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
                    lookup, endpoints
                )
                "visits.csv" in files -> readTables(
                    files.filterKeys { it in tableNames }.mapValues { it.value.decodeToString(throwOnInvalidSequence = true) }, lookup
                )
                else -> files.filter { (file, data) ->
                    val fileExt = file.substringAfterLast('.').lowercase()
                    file != "datapackage.json" && fileExt in setOf("kml","gpx","json","csv","ics","tcx","fit") &&
                        data.isNotEmpty() && (fileExt == "fit" || data.decodeToString(throwOnInvalidSequence = true).isNotBlank())
                }.flatMap { (file, data) -> readExchangeWithEndpoints(file, data, endpoints, lookup) }
            }
        }
        "csv" -> readTables(mapOf("visits.csv" to raw), lookup)
        "ics" -> readCalendar(raw)
        "gpx", "xml", "kml", "tcx" -> readXml(bytes)
        "json", "geojson" -> {
            val root = json.parseToJsonElement(raw)
            if ((root as? JsonObject)?.str("format") == "tripventory") readTvx(root,lookup,endpoints) else readLocations(root)
        }
        else -> error("Unsupported file")
    }
    requireExchangeSize(trips)
    return trips.mapIndexed { i, j ->
        val ids = j.visits.map { it.clientKey } + j.flights.map { it.clientKey } + j.legs.map { it.clientKey }
        val keys = ids.mapIndexed { n, key -> key to "j$i-$n" }.toMap()
        require(ids.isNotEmpty() && keys.size == ids.size && ids.none { it.isBlank() })
        require(j.orderEdges.size <= 10000)
        require(j.title.isNotBlank() && j.orderMode in setOf("ORDERED", "PARTIAL", "UNORDERED"))
        // A portable record must never silently become OTHER during commit. Explicit
        // unsupported modes can be imported once the matching domain/migration exists.
        val legs = j.legs.map { leg ->
            val raw = leg.travelMode.trim()
            val canonical = TravelMode.fromStoryApi(raw)
            require(canonical != TravelMode.OTHER || raw.equals("OTHER", ignoreCase = true)) {
                "Unsupported transport mode in travel file"
            }
            leg.copy(travelMode = canonical.name)
        }
        require(j.orderMode != "UNORDERED" || j.orderEdges.isEmpty())
        val ranks = j.visits.mapNotNull { it.orderRank }
        require(j.orderMode != "UNORDERED" || ranks.isEmpty())
        if (j.orderMode == "ORDERED" && j.visits.size > 1) {
            require(ranks.distinct().size == j.visits.size)
        }
        (listOf(j.time) + j.visits.map { it.time } + j.legs.mapNotNull { it.time }).forEach { time ->
            VisitDateRange.normalize(VisitDatePrecision.valueOf(time.precision),
                time.startsOn?.let(LocalDate::parse), time.endsOn?.let(LocalDate::parse))
            io.tripventory.visits.domain.VisitDateSemantics.valueOf(time.semantics)
        }
        val rankEdges = if (j.orderMode == "ORDERED") j.visits.sortedBy { it.orderRank }.zipWithNext { a,b ->
            StoryOrderEdgeDto(a.clientKey,b.clientKey)
        } else emptyList()
        val edges = (j.orderEdges + rankEdges).distinct().map { StoryOrderEdgeDto(keys.getValue(it.beforeKey), keys.getValue(it.afterKey)) }
        require(OrderGraph.validate(keys.values, edges.map { OrderEdge(it.beforeKey, it.afterKey) }) is OrderValidationResult.Valid)
        j.copy(clientKey = if (j.clientKey.startsWith("standalone-")) "standalone-$i" else "j$i", visits = j.visits.map { it.copy(clientKey = keys.getValue(it.clientKey)) },
            legs = legs.map { it.copy(clientKey = keys.getValue(it.clientKey)) },
            flights = j.flights.map { it.copy(clientKey = keys.getValue(it.clientKey)) }, orderEdges = edges)
    }
}

internal fun requireExchangeSize(trips: List<StoryJourneyDraftDto>) {
    require(trips.size in 1..1_000) { "Expected 1 to 1,000 journeys" }
    require(trips.sumOf { it.visits.size.toLong() + it.flights.size + it.legs.size } <= 2_000L) {
        "Exchange exceeds 2,000 events"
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

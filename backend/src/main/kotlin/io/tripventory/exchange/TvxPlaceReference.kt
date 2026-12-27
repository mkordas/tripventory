package io.tripventory.exchange

import io.tripventory.shared.api.StoryTimeDto
import kotlinx.serialization.json.*

/** A transport endpoint can be a facility without creating a visit or a flight. */
internal data class TvxPlaceReference(
    val name: String?,
    val type: String?,
    val country: String?,
    val id: String?,
    val iata: String?,
    val latitude: Double?,
    val longitude: Double?,
)

internal typealias EndpointLookup = (TvxPlaceReference, StoryTimeDto?) -> String?

internal fun JsonObject.placeReference(lookup: PlaceLookup, endpoint: Boolean): TvxPlaceReference {
    fun field(key: String) = get(key)?.jsonPrimitive?.let {
        require(it.isString && it.content.isNotBlank())
        it.content
    }
    val type = field("type")
    val country = field("countryCode")
    val name = field("name")
    // Exported canonical names can fill geo_entity.canonical_name VARCHAR(240).
    // Count Unicode characters independently of the shorter saved display labels.
    require(name == null || name.codePointCount(0, name.length) <= 240)
    require(country == null || country.matches(Regex("[A-Za-z]{2,3}")))
    require(type == null || type in setOf("CITY", "ATTRACTION", "TERRITORIAL_UNIT") ||
        (endpoint && type in setOf("AIRPORT", "TRANSPORT_HUB")))
    require(listOf("catalogueId", "geoEntityId", "externalIds", "iata").count { it in this } <= 1) {
        "Conflicting explicit place identifiers"
    }
    val iata = field("iata")
    require(iata == null || (endpoint && type == "AIRPORT" && iata.matches(Regex("[A-Z]{3}"))))
    val refs = when {
        "catalogueId" in this -> {
            val key = requireNotNull(field("catalogueId"))
            val namespace = key.substringBefore(':')
            val value = key.substringAfter(':', "")
            require(value.matches(Regex("[a-zA-Z0-9._-]{1,120}")))
            when (namespace) {
                "curated" -> {
                    require(type == null || type == "ATTRACTION")
                    mapOf("tripventory_curated_sight" to value)
                }
                "airport" -> {
                    require(endpoint && type == "AIRPORT")
                    mapOf("airport_ident" to value)
                }
                else -> error("Unknown catalogue namespace")
            }
        }
        "externalIds" in this -> getValue("externalIds").jsonObject.also {
            require(it.isNotEmpty())
        }.mapValues { (source, id) ->
            require(source in setOf("geonames", "unesco_whc", "wikidata"))
            require(id.jsonPrimitive.isString && id.jsonPrimitive.content.length in 1..120)
            id.jsonPrimitive.content
        }
        else -> emptyMap()
    }
    val local = if (refs.isEmpty()) field("geoEntityId") else requireNotNull(lookup(refs)) {
        "Unresolved explicit place identity"
    }
    val point = get("geometry")?.jsonObject
    val xy = point?.let {
        require(it.str("type") == "Point")
        it.getValue("coordinates").jsonArray.also { coords -> require(coords.size == 2) }
    }
    val lat = xy?.get(1)?.jsonPrimitive?.double
    val lon = xy?.get(0)?.jsonPrimitive?.double
    require(lat == null || lat in -90.0..90.0)
    require(lon == null || lon in -180.0..180.0)
    return TvxPlaceReference(name, type, country, local, iata, lat, lon)
}

internal fun JsonObjectBuilder.putIdentity(id: String?, references: ExternalIds?) {
    when {
        references == null || references.isEmpty() -> id?.let { put("geoEntityId", it) }
        "tripventory_curated_sight" in references ->
            put("catalogueId", "curated:" + references.getValue("tripventory_curated_sight"))
        "airport_ident" in references -> put("catalogueId", "airport:" + references.getValue("airport_ident"))
        else -> put("externalIds", json.encodeToJsonElement(references))
    }
}

internal data class EndpointMetadata(val name: String, val type: String, val country: String?)

internal fun JsonObjectBuilder.putEndpoint(
    key: String, id: String?, label: String?, refs: Map<String, ExternalIds>,
    metadata: Map<String, EndpointMetadata>,
) {
    if (id == null) return
    val place = metadata[id]
    putJsonObject(key) {
        (label?.takeIf { it.isNotBlank() } ?: place?.name)?.let { put("name", it) }
        place?.let { put("type", it.type) }
        place?.country?.let { put("countryCode", it) }
        putIdentity(id, refs[id])
    }
}

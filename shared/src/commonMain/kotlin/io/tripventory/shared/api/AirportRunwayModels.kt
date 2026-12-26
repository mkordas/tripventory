package io.tripventory.shared.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * TV-1215: one physical runway strip from the airport profile. Both ends and the source edition travel together; ends are never
 * paired across editions. Every measurement is nullable and absent coordinates stay absent (no centroid fallback).
 */
@Serializable
data class AirportRunwayDto(
    val runwayId: String,
    val sourceEdition: String,
    val lengthMeters: Double? = null,
    val widthMeters: Double? = null,
    val surface: String? = null,
    val lighted: Boolean? = null,
    val closed: Boolean? = null,
    /** Optional surface kind. Only null or [LAND_RUNWAY_KIND] is accepted; water, helipad and unknown kinds are dropped. */
    val kind: String? = null,
    val le: AirportRunwayEndDto,
    val he: AirportRunwayEndDto
) {
    companion object {
        const val LAND_RUNWAY_KIND = "LAND_RUNWAY"
    }
}

@Serializable
data class AirportRunwayEndDto(
    val designator: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Double? = null,
    val trueHeadingDegrees: Double? = null,
    val displacedThresholdMeters: Double? = null
)

/** Decodes the runway list row by row: a corrupt, unpaired or unsupported row is dropped and never breaks the airport profile. */
object AirportRunwayListSerializer : KSerializer<List<AirportRunwayDto>?> {
    private val delegate = ListSerializer(AirportRunwayDto.serializer()).nullable
    override val descriptor: SerialDescriptor = delegate.descriptor

    private val rowJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override fun serialize(encoder: Encoder, value: List<AirportRunwayDto>?) = delegate.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<AirportRunwayDto>? {
        val jsonDecoder = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val element = jsonDecoder.decodeJsonElement() as? JsonArray ?: return null
        return element.mapNotNull(::decodeRow)
    }

    private fun decodeRow(element: JsonElement): AirportRunwayDto? {
        val obj = element as? JsonObject ?: return null
        // Both ends are required objects; a missing or malformed opposite end invalidates the pair instead of being invented.
        if (obj["le"] !is JsonObject || obj["he"] !is JsonObject) return null
        val kind = obj["kind"]
        if (kind != null && kind !is kotlinx.serialization.json.JsonNull) {
            if ((kind as? JsonPrimitive)?.takeIf { it.isString }?.content != AirportRunwayDto.LAND_RUNWAY_KIND) return null
        }
        val row = runCatching { rowJson.decodeFromJsonElement(AirportRunwayDto.serializer(), obj) }.getOrNull() ?: return null
        if (row.runwayId.isBlank() || row.sourceEdition.isBlank()) return null
        return row.copy(
            lengthMeters = row.lengthMeters.positiveOrNull(),
            widthMeters = row.widthMeters.positiveOrNull(),
            le = row.le.sanitized(),
            he = row.he.sanitized()
        )
    }

    private fun Double?.positiveOrNull(): Double? = this?.takeIf { it.isFinite() && it > 0.0 }

    /** Drops an unusable coordinate pair (one half missing or out of range) and out-of-range headings; never guesses. */
    private fun AirportRunwayEndDto.sanitized(): AirportRunwayEndDto {
        val lat = latitude
        val lon = longitude
        val validPoint = lat != null && lon != null && lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
        val heading = trueHeadingDegrees?.takeIf { it.isFinite() && it >= 0.0 && it < 360.0 }
        return copy(
            latitude = if (validPoint) lat else null,
            longitude = if (validPoint) lon else null,
            trueHeadingDegrees = heading,
            displacedThresholdMeters = displacedThresholdMeters?.takeIf { it.isFinite() && it >= 0.0 },
            elevationMeters = elevationMeters?.takeIf { it.isFinite() }
        )
    }
}

object AirportRunwayDetail {
    /**
     * Offline reread: keep the last valid edition when the incoming profile carries no usable runway row. Rows from different
     * editions are never mixed, so an incoming list wins as a whole or not at all.
     */
    fun retain(previous: List<AirportRunwayDto>?, incoming: List<AirportRunwayDto>?): List<AirportRunwayDto>? =
        if (incoming.isNullOrEmpty()) previous else incoming
}

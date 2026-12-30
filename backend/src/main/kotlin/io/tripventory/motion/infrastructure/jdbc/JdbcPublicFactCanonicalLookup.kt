package io.tripventory.motion.infrastructure.jdbc

import io.tripventory.motion.application.catalogue.CanonicalAirportGeometry
import io.tripventory.motion.application.catalogue.CanonicalPublicSubject
import io.tripventory.motion.application.catalogue.CanonicalRouteEndpoints
import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import io.tripventory.motion.application.catalogue.PublicFactCanonicalLookup
import io.tripventory.motion.application.catalogue.PublicFactCatalogue
import io.tripventory.motion.application.catalogue.PublicFactRecord
import io.tripventory.motion.application.catalogue.PublicFactValueType
import io.tripventory.motion.application.catalogue.PublicRouteFactCatalogue
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityCardExtras
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.AirportRunwayEndDto
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.motion.MotionFactKind
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.sql.Date
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

/** Indexed, public-only lookups. A reviewed claim is rejected if the current canonical data disagrees. */
@Repository
class JdbcPublicFactCanonicalLookup(
    private val jdbc: JdbcTemplate,
    private val worldSets: WorldSetCatalogLoader,
    private val entityExtras: JdbcEntityCardExtras,
) : PublicFactCanonicalLookup {
    override fun find(record: PublicFactRecord, locale: String): CanonicalPublicSubject? {
        val key = record.subject.substringAfter(':', "")
        return when {
            record.subject.startsWith("airport:") && key.matches(Regex("[A-Z0-9-]{1,16}")) -> airport(record, key, locale)
            record.subject.startsWith("route:") && record.route != null -> route(record, locale)
            record.subject.startsWith("entity:") -> entity(record, key, locale)
            record.subject.startsWith("set:") && key.matches(Regex("[A-Za-z0-9_-]{1,60}")) -> systemSet(record, key, locale)
            else -> null
        }
    }

    private fun airport(record: PublicFactRecord, key: String, locale: String): CanonicalPublicSubject? {
        if (record.attribute != "elevation" || record.unit != "m" || record.valueType != PublicFactValueType.MEASURE) return null
        return jdbc.query(
            """SELECT e.id, COALESCE((SELECT n.name FROM geo_entity_name n
                    WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = ?
                    ORDER BY n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS label,
                    a.elevation_meters
               FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
               WHERE a.source_ident = ? AND e.lifecycle_status = 'ACTIVE' LIMIT 2""".trimIndent(),
            { rs, _ -> CanonicalPublicSubject("entity:" + rs.getString("id"), rs.getString("label")) to
                (rs.getObject("elevation_meters") as? Number)?.toLong() },
            locale, key
        ).singleOrNull()?.takeIf { it.second == record.n }?.first
    }

    private fun route(record: PublicFactRecord, locale: String): CanonicalPublicSubject? {
        val route = record.route ?: return null
        if (record.valueType != PublicFactValueType.MEASURE ||
            record.kind !in setOf(MotionFactKind.DISTANCE, MotionFactKind.RECORD) ||
            record.unit !in setOf("m", "km", "mi") ||
            (record.n ?: 0L) <= 0L
        ) return null
        val originLookup = lookupAirportEndpoint(route.originAirportIdent, locale)
        val destinationLookup = lookupAirportEndpoint(route.destinationAirportIdent, locale)
        if (originLookup is AirportEndpointLookup.Ambiguous || destinationLookup is AirportEndpointLookup.Ambiguous) {
            return CanonicalPublicSubject(
                key = record.subject,
                label = record.label,
                routeEndpoints = CanonicalRouteEndpoints(
                    origin = null,
                    destination = null,
                    ambiguousOrigin = originLookup is AirportEndpointLookup.Ambiguous,
                    ambiguousDestination = destinationLookup is AirportEndpointLookup.Ambiguous,
                ),
            )
        }
        val origin = (originLookup as? AirportEndpointLookup.Found)?.airport ?: return null
        val destination = (destinationLookup as? AirportEndpointLookup.Found)?.airport ?: return null
        return CanonicalPublicSubject(
            key = "route:${origin.entityId}:${destination.entityId}:${route.distanceMethod.name}",
            label = "${origin.label} - ${destination.label}",
            routeEndpoints = CanonicalRouteEndpoints(origin = origin, destination = destination),
        )
    }

    private sealed interface AirportEndpointLookup {
        data class Found(val airport: CanonicalAirportGeometry) : AirportEndpointLookup
        data object Ambiguous : AirportEndpointLookup
        data object Missing : AirportEndpointLookup
    }

    private fun lookupAirportEndpoint(ident: String, locale: String): AirportEndpointLookup {
        val rows = jdbc.query(
            """SELECT e.id,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = ?
                                ORDER BY n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS label,
                      a.source_ident,
                      a.latitude,
                      a.longitude,
                      a.operational_from,
                      a.operational_to
               FROM airport_detail a
               JOIN geo_entity e ON e.id = a.geo_entity_id
               WHERE e.lifecycle_status = 'ACTIVE'
                 AND (upper(a.source_ident) = upper(?) OR upper(a.current_icao_code) = upper(?) OR a.current_iata_code = upper(?))
               LIMIT 2""".trimIndent(),
            { rs, _ ->
                RawAirportEndpoint(
                    entityId = UUID.fromString(rs.getString("id")),
                    label = rs.getString("label"),
                    sourceIdent = rs.getString("source_ident") ?: ident,
                    latitude = (rs.getObject("latitude") as? Number)?.toDouble(),
                    longitude = (rs.getObject("longitude") as? Number)?.toDouble(),
                    operationalFrom = (rs.getObject("operational_from") as? Date)?.toLocalDate(),
                    operationalTo = (rs.getObject("operational_to") as? Date)?.toLocalDate(),
                )
            },
            locale, ident, ident, ident,
        )
        if (rows.size > 1) return AirportEndpointLookup.Ambiguous
        val row = rows.singleOrNull() ?: return AirportEndpointLookup.Missing
        val lat = row.latitude?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: return AirportEndpointLookup.Missing
        val lon = row.longitude?.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return AirportEndpointLookup.Missing
        val point = GeoPointDto(latitude = lat, longitude = lon)
        val geometry = entityExtras.geometry(row.entityId) ?: EntityGeometryDto(points = listOf(point))
        val allPoints = geometry.points + geometry.components + geometry.outlines.flatten()
        if (allPoints.size > 20_000 || allPoints.any { !it.latitude.isFinite() || !it.longitude.isFinite() || it.latitude !in -90.0..90.0 || it.longitude !in -180.0..180.0 }) {
            return AirportEndpointLookup.Missing
        }
        val runways = loadRunways(row.entityId)
        return AirportEndpointLookup.Found(
            CanonicalAirportGeometry(
                entityId = row.entityId.toString(),
                sourceIdent = row.sourceIdent,
                label = row.label,
                point = point,
                geometry = geometry,
                runways = runways,
                geometrySha256 = geometryDigest(geometry),
                operationalFrom = row.operationalFrom,
                operationalTo = row.operationalTo,
            ),
        )
    }

    private fun loadRunways(airportId: UUID): List<AirportRunwayDto> = jdbc.query(
        """SELECT runway_id, source_edition, length_meters, width_meters, surface, lighted, closed,
                  le_designator, le_latitude, le_longitude, le_elevation_meters,
                  le_true_heading_degrees, le_displaced_threshold_meters,
                  he_designator, he_latitude, he_longitude, he_elevation_meters,
                  he_true_heading_degrees, he_displaced_threshold_meters
           FROM airport_runway WHERE airport_id = ?
           ORDER BY le_designator COLLATE "C" NULLS LAST, he_designator COLLATE "C" NULLS LAST,
                    runway_id COLLATE "C" """,
        { rs, _ ->
            AirportRunwayDto(
                runwayId = rs.getString("runway_id"),
                sourceEdition = rs.getString("source_edition"),
                lengthMeters = (rs.getObject("length_meters") as? Number)?.toDouble(),
                widthMeters = (rs.getObject("width_meters") as? Number)?.toDouble(),
                surface = rs.getString("surface"),
                lighted = rs.getObject("lighted") as? Boolean,
                closed = rs.getObject("closed") as? Boolean,
                le = rs.runwayEnd("le"),
                he = rs.runwayEnd("he"),
            )
        },
        airportId,
    )

    private fun ResultSet.runwayEnd(prefix: String) = AirportRunwayEndDto(
        designator = getString("${prefix}_designator"),
        latitude = (getObject("${prefix}_latitude") as? Number)?.toDouble(),
        longitude = (getObject("${prefix}_longitude") as? Number)?.toDouble(),
        elevationMeters = (getObject("${prefix}_elevation_meters") as? Number)?.toDouble(),
        trueHeadingDegrees = (getObject("${prefix}_true_heading_degrees") as? Number)?.toDouble(),
        displacedThresholdMeters = (getObject("${prefix}_displaced_threshold_meters") as? Number)?.toDouble(),
    )

    private data class RawAirportEndpoint(
        val entityId: UUID,
        val label: String,
        val sourceIdent: String,
        val latitude: Double?,
        val longitude: Double?,
        val operationalFrom: java.time.LocalDate?,
        val operationalTo: java.time.LocalDate?,
    )

    private fun entity(record: PublicFactRecord, key: String, locale: String): CanonicalPublicSubject? {
        val id = runCatching { UUID.fromString(key) }.getOrNull() ?: return null
        if (record.valueType != PublicFactValueType.PRESENT || record.attribute !in setOf("presence", "geometry")) return null
        val subject = jdbc.query(
            """SELECT e.id, COALESCE((SELECT n.name FROM geo_entity_name n
                    WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = ?
                    ORDER BY n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS label
               FROM geo_entity e WHERE e.id = ? AND e.lifecycle_status = 'ACTIVE'""".trimIndent(),
            { rs, _ -> CanonicalPublicSubject("entity:" + rs.getString("id"), rs.getString("label")) }, locale, id
        ).singleOrNull() ?: return null
        if (record.attribute == "presence") return subject
        if (!record.assetSha256.matches(Regex("[0-9a-f]{64}"))) return null
        val geometry = entityExtras.geometry(id) ?: return null
        val points = geometry.points + geometry.components + geometry.outlines.flatten()
        if (points.size > 20_000 || points.any { it.latitude !in -90.0..90.0 || it.longitude !in -180.0..180.0 }) return null
        return subject.copy(geometry = geometry).takeIf { geometryDigest(geometry) == record.assetSha256 }
    }

    private fun systemSet(record: PublicFactRecord, key: String, locale: String): CanonicalPublicSubject? {
        if (record.valueType != PublicFactValueType.COUNT || record.attribute != "members" || record.n != record.of) return null
        return jdbc.query(
            """SELECT c.id, c.name, c.name_key, count(cm.id) AS members FROM collection c
               LEFT JOIN collection_member cm ON cm.collection_id = c.id AND cm.removed_at IS NULL
               WHERE c.collection_kind = 'SYSTEM_SET' AND c.owner_user_id IS NULL AND c.system_code IN (?, ?)
               GROUP BY c.id, c.name, c.name_key LIMIT 2""".trimIndent(),
            { rs, _ ->
                val label = worldSets.catalog.labelsByLanguage[locale]?.get(rs.getString("name_key")) ?: rs.getString("name")
                CanonicalPublicSubject("set:" + rs.getString("id"), label) to rs.getLong("members")
            }, key, key.uppercase().replace('-', '_')
        ).singleOrNull()?.takeIf { it.second == record.n }?.first
    }
}

/** Versioned binary digest: big-endian sizes and IEEE 754 coordinates, retaining group and ring boundaries. */
internal fun geometryDigest(geometry: EntityGeometryDto): String {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        fun points(values: List<GeoPointDto>) {
            out.writeInt(values.size)
            values.forEach { p -> out.writeDouble(p.latitude); out.writeDouble(p.longitude) }
        }
        out.writeUTF("motion-geometry-v1")
        points(geometry.points)
        out.writeInt(geometry.outlines.size)
        geometry.outlines.forEach { points(it) }
        points(geometry.components)
    }
    return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).joinToString("") {
        "%02x".format(it.toInt() and 0xff)
    }
}

@Configuration
class PublicFactResolverConfiguration {
    @Bean
    fun motionCatalogueFactResolver(canonical: PublicFactCanonicalLookup, clock: Clock): MotionCatalogueFactResolver =
        MotionCatalogueFactResolver(PublicFactCatalogue.load() + PublicRouteFactCatalogue.load(), canonical, clock)
}

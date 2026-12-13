package io.tripventory.motion.infrastructure.jdbc

import io.tripventory.motion.application.catalogue.CanonicalPublicSubject
import io.tripventory.motion.application.catalogue.PublicFactCanonicalLookup
import io.tripventory.motion.application.catalogue.PublicFactCatalogue
import io.tripventory.motion.application.catalogue.PublicFactRecord
import io.tripventory.motion.application.catalogue.PublicFactValueType
import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityCardExtras
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.time.Clock
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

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
        MotionCatalogueFactResolver(PublicFactCatalogue.load(), canonical, clock)
}

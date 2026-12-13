package io.tripventory.motion.infrastructure.jdbc

import io.tripventory.motion.application.catalogue.CanonicalPublicSubject
import io.tripventory.motion.application.catalogue.PublicFactCanonicalLookup
import io.tripventory.motion.application.catalogue.PublicFactCatalogue
import io.tripventory.motion.application.catalogue.PublicFactRecord
import io.tripventory.motion.application.catalogue.PublicFactValueType
import io.tripventory.motion.application.catalogue.MotionCatalogueFactResolver
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** Indexed, public-only lookups. A reviewed claim is rejected if the current canonical data disagrees. */
@Repository
class JdbcPublicFactCanonicalLookup(private val jdbc: JdbcTemplate) : PublicFactCanonicalLookup {
    override fun find(record: PublicFactRecord, locale: String): CanonicalPublicSubject? {
        val key = record.subject.substringAfter(':', "")
        return when {
            record.subject.startsWith("airport:") && key.matches(Regex("[A-Z0-9-]{1,16}")) -> airport(record, key, locale)
            record.subject.startsWith("entity:") -> entity(record, key, locale)
            record.subject.startsWith("set:") && key.matches(Regex("[a-z0-9_-]{1,80}")) -> systemSet(record, key)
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
            { rs, _ -> if ((rs.getObject("elevation_meters") as? Number)?.toLong() == record.n)
                CanonicalPublicSubject("entity:" + rs.getString("id"), rs.getString("label")) else null },
            locale, key
        ).singleOrNull()
    }

    private fun entity(record: PublicFactRecord, key: String, locale: String): CanonicalPublicSubject? {
        val id = runCatching { UUID.fromString(key) }.getOrNull() ?: return null
        if (record.valueType != PublicFactValueType.PRESENT || record.attribute != "presence") return null
        return jdbc.query(
            """SELECT e.id, COALESCE((SELECT n.name FROM geo_entity_name n
                    WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = ?
                    ORDER BY n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS label
               FROM geo_entity e WHERE e.id = ? AND e.lifecycle_status = 'ACTIVE'""".trimIndent(),
            { rs, _ -> CanonicalPublicSubject("entity:" + rs.getString("id"), rs.getString("label")) }, locale, id
        ).singleOrNull()
    }

    private fun systemSet(record: PublicFactRecord, key: String): CanonicalPublicSubject? {
        if (record.valueType != PublicFactValueType.COUNT || record.attribute != "members" || record.n != record.of) return null
        return jdbc.query(
            """SELECT c.id, c.name, count(cm.id) AS members FROM collection c
               LEFT JOIN collection_member cm ON cm.collection_id = c.id AND cm.removed_at IS NULL
               WHERE c.collection_kind = 'SYSTEM_SET' AND c.owner_user_id IS NULL AND c.system_code = ?
               GROUP BY c.id, c.name LIMIT 2""".trimIndent(),
            { rs, _ -> if (rs.getLong("members") == record.n)
                CanonicalPublicSubject("set:" + rs.getString("id"), rs.getString("name")) else null }, key
        ).singleOrNull()
    }
}

@Configuration
class PublicFactResolverConfiguration {
    @Bean
    fun motionCatalogueFactResolver(canonical: PublicFactCanonicalLookup): MotionCatalogueFactResolver =
        MotionCatalogueFactResolver(PublicFactCatalogue.load(), canonical)
}

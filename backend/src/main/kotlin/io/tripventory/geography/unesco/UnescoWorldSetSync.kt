package io.tripventory.geography.unesco

import io.tripventory.geography.unesco.UnescoCatalogLoader.Companion.LOCALES
import io.tripventory.geography.unesco.UnescoCatalogLoader.Companion.SOURCE_CODE
import io.tripventory.geography.unesco.UnescoCatalogLoader.Companion.uuid
import io.tripventory.shared.resources.Utf8Properties
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Builds the `WORLD_UNESCO` system set (TV-294) from the UNESCO entities the importer owns or reused (TV-293).
 * One entry per active property, ranked by UNESCO id; retired properties drop out of the set. Idempotent.
 * Membership is a catalogue fact (Tier A); whether a user collected an entry is computed at read time.
 */
@Service
@Order(25)
class UnescoWorldSetSync(
    private val loader: UnescoCatalogLoader,
    private val jdbc: JdbcTemplate
) : ApplicationRunner {
    companion object {
        const val COLLECTION_CODE = "WORLD_UNESCO"
        const val NAME_KEY = "set.WORLD_UNESCO.name"
        const val DESCRIPTION_KEY = "set.WORLD_UNESCO.description"
        val COLLECTION_ID: UUID = uuid("TRIPVENTORY_SET:$COLLECTION_CODE")
        private const val RANK_SHIFT = 1_000_000
    }

    @Transactional
    override fun run(args: ApplicationArguments) {
        sync()
    }

    /** Returns the number of active entries in the set after the sync. */
    @Transactional
    fun sync(): Int {
        jdbc.update(
            """INSERT INTO sight_collection(id, collection_code, name_key, description_key) VALUES (?, ?, ?, ?)
               ON CONFLICT (collection_code) DO UPDATE SET name_key = EXCLUDED.name_key, description_key = EXCLUDED.description_key""".trimIndent(),
            COLLECTION_ID, COLLECTION_CODE, NAME_KEY, DESCRIPTION_KEY
        )
        jdbc.update(
            """INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key, description_key)
               VALUES (?, NULL, 'UNESCO World Heritage', 'SYSTEM_SET', ?, ?, ?)
               ON CONFLICT (system_code) WHERE system_code IS NOT NULL DO UPDATE SET
                 name = EXCLUDED.name, collection_kind = EXCLUDED.collection_kind,
                 name_key = EXCLUDED.name_key, description_key = EXCLUDED.description_key""".trimIndent(),
            COLLECTION_ID, COLLECTION_CODE, NAME_KEY, DESCRIPTION_KEY
        )
        check(jdbc.queryForObject("SELECT id FROM sight_collection WHERE collection_code = ?", UUID::class.java, COLLECTION_CODE) == COLLECTION_ID) {
            "$COLLECTION_CODE is bound to an unexpected sight_collection id"
        }
        check(jdbc.queryForObject("SELECT id FROM collection WHERE system_code = ?", UUID::class.java, COLLECTION_CODE) == COLLECTION_ID) {
            "$COLLECTION_CODE is bound to an unexpected collection id"
        }

        val snapshot = loader.sites.associateBy { it.unescoRef }
        val members = jdbc.query(
            """SELECT ext.external_id, ext.geo_entity_id, COALESCE(pd.category_code, 'LANDMARK')
                 FROM geo_entity_external_id ext
                 JOIN geo_entity ge ON ge.id = ext.geo_entity_id AND ge.lifecycle_status = 'ACTIVE'
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = ext.geo_entity_id
                WHERE ext.source_code = ?""".trimIndent(),
            { rs, _ -> Triple(rs.getString(1), rs.getObject(2, UUID::class.java), rs.getString(3)) }, SOURCE_CODE
        ).filter { it.first in snapshot }.sortedBy { it.first.toIntOrNull() ?: Int.MAX_VALUE }
        val entityIds = members.map { it.second }.toTypedArray()

        jdbc.update("DELETE FROM sight_catalog_entry WHERE collection_id = ? AND NOT (geo_entity_id = ANY (?::uuid[]))", COLLECTION_ID, entityIds)
        var membershipChanges = jdbc.update(
            "UPDATE collection_member SET removed_at = now() WHERE collection_id = ? AND removed_at IS NULL AND NOT (geo_entity_id = ANY (?::uuid[]))",
            COLLECTION_ID, entityIds
        )
        // Free the whole rank range before re-ranking so the unique (collection, rank) key never collides.
        jdbc.update("UPDATE sight_catalog_entry SET rank = rank + ? WHERE collection_id = ?", RANK_SHIFT, COLLECTION_ID)
        jdbc.batchUpdate(
            """INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code, active)
               VALUES (?, ?, ?, ?, ?, ?, TRUE)
               ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET
                 slug = EXCLUDED.slug, rank = EXCLUDED.rank, category_code = EXCLUDED.category_code, active = TRUE""".trimIndent(),
            members.mapIndexed { index, (ref, entityId, category) ->
                arrayOf<Any?>(uuid("TRIPVENTORY_SET_ENTRY:$COLLECTION_CODE:$entityId"), COLLECTION_ID, entityId, "unesco-$ref", index + 1, category)
            }
        )
        membershipChanges += jdbc.batchUpdate(
            """INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)
               ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET removed_at = NULL
               WHERE collection_member.removed_at IS NOT NULL""".trimIndent(),
            members.map { (_, entityId, _) -> arrayOf<Any?>(uuid("TRIPVENTORY_SET_MEMBER:$COLLECTION_CODE:$entityId"), COLLECTION_ID, entityId) }
        ).sumOf { maxOf(it, 0) }
        // One edition bump per sync that changes membership; an unchanged re-sync keeps the token (TV-327).
        if (membershipChanges > 0) {
            jdbc.update("UPDATE collection SET row_version = row_version + 1 WHERE id = ?", COLLECTION_ID)
        }

        // Localized country label per entry (all countries of a transboundary property, joined); description is intentionally empty.
        val countryNames = LOCALES.associateWith { lang ->
            Utf8Properties.parseStrict(
                String(checkNotNull(javaClass.classLoader.getResourceAsStream("catalogue/territories-i18n/$lang.properties")).use { it.readBytes() }, StandardCharsets.UTF_8)
            )
        }
        val entryIds = jdbc.query(
            "SELECT id, geo_entity_id FROM sight_catalog_entry WHERE collection_id = ?",
            { rs, _ -> rs.getObject(2, UUID::class.java) to rs.getObject(1, UUID::class.java) }, COLLECTION_ID
        ).toMap()
        // Labels follow the entity's actual country links (a reused curated sight keeps its own), else the snapshot.
        val linkedCountries = HashMap<UUID, MutableList<String>>()
        jdbc.query(
            """SELECT rel.child_geo_entity_id, COALESCE(tu.iso_3166_1_alpha3, NULLIF(tu.map_key, ''))
                 FROM geo_entity_relationship rel JOIN territorial_unit_detail tu ON tu.geo_entity_id = rel.parent_geo_entity_id
                WHERE rel.relationship_type = 'LOCATED_IN' AND rel.child_geo_entity_id = ANY (?::uuid[])
                  AND COALESCE(tu.iso_3166_1_alpha3, NULLIF(tu.map_key, '')) IS NOT NULL
                ORDER BY 2""".trimIndent(),
            { rs -> linkedCountries.getOrPut(rs.getObject(1, UUID::class.java)) { mutableListOf() }.add(rs.getString(2)) }, entityIds
        )
        jdbc.batchUpdate(
            """INSERT INTO sight_catalog_entry_text(catalog_entry_id, language_tag, country_label, short_description) VALUES (?, ?, ?, '')
               ON CONFLICT (catalog_entry_id, language_tag) DO UPDATE SET country_label = EXCLUDED.country_label""".trimIndent(),
            members.flatMap { (ref, entityId, _) ->
                val site = snapshot.getValue(ref)
                LOCALES.map { lang ->
                    val codes = linkedCountries[entityId]?.distinct()?.takeIf { it.isNotEmpty() } ?: site.countryCodes
                    val label = codes.joinToString(", ") { countryNames.getValue(lang)[it] ?: it }.take(200)
                    arrayOf<Any?>(entryIds.getValue(entityId), lang, label)
                }
            }
        )
        return members.size
    }
}

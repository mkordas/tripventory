package io.tripventory.sets.application

import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Publishes reviewed Country Seal `SYSTEM_SET` editions from [WorldSetCatalogLoader] (TV-349).
 *
 * Only entries with `status == "OK"` and `withdrawn == false` whose every ISO-3 member resolves to an
 * ACTIVE `TERRITORIAL_UNIT` row are published. Withdrawn or unresolved seals are unpublished by removing
 * their catalogue `collection_member` and `collection` rows; recorded user facts (visits, flights, stops)
 * are never modified.
 */
@Service
@Order(26)
class CountrySealWorldSetSync(
    private val catalogLoader: WorldSetCatalogLoader,
    private val jdbc: JdbcTemplate,
) : ApplicationRunner {
    companion object {
        const val SYSTEM_CODE_PREFIX = "COUNTRY_SEAL_"
        fun collectionId(systemCode: String): UUID =
            UUID.nameUUIDFromBytes("TRIPVENTORY_SET:$systemCode".toByteArray(StandardCharsets.UTF_8))
    }

    @Transactional
    override fun run(args: ApplicationArguments) {
        sync()
    }

    @Transactional
    fun sync(): Int = sync(catalogLoader.catalog.publishedCountrySeals)

    /** Synchronizes the given seals. Returns the number published. */
    @Transactional
    fun sync(seals: List<CountrySealEntry>): Int {
        val enLabels = catalogLoader.catalog.labelsByLanguage["en"].orEmpty()
        val activeUnitsByIso3 = jdbc.query(
            """SELECT UPPER(tu.iso_3166_1_alpha3), e.id
                 FROM territorial_unit_detail tu
                 JOIN geo_entity e ON e.id = tu.geo_entity_id
                WHERE e.lifecycle_status = 'ACTIVE'
                  AND tu.iso_3166_1_alpha3 IS NOT NULL""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) }
        ).toMap()

        val publishedCodes = linkedSetOf<String>()
        for (seal in seals) {
            if (!seal.isPublished) continue
            // Fail closed: withhold the entire seal if any canonical member cannot be resolved.
            val memberIds = seal.memberIso3.map { iso3 -> activeUnitsByIso3[iso3.uppercase()] ?: return@map null }
            if (memberIds.any { it == null }) continue
            val resolvedIds = memberIds.filterNotNull().distinct()
            if (resolvedIds.isEmpty()) continue

            val code = seal.systemCode
            val id = collectionId(code)
            val displayName = enLabels[seal.nameKey]?.takeIf(String::isNotBlank) ?: seal.slug
            publishedCodes += code

            jdbc.update(
                """INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key, description_key)
                   VALUES (?, NULL, ?, 'SYSTEM_SET', ?, ?, NULL)
                   ON CONFLICT (system_code) WHERE system_code IS NOT NULL DO UPDATE SET
                     name = EXCLUDED.name,
                     collection_kind = EXCLUDED.collection_kind,
                     name_key = EXCLUDED.name_key,
                     description_key = NULL""".trimIndent(),
                id, displayName, code, seal.nameKey
            )
            val actualId = jdbc.queryForObject(
                "SELECT id FROM collection WHERE system_code = ?",
                UUID::class.java,
                code
            )
            check(actualId == id) { "$code is bound to an unexpected collection id" }

            val idArray = resolvedIds.toTypedArray()
            var membershipChanges = jdbc.update(
                """UPDATE collection_member SET removed_at = now()
                    WHERE collection_id = ? AND removed_at IS NULL AND NOT (geo_entity_id = ANY (?::uuid[]))""".trimIndent(),
                id, idArray
            )
            membershipChanges += jdbc.batchUpdate(
                """INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)
                   ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET removed_at = NULL
                   WHERE collection_member.removed_at IS NOT NULL""".trimIndent(),
                resolvedIds.map { entityId ->
                    arrayOf<Any?>(
                        UUID.nameUUIDFromBytes("TRIPVENTORY_SET_MEMBER:$code:$entityId".toByteArray(StandardCharsets.UTF_8)),
                        id,
                        entityId
                    )
                }
            ).sumOf { maxOf(it, 0) }
            if (membershipChanges > 0) {
                jdbc.update("UPDATE collection SET row_version = row_version + 1 WHERE id = ?", id)
            }
        }

        unpublishWithdrawn(publishedCodes)
        return publishedCodes.size
    }

    private fun unpublishWithdrawn(publishedCodes: Set<String>) {
        val existing = jdbc.query(
            """SELECT id, system_code FROM collection
                WHERE collection_kind = 'SYSTEM_SET' AND system_code LIKE ?""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) },
            "$SYSTEM_CODE_PREFIX%"
        )
        val withdrawnIds = existing.filter { (_, code) -> code !in publishedCodes }.map { it.first }
        if (withdrawnIds.isEmpty()) return
        val withdrawnArray = withdrawnIds.toTypedArray()
        // Delete only static catalogue membership and the withdrawn SYSTEM_SET row; user facts stay untouched.
        jdbc.update("DELETE FROM collection_member WHERE collection_id = ANY (?::uuid[])", withdrawnArray)
        jdbc.update("DELETE FROM collection WHERE id = ANY (?::uuid[])", withdrawnArray)
    }
}

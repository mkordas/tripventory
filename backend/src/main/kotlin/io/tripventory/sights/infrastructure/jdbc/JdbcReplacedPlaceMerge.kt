package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.sights.application.reviewedAchievementSuccessors
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.util.UUID

/**
 * One-way public catalogue cutover. No user history is moved, combined or deleted.
 * An existing database needs explicit cold-cutover approval after all incompatible
 * application processes and background writers have been stopped.
 */
@Repository
class JdbcReplacedPlaceMerge(
    private val jdbc: JdbcTemplate,
    @Value("\${tripventory.catalogue.identity-cutover-approved:false}") private val approved: Boolean,
) {
    data class Activation(val editions: Map<UUID, Long>)
    private data class Pairing(val slug: String, val ref: String, val old: UUID, val kept: UUID)
    private data class Table(val name: String, val sqlName: String)

    private val pairs get() = UnescoCatalogLoader.primaryRefsBySlug.map { (slug, ref) ->
        Pairing(slug, ref, CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$slug"), UnescoCatalogLoader.entityId(ref))
    }

    /** Must run inside the same transaction as all public catalogue imports and [complete]. */
    fun prepare(): Activation? {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "Catalogue cutover requires an active transaction" }
        // Bound admission as well as the actual one-time scan; retry startup rather than hold a connection indefinitely.
        jdbc.execute("SET LOCAL lock_timeout = '5s'")
        jdbc.execute("SET LOCAL statement_timeout = '60s'")
        jdbc.execute("SELECT pg_advisory_xact_lock(1289001)")
        if (count("SELECT count(*) FROM catalogue_identity_cutover WHERE edition = ?", EDITION) == 1L) {
            verifyActivated()
            return null
        }
        val old = pairs.map { it.old }.toTypedArray()
        val kept = pairs.map { it.kept }.toTypedArray()
        fun existing(): Boolean = count("SELECT count(*) FROM geo_entity WHERE id = ANY(?::uuid[]) OR id = ANY(?::uuid[])", old, kept) > 0L ||
            count("SELECT count(*) FROM collection WHERE system_code = ?", RETIRED_SET) > 0L ||
            count("SELECT count(*) FROM sight_collection WHERE collection_code = ?", RETIRED_SET) > 0L
        check(!existing() || approved) { "Existing catalogue requires an explicitly approved cold identity cutover after incompatible writers stop" }

        // All scanner queries and public catalogue rebuilding share this transaction.
        // These locks prevent concurrent writes during the scan/import; they cannot
        // replace the mandatory operational drain of pre-compatible processes.
        jdbc.execute("SET LOCAL row_security = off")
        val tables = jdbc.query(
            """SELECT c.relname, format('%I.%I', n.nspname, c.relname)
                 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = current_schema() AND c.relkind IN ('r', 'p')
                  AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass
                                  AND d.objid = c.oid AND d.deptype = 'e')
                ORDER BY c.relname""".trimIndent(),
            { rs, _ -> Table(rs.getString(1), rs.getString(2)) }
        )
        for (table in tables) jdbc.execute("LOCK TABLE ${table.sqlName} IN SHARE ROW EXCLUSIVE MODE")

        // Recheck activation admission and ownership after the actual writer barrier.
        check(!existing() || approved) { "An existing catalogue appeared before the cold-cutover barrier" }
        requireZero("cross-schema foreign reference", """
            SELECT count(*) FROM pg_constraint c JOIN pg_class src ON src.oid = c.conrelid
              JOIN pg_namespace s ON s.oid = src.relnamespace JOIN pg_class dst ON dst.oid = c.confrelid
              JOIN pg_namespace d ON d.oid = dst.relnamespace
            WHERE c.contype = 'f' AND d.nspname = current_schema() AND s.nspname <> current_schema()
        """)
        // The row scanner only covers ordinary/partitioned tables in the reviewed
        // application schema. An independent schema or persisted projection may
        // contain references without any declared foreign key; never infer safety.
        requireZero("unreviewed application storage outside catalogue scanner", """
            SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
             WHERE c.relkind IN ('r', 'p', 'm', 'f')
               AND n.nspname NOT IN ('pg_catalog', 'information_schema')
               AND n.nspname !~ '^pg_(toast|temp)(_|$)'
               AND (n.nspname <> current_schema() OR c.relkind IN ('m', 'f'))
               AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass
                               AND d.objid = c.oid AND d.deptype = 'e')
        """)
        // Encrypted or unknown binary payloads cannot be proved free of legacy IDs.
        // Only documented credential/digest columns are exempt (never story/audio/mailbox content).
        val binaryColumns = jdbc.query(
            """SELECT c.relname, a.attname, format('%I.%I', n.nspname, c.relname), quote_ident(a.attname)
                 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                 JOIN pg_attribute a ON a.attrelid = c.oid JOIN pg_type t ON t.oid = a.atttypid
                WHERE n.nspname = current_schema() AND c.relkind IN ('r', 'p')
                  AND a.attnum > 0 AND NOT a.attisdropped
                  AND (t.oid IN ('bytea'::regtype, 'bytea[]'::regtype)
                       OR t.typbasetype IN ('bytea'::regtype, 'bytea[]'::regtype))
                  AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass AND d.objid = c.oid AND d.deptype = 'e')
            """.trimIndent(), { rs, _ -> listOf(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)) }
        )
        for ((table, column, qualified, quoted) in binaryColumns) if ((table to column) !in OPAQUE_NON_PLACE_COLUMNS) {
            requireZero("unreviewable binary payload in $table.$column", "SELECT count(*) FROM $qualified WHERE $quoted IS NOT NULL")
        }
        for (pair in pairs) verifyOwner(pair)
        val loader = CuratedSightCatalogLoader()
        val systemCodes = loader.catalogs.map { it.collectionCode }.toSet() + setOf(RETIRED_SET, "WORLD_UNESCO")
        val codes = systemCodes.toTypedArray()
        requireZero("personal or unknown collection member", """
            SELECT count(*) FROM collection_member m JOIN collection c ON c.id = m.collection_id
             WHERE m.geo_entity_id = ANY(?::uuid[]) AND
                (c.collection_kind <> 'SYSTEM_SET' OR c.owner_user_id IS NOT NULL OR
                 c.system_code IS NULL OR NOT (c.system_code = ANY(?::text[])))
        """, old, codes)
        requireZero("old entry in an unreviewed sight catalogue", """
            SELECT count(*) FROM sight_catalog_entry e JOIN sight_collection c ON c.id = e.collection_id
             WHERE e.geo_entity_id = ANY(?::uuid[]) AND NOT (c.collection_code = ANY(?::text[]))
        """, old, codes)
        requireZero("retired set is not a public system set", """
            SELECT count(*) FROM collection WHERE system_code = ? AND
                (collection_kind <> 'SYSTEM_SET' OR owner_user_id IS NOT NULL)
        """, RETIRED_SET)
        requireZero("unreviewed old identifier", "SELECT count(*) FROM geo_entity_identifier WHERE geo_entity_id = ANY(?::uuid[])", old)
        requireZero("unreviewed old score", """
            SELECT count(*) FROM sight_score WHERE geo_entity_id = ANY(?::uuid[]) AND repository_managed IS DISTINCT FROM TRUE
        """, old)
        for (table in listOf("geo_entity_name", "geo_entity_geometry")) {
            requireZero("non-curated old catalogue $table", """
                SELECT count(*) FROM $table WHERE geo_entity_id = ANY(?::uuid[]) AND source_code IS DISTINCT FROM 'TRIPVENTORY_CURATED_SIGHT'
            """, old)
        }
        requireZero("old non-primary curated geometry", """
            SELECT count(*) FROM geo_entity_geometry WHERE geo_entity_id = ANY(?::uuid[])
              AND geometry_role IS DISTINCT FROM 'PRIMARY'
        """, old)
        requireZero("old identity is a relationship parent", """
            SELECT count(*) FROM geo_entity_relationship WHERE parent_geo_entity_id = ANY(?::uuid[])
        """, old)
        requireZero("unreviewed incoming old relationship", """
            SELECT count(*) FROM geo_entity_relationship r
              LEFT JOIN geo_entity p ON p.id = r.parent_geo_entity_id
              LEFT JOIN territorial_unit_detail t ON t.geo_entity_id = p.id
             WHERE r.child_geo_entity_id = ANY(?::uuid[]) AND
               (r.source_code IS DISTINCT FROM 'TRIPVENTORY_CURATED_SIGHT'
                OR r.relationship_type IS DISTINCT FROM 'LOCATED_IN'
                OR p.entity_type IS DISTINCT FROM 'TERRITORIAL_UNIT'
                OR p.lifecycle_status IS DISTINCT FROM 'ACTIVE' OR t.iso_3166_1_alpha3 IS NULL)
        """, old)
        // Match exact source-owned edge identity and reviewed territory, not only
        // a writable source_code string. Unexpected edges are evidence, not garbage.
        val reviewedBySlug = loader.allEntries.associateBy { it.slug }
        for (pair in pairs) {
            val reviewedCountries = checkNotNull(reviewedBySlug[pair.slug]).countryCodes.toSet()
            val edges = jdbc.query(
                """SELECT r.id, t.iso_3166_1_alpha3 FROM geo_entity_relationship r
                     JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = ?""".trimIndent(),
                { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2).trim() }, pair.old,
            )
            check(edges.all { (id, iso3) -> iso3 in reviewedCountries && id ==
                CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT_COUNTRY:${pair.slug}:$iso3") }) {
                "Catalogue cutover blocked: unreviewed old territory edge"
            }
        }
        // The successions of the old parent are reviewed catalogue edges. The importer writes them again for the kept one.
        val reviewedSuccessions = reviewedAchievementSuccessors().map { it.take(4) }.toSet()
        for (pair in pairs) {
            val edges = jdbc.query(
                """SELECT previous_parent_id = ?, previous_slug, successor_parent_id = ?, successor_slug FROM attraction_achievement_successor
                    WHERE previous_parent_id = ? OR successor_parent_id = ?""".trimIndent(),
                { rs, _ -> if (rs.getBoolean(1) && rs.getBoolean(3)) listOf(pair.slug, rs.getString(2), pair.slug, rs.getString(4)) else null },
                pair.old, pair.old, pair.old, pair.old,
            )
            check(edges.all { it in reviewedSuccessions }) { "Catalogue cutover blocked: unreviewed old achievement succession" }
        }
        requireZero("unexpected standalone old sight", "SELECT count(*) FROM standalone_sight WHERE geo_entity_id = ANY(?::uuid[])", old)

        // Also include identifiers of public rows that will actually be removed; a new
        // reference to a catalogue row (not just its attraction UUID) fails closed.
        val obsolete = linkedSetOf(*old)
        val retiredCollection = uuids("SELECT id FROM collection WHERE system_code = ?", RETIRED_SET)
        val retiredSight = uuids("SELECT id FROM sight_collection WHERE collection_code = ?", RETIRED_SET)
        obsolete += retiredCollection
        obsolete += retiredSight
        obsolete += uuids("SELECT id FROM collection_member WHERE geo_entity_id = ANY(?::uuid[]) OR collection_id = ANY(?::uuid[])", old, retiredCollection.toTypedArray())
        obsolete += uuids("SELECT id FROM sight_catalog_entry WHERE geo_entity_id = ANY(?::uuid[]) OR collection_id = ANY(?::uuid[])", old, retiredSight.toTypedArray())
        for (table in listOf("geo_entity_name", "geo_entity_geometry")) obsolete += uuids("SELECT id FROM $table WHERE geo_entity_id = ANY(?::uuid[])", old)
        obsolete += uuids("SELECT id FROM geo_entity_relationship WHERE parent_geo_entity_id = ANY(?::uuid[]) OR child_geo_entity_id = ANY(?::uuid[])", old, old)

        // Scan complete row JSON, not a brittle list of known history tables: UUIDs,
        // arrays, JSON and text, including compact UUID spellings and closed rows.
        // Exclude only explicitly checked public catalogue columns.
        val identifiers = obsolete.joinToString("|") { it.toString().replace("-", "") }
        val deadline = System.nanoTime() + 120_000_000_000L
        for (table in tables) {
            check(System.nanoTime() < deadline) { "Catalogue identity reference scan exceeded its budget" }
            // The text of a row is made once: a country outline is megabytes long.
            requireZero("reference in ${table.name}", """
                SELECT count(*) FROM (
                    SELECT replace(lower((to_jsonb(t) - ?::text[])::text), '-', '') AS content FROM ${table.sqlName} t OFFSET 0
                ) rows WHERE content ~ ?
            """, (PUBLIC_COLUMNS[table.name] ?: emptyList()).toTypedArray(), identifiers)
        }

        val editions = jdbc.query(
            """SELECT DISTINCT c.id, c.row_version FROM collection c JOIN collection_member m ON m.collection_id = c.id
               WHERE c.system_code <> ? AND m.geo_entity_id = ANY(?::uuid[]) AND m.removed_at IS NULL""",
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getLong(2) }, RETIRED_SET, old
        ).toMap()
        // The public catalogue owns these rows. The ordinary importer recreates them
        // on the kept UUID from the reviewed source. No user-table statement appears here.
        jdbc.update("DELETE FROM collection_member WHERE geo_entity_id = ANY(?::uuid[]) OR collection_id = ANY(?::uuid[])", old, retiredCollection.toTypedArray())
        jdbc.update("DELETE FROM sight_catalog_entry WHERE geo_entity_id = ANY(?::uuid[]) OR collection_id = ANY(?::uuid[])", old, retiredSight.toTypedArray())
        jdbc.update("DELETE FROM collection WHERE system_code = ?", RETIRED_SET)
        jdbc.update("DELETE FROM sight_collection WHERE collection_code = ?", RETIRED_SET)
        for (table in listOf("geo_entity_name", "geo_entity_geometry")) jdbc.update(
            "DELETE FROM $table WHERE geo_entity_id = ANY(?::uuid[]) AND source_code = 'TRIPVENTORY_CURATED_SIGHT'", old
        )
        jdbc.update("""DELETE FROM geo_entity_relationship WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT'
            AND (parent_geo_entity_id = ANY(?::uuid[]) OR child_geo_entity_id = ANY(?::uuid[]))""", old, old)
        jdbc.update("DELETE FROM attraction_achievement_successor WHERE previous_parent_id = ANY(?::uuid[])", old)
        jdbc.execute("SET LOCAL statement_timeout TO DEFAULT")
        return Activation(editions)
    }

    /** Complete only after curated, UNESCO, achievements and score publication succeed. */
    fun complete(activation: Activation) {
        for (pair in pairs) {
            // Fresh installations get the same durable alias; existing old records keep their identity.
            jdbc.update("""INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status, canonical_entity_id)
                SELECT ?, 'ATTRACTION', canonical_name, 'MERGED', id FROM geo_entity WHERE id = ?
                ON CONFLICT (id) DO UPDATE SET lifecycle_status = 'MERGED', canonical_entity_id = EXCLUDED.canonical_entity_id, updated_at = now()
                WHERE geo_entity.lifecycle_status = 'ACTIVE' AND geo_entity.canonical_entity_id IS NULL""", pair.old, pair.kept)
        }
        // The normal sync increments when it inserts/reactivates members; if the kept
        // member was already active, removing the obsolete public row is still a revision.
        for ((id, previous) in activation.editions) jdbc.update(
            "UPDATE collection SET row_version = row_version + 1 WHERE id = ? AND row_version = ?", id, previous
        )
        verifyActivated()
        jdbc.update("INSERT INTO catalogue_identity_cutover(edition) VALUES (?)", EDITION)
    }

    private fun verifyOwner(pair: Pairing) {
        val (slug, ref, old, kept) = pair
        requireZero("invalid old identity", """SELECT count(*) FROM geo_entity WHERE id = ? AND
            (entity_type <> 'ATTRACTION' OR ((lifecycle_status = 'ACTIVE' AND canonical_entity_id IS NULL)
               OR (lifecycle_status = 'MERGED' AND canonical_entity_id = ?)) IS NOT TRUE)""", old, kept)
        requireZero("invalid kept identity", """SELECT count(*) FROM geo_entity WHERE id = ? AND
            (entity_type <> 'ATTRACTION' OR lifecycle_status <> 'ACTIVE' OR canonical_entity_id IS NOT NULL)""", kept)
        val keptExists = count("SELECT count(*) FROM geo_entity WHERE id = ?", kept) == 1L
        val oldExists = count("SELECT count(*) FROM geo_entity WHERE id = ?", old) == 1L
        check(!oldExists || keptExists) { "Existing curated identity is missing its reviewed UNESCO target" }
        if (count("SELECT count(*) FROM geo_entity WHERE id = ? AND lifecycle_status = 'ACTIVE'", old) == 1L) {
            check(count("SELECT count(*) FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = ? AND geo_entity_id = ?", slug, old) == 1L) {
                "Old active identity has no exact reviewed curated owner"
            }
        }
        if (keptExists) {
            check(count("SELECT count(*) FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC' AND external_id = ? AND geo_entity_id = ?", ref, kept) == 1L)
            check(count("SELECT count(*) FROM place_detail WHERE unesco_ref = ? AND geo_entity_id = ?", ref, kept) == 1L)
        }
        requireZero("unexpected external owner", """SELECT count(*) FROM geo_entity_external_id WHERE
            (source_code = 'UNESCO_WHC' AND external_id = ? AND geo_entity_id <> ?)
            OR (source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = ? AND geo_entity_id NOT IN (?, ?))
            OR (geo_entity_id = ? AND (source_code IS DISTINCT FROM 'TRIPVENTORY_CURATED_SIGHT' OR external_id <> ?))""",
            ref, kept, slug, old, kept, old, slug)
        requireZero("unexpected old catalogue slug", "SELECT count(*) FROM sight_catalog_entry WHERE geo_entity_id = ? AND slug <> ?", old, slug)
        requireZero("unexpected old UNESCO binding", "SELECT count(*) FROM place_detail WHERE geo_entity_id = ? AND unesco_ref IS NOT NULL", old)
    }

    private fun verifyActivated() {
        for (pair in pairs) {
            verifyOwner(pair)
            check(count("SELECT count(*) FROM geo_entity WHERE id = ? AND lifecycle_status = 'MERGED' AND canonical_entity_id = ?", pair.old, pair.kept) == 1L) {
                "Prior application recreated or removed a reviewed catalogue alias; refusing unsafe restart"
            }
            check(count("SELECT count(*) FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = ? AND geo_entity_id = ?", pair.slug, pair.kept) == 1L)
            requireZero("old curated catalogue entry reappeared", "SELECT count(*) FROM sight_catalog_entry WHERE geo_entity_id = ?", pair.old)
            requireZero("old collection membership reappeared", "SELECT count(*) FROM collection_member WHERE geo_entity_id = ?", pair.old)
        }
        requireZero("retired set reappeared", "SELECT count(*) FROM collection WHERE system_code = ?", RETIRED_SET)
        requireZero("retired sight set reappeared", "SELECT count(*) FROM sight_collection WHERE collection_code = ?", RETIRED_SET)
    }

    private fun count(sql: String, vararg args: Any?): Long = jdbc.queryForObject(sql, Long::class.java, *args) ?: error("Unconfirmed catalogue count")
    private fun requireZero(label: String, sql: String, vararg args: Any?) {
        check(count(sql, *args) == 0L) { "Catalogue cutover blocked: $label" }
    }
    private fun uuids(sql: String, vararg args: Any?): List<UUID> = jdbc.query(sql, { rs, _ -> rs.getObject(1, UUID::class.java) }, *args)

    private companion object {
        const val EDITION = "unesco-primary-v1"
        const val RETIRED_SET = "WORLD_WATERFALLS_CAVES_DESERTS"
        val OPAQUE_NON_PLACE_COLUMNS = setOf(
            "private_demo_session" to "digest", "private_demo_session" to "generation",
            "mailbox_receipt" to "message_digest", "mailbox_receipt" to "booking_digest", "mailbox_receipt" to "segment_digest",
            "gmail_oauth_attempt" to "challenge_secret", "gmail_oauth_grant" to "refresh_secret",
            "gmail_mailbox_binding" to "digest", "gmail_lookup_anchor" to "probe",
        )
        val PUBLIC_COLUMNS = mapOf(
            "geo_entity" to listOf("id"),
            "geo_entity_name" to listOf("id", "geo_entity_id"),
            "geo_entity_geometry" to listOf("id", "geo_entity_id"),
            "geo_entity_external_id" to listOf("geo_entity_id"),
            "geo_entity_relationship" to listOf("id", "parent_geo_entity_id", "child_geo_entity_id"),
            "place_detail" to listOf("geo_entity_id"),
            "sight_catalog_entry" to listOf("id", "geo_entity_id", "collection_id"),
            "sight_catalog_entry_text" to listOf("catalog_entry_id"),
            "sight_collection" to listOf("id"),
            "sight_score" to listOf("geo_entity_id"),
            "attraction_achievement" to listOf("parent_geo_entity_id"),
            "attraction_achievement_text" to listOf("parent_geo_entity_id"),
            "attraction_achievement_successor" to listOf("previous_parent_id", "successor_parent_id"),
            "collection" to listOf("id"),
            "collection_member" to listOf("id", "geo_entity_id", "collection_id"),
        )
    }
}

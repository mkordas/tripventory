package io.tripventory.founder

import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.support.EncodedResource
import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.datasource.init.ScriptUtils
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/** A database that already holds V1300 content keeps its public lists, and every claim without evidence becomes private. */
class FounderUpgradeIntegrationTest : FounderIntegrationTestBase() {
    private fun migrate(script: String) {
        jdbc.execute(ConnectionCallback { connection ->
            ScriptUtils.executeSqlScript(connection, EncodedResource(ClassPathResource("db/migration/$script"), Charsets.UTF_8))
        })
    }

    @Test
    fun `an upgrade keeps what is public and asks again only where an approval was ambiguous`() {
        val owner = UUID.randomUUID()
        val (first, second) = jdbc.queryForList("SELECT id FROM geo_entity WHERE lifecycle_status = 'ACTIVE' ORDER BY id LIMIT 2", UUID::class.java).map { requireNotNull(it) }
        transactions.executeWithoutResult { status ->
            // The real scripts run in their own schema, which disappears with this transaction.
            jdbc.execute("CREATE SCHEMA founder_upgrade")
            jdbc.execute("SET LOCAL search_path = founder_upgrade, public")
            jdbc.update("INSERT INTO app_user (id) VALUES (?)", owner)
            migrate("V1300__founder_editorial.sql")

            fun subject(slug: String): UUID = UUID.randomUUID().also {
                jdbc.update("INSERT INTO founder_subject (id, owner_user_id, kind, slug) VALUES (?, ?, 'COLLECTION', ?)", it, owner, slug)
            }
            fun edition(subject: UUID, number: Int, state: String, vararg places: UUID): UUID = UUID.randomUUID().also { id ->
                jdbc.update("INSERT INTO founder_edition (id, subject_id, edition, state) VALUES (?, ?, ?, ?)", id, subject, number, state)
                places.forEachIndexed { index, place ->
                    jdbc.update("INSERT INTO founder_edition_item (edition_id, position, geo_entity_id, repeatable) VALUES (?, ?, ?, FALSE)", id, index + 1, place)
                }
            }
            fun revision(subject: UUID, number: Int, state: String): UUID = UUID.randomUUID().also {
                jdbc.update("""INSERT INTO founder_revision (id, subject_id, locale, revision, state, release_on, approved_at, published_at)
                    VALUES (?, ?, 'en', ?, ?, CASE WHEN ? = 'SCHEDULED' THEN current_date + 7 END, now(), now())""", it, subject, number, state, state)
                jdbc.update("INSERT INTO founder_revision_text (revision_id, field, body) VALUES (?, 'TITLE', 'Synthetic')", it)
            }
            val live = subject("live-and-edited")
            val shown = edition(live, 1, "PUBLISHED", first)
            edition(live, 2, "DRAFT", second)
            val published = revision(live, 1, "PUBLISHED")
            val scheduled = revision(live, 2, "SCHEDULED")
            val approved = revision(subject("approved-only"), 1, "APPROVED")
            jdbc.update("""INSERT INTO founder_mark (id, owner_user_id, geo_entity_id, kind, observed_month, published_at)
                VALUES (gen_random_uuid(), ?, ?, 'TRAIL_TESTED', DATE '2026-06-01', now())""", owner, first)

            migrate("V1300_1__founder_publication_snapshots.sql")

            fun row(id: UUID) = jdbc.queryForMap("SELECT state, edition_id FROM founder_revision WHERE id = ?", id)
            assertEquals(mapOf<String, Any?>("state" to "PUBLISHED", "edition_id" to shown), row(published), "The public page keeps the list it was published with")
            assertEquals(listOf(first), jdbc.queryForList("SELECT geo_entity_id FROM founder_edition_item WHERE edition_id = ?", UUID::class.java, shown))
            assertEquals(mapOf<String, Any?>("state" to "DRAFT", "edition_id" to null), row(scheduled), "A schedule with another list under edit needs a new approval")
            assertEquals("DRAFT", row(approved)["state"])
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM founder_mark WHERE attested_on IS NULL", Int::class.java), "A tested label without a statement stays private")
            status.setRollbackOnly()
        }
    }
}

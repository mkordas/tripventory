package io.tripventory.backend

import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.Connection
import java.sql.DriverManager

@Testcontainers(disabledWithoutDocker = true)
class CatalogueCutoverBackupTest {
    private val url by lazy { SharedPostgisContainer.jdbcUrlFor("cutover_copy_test") }

    private fun open(address: String = url): Connection =
        DriverManager.getConnection(address, SharedPostgisContainer.username, SharedPostgisContainer.password)

    private fun copy(drainSeconds: Int) = DatabaseCopy(url, SharedPostgisContainer.username, SharedPostgisContainer.password, drainSeconds)
    private fun Connection.number(sql: String) = createStatement().use { s -> s.executeQuery(sql).use { it.next(); it.getLong(1) } }
    private fun Connection.run(sql: String) = createStatement().use { it.execute(sql) }

    @Test
    fun `the copy is complete, follows a repeated attempt and goes only after the cutover`() {
        open().use { it.run("CREATE TABLE trip_note(id int); INSERT INTO trip_note VALUES (1), (2)") }
        val copy = copy(20)
        val copied = JdbcAddress.of(url).to(copy.name)
        copy.create()
        assertEquals(2, open(copied).use { it.number("SELECT count(*) FROM trip_note") })

        // The first attempt failed and travellers went on writing: the next copy has that too.
        open().use { it.run("INSERT INTO trip_note VALUES (3)") }
        copy.create()
        assertEquals(3, open(copied).use { it.number("SELECT count(*) FROM trip_note") })
        assertThrows(IllegalStateException::class.java) { copy.drop() }
        copy.requirePending()

        // After the cutover a restarted instance must not replace the copy from before it.
        open().use { it.run("CREATE TABLE catalogue_identity_cutover(edition text); INSERT INTO catalogue_identity_cutover VALUES ('x'); DELETE FROM trip_note") }
        copy.create()
        assertEquals(3, open(copied).use { it.number("SELECT count(*) FROM trip_note") })
        assertThrows(IllegalStateException::class.java) { copy.requirePending() }
        copy.drop()
        assertEquals(0, open().use { it.number("SELECT count(*) FROM pg_database WHERE datname = '${copy.name}'") })
        open().use { it.run("DROP TABLE trip_note, catalogue_identity_cutover") }
    }

    @Test
    fun `the copy comes back after a cutover and a repeated start changes nothing`() {
        open().use { it.run("CREATE TABLE day(note text); INSERT INTO day VALUES ('before')") }
        val copy = copy(1)
        copy.create()
        open().use { it.run("CREATE TABLE catalogue_identity_cutover(edition text); INSERT INTO catalogue_identity_cutover VALUES ('x'); INSERT INTO day VALUES ('after')") }
        repeat(2) { copy.restore() }
        assertEquals(1, open().use { it.number("SELECT count(*) FROM day WHERE note = 'before'") })
        assertEquals(1, open().use { it.number("SELECT count(*) FROM day") })
        val aside = JdbcAddress.of(url).to("cutover_copy_test_after_unesco_primary")
        assertEquals(2, open(aside).use { it.number("SELECT count(*) FROM day") }, "what was written since stays")
        open(JdbcAddress.of(url).to("postgres")).use { it.run("DROP DATABASE cutover_copy_test_after_unesco_primary") }
        open().use { it.run("DROP TABLE day") }
    }

    @Test
    fun `the check names what would block and leaves nothing behind`() {
        val old = CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:great-wall")
        open().use {
            it.run("""CREATE TABLE geo_entity(id uuid PRIMARY KEY, canonical_entity_id uuid REFERENCES geo_entity);
                CREATE TABLE collection(id int, owner_user_id uuid); CREATE TABLE collection_member(collection_id int, geo_entity_id uuid REFERENCES geo_entity);
                CREATE TABLE visit_episode(geo_entity_id uuid REFERENCES geo_entity); CREATE TABLE letters(sealed bytea);
                INSERT INTO geo_entity VALUES ('$old')""")
        }
        val before = open().use { it.number("SELECT count(*) FROM pg_database") }
        val clean = copy(1).check()
        assertEquals(listOf(true, emptyList<String>(), null, false), listOf(clean.copies, clean.blockers, clean.limitMb, clean.neon))
        open().use { it.run("INSERT INTO visit_episode VALUES ('$old'); INSERT INTO letters VALUES ('x'); INSERT INTO collection VALUES (1, gen_random_uuid()); INSERT INTO collection_member VALUES (1, '$old')") }
        val blocked = copy(1).check()
        assertEquals(setOf("visit_episode.geo_entity_id", "letters.sealed", "collection_member.own"), blocked.blockers.toSet())
        assertTrue(blocked.json().contains("\"blockers\":[\"visit_episode.geo_entity_id\""))
        assertEquals(before, open().use { it.number("SELECT count(*) FROM pg_database") })
        open().use { it.run("DROP TABLE visit_episode, letters, collection_member, collection, geo_entity") }
    }

    @Test
    fun `a session that still works stops the cutover, an idle one is closed`() {
        open().use { it.run("CREATE TABLE still_open(id int)") }
        val copy = copy(1)
        open().use { writer ->
            writer.autoCommit = false
            writer.run("INSERT INTO still_open VALUES (1)")
            assertThrows(IllegalStateException::class.java) { copy.create() }
            assertThrows(IllegalStateException::class.java) { copy.requirePending() }
            writer.commit()
            writer.autoCommit = true
            assertEquals(1, writer.number("SELECT count(*) FROM still_open"))
            copy.create()
            assertThrows(java.sql.SQLException::class.java) { writer.number("SELECT 1") }
        }
        DriverManager.getConnection(JdbcAddress.of(url).to("postgres"), SharedPostgisContainer.username, SharedPostgisContainer.password)
            .use { it.run("DROP DATABASE ${copy.name}") }
        open().use { it.run("DROP TABLE still_open") }
    }

    @Test
    fun `the direct server is used instead of its pooler and the options stay`() {
        val address = JdbcAddress.of("jdbc:postgresql://ep-a-pooler.eu.example.test/trips?sslmode=require")
        assertEquals("trips", address.database)
        assertEquals("jdbc:postgresql://ep-a.eu.example.test/postgres?sslmode=require", address.to("postgres"))
        assertTrue(JdbcAddress.of("jdbc:postgresql://ep-a-pooler.eu-central-1.aws.neon.tech:5432/trips").neon)
        assertFalse(address.neon)
        assertThrows(IllegalStateException::class.java) { JdbcAddress.of("jdbc:h2:mem:b") }
    }
}

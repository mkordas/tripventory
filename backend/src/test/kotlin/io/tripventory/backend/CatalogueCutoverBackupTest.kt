package io.tripventory.backend

import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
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

        // After the cutover a restarted instance must not replace the copy from before it.
        open().use { it.run("CREATE TABLE catalogue_identity_cutover(edition text); INSERT INTO catalogue_identity_cutover VALUES ('x'); DELETE FROM trip_note") }
        copy.create()
        assertEquals(3, open(copied).use { it.number("SELECT count(*) FROM trip_note") })
        copy.drop()
        assertEquals(0, open().use { it.number("SELECT count(*) FROM pg_database WHERE datname = '${copy.name}'") })
        open().use { it.run("DROP TABLE trip_note, catalogue_identity_cutover") }
    }

    @Test
    fun `a session that still works stops the cutover, an idle one is closed`() {
        open().use { it.run("CREATE TABLE still_open(id int)") }
        val copy = copy(1)
        open().use { writer ->
            writer.autoCommit = false
            writer.run("INSERT INTO still_open VALUES (1)")
            assertThrows(IllegalStateException::class.java) { copy.create() }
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
        assertThrows(IllegalStateException::class.java) { JdbcAddress.of("jdbc:h2:mem:b") }
    }
}

package io.tripventory.testing

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
class SharedPostgisContainerTest {
    @Test
    fun `a copied database has PostGIS without sharing suite data`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val first = SharedPostgisContainer.jdbcUrlFor("template_fixture_a_$suffix")
        val secondName = "template_fixture_b_$suffix"
        connect(first).use { conn ->
            conn.createStatement().use { statement ->
                statement.executeQuery("SELECT extname FROM pg_extension ORDER BY extname").use { result ->
                    val extensions = buildList { while (result.next()) add(result.getString(1)) }
                    assertEquals(listOf("plpgsql", "postgis"), extensions)
                }
                statement.executeQuery("SELECT to_regclass('flyway_schema_history')").use { result ->
                    result.next()
                    assertNull(result.getObject(1))
                }
                statement.execute("CREATE TABLE suite_marker (value INTEGER NOT NULL)")
                statement.execute("INSERT INTO suite_marker VALUES (42)")
                statement.executeQuery("SELECT ST_AsText(ST_SetSRID(ST_Point(1, 2), 4326))").use { result ->
                    result.next()
                    assertEquals("POINT(1 2)", result.getString(1))
                }
            }
        }
        val second = SharedPostgisContainer.jdbcUrlFor(secondName)
        connect(second).use { conn ->
            conn.createStatement().use { statement ->
                statement.executeQuery("SELECT to_regclass('suite_marker'), ST_AsText(ST_Point(1, 2))").use { result ->
                    result.next()
                    assertNull(result.getObject(1))
                    assertEquals("POINT(1 2)", result.getString(2))
                }
            }
        }
        assertEquals(second, SharedPostgisContainer.jdbcUrlFor(secondName))
        connect(first).use { conn ->
            conn.createStatement().use { statement ->
                statement.executeQuery("SELECT value FROM suite_marker").use { result ->
                    result.next()
                    assertEquals(42, result.getInt(1))
                }
            }
        }
    }

    @Test
    fun `reject names PostgreSQL would truncate before they could alias another suite database`() {
        val fullName = "suite_" + "a".repeat(57)
        assertEquals(63, fullName.length)
        for (tooLong in listOf(fullName + "_a", fullName + "_b")) {
            assertFailsWith<IllegalArgumentException> { SharedPostgisContainer.jdbcUrlFor(tooLong) }
        }
    }

    @Test
    fun `migrated template retains current migration evidence and isolates suite writes`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val firstName = "migrated_a_$suffix"
        val first = SharedPostgisContainer.jdbcUrlForMigrated(firstName)
        val secondName = "migrated_b_$suffix"
        assertFailsWith<IllegalArgumentException> { SharedPostgisContainer.jdbcUrlFor(firstName) }
        assertEquals(first, SharedPostgisContainer.jdbcUrlForMigrated(firstName))
        fun configured(url: String) = Flyway.configure()
            .dataSource(url, SharedPostgisContainer.username, SharedPostgisContainer.password)
            .locations("classpath:db/migration")
            .outOfOrder(true)
            .load()
        fun validateClone(url: String) {
            val flyway = configured(url)
            flyway.validate()
            assertEquals(0, flyway.info().pending().size)
            assertEquals(0, flyway.migrate().migrationsExecuted)
        }
        validateClone(first)
        fun migrationHistory(url: String): List<List<String?>> = connect(url).use { conn ->
            conn.createStatement().use { sql ->
                sql.executeQuery(
                    "SELECT version, description, type, script, checksum, success " +
                        "FROM flyway_schema_history ORDER BY installed_rank"
                ).use { rows ->
                    buildList {
                        while (rows.next()) add((1..6).map { rows.getString(it) })
                    }
                }
            }
        }
        val history = migrationHistory(first)
        check(history.isNotEmpty())
        val fresh = SharedPostgisContainer.jdbcUrlFor("migrated_fresh_$suffix")
        check(configured(fresh).migrate().migrationsExecuted > 0)
        configured(fresh).validate()
        assertEquals(migrationHistory(fresh), history)
        assertFailsWith<IllegalArgumentException> { SharedPostgisContainer.jdbcUrlForMigrated("migrated_fresh_$suffix") }

        connect(first).use { conn ->
            conn.createStatement().use { sql ->
                sql.execute("CREATE TABLE suite_marker (value INTEGER NOT NULL)")
                sql.execute("INSERT INTO suite_marker VALUES (42)")
            }
        }
        val second = SharedPostgisContainer.jdbcUrlForMigrated(secondName)
        validateClone(second)
        assertEquals(history, migrationHistory(second))
        connect(second).use { conn ->
            conn.createStatement().use { sql ->
                sql.executeQuery("SELECT to_regclass('suite_marker'), ST_AsText(ST_SetSRID(ST_Point(1, 2), 4326))").use { row ->
                    row.next()
                    assertNull(row.getObject(1))
                    assertEquals("POINT(1 2)", row.getString(2))
                }
            }
        }
    }

    @Test
    fun `reject reserved template names before creating databases`() {
        for (name in listOf("tripventory_postgis_template", "tripventory_migrated_template")) {
            assertFailsWith<IllegalArgumentException> { SharedPostgisContainer.jdbcUrlFor(name) }
            assertFailsWith<IllegalArgumentException> { SharedPostgisContainer.jdbcUrlForMigrated(name) }
        }
    }

    private fun connect(url: String) = DriverManager.getConnection(
        url, SharedPostgisContainer.username, SharedPostgisContainer.password,
    )
}

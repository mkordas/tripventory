package io.tripventory.testing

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
        val suffix = UUID.randomUUID().toString().take(8)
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
    fun `database namespace belongs to this worker and fits PostgreSQL identifiers`() {
        val worker = System.getProperty("org.gradle.test.worker") ?: ProcessHandle.current().pid().toString()
        val prefix = "f${worker}_"
        val longest = "a".repeat(63 - prefix.length)
        assertEquals(prefix + longest, SharedPostgisContainer.forkedDatabaseNameFor(longest))
        assertFailsWith<IllegalArgumentException> { SharedPostgisContainer.forkedDatabaseNameFor(longest + "x") }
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
    fun `ephemeral container applies test-only durability and connection settings`() {
        val url = SharedPostgisContainer.jdbcUrlFor("tuning_check_${UUID.randomUUID().toString().take(8)}")
        connect(url).use { conn ->
            conn.createStatement().use { statement ->
                for (flag in listOf("fsync", "synchronous_commit", "full_page_writes")) {
                    statement.executeQuery("SHOW $flag").use { result ->
                        result.next()
                        assertEquals("off", result.getString(1), "Expected $flag=off on ephemeral test container")
                    }
                }
                statement.executeQuery("SHOW max_connections").use { result ->
                    result.next()
                    kotlin.test.assertTrue(
                        result.getInt(1) >= 200,
                        "Expected max_connections >= 200 for cached Hikari pools, got ${result.getInt(1)}",
                    )
                }
            }
        }
    }

    private fun connect(url: String) = DriverManager.getConnection(
        url, SharedPostgisContainer.username, SharedPostgisContainer.password,
    )
}

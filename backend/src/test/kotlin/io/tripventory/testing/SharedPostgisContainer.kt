package io.tripventory.testing

import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.sql.DriverManager

/**
 * Single PostGIS container shared across backend Spring integration test classes in the same JVM.
 * Each suite gets its own database inside the shared container so isolation is preserved without
 * paying multiple Docker container startup cycles.
 */
object SharedPostgisContainer {
    private val container: PostgreSQLContainer by lazy {
        PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_test")
            .withUsername("tripventory")
            .withPassword("tripventory-test")
            .apply { start() }
    }

    private val initializedDatabases = mutableSetOf("tripventory_test")

    @Synchronized
    fun jdbcUrlFor(databaseName: String): String {
        require(databaseName.matches(Regex("[a-z][a-z0-9_]*"))) {
            "Unsupported test database name: $databaseName"
        }
        val started = container
        if (initializedDatabases.add(databaseName)) {
            DriverManager.getConnection(started.jdbcUrl, started.username, started.password).use { conn ->
                conn.createStatement().use { st ->
                    st.execute("CREATE DATABASE $databaseName")
                }
            }
            val targetUrl = replaceDatabaseName(started.jdbcUrl, databaseName)
            DriverManager.getConnection(targetUrl, started.username, started.password).use { conn ->
                conn.createStatement().use { st ->
                    st.execute("CREATE EXTENSION IF NOT EXISTS postgis")
                }
            }
        }
        return replaceDatabaseName(started.jdbcUrl, databaseName)
    }

    val username: String
        get() = container.username

    val password: String
        get() = container.password

    private fun replaceDatabaseName(jdbcUrl: String, databaseName: String): String =
        jdbcUrl.replaceFirst("/tripventory_test", "/$databaseName")
}

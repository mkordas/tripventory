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
    private const val TEMPLATE_NAME = "tripventory_postgis_template"
    // PostgreSQL folds overlength identifiers to 63 bytes. These names are ASCII.
    private val databaseNamePattern = Regex("[a-z][a-z0-9_]{0,62}")
    private val container: PostgreSQLContainer by lazy {
        PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_test")
            .withUsername("tripventory")
            .withPassword("tripventory-test")
            // Ephemeral test container: skip crash-durability flushes and keep headroom for cached Hikari pools.
            .withCommand(
                "postgres",
                "-c", "fsync=off",
                "-c", "synchronous_commit=off",
                "-c", "full_page_writes=off",
                "-c", "max_connections=200",
            )
            .apply {
                start()
                // Report only synthetic worker/port pairs for the hosted isolation check.
                System.getenv("TRIPVENTORY_FORK_REPORT")?.let { directory ->
                    java.io.File(directory, "worker-$worker").appendText("${getMappedPort(5432)}\n")
                }
            }
    }

    // The test image already provisions a database, but it may include extra extensions. Match the old
    // suite database exactly: create an empty template with just the PostGIS extension installed.
    private val postgisTemplate: String by lazy {
        val started = container
        DriverManager.getConnection(started.jdbcUrl, started.username, started.password).use { admin ->
            admin.createStatement().use { it.execute("CREATE DATABASE $TEMPLATE_NAME TEMPLATE template0") }
            try {
                DriverManager.getConnection(
                    replaceDatabaseName(started.jdbcUrl, TEMPLATE_NAME), started.username, started.password,
                ).use { template ->
                    template.createStatement().use { it.execute("CREATE EXTENSION postgis") }
                }
                admin.createStatement().use { it.execute("ALTER DATABASE $TEMPLATE_NAME WITH ALLOW_CONNECTIONS false") }
            } catch (failure: Exception) {
                try {
                    admin.createStatement().use { it.execute("DROP DATABASE $TEMPLATE_NAME") }
                } catch (cleanupFailure: Exception) {
                    failure.addSuppressed(cleanupFailure)
                }
                throw failure
            }
        }
        TEMPLATE_NAME
    }

    private val initializedDatabases = mutableSetOf<String>()

    // Gradle assigns a unique numeric worker ID per test JVM. IDE runs use the process ID.
    private val worker = System.getProperty("org.gradle.test.worker") ?: ProcessHandle.current().pid().toString()

    internal fun forkedDatabaseNameFor(databaseName: String): String {
        val name = "f${worker}_$databaseName"
        require(databaseName != TEMPLATE_NAME && databaseNamePattern.matches(databaseName) &&
            databaseNamePattern.matches(name)) {
            "Unsupported test database name: $databaseName"
        }
        return name
    }

    @Synchronized
    fun jdbcUrlFor(databaseName: String): String {
        val name = forkedDatabaseNameFor(databaseName)
        val started = container
        if (name !in initializedDatabases) {
            val template = postgisTemplate
            DriverManager.getConnection(started.jdbcUrl, started.username, started.password).use { conn ->
                conn.createStatement().use { st ->
                    st.execute("CREATE DATABASE $name TEMPLATE $template")
                }
            }
            initializedDatabases.add(name)
        }
        return replaceDatabaseName(started.jdbcUrl, name)
    }

    val username: String
        get() = container.username

    val password: String
        get() = container.password

    private fun replaceDatabaseName(jdbcUrl: String, databaseName: String): String =
        jdbcUrl.replaceFirst("/tripventory_test", "/$databaseName")
}

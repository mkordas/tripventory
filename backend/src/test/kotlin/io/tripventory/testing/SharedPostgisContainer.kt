package io.tripventory.testing

import org.flywaydb.core.Flyway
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
    private const val MIGRATED_TEMPLATE_NAME = "tripventory_migrated_template"
    // PostgreSQL folds overlength identifiers to 63 bytes. These names are ASCII.
    private val databaseNamePattern = Regex("[a-z][a-z0-9_]{0,62}")
    private val container: PostgreSQLContainer by lazy {
        PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_test")
            .withUsername("tripventory")
            .withPassword("tripventory-test")
            .apply { start() }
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

    // Opt-in only for suites that test the current schema, never an upgrade from a
    // historic or empty database. Spring still validates/migrates each cloned DB.
    private val migratedTemplate: String by lazy {
        val started = container
        val source = postgisTemplate
        DriverManager.getConnection(started.jdbcUrl, started.username, started.password).use { admin ->
            admin.createStatement().use { it.execute("CREATE DATABASE $MIGRATED_TEMPLATE_NAME TEMPLATE $source") }
            try {
                val url = replaceDatabaseName(started.jdbcUrl, MIGRATED_TEMPLATE_NAME)
                val flyway = Flyway.configure()
                    .dataSource(url, started.username, started.password)
                    .locations("classpath:db/migration")
                    .outOfOrder(true)
                    .load()
                flyway.migrate()
                flyway.validate()
                admin.createStatement().use {
                    it.execute("ALTER DATABASE $MIGRATED_TEMPLATE_NAME WITH ALLOW_CONNECTIONS false")
                }
            } catch (failure: Exception) {
                try {
                    admin.createStatement().use { it.execute("DROP DATABASE $MIGRATED_TEMPLATE_NAME") }
                } catch (cleanupFailure: Exception) {
                    failure.addSuppressed(cleanupFailure)
                }
                throw failure
            }
        }
        MIGRATED_TEMPLATE_NAME
    }

    private val initializedDatabases = mutableMapOf("tripventory_test" to TEMPLATE_NAME)

    fun jdbcUrlFor(databaseName: String): String = jdbcUrlForTemplate(databaseName, TEMPLATE_NAME)

    fun jdbcUrlForMigrated(databaseName: String): String = jdbcUrlForTemplate(databaseName, MIGRATED_TEMPLATE_NAME)

    @Synchronized
    private fun jdbcUrlForTemplate(databaseName: String, templateName: String): String {
        require(databaseName !in listOf(TEMPLATE_NAME, MIGRATED_TEMPLATE_NAME) &&
            databaseNamePattern.matches(databaseName)) {
            "Unsupported test database name: $databaseName"
        }
        val existing = initializedDatabases[databaseName]
        require(existing == null || existing == templateName) {
            "Cannot reuse test database $databaseName with a different template"
        }
        val started = container
        if (existing == null) {
            val template = if (templateName == TEMPLATE_NAME) postgisTemplate else migratedTemplate
            DriverManager.getConnection(started.jdbcUrl, started.username, started.password).use { conn ->
                conn.createStatement().use { st ->
                    st.execute("CREATE DATABASE $databaseName TEMPLATE $template")
                }
            }
            initializedDatabases[databaseName] = templateName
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

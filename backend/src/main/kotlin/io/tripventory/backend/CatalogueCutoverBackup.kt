package io.tripventory.backend

import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/**
 * A full copy of the database, next to it on the same server, made before the one-way identity cutover and before Flyway.
 * It holds private data, so it never leaves the database server. Only the cutover of the deployment workflow asks for it.
 * `CREATE DATABASE … TEMPLATE` refuses while anyone else is connected, so it also proves that no older version still writes.
 */
internal class CatalogueCutoverBackup : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        val env = context.environment
        val mode = env.getProperty("tripventory.catalogue.identity-cutover-backup") ?: return
        val backup = DatabaseCopy(
            env.getRequiredProperty("spring.datasource.url"),
            env.getRequiredProperty("spring.datasource.username"),
            env.getRequiredProperty("spring.datasource.password"),
        )
        when (mode) {
            "create" -> backup.create()
            "drop" -> backup.drop()
            else -> error("Unknown catalogue cutover backup mode")
        }
    }
}

internal class DatabaseCopy(url: String, private val user: String, private val password: String, private val drainSeconds: Int = 60) {
    private val source = JdbcAddress.of(url)
    val name = "${source.database}$SUFFIX"

    fun create() {
        if (connect(source.database).use(::activated)) return log.info("$LOG the edition is already active, the existing copy stays")
        connect(ADMIN).use { admin ->
            waitUntilAlone(admin)
            // A copy of an earlier, rolled back attempt misses what was written since.
            admin.run("DROP DATABASE IF EXISTS ${quote(name)}")
            copy(admin)
        }
        val original = connect(source.database).use(::rows)
        check(original.isNotEmpty() && original == connect(name).use(::rows)) { "The copy differs from the database" }
        log.info("$LOG copied and compared {} tables", original.size)
    }

    /** Only after the cutover: before it, the copy is the way back. */
    fun drop() {
        check(connect(source.database).use(::activated)) { "The edition is not active, so the copy stays" }
        connect(ADMIN).use { it.run("DROP DATABASE IF EXISTS ${quote(name)}") }
        log.info("$LOG removed the copy")
    }

    /** The server itself refuses while any session is left, also one of its own maintenance, which passes. */
    private fun copy(admin: Connection) {
        repeat(COPY_ATTEMPTS) { attempt ->
            try {
                admin.run("CREATE DATABASE ${quote(name)} TEMPLATE ${quote(source.database)}")
                return
            } catch (inUse: SQLException) {
                if (inUse.sqlState != OBJECT_IN_USE || attempt == COPY_ATTEMPTS - 1) throw inUse
            }
        }
    }

    /** Idle sessions of stopped instances, or of a connection pooler, are closed. A session that still works stops the cutover. */
    private fun waitUntilAlone(admin: Connection) {
        val end = System.nanoTime() + drainSeconds * 1_000_000_000L
        while (count(admin, "true") > 0) {
            if (System.nanoTime() > end) {
                check(count(admin, "state IS DISTINCT FROM 'idle'") == 0L) { "Another session still uses the database" }
                sessions(admin, "pg_terminate_backend(pid)", "state = 'idle'")
                Thread.sleep(1_000)
                check(count(admin, "true") == 0L) { "Another session connected to the database" }
            }
            Thread.sleep(500)
        }
    }

    private fun count(admin: Connection, condition: String): Long = sessions(admin, "1", condition)

    /** [action] stands in the select list, so it runs only for the sessions of this database and never before the filter. */
    private fun sessions(admin: Connection, action: String, condition: String): Long =
        admin.prepareStatement(
            """SELECT $action FROM pg_stat_activity
                WHERE datname = ? AND usename = current_user AND backend_type = 'client backend' AND pid <> pg_backend_pid() AND ($condition)"""
        ).use { query ->
            query.setString(1, source.database)
            query.executeQuery().use { result -> generateSequence { if (result.next()) 1L else null }.sum() }
        }

    private fun activated(db: Connection): Boolean = db.createStatement().use { query ->
        val known = query.executeQuery("SELECT to_regclass('catalogue_identity_cutover') IS NOT NULL").use { it.next(); it.getBoolean(1) }
        known && query.executeQuery("SELECT EXISTS (SELECT 1 FROM catalogue_identity_cutover)").use { it.next(); it.getBoolean(1) }
    }

    private fun rows(db: Connection): Map<String, Long> = db.createStatement().use { query ->
        val tables = query.executeQuery(
            """SELECT format('%I.%I', n.nspname, c.relname) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE c.relkind = 'r' AND n.nspname NOT IN ('pg_catalog', 'information_schema') AND n.nspname !~ '^pg_(toast|temp)'"""
        ).use { result -> buildList { while (result.next()) add(result.getString(1)) } }
        tables.associateWith { table -> query.executeQuery("SELECT count(*) FROM $table").use { it.next(); it.getLong(1) } }
    }

    private fun connect(database: String): Connection = DriverManager.getConnection(source.to(database), user, password)
    private fun Connection.run(sql: String) = createStatement().use { it.execute(sql) }
    private fun quote(name: String) = "\"${name.replace("\"", "\"\"")}\""

    private companion object {
        const val ADMIN = "postgres"
        const val SUFFIX = "_before_unesco_primary"
        const val COPY_ATTEMPTS = 6
        const val OBJECT_IN_USE = "55006"
        const val LOG = "catalogue-cutover:"
        val log = LoggerFactory.getLogger(CatalogueCutoverBackup::class.java)
    }
}

/** A JDBC address split at the database name. A transaction pooler cannot be used here, so its host becomes the direct one. */
internal data class JdbcAddress(private val server: String, val database: String, private val options: String) {
    fun to(database: String) = server + database + options

    companion object {
        private val SHAPE = Regex("(jdbc:postgresql://)([^/?]+)/([A-Za-z0-9_-]{1,40})(\\?.*)?")

        fun of(url: String): JdbcAddress {
            val (scheme, host, database, options) = checkNotNull(SHAPE.matchEntire(url)) { "Unsupported database address" }.destructured
            return JdbcAddress("$scheme${host.replaceFirst("-pooler.", ".")}/", database, options)
        }
    }
}

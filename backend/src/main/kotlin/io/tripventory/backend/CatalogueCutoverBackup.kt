package io.tripventory.backend

import com.sun.net.httpserver.HttpServer
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.sights.infrastructure.jdbc.JdbcReplacedPlaceMerge
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.env.ConfigurableEnvironment
import java.net.InetAddress
import java.net.InetSocketAddress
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
            "check" -> answerHealthOnly(port(env), backup.check().json())
            "check-restore" -> answerHealthOnly(port(env), """{"status":"UP","missing":${words(backup.missingForRestore())}}""")
            "create" -> backup.create()
            "restore" -> {
                backup.restore()
                answerHealthOnly(port(env))
            }
            "drop" -> backup.drop()
            "prove-pending" -> {
                backup.requirePending()
                answerHealthOnly(port(env))
            }
            // Before Flyway, so a database without the cutover stays as it is for the previous version.
            "prove-complete" -> backup.requireComplete()
            else -> error("Unknown catalogue cutover backup mode")
        }
    }

    private fun port(env: ConfigurableEnvironment) = env.getRequiredProperty("server.port", Int::class.java)
}

/** Only the startup probe, or the workflow through a private tag, asks. This version must not touch the database any further. */
private fun answerHealthOnly(port: Int, report: String = """{"status":"UP"}"""): Nothing {
    val body = report.toByteArray()
    HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0).apply {
        createContext("/actuator/health") { exchange ->
            exchange.use {
                it.responseHeaders.add("Content-Type", "application/json")
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        start()
    }
    while (true) Thread.sleep(Long.MAX_VALUE)
}

/** What the real server allows. Fixed words, table names and megabytes only: the workflow log is public. */
internal data class CutoverCheck(
    val neon: Boolean, val missing: List<String>, val databaseMb: Long, val usedMb: Long, val limitMb: Long?,
    val otherSessions: Long, val blockers: List<String>,
) {
    fun json() = """{"status":"UP","neon":$neon,"missing":${words(missing)},"databaseMb":$databaseMb,"usedMb":$usedMb,"limitMb":$limitMb,"otherSessions":$otherSessions,"blockers":${words(blockers)}}"""
}

private fun words(all: List<String>) = all.joinToString(",", "[", "]") { "\"$it\"" }

internal class DatabaseCopy(url: String, private val user: String, private val password: String, private val drainSeconds: Int = 20) {
    private val source = JdbcAddress.of(url)
    val name = "${source.database}$SUFFIX"
    private val aside = "${source.database}$ASIDE"

    /** Changes nothing that a traveller or an older version could see, and takes no lock on a table. */
    fun check(): CutoverCheck = connect(ADMIN).use { admin ->
        connect(source.database).use { db ->
            CutoverCheck(
                source.neon,
                listOfNotNull(
                    "ownership of the database".takeUnless { owns(admin, source.database) },
                    "a free name for the way back".takeIf { exists(admin, aside) },
                    // A copy does not take these along.
                    "the settings of the database".takeIf {
                        admin.number("SELECT count(*) FROM pg_db_role_setting s JOIN pg_database d ON d.oid = s.setdatabase WHERE d.datname = '${source.database}'") > 0
                    },
                    "the right to read every table".takeIf {
                        db.number("SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE $TABLES AND NOT (has_schema_privilege(n.oid, 'USAGE') AND has_table_privilege(c.oid, 'SELECT'))") > 0
                    },
                    "copying and exchanging databases".takeUnless { rehearse(admin) },
                ),
                admin.number("SELECT (pg_database_size('${source.database}') / 1048576)::bigint"),
                admin.number("SELECT trunc(coalesce(sum(pg_database_size(datname)), 0) / 1048576) FROM pg_database WHERE has_database_privilege(datname, 'CONNECT')"),
                admin.number("SELECT coalesce(max(setting::bigint), 0) FROM pg_settings WHERE name = 'neon.max_cluster_size'").takeIf { it > 0 },
                admin.number("SELECT count(*) FROM pg_stat_activity WHERE datname = '${source.database}' AND usename IS DISTINCT FROM current_user"),
                blockers(db),
            )
        }
    }

    /** What the way back needs, asked while the service is still open. */
    fun missingForRestore(): List<String> = connect(ADMIN).use { admin ->
        listOfNotNull(
            "the copy".takeUnless { exists(admin, name) && owns(admin, name) && !connect(name).use(::activated) && connect(name).use { it.number("SELECT count(*) FROM geo_entity") } > 0 },
            "ownership of the database".takeUnless { owns(admin, source.database) },
            "a free name for the database of today".takeIf { exists(admin, aside) },
        )
    }

    /** The steps of the copy and of its way back, on two empty databases that go again. */
    private fun rehearse(admin: Connection): Boolean {
        val (one, two, free) = listOf("one", "two", "free").map { "${source.database}_cutover_probe_$it" }
        fun clear() = listOf(one, two, free).forEach { admin.run("DROP DATABASE IF EXISTS ${quote(it)}") }
        return try {
            clear()
            admin.run("CREATE DATABASE ${quote(one)}")
            admin.run("CREATE DATABASE ${quote(two)} TEMPLATE ${quote(one)}")
            exchange(admin, one, two, free)
            true
        } catch (_: SQLException) {
            false
        } finally {
            runCatching(::clear)
        }
    }

    private fun exists(admin: Connection, database: String) = admin.number("SELECT count(*) FROM pg_database WHERE datname = '$database'") > 0
    private fun owns(admin: Connection, database: String) =
        admin.number("SELECT count(*) FROM pg_database WHERE datname = '$database' AND pg_has_role(datdba, 'USAGE')") > 0

    /** [present] gets the name [aside] and [next] gets the name of [present], both or none. */
    private fun exchange(admin: Connection, present: String, next: String, aside: String) {
        admin.autoCommit = false
        try {
            admin.run("ALTER DATABASE ${quote(present)} RENAME TO ${quote(aside)}")
            admin.run("ALTER DATABASE ${quote(next)} RENAME TO ${quote(present)}")
            admin.commit()
        } catch (failure: SQLException) {
            admin.rollback()
            throw failure
        } finally {
            admin.autoCommit = true
        }
    }

    /** An early look for what the guard of the cutover would refuse. The guard itself reads more and decides alone. */
    private fun blockers(db: Connection): List<String> {
        val old = UnescoCatalogLoader.primaryRefsBySlug.keys.joinToString(",") { "'${CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$it")}'" }
        val references = db.rows(
            """SELECT c.conrelid::regclass::text, quote_ident(a.attname), a.attname FROM pg_constraint c
                 JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
                WHERE c.contype = 'f' AND c.confrelid = 'geo_entity'::regclass"""
        ).filter { (table, _, column) -> column !in JdbcReplacedPlaceMerge.PUBLIC_COLUMNS[table].orEmpty() && (table to column) != ("geo_entity" to "canonical_entity_id") }
            .filter { (table, column) -> db.number("SELECT count(*) FROM $table WHERE $column IN ($old)") > 0 }
        val own = db.number("SELECT count(*) FROM collection_member m JOIN collection c ON c.id = m.collection_id WHERE c.owner_user_id IS NOT NULL AND m.geo_entity_id IN ($old)")
        val binary = db.rows(
            """SELECT c.relname, quote_ident(a.attname), a.attname FROM pg_class c JOIN pg_attribute a ON a.attrelid = c.oid
                WHERE c.relnamespace = current_schema()::regnamespace AND c.relkind = 'r' AND a.attnum > 0 AND NOT a.attisdropped
                  AND a.atttypid IN ('bytea'::regtype, 'bytea[]'::regtype)
                  AND NOT EXISTS (SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass AND d.objid = c.oid AND d.deptype = 'e')"""
        ).filter { (table, _, column) -> (table to column) !in JdbcReplacedPlaceMerge.OPAQUE_NON_PLACE_COLUMNS }
            .filter { (table, column) -> db.number("SELECT count(*) FROM $table WHERE $column IS NOT NULL") > 0 }
        return (references + binary).map { "${it[0]}.${it[2]}" }.distinct() + listOfNotNull("collection_member.own".takeIf { own > 0 })
    }

    fun create() {
        if (connect(source.database).use(::activated)) return log.info("$LOG the edition is already active, the existing copy stays")
        connect(ADMIN).use { admin ->
            waitUntilAlone(admin)
            // A copy of an earlier, rolled back attempt misses what was written since.
            admin.run("DROP DATABASE IF EXISTS ${quote(name)}")
            whenAlone { admin.run("CREATE DATABASE ${quote(name)} TEMPLATE ${quote(source.database)}") }
        }
        val original = connect(source.database).use(::contents)
        check(original.isNotEmpty() && original == connect(name).use(::contents)) { "The copy differs from the database" }
        log.info("$LOG copied and compared {} tables", original.size)
    }

    /** Nothing was committed, and nobody is left who still could: then the previous version may come back. */
    fun requirePending() {
        check(!connect(source.database).use(::activated)) { "The edition is active" }
        connect(ADMIN).use(::waitUntilAlone)
        check(!connect(source.database).use(::activated)) { "The edition is active" }
        log.info("$LOG the edition is not active")
    }

    fun requireComplete() = check(connect(source.database).use(::activated)) { "The edition is not active" }

    /**
     * The way back after a finished cutover: the copy becomes the database again. Both names change in one transaction, and a
     * repeated start finds the work done. What was written since the cutover stays in the database that is put aside.
     */
    fun restore() {
        if (!connect(source.database).use(::activated)) return log.info("$LOG the earlier database is already back")
        connect(ADMIN).use { admin ->
            waitUntilAlone(admin)
            whenAlone { exchange(admin, source.database, name, aside) }
        }
        check(!connect(source.database).use(::activated)) { "The copy differs from the database" }
        log.info("$LOG the earlier database is back")
    }

    /** Only after the cutover: before it, the copy is the way back. */
    fun drop() {
        check(connect(source.database).use(::activated)) { "The edition is not active, so the copy stays" }
        connect(ADMIN).use { it.run("DROP DATABASE IF EXISTS ${quote(name)}") }
        log.info("$LOG removed the copy")
    }

    /** The server itself refuses while any session is left, also one of its own maintenance, which passes. */
    private fun whenAlone(step: () -> Unit) {
        repeat(ATTEMPTS) { attempt ->
            try {
                return step()
            } catch (inUse: SQLException) {
                if (inUse.sqlState != OBJECT_IN_USE || attempt == ATTEMPTS - 1) throw inUse
                Thread.sleep(5_000)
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

    /** [action] stands in the select list, so it runs only for the sessions of this database and never before the filter.
     * A start that still makes the copy is connected to another database, so it is known by its name. */
    private fun sessions(admin: Connection, action: String, condition: String): Long =
        admin.prepareStatement(
            """SELECT $action FROM pg_stat_activity
                WHERE (datname = ? OR application_name = '$SESSION') AND usename = current_user AND backend_type = 'client backend' AND pid <> pg_backend_pid() AND ($condition)"""
        ).use { query ->
            query.setString(1, source.database)
            query.executeQuery().use { result -> generateSequence { if (result.next()) 1L else null }.sum() }
        }

    private fun activated(db: Connection): Boolean = db.createStatement().use { query ->
        val known = query.executeQuery("SELECT to_regclass('catalogue_identity_cutover') IS NOT NULL").use { it.next(); it.getBoolean(1) }
        known && query.executeQuery("SELECT EXISTS (SELECT 1 FROM catalogue_identity_cutover)").use { it.next(); it.getBoolean(1) }
    }

    /** The number and the content of the rows of every table. */
    private fun contents(db: Connection): Map<String, List<String>> = db.rows(
        """SELECT format('%I.%I', n.nspname, c.relname) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE $TABLES"""
    ).associate { (table) -> table to db.rows("SELECT count(*), coalesce(sum(hashtextextended(t::text, 0)), 0) FROM $table t").single() }

    private fun Connection.rows(sql: String): List<List<String>> = createStatement().use { query ->
        query.executeQuery(sql).use { result ->
            buildList { while (result.next()) add((1..result.metaData.columnCount).map { result.getString(it) }) }
        }
    }

    private fun Connection.number(sql: String): Long = rows(sql).single().single().toLong()
    private fun connect(database: String): Connection =
        DriverManager.getConnection(source.to(database), user, password).apply { run("SET application_name = '$SESSION'") }
    private fun Connection.run(sql: String) = createStatement().use { it.execute(sql) }
    private fun quote(name: String) = "\"${name.replace("\"", "\"\"")}\""

    private companion object {
        const val ADMIN = "postgres"
        const val SUFFIX = "_before_unesco_primary"
        const val ASIDE = "_after_unesco_primary"
        const val ATTEMPTS = 6
        const val SESSION = "catalogue-cutover"
        const val TABLES = "c.relkind = 'r' AND n.nspname NOT IN ('pg_catalog', 'information_schema') AND n.nspname !~ '^pg_(toast|temp)'"
        const val OBJECT_IN_USE = "55006"
        const val LOG = "catalogue-cutover:"
        val log = LoggerFactory.getLogger(CatalogueCutoverBackup::class.java)
    }
}

/** A JDBC address split at the database name. A transaction pooler cannot be used here, so its host becomes the direct one. */
internal data class JdbcAddress(private val server: String, val database: String, private val options: String) {
    val neon get() = server.substringBefore(":54").trimEnd('/').endsWith(".neon.tech")

    fun to(database: String) = server + database + options

    companion object {
        private val SHAPE = Regex("(jdbc:postgresql://)([^/?]+)/([A-Za-z0-9_-]{1,40})(\\?.*)?")

        fun of(url: String): JdbcAddress {
            val (scheme, host, database, options) = checkNotNull(SHAPE.matchEntire(url)) { "Unsupported database address" }.destructured
            return JdbcAddress("$scheme${host.replaceFirst("-pooler.", ".")}/", database, options)
        }
    }
}

package io.tripventory.roaming

import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.concurrent.CompletableFuture

@Testcontainers(disabledWithoutDocker = true)
class RevenueLedgerIntegrationTest {
    @Test fun bothProgramsSurviveConcurrentReplayAndReconnection() {
        val db = SharedPostgisContainer
        fun connection() = DriverManagerDataSource(db.jdbcUrlFor("mobile_ledger"), db.username, db.password)
        val source = connection()
        val jdbc = JdbcTemplate(source)
        val flyway = org.flywaydb.core.Flyway.configure().dataSource(source).outOfOrder(true).load()
        flyway.migrate()
        flyway.validate()
        assertEquals(0, flyway.migrate().migrationsExecuted)
        val ledger = RevenueLedger(jdbc, setOf("AIRALO/WEB_TEST", "AIRALO/IOS_TEST"))
        val tx = TransactionTemplate(DataSourceTransactionManager(source))
        val header = "partner,transaction,item,revision,stage,minor,currency\n"
        for (partner in Partner.entries) {
            fun save(event: String) = tx.execute {
                ledger.save(header + "$partner,SYNTH,TEST,$event,PLN", emptyMap())
            }
            save("3,REVERSED,300")
            val pending = ledger.summary().single { it.partner == partner }
            assertEquals(1, pending.unresolvedItems)
            assertEquals(0L, pending.netMinor)
            val writes = List(3) { CompletableFuture.runAsync { save("1,APPROVED,800") } }
            writes.forEach { it.join() }
            save("3,REVERSED,300")
            save("2,PAID,800")
            assertThrows(IllegalArgumentException::class.java) { save("1,APPROVED,900") }
        }
        fun tag(code: String) = tx.execute {
            ledger.save(header.trimEnd() + ",campaign\nAIRALO,SYNTH,TEST,1,APPROVED,800,PLN,$code", emptyMap())
        }
        tag("WEB_TEST")
        tag("WEB_TEST")
        assertThrows(IllegalArgumentException::class.java) { tag("IOS_TEST") }
        // Run twice with independent class loaders and processes. No in-memory ledger can survive this.
        val classpath = listOf(LedgerReader::class.java, Unit::class.java, Class.forName("org.postgresql.Driver"))
            .joinToString(java.io.File.pathSeparator) { java.io.File(it.protectionDomain.codeSource.location.toURI()).path }
        repeat(2) {
            val child = ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-cp", classpath,
                LedgerReader::class.java.name, source.url!!, db.username)
                .apply { environment()["TEST_DB_PASSWORD"] = db.password }.inheritIO().start()
            try {
                assertTrue(child.waitFor(30, java.util.concurrent.TimeUnit.SECONDS))
                assertEquals(0, child.exitValue())
            } finally {
                child.destroyForcibly()
            }
        }
        val report = RevenueLedger(JdbcTemplate(connection())).summary()
        assertEquals(2, report.size)
        assertEquals(500L, report.single { it.partner.name == "AIRALO" }.campaigns.single().netMinor)
        assertEquals(500L, report.single { it.partner.name == "MOBIMATTER" }.unattributedMinor)
        report.forEach {
            assertEquals(0, it.unresolvedItems)
            assertEquals(500L, it.netMinor)
            assertEquals(800L, it.paidMinor)
            assertEquals(-300L, it.outstandingMinor)
        }
    }
}

object LedgerReader {
    @JvmStatic fun main(args: Array<String>) {
        java.sql.DriverManager.getConnection(args[0], args[1], System.getenv("TEST_DB_PASSWORD")).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("""SELECT partner, sum(CASE stage WHEN 'APPROVED' THEN minor
                    WHEN 'REVERSED' THEN -minor END), sum(minor) FILTER (WHERE stage='PAID')
                    FROM mobile_commission_event GROUP BY partner""").use { rows ->
                    repeat(2) { check(rows.next() && rows.getLong(2) == 500L && rows.getLong(3) == 800L) }
                    check(!rows.next())
                }
            }
        }
    }
}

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
        jdbc.execute(requireNotNull(javaClass.getResource("/fixtures/mobile-ledger.sql")).readText())
        val ledger = RevenueLedger(jdbc)
        val tx = TransactionTemplate(DataSourceTransactionManager(source))
        val header = "partner,transaction,item,revision,stage,minor,currency\n"
        for (partner in Partner.entries) {
            fun save(event: String) = tx.execute {
                ledger.save(header + "$partner,SYNTH,TEST,$event,PLN", emptyMap())
            }
            val writes = List(3) { CompletableFuture.runAsync { save("1,APPROVED,800") } }
            writes.forEach { it.join() }
            save("3,REVERSED,300")
            save("2,PAID,800")
            assertThrows(IllegalArgumentException::class.java) { save("1,APPROVED,900") }
        }
        val report = RevenueLedger(JdbcTemplate(connection())).summary()
        assertEquals(2, report.size)
        report.forEach {
            assertEquals(500L, it.netMinor)
            assertEquals(800L, it.paidMinor)
            assertEquals(-300L, it.outstandingMinor)
        }
    }
}

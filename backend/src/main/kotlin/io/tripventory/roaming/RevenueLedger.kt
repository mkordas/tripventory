package io.tripventory.roaming

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException

/** Aggregate-only admin operations. Never expose statement line identifiers in responses. */
internal class RevenueLedger(private val jdbc: JdbcTemplate) {
    private fun requireSchema() {
        if (jdbc.queryForObject("SELECT to_regclass('mobile_commission_event') IS NOT NULL", Boolean::class.java) != true) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Settlement schema unavailable")
        }
    }

    fun save(csv: String, columns: Map<String, String>): List<RevenuePreview> {
        check(TransactionSynchronizationManager.isActualTransactionActive())
        requireSchema()
        val rows = Revenue.parse(csv, columns)
        jdbc.query("SELECT pg_advisory_xact_lock(hashtext('mobile_commission_event'))", { _, _ -> Unit })
        for (event in rows) {
            val line = event.line
            val changed = jdbc.update(
                """INSERT INTO mobile_commission_event AS e
                   (partner, transaction_key, item_key, revision, stage, minor, currency)
                   VALUES (?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT (partner, transaction_key, item_key, revision)
                   DO UPDATE SET stage = e.stage
                   WHERE (e.stage, e.minor, e.currency) = (excluded.stage, excluded.minor, excluded.currency)""",
                line.partner.name, line.transaction, line.item, event.revision, event.stage.name, event.amount, event.currency,
            )
            require(changed == 1) { "Conflicting revision" }
        }
        return summary()
    }

    fun preview(csv: String, columns: Map<String, String>): List<RevenuePreview> =
        summary(Revenue.parse(csv, columns))

    fun summary(additions: List<Revenue.Event> = emptyList()): List<RevenuePreview> {
        requireSchema()
        return Revenue.summarize(jdbc.query(
            "SELECT partner, transaction_key, item_key, revision, stage, minor, currency FROM mobile_commission_event",
            { rs, _ ->
                Revenue.Event(Revenue.Line(Partner.valueOf(rs.getString(1)), rs.getString(2), rs.getString(3)),
                    rs.getLong(4), Stage.valueOf(rs.getString(5)), rs.getLong(6), rs.getString(7))
            },
        ).plus(additions).distinct())
    }
}

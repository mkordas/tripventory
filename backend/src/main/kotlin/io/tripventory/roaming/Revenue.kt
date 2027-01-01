package io.tripventory.roaming

import io.tripventory.imports.domain.Rfc4180Parser
import java.util.Currency

enum class Stage { PENDING, APPROVED, REJECTED, REVERSED, PAID }
data class RevenuePreview(
    val partner: Partner, val currency: String, val approvedMinor: Long,
    val reversedMinor: Long, val paidMinor: Long, val pendingMinor: Long,
    val unresolvedItems: Int = 0,
) {
    val netMinor get() = approvedMinor - reversedMinor
    val outstandingMinor get() = netMinor - paidMinor
}

/** Normalized v1 events. Approval replaces the gross amount, payments and reversals are deltas. */
object Revenue {
    internal data class Line(val partner: Partner, val transaction: String, val item: String)
    internal data class Event(val line: Line, val revision: Long, val stage: Stage, val amount: Long, val currency: String)
    private val id = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

    fun preview(csv: String, columns: Map<String, String> = emptyMap()): List<RevenuePreview> =
        summarize(parse(csv, columns))

    internal fun parse(csv: String, columns: Map<String, String>): List<Event> {
        require(csv.length in 1..2_000_000)
        val rows = Rfc4180Parser.parse(csv.removePrefix("\uFEFF"))
        require(rows.size in 2..20001)
        val header = rows.first().values
        require(header.size == header.distinct().size)
        val keys = listOf("partner", "transaction", "item", "revision", "stage", "minor", "currency")
        require(keys.containsAll(columns.keys) && columns.values.none(String::isBlank))
        val mapped = keys.map { columns[it] ?: it }
        require(mapped.distinct().size == keys.size && mapped.toSet() == header.toSet())
        return rows.drop(1).map { row ->
            require(row.values.size == header.size)
            val fields = header.zip(row.values).toMap()
            fun field(key: String) = fields.getValue(columns[key] ?: key)
            val line = Line(Partner.valueOf(field("partner")), field("transaction"), field("item"))
            require(id.matches(line.transaction) && id.matches(line.item))
            val currency = Currency.getInstance(field("currency"))
            require(currency.defaultFractionDigits >= 0)
            Event(line, field("revision").toLong().also { require(it >= 0) }, Stage.valueOf(field("stage")),
                field("minor").toLong().also { require(it in 0..1_000_000_000_000) }, currency.currencyCode)
        }.distinct()
    }

    internal fun summarize(events: List<Event>): List<RevenuePreview> {
        val totals = events.groupBy { it.line }.map { (line, history) ->
            val unit = requireNotNull(history.map { it.currency }.distinct().singleOrNull()) { "Currency changed within a statement item" }
            require(history.distinctBy { it.revision }.size == history.size)
            // A refund or payment can arrive in an earlier file than its original approval.
            // Retain the revisions, but exclude the entire item until the history reconciles.
            val approval = history.filter { it.stage == Stage.APPROVED }.minOfOrNull { it.revision }
            if (history.any { (it.stage == Stage.PAID || it.stage == Stage.REVERSED) &&
                    (approval == null || it.revision < approval) }) {
                return@map RevenuePreview(line.partner, unit, 0, 0, 0, 0, unresolvedItems = 1)
            }
            var gross = 0L
            var reversed = 0L
            var paid = 0L
            var pending = 0L
            for (event in history.sortedBy { it.revision }) {
                when (event.stage) {
                    Stage.APPROVED -> { gross = event.amount; pending = 0 }
                    Stage.PENDING -> { require(gross == 0L); pending = event.amount }
                    Stage.REJECTED -> { require(gross == 0L); pending = 0 }
                    Stage.PAID -> paid = Math.addExact(paid, event.amount)
                    Stage.REVERSED -> reversed = Math.addExact(reversed, event.amount)
                }
                require(reversed <= gross && paid <= gross)
            }
            RevenuePreview(line.partner, unit, gross, reversed, paid, pending)
        }
        return totals.groupBy { it.partner to it.currency }.map { (key, values) ->
            RevenuePreview(key.first, key.second, values.fold(0L) { a, v -> Math.addExact(a, v.approvedMinor) }, values.fold(0L) { a, v -> Math.addExact(a, v.reversedMinor) },
                values.fold(0L) { a, v -> Math.addExact(a, v.paidMinor) }, values.fold(0L) { a, v -> Math.addExact(a, v.pendingMinor) },
                values.sumOf { it.unresolvedItems })
        }
    }
}

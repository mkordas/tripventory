package io.tripventory.roaming

import org.springframework.context.annotation.Profile
import org.springframework.core.env.Environment
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.RestClient
import java.net.http.HttpClient
import java.time.Duration
import kotlin.random.Random

/** Reservations commit before I/O, even if a page fails or this replica dies. */
@Service
@Profile("!local & !geonames-import")
class CatalogueSync(
    private val jdbc: JdbcTemplate, manager: PlatformTransactionManager, private val env: Environment,
) {
    private val tx = TransactionTemplate(manager)
    private fun Partner.setting(name: String) =
        env.getProperty("tripventory.mobile.${this.name.lowercase()}.$name").orEmpty()

    private fun Partner.limit() = if (setting("authorized") == "true")
        setting("free").toIntOrNull()?.takeIf { it in 1..100 } ?: 0 else 0

    private val running = java.util.concurrent.atomic.AtomicBoolean()

    @Scheduled(initialDelay = 90_000, fixedDelay = 900_000)
    fun schedule() {
        if (!running.compareAndSet(false, true)) return
        Thread.startVirtualThread {
            try { poll() } finally { running.set(false) }
        }
    }

    internal fun poll() {
        for (partner in Partner.entries) {
            val cap = partner.limit()
            if (cap == 0) continue
            val key = partner.setting("key")
            val merchant = partner.setting("merchant")
            if (key.isBlank() || (partner == Partner.MOBIMATTER && merchant.isBlank())) continue
            val pages = if (partner == Partner.AIRALO)
                partner.setting("pages").toIntOrNull()?.takeIf { it in 1..minOf(cap, 50) } ?: continue else 1
            val seconds = partner.setting("timeout").ifBlank { "10" }.toLongOrNull()?.takeIf { it in 1..15 } ?: continue
            val timeout = Duration.ofSeconds(seconds)
            val client = HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build()
            client.use {
                val factory = JdkClientHttpRequestFactory(client).apply { setReadTimeout(timeout) }
                runDue(partner, cap, RestClient.builder().requestFactory(factory).build()) {
                    when (partner) {
                        Partner.AIRALO -> it.airalo(key, pages)
                        Partner.MOBIMATTER -> it.mobiMatter(key, merchant)
                    }
                }
            }
        }
    }

    internal fun reserve(partner: Partner, cap: Int): Boolean = cap in 1..100 && jdbc.update(
        """INSERT INTO mobile_catalogue_budget AS b VALUES (?, (now() AT TIME ZONE 'UTC')::date, 1)
           ON CONFLICT (partner, utc_day) DO UPDATE SET calls = b.calls + 1 WHERE b.calls < ?""",
        partner.name, cap,
    ) == 1

    internal fun runDue(partner: Partner, cap: Int, client: RestClient, load: (PartnerCatalogue) -> List<SupplierProduct>) {
        if (cap !in 1..100) return
        val name = partner.name
        // The returned lease also fences off late responses from a previous run.
        val lease = jdbc.query(
            """INSERT INTO mobile_catalogue_sync AS s (partner, next_run, state)
               VALUES (?, now() + interval '12 hours', 'RUNNING')
               ON CONFLICT (partner) DO UPDATE SET next_run = excluded.next_run, state = 'RUNNING'
               WHERE s.next_run <= now() RETURNING next_run""", { rs, _ -> rs.getTimestamp(1) }, name,
        ).singleOrNull() ?: return
        try {
            val rows = load(PartnerCatalogue(client) { it == partner && reserve(it, cap) })
            require(rows.size in 1..20000 && rows.all { it.partner == partner && it.sku.matches(Regex("[A-Za-z0-9._-]{1,101}")) })
            tx.executeWithoutResult {
                check(jdbc.update("""UPDATE mobile_catalogue_sync SET last_success = now(), failures = 0,
                    state = 'STAGED' WHERE partner = ? AND next_run = ?""", name, lease) == 1)
                jdbc.update("DELETE FROM mobile_catalogue_stage WHERE partner = ?", name)
                jdbc.batchUpdate("INSERT INTO mobile_catalogue_stage VALUES (?, ?, ?)", rows, 500) { ps, row ->
                    ps.setString(1, name)
                    ps.setString(2, row.sku)
                    ps.setString(3, row.countryHints.sorted().joinToString("|"))
                }
            }
        } catch (e: Exception) {
            val wait = (e as? SupplierDelay)?.seconds ?: 0L
            jdbc.update("""UPDATE mobile_catalogue_sync SET failures = failures + 1,
                state = CASE WHEN failures >= 2 THEN 'OPEN' ELSE 'FAILED' END,
                next_run = now() + make_interval(secs => greatest(?, 43200 * (1 << least(failures, 3))) + ?)
                WHERE partner = ? AND next_run = ?""", wait, Random.nextInt(300), name, lease)
        }
    }

    /** Missing or changed hints may veto a pinned product. Hints can never authorize it. */
    internal fun permitted(offers: List<io.tripventory.shared.connect.MobileOffer>): List<io.tripventory.shared.connect.MobileOffer> {
        val required = Partner.entries.filter { it.setting("staged") == "true" && offers.any { row -> row.partner == it.name } }
        if (required.isEmpty()) return offers
        val accepted = mutableSetOf<String>()
        for (partner in required) {
            if (partner.limit() == 0) continue
            val reviewed = partner.setting("hints").split(',').toSet()
            val keys = offers.filter { it.partner == partner.name }.map { it.sku }.distinct()
            val query = """SELECT sku, hints FROM mobile_catalogue_stage JOIN mobile_catalogue_sync USING (partner)
                WHERE partner = ? AND last_success > now() - interval '24 hours'
                AND sku IN (${keys.joinToString(",") { "?" }})"""
            jdbc.query(query, org.springframework.jdbc.core.RowCallbackHandler { rs ->
                val sku = rs.getString(1)
                if ("$sku=${rs.getString(2)}" in reviewed) accepted.add("${partner.name}/$sku")
            }, partner.name, *keys.toTypedArray())
        }
        return offers.filter { offer -> required.none { it.name == offer.partner } || offer.id in accepted }
    }

    fun status() = Partner.entries.associate { partner ->
        partner.name to mapOf("dailyLimit" to partner.limit(), "sync" to jdbc.queryForList(
            """SELECT s.state, s.last_success, s.next_run, coalesce(b.calls,0) AS calls,
               (SELECT count(*) FROM mobile_catalogue_stage WHERE partner = s.partner) AS products
               FROM mobile_catalogue_sync s LEFT JOIN mobile_catalogue_budget b
               ON b.partner = s.partner AND b.utc_day = (now() AT TIME ZONE 'UTC')::date WHERE s.partner = ?""",
            partner.name,
        ))
    }
}

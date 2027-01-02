package io.tripventory.deals.infrastructure

import io.tripventory.deals.Scan
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

internal data class TicketQuery(
    val lead: UUID, val origin: String, val destination: String, val outbound: LocalDate,
    val back: LocalDate?, val carrier: String?, val region: String, val country: String?,
    val club: Boolean, val charter: Boolean?, val bag: Int?, val stops: Int?, val transfer: Boolean?,
)

/** Trusted, no-charge booking inventory only. No default provider or client-supplied receipt. */
internal interface InventoryPort {
    val provider: String
    val testOnly: Boolean
    fun supports(query: TicketQuery): Boolean
    fun lookup(query: TicketQuery): CheckedItinerary?
}

internal fun enqueue(jdbc: JdbcTemplate, id: UUID, at: Instant) {
    jdbc.update("""INSERT INTO deal_job(lead_id,fare,phase,due)
        SELECT DISTINCT l.id,f.fare,t.phase,? FROM deal_lead l JOIN deal_price p ON p.lead_id=l.id
        CROSS JOIN (VALUES ('REGULAR'),('WDC')) f(fare)
        CROSS JOIN (VALUES ('BOOKING'),('CALENDAR')) t(phase)
        WHERE l.id=? AND (f.fare=p.fare OR l.carrier='W6')
          AND (t.phase='BOOKING' OR (l.return_date IS NULL AND l.carrier IN ('FR','W6')
              AND l.stops=0 AND l.charter=false))
        ON CONFLICT DO NOTHING""",at.atOffset(ZoneOffset.UTC),id)
}

private data class Work(val query: TicketQuery, val source: String, val token: UUID, val attempt: Int,
                        val minor: Long, val currency: String)

@Service
internal class DealJobs(
    private val jdbc: JdbcTemplate, private val tx: TransactionTemplate, private val radar: DealRadar,
    private val confirmation: DealConfirmation, private val clock: Clock,
    private val adapters: List<InventoryPort>,
) {
    private fun country(destination: String): String? = jdbc.query(
                    """SELECT c.iso_3166_1_alpha2 FROM airport_detail a
                       JOIN geo_entity g ON g.id=a.geo_entity_id AND g.lifecycle_status='ACTIVE'
                       JOIN territorial_unit_detail c ON c.geo_entity_id=a.country_geo_entity_id
                       WHERE a.current_iata_code=? AND a.scheduled_service""",
                    { rs,_ -> rs.getString(1) },destination).singleOrNull()

    /** Never expand a country minimum, city code or ambiguous airport into a route. */
    fun ingest(scan: Scan, hints: List<FareHint>, expiry: Instant, test: Boolean) {
        val origin = scan.params["origin"] ?: scan.params["from"] ?: return
        if (origin !in io.tripventory.shared.deals.pilotOrigins) return
        val now = clock.instant()
        val today = now.atZone(java.time.ZoneId.of("Europe/Warsaw")).toLocalDate()
        val policy = radar.policy()
        val provider = scan.provider()
        if (policy.paused || "API.SH" in policy.disabled || provider in policy.disabled || expiry <= now) return
        tx.executeWithoutResult {
            for ((position,hint) in hints.take(500).withIndex()) {
                if (hint.destination.length !in 2..100) continue
                val date = hint.departure
                val back = hint.returnDate
                val iso = if (!hint.airport) null else country(hint.destination)
                val reason = when {
                    !hint.airport || iso == null -> "NEEDS_AIRPORT"
                    date == null || hint.trip == "UNKNOWN" || (hint.trip=="RT") != (back!=null) -> "NEEDS_DATES"
                    date !in today..today.plusDays(365) || back != null && back !in date..today.plusDays(365) -> "OUT_OF_RANGE"
                    hint.currency != "PLN" -> "NEEDS_FX"
                    else -> "QUEUED"
                }
                val key = listOf(test,scan.slot,origin,hint).joinToString("|")
                val id = UUID.nameUUIDFromBytes(key.toByteArray())
                val until = expiry.atOffset(ZoneOffset.UTC)
                if (reason == "QUEUED") {
                    val region = regionFor(iso!!,hint.destination)
                    val added = jdbc.update("""INSERT INTO deal_lead(id,source,external_id,observed_at,expires_at,
                        rule_version,origin,destination,departure,return_date,region,link_host,test,country_iso2,carrier,stops)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,'api.api.sh',?,?,?,?) ON CONFLICT DO NOTHING""",
                        id,provider,id.toString(),now.atOffset(ZoneOffset.UTC),until,policy.version,
                        origin,hint.destination,date,back,region,test,iso,hint.carrier,hint.stops)
                    if (added == 1) {
                        jdbc.update("INSERT INTO deal_price VALUES (?,?,?,?,?)",id,now.atOffset(ZoneOffset.UTC),
                            hint.minor,hint.currency,if (hint.club) "WDC" else "REGULAR")
                        enqueue(jdbc,id,now)
                    }
                }
                jdbc.update("""INSERT INTO deal_hint(slot,position,origin,target,provider,departure,return_date,
                    currency,minor,club,expires_at,trip,semantics,fetched_at,rule_version,reason,lead_id,test)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING""",
                    scan.slot,position,origin,hint.destination,provider,date,back,hint.currency,hint.minor,hint.club,
                    until,hint.trip,hint.semantics,now.atOffset(ZoneOffset.UTC),policy.version,reason,
                    id.takeIf { reason == "QUEUED" },test)
            }
        }
    }

    private fun take(test: Boolean, phase: String, at: Instant, previous: String): Work? {
        val stamp = at.atOffset(ZoneOffset.UTC)
        val token = UUID.randomUUID()
        return jdbc.query("""WITH ranked AS (
            SELECT l.id,j.fare,origin||'/'||source AS bucket,row_number() OVER (PARTITION BY origin,source ORDER BY j.due,l.id,j.fare) AS turn
            FROM deal_job j JOIN deal_lead l ON l.id=j.lead_id
            WHERE l.test=? AND j.phase=? AND j.due<=? AND j.attempts<5 AND l.expires_at>?
              AND l.state IN ('REVIEW','VERIFY','PUBLISHED') AND l.departure>=?),
            chosen AS (SELECT j.lead_id,j.fare FROM ranked r JOIN deal_job j ON r.id=j.lead_id AND r.fare=j.fare
                WHERE j.phase=? AND j.due<=? ORDER BY r.turn,(r.bucket>?) DESC,r.bucket,j.due,r.id,j.fare LIMIT 1 FOR UPDATE OF j SKIP LOCKED),
            claimed AS (UPDATE deal_job j SET lease=?,due=?::timestamptz+interval '2 minutes',
                attempts=attempts+1,reason='RUNNING' FROM chosen c WHERE j.lead_id=c.lead_id AND j.fare=c.fare
                AND j.phase=? RETURNING j.*)
            SELECT l.*,c.fare,c.attempts,p.amount_minor,p.currency FROM claimed c JOIN deal_lead l ON l.id=c.lead_id
              JOIN deal_price p ON p.lead_id=l.id ORDER BY p.observed_at DESC LIMIT 1""",
            { rs,_ -> Work(TicketQuery(rs.getObject("id",UUID::class.java),rs.getString("origin"),
                rs.getString("destination"),rs.getDate("departure").toLocalDate(),rs.getDate("return_date")?.toLocalDate(),
                rs.getString("carrier"),rs.getString("region"),rs.getString("country_iso2"),rs.getString("fare")=="WDC",
                rs.getObject("charter") as? Boolean,rs.getObject("bag_kg") as? Int,rs.getObject("stops") as? Int,
                rs.getObject("self_transfer") as? Boolean),rs.getString("source"),token,rs.getInt("attempts"),
                rs.getLong("amount_minor"),rs.getString("currency")) },
            test,phase,stamp,stamp,stamp.toLocalDate(),phase,stamp,previous,token,stamp,phase).singleOrNull()
    }

    fun drain(test: Boolean, calendar: ((Scan,UUID) -> Boolean)? = null) {
        jdbc.update("""UPDATE deal_job j SET lease=NULL,reason='LEASE_EXPIRED'
            FROM deal_lead l WHERE j.lead_id=l.id AND l.test=? AND j.attempts>=5 AND j.lease IS NOT NULL AND j.due<=?""",
            test,clock.instant().atOffset(ZoneOffset.UTC))
        val phase = if (calendar == null) "BOOKING" else "CALENDAR"
        var previous = ""
        repeat(128) {
            val policy = radar.policy()
            if (policy.paused) return
            val work = take(test,phase,clock.instant(),previous) ?: return
            previous = work.query.origin + "/" + work.source
            val destination = work.query.destination
            val iso = country(destination)
            val conflict = iso == null || work.query.country?.let { it != iso } == true ||
                work.query.region != regionFor(iso,destination)
            val q = work.query.copy(country=iso)
            val limit = policy.limits[q.region]
            val provider = if (conflict || calendar!=null) null else adapters.singleOrNull { it.testOnly == test && it.supports(q) }
            val sources = dependencies(work.source,provider?.provider ?: if (q.carrier=="W6") "Wizz Air" else "Ryanair")
            var receipt: CheckedItinerary? = null
            val reason = try {
                when {
                    conflict || work.currency!="PLN" || limit==null -> "NEEDS_ENRICHMENT"
                    work.minor > (if (q.back==null) limit.ow else limit.rt) && q.carrier!="W6" -> "PRICE"
                    calendar==null && provider==null -> "NO_ADAPTER"
                    sources.any { it in policy.disabled } -> "DISABLED"
                    sources.any { source -> jdbc.queryForObject("""SELECT count(*) FROM deal_grant
                        WHERE source=? AND retrieval AND commercial AND history AND checked_at<=? AND until_at>?""",
                        Int::class.java,source,clock.instant().atOffset(ZoneOffset.UTC),
                        clock.instant().atOffset(ZoneOffset.UTC)) != 1 } -> "NO_RIGHTS"
                    calendar!=null -> {
                        val scan = verification(q.origin,q.destination,q.outbound,q.carrier=="W6")
                            .single { (it.params["price_type"]=="wdc")==q.club }
                        if (calendar(scan.copy(slot=scan.slot+"-"+clock.instant().epochSecond/3600),q.lead)) "MATCH" else "RETRY"
                    }
                    else -> {
                        receipt = provider!!.lookup(q)?.takeIf { it.lead==q.lead && it.offer.source==provider.provider && it.offer.country==iso &&
                            (if (q.club) it.offer.club else it.offer.regular)!=null }
                        if (receipt==null) "UNAVAILABLE" else "CHECK"
                    }
                }
            } catch (failure: Exception) {
                if (failure is InterruptedException) { Thread.currentThread().interrupt(); return }
                "RETRY"
            }
            tx.executeWithoutResult {
                jdbc.queryForList("SELECT pg_advisory_xact_lock(1291,2)")
                if (jdbc.queryForList("SELECT 1 FROM deal_job WHERE lease=? AND due>? FOR UPDATE",
                        work.token,clock.instant().atOffset(ZoneOffset.UTC)).isEmpty()) return@executeWithoutResult
                val outcome = if (reason!="CHECK") reason
                    else if (confirmation.confirm(receipt!!,test,q.club)) "CHECKED" else "MISMATCH"
                val waiting = outcome in setOf("PRICE","DISABLED","NO_RIGHTS","NO_ADAPTER","NEEDS_ENRICHMENT")
                val delay = when {
                    outcome=="MATCH" -> 3600L
                    outcome=="CHECKED" -> 3000L
                    waiting -> 900L
                    else -> 60L shl work.attempt
                }
                jdbc.update("""UPDATE deal_job SET lease=NULL,reason=?,due=?,attempts=CASE WHEN ? THEN 0 ELSE attempts END
                    WHERE lease=?""",outcome,clock.instant().plusSeconds(delay).atOffset(ZoneOffset.UTC),
                    waiting || outcome in setOf("MATCH","CHECKED"),work.token)
            }
        }
    }
}

internal fun regionFor(iso: String, airport: String) = when {
    airport in setOf("FNC","PXO","LPA","TFS","TFN","ACE","FUE","SPC","GMZ","VDE") -> "CANARIES_MADEIRA"
    iso in "AF BD BT IN MV NP PK LK".split(" ") -> "SOUTH_ASIA"
    iso in "BN KH ID LA MY MM PH SG TH TL VN".split(" ") -> "SOUTHEAST_ASIA"
    iso in "BH IQ IR IL JO KW LB OM PS QA SA SY AE YE".split(" ") -> "MIDDLE_EAST"
    iso in "DZ EG LY MA SD TN".split(" ") -> "NORTH_AFRICA"
    iso in "US CA MX".split(" ") -> "NORTH_AMERICA"
    iso in "AG AW BS BB BQ CU CW DM DO GD HT JM MQ PR KN LC VC TT".split(" ") -> "CARIBBEAN"
    iso in "AR BO BR CL CO EC GY PE PY SR UY VE".split(" ") -> "SOUTH_AMERICA"
    iso in "AU NZ FJ KI MH FM NR PW PG WS SB TO TV VU".split(" ") -> "AUSTRALIA_OCEANIA"
    iso in "AL AD AT BY BE BA BG HR CY CZ DK EE FI FR DE GR HU IS IE IT LV LI LT LU MT MD MC ME NL MK NO PL PT RO RS SK SI ES SE CH UA GB VA".split(" ") -> "EUROPE"
    iso in "AO BJ BW BF BI CV CM CF TD KM CG CD CI DJ GQ ER SZ ET GA GM GH GN GW KE LS LR MG MW ML MR MU MZ NA NE NG RW ST SN SC SL SO ZA SS TZ TG UG ZM ZW".split(" ") -> "SUB_SAHARAN_AFRICA"
    else -> "OTHER"
}

package io.tripventory.deals.infrastructure

import io.tripventory.deals.Research
import io.tripventory.shared.deals.*
import kotlinx.serialization.json.Json
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.CacheControl
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@RestController
class DealAdmin(private val radar: DealRadar, private val env: org.springframework.core.env.Environment) {
    @GetMapping("/api/v1/deals/admin-access")
    fun access(authentication: Authentication?) = ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(authentication?.authorities?.any { it.authority == "SCOPE_tripventory.catalogue.write" } == true)

    @PostMapping("/api/v1/admin/deals")
    @PreAuthorize("hasAuthority('SCOPE_tripventory.catalogue.write')")
    fun review(@RequestBody command: RadarCommand) = ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(radar.execute(command, test = env.matchesProfiles("local")))
}

@Service
class DealRadar(private val jdbc: JdbcTemplate) {
    private val sources = listOf("Skyscanner", "Google Flights", "Kiwi", "Wizz Air", "Ryanair",
        "Aviasales", "Rainbow", "Hermes", "Gemini Apps", "Dot", "Jets", "Sol Instant")
    private val defaults = RadarPolicy(1, Research.limits.mapValues { Limit(it.value.first, it.value.second) })

    fun policy(version: Int? = null): RadarPolicy {
        if (version == 1) return defaults
        return jdbc.query("SELECT settings::text FROM deal_policy WHERE (?::integer IS NULL OR version=?) ORDER BY version DESC LIMIT 1",
            { rs, _ -> Json.decodeFromString<RadarPolicy>(rs.getString(1)) }, version, version)
            .firstOrNull() ?: if (version == null) defaults else throw ResponseStatusException(HttpStatus.NOT_FOUND)
    }

    @Transactional
    fun execute(command: RadarCommand, test: Boolean): RadarPage {
        require(command.offset in 0..100000 && command.query.matches(Regex("[A-Za-z0-9 -]{0,40}")))
        val action = command.action
        if (action !in setOf("READ","PREVIEW")) jdbc.queryForList("SELECT pg_advisory_xact_lock(1291,2)")
        val current = policy()
        var active = current
        var affected = 0
        if (action in setOf("PREVIEW","SAVE","RESTORE")) {
            val proposed = requireNotNull(command.policy)
            if (proposed.version != current.version) throw ResponseStatusException(HttpStatus.CONFLICT)
            val candidate = if (action == "RESTORE") policy(requireNotNull(command.restore)) else proposed
            require(candidate.limits.keys == defaults.limits.keys &&
                candidate.limits.values.all { it.ow in 1..100000000 && it.rt in 1..100000000 } &&
                candidate.cap in 0..1000 && candidate.verification in 0..candidate.cap &&
                sources.containsAll(candidate.disabled))
            val totals = jdbc.queryForList(
                """SELECT region, return_date IS NOT NULL AS rt, amount_minor FROM deal_lead l
                   JOIN deal_price p ON p.lead_id=l.id WHERE l.test=? AND currency='PLN'
                   ORDER BY received_at DESC LIMIT 1000""", test
            )
            affected = totals.count { row ->
                val key = row["region"] as String
                fun matches(rule: RadarPolicy): Boolean {
                    val limit = rule.limits[key] ?: return false
                    return (row["amount_minor"] as Long) <= (if (row["rt"] == true) limit.rt else limit.ow)
                }
                matches(candidate) != matches(current)
            }
            if (action != "PREVIEW") {
                active = candidate.copy(version = current.version + 1)
                jdbc.update("INSERT INTO deal_policy(version, settings) VALUES (?,?::jsonb)", active.version, Json.encodeToString(active))
                jdbc.update("UPDATE deal_budget SET paused=paused OR ?,cap=least(cap,?) WHERE reset_at>now()",
                    active.paused, active.cap)
                jdbc.update("INSERT INTO deal_audit(action,revision) VALUES (?,?)",action,active.version)
            }
        } else if (action != "READ") {
            require(action in setOf("VERIFY","REJECTED","EXPIRED","PAUSED","WITHDRAWN","PUBLISHED"))
            val id = UUID.fromString(requireNotNull(command.id))
            val revision = requireNotNull(command.revision)
            if (action == "PUBLISHED") {
                if (active.paused || active.observeOnly) throw ResponseStatusException(HttpStatus.CONFLICT)
                // No action can manufacture rights, a fresh verification, or a link check.
                val changed = jdbc.update(
                    """UPDATE deal_variant v SET publish_until=least(rights_until,link_checked_until,l.expires_at),
                       withdrawn=false FROM deal_lead l WHERE l.id=v.lead_id AND l.id=? AND l.test=?
                       AND verified_at BETWEEN now()-interval '1 hour' AND now() AND rights_until>now()
                       AND link_checked_until>now() AND expires_at>now() AND departure>=current_date""", id,test)
                if (changed == 0) throw ResponseStatusException(HttpStatus.CONFLICT)
            }
            if (jdbc.update("UPDATE deal_lead SET state=?,revision=revision+1 WHERE id=? AND test=? AND revision=?",
                    action,id,test,revision) != 1) throw ResponseStatusException(HttpStatus.CONFLICT)
            if (action != "PUBLISHED") jdbc.update("UPDATE deal_variant SET withdrawn=true WHERE lead_id=?",id)
            jdbc.update("INSERT INTO deal_audit(action,lead_id,revision) VALUES (?,?,?)",action,id,revision+1)
        }
        val rows = jdbc.query(
            """SELECT l.*,p.amount_minor,p.currency,p.fare FROM deal_lead l JOIN deal_price p ON p.lead_id=l.id
               WHERE test=? AND (origin||' '||destination||' '||source||' '||state) LIKE ?
               ORDER BY received_at DESC,l.id LIMIT 26 OFFSET ?""",
            { rs, _ ->
                val region = rs.getString("region")
                val back = rs.getString("return_date")
                val price = rs.getLong("amount_minor")
                val limit = active.limits[region]
                RadarRow(rs.getString("id"),rs.getString("origin"),rs.getString("destination"),
                    rs.getString("departure"),back,region,rs.getString("fare"),price,rs.getString("currency"),
                    rs.getTimestamp("observed_at").toInstant().toString(),rs.getTimestamp("expires_at").toInstant().toString(),
                    rs.getString("link_host"),rs.getString("state"),rs.getInt("revision"),
                    limit != null && rs.getString("currency") == "PLN" && price <= if (back == null) limit.ow else limit.rt)
            },test,"%${command.query.uppercase()}%",command.offset)
        val balance = jdbc.queryForList(
            """SELECT spent,reset_at,CASE WHEN confirmed_at BETWEEN now()-interval '5 minutes' AND now()
               AND hard_free_cap THEN remaining END AS remaining,(SELECT coalesce(sum(reserved),0) FROM deal_run r
               WHERE r.period_start=b.period_start AND actual IS NULL) AS held
               FROM deal_budget b WHERE period_start<=now() AND reset_at>now()""").singleOrNull()
        val versions = jdbc.query("SELECT version FROM deal_policy ORDER BY version DESC LIMIT 20",
            { rs, _ -> rs.getInt(1) }) + 1
        val hints = if (test) emptyList() else jdbc.query(
            """SELECT h.* FROM deal_hint h WHERE expires_at>now() AND
               (SELECT count(*) FROM deal_grant g WHERE g.source IN ('API.SH',h.provider)
                AND g.checked_at<=now() AND g.until_at>now() AND retrieval AND commercial AND history)=2
               AND upper(origin||' '||target||' '||provider) LIKE ?
               ORDER BY expires_at DESC,slot,position LIMIT 25 OFFSET ?""",
            { rs, _ -> RadarHint(rs.getString("origin"),rs.getString("target"),rs.getString("provider"),
                rs.getString("departure"),rs.getString("currency"),rs.getLong("minor"),
                rs.getBoolean("club"),rs.getTimestamp("expires_at").toInstant().toString()) },
            "%${command.query.uppercase()}%",command.offset)
        return RadarPage(active,rows.take(25),rows.size > 25,
            Research.prompt(active.limits.mapValues { it.value.ow to it.value.rt },active.version,test),
            balance?.get("spent") as? Int,(balance?.get("held") as? Number)?.toInt(),
            balance?.get("reset_at")?.toString(),sources,versions,affected,hints,balance?.get("remaining") as? Int)
    }
}

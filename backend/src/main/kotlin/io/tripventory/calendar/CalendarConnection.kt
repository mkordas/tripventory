package io.tripventory.calendar

import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import io.tripventory.imports.application.mailbox.MailboxKeys
import kotlinx.serialization.json.Json
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.sql.Timestamp
import java.util.Base64
import java.util.UUID
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import io.tripventory.shared.deals.*

/** Only first-party access tokens. The callback relay must POST from the initiating session. */
@RestController
@RequestMapping("/api/v1/settings/calendar")
@ConditionalOnProperty("tripventory.calendar.enabled",havingValue="true")
internal class CalendarConnection(
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    @Value("\${tripventory.calendar.client}") client: String,
    @Value("\${tripventory.calendar.secret}") secret: String,
    @Value("\${tripventory.calendar.redirect}") redirect: String,
    @Value("\${tripventory.calendar.key}") key: String,
    @Value("\${tripventory.calendar.lookup}") lookup: String,
    @Value("\${tripventory.calendar.standard-tier-verified:false}") verified: Boolean,
    localTransport: CalendarGoogle? = null,
) {
    private val google = localTransport ?: CalendarGoogle(client,secret,redirect)
    private fun keyBytes(value: String) = Base64.getDecoder().decode(value).also { require(it.size==32) }
    private val keys = MailboxKeys(1,mapOf(1 to SecretKeySpec(keyBytes(key),"AES")),
        mapOf(1 to SecretKeySpec(keyBytes(lookup),"HmacSHA256")))
    init { require(verified && key!=lookup) }

    private fun actor() = (SecurityContextHolder.getContext().authentication as? FirstPartySessionAuthenticationToken)
        ?.sessionPrincipal ?: throw ResponseStatusException(HttpStatus.FORBIDDEN)

    @PostMapping("/begin")
    fun begin(@RequestParam(defaultValue="false") list: Boolean,
              @RequestParam(defaultValue="false") shared: Boolean): Map<String,String> {
        val user = actor()
        val scopes = buildSet {
            add(CalendarGoogle.FREE)
            if (list) add(CalendarGoogle.LIST)
            if (shared) { require(list); add(CalendarGoogle.SHARED) }
        }
        val auth = google.begin(scopes)
        val owner = user.userId
        val session = user.sessionId
        jdbc.update("""INSERT INTO deal_calendar_attempt(owner_id,session_id,state_hash,verifier,scopes,expires_at)
            VALUES (?,?,?,?,?,now()+interval '10 minutes') ON CONFLICT(owner_id) DO UPDATE SET
            session_id=excluded.session_id,state_hash=excluded.state_hash,verifier=excluded.verifier,
            scopes=excluded.scopes,expires_at=excluded.expires_at""",owner,session,auth.stateHash,
            keys.seal(auth.verifier,"calendar:$owner:$session:${auth.stateHash}"),scopes.joinToString(" "))
        return mapOf("url" to auth.url)
    }

    class Callback(val state: String,val code: String)

    @PostMapping("/finish")
    fun finish(@RequestBody callback: Callback) {
        val user = actor()
        val owner = user.userId
        val session = user.sessionId
        require(callback.state.length==43 && callback.code.length in 1..4096)
        val hash = ConnectTokenCrypto.sha256Hex(callback.state)
        val attempt = jdbc.query("""UPDATE deal_calendar_attempt SET expires_at=now() WHERE owner_id=? AND session_id=?
            AND state_hash=? AND expires_at>now() RETURNING verifier,scopes""",
            { rs,_ -> rs.getBytes(1) to rs.getString(2) },owner,session,hash).singleOrNull()
            ?: throw ResponseStatusException(HttpStatus.CONFLICT)
        val refresh = google.exchange(callback.code,keys.open(attempt.first,"calendar:$owner:$session:$hash"),
            attempt.second.split(" ").toSet())
        val generation = UUID.randomUUID()
        tx.executeWithoutResult {
            check(jdbc.update("DELETE FROM deal_calendar_attempt WHERE owner_id=? AND state_hash=?",owner,hash)==1)
            jdbc.update("DELETE FROM deal_calendar WHERE owner_id=?",owner)
            jdbc.update("""INSERT INTO deal_calendar(owner_id,generation,scopes,refresh_secret)
                VALUES (?,?,?,?)""",owner,generation,attempt.second,keys.seal(refresh,"calendar:$owner:$generation:token"))
        }
    }

    fun disconnect() = deleteCalendar(jdbc,tx,actor().userId)

    private class Grant(val context: String,val scopes: Set<String>,val refresh: ByteArray,
                        val selection: ByteArray?,val generation: UUID,val failures: Int,val selectionRevision: Long,
                        val paused: Boolean)
    private fun grant(owner: UUID): Grant = jdbc.query("""SELECT generation,scopes,refresh_secret,selection,failures,selection_revision,
        failure IS NOT NULL AND (next_at IS NULL OR next_at > now())
        FROM deal_calendar WHERE owner_id=? FOR UPDATE""", { rs,_ ->
        val id = rs.getObject(1,UUID::class.java)
        Grant("calendar:$owner:$id",rs.getString(2).split(" ").toSet(),rs.getBytes(3),rs.getBytes(4),id,rs.getInt(5),rs.getLong(6),rs.getBoolean(7))
    },owner).singleOrNull() ?: throw ResponseStatusException(HttpStatus.CONFLICT)

    // If the vault cannot authenticate a grant after a key/configuration change, stop
    // this owner's polling without aborting every other owner's due job or calling Google.
    private fun <T> readGrant(block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        throw CalendarFailure(403)
    }

    private fun token(grant: Grant) = google.refresh(readGrant {
        keys.open(grant.refresh,grant.context+":token")
    },grant.scopes)

    private fun choices(grant: Grant): Map<String,String> = grant.selection?.let { cipher ->
        readGrant {
            Json.decodeFromString<Map<String,String>>(keys.open(cipher,grant.context+":selection")).also { modes ->
                require(modes.size in 1..50 && modes.keys.all { it.length in 1..512 } &&
                    modes.values.all { it == Treatment.BLOCK.name || it == Treatment.FLEXIBLE.name })
            }
        }
    }.orEmpty()

    @PostMapping("/list")
    fun calendars(): Map<String,Map<String,String>> {
        val owner = actor().userId
        return tx.execute {
            val grant = grant(owner)
            val options = if (!grant.paused && CalendarGoogle.LIST in grant.scopes) google.calendars(token(grant),grant.scopes)
                else mapOf("primary" to "primary")
            val modes = choices(grant)
            mapOf("options" to (modes.keys.associateWith { it } + options), "modes" to modes,
                "version" to mapOf("id" to "${grant.generation}:${grant.selectionRevision}"))
        }!!
    }

    @PutMapping("/selection")
    fun select(@RequestBody modes: Map<String,Treatment>, @RequestParam version: String) {
        val owner = actor().userId
        val active = modes.filterValues { it!=Treatment.IGNORE }
        require(modes.size<=50 && modes.keys.all { it.length in 1..512 })
        tx.executeWithoutResult {
            val grant = grant(owner)
            if (version!="${grant.generation}:${grant.selectionRevision}") throw ResponseStatusException(HttpStatus.CONFLICT)
            if (active.keys.any { it!="primary" }) {
                require(CalendarGoogle.LIST in grant.scopes)
                // During backoff only already verified calendars can be edited without a lookup.
                if (grant.paused) {
                    if (!choices(grant).keys.containsAll(active.keys-"primary"))
                        throw ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS)
                } else require(google.calendars(token(grant),grant.scopes).keys.containsAll(active.keys-"primary"))
            }
            val selected = active.takeIf { it.isNotEmpty() }?.let {
                keys.seal(Json.encodeToString(it.mapValues { e -> e.value.name }),grant.context+":selection")
            }
            jdbc.update("""UPDATE deal_calendar SET selection=?,snapshot=NULL,checked_at=NULL,revision=revision+1,
                selection_revision=selection_revision+1,
                next_at=CASE WHEN failure IS NOT NULL THEN next_at
                    WHEN ? THEN now() ELSE NULL END WHERE owner_id=?""",selected,selected!=null,owner)
        }
    }

    @PostMapping("/refresh")
    fun refresh() = sync(actor().userId,true)

    @Scheduled(fixedDelay=15000)
    fun due() {
        jdbc.update("DELETE FROM deal_calendar_attempt WHERE expires_at < now()-interval '10 minutes'")
        jdbc.query("SELECT owner_id FROM deal_calendar WHERE selection IS NOT NULL AND next_at<=now() ORDER BY next_at LIMIT 50",
            { rs,_ -> rs.getObject(1,UUID::class.java) }).forEach { sync(it,false) }
    }

    private fun sync(owner: UUID, manual: Boolean) {
        tx.executeWithoutResult {
            if (jdbc.query("""SELECT owner_id FROM deal_calendar WHERE owner_id=? AND selection IS NOT NULL
                AND (next_at<=now() OR (? AND failure IS NULL AND checked_at<now()-interval '5 minutes'))
                FOR UPDATE SKIP LOCKED""",{ rs,_ -> rs.getObject(1) },owner,manual).isEmpty()) return@executeWithoutResult
            val grant = grant(owner)
            try {
                val chosen = choices(grant).mapValues { Treatment.valueOf(it.value) }
                val from = kotlin.time.Instant.fromEpochSeconds(Clock.System.now().epochSeconds) - 1.days
                val to = from + 400.days
                val ranges = google.busy(token(grant),chosen,from,to)
                val result = CalendarWindow(from.toString(),to.toString(),ranges.map {
                    CalendarSpan(it.start.toString(),it.end.toString(),it.flexible)
                })
                jdbc.update("""UPDATE deal_calendar SET snapshot=?,checked_at=now(),next_at=now()+interval '1 hour',
                    failure=NULL,failures=0,revision=revision+1 WHERE owner_id=?""",
                    keys.seal(Json.encodeToString(result),grant.context+":snapshot"),owner)
            } catch (e: CalendarFailure) {
                val delay = maxOf((30L shl grant.failures.coerceAtMost(7))+Random.nextLong(30),
                    e.retryAfterSeconds ?: 0L)
                // Never retry before the provider's limit. If this exceeds a week,
                // hold instead of scheduling an unbounded or overflowing timestamp.
                val retry = if (e.status in setOf(400,401,403) || delay > 7 * 86400L) null
                    else Timestamp.from(java.time.Instant.now().plusSeconds(delay))
                jdbc.update("UPDATE deal_calendar SET next_at=?,failure=?,failures=failures+1 WHERE owner_id=?",
                    retry,e.status,owner)
            }
        }
    }

    fun status() = org.springframework.http.ResponseEntity.ok().cacheControl(
        org.springframework.http.CacheControl.noStore()).body(snapshot(actor().userId))

    fun snapshot(owner: UUID): String = jdbc.query("""SELECT generation,snapshot,checked_at,failure,revision,
            selection IS NOT NULL FROM deal_calendar WHERE owner_id=?""",{ rs,_ ->
        val data = rs.getBytes(2)
        val checked = rs.getTimestamp(3)?.toInstant()
        val fresh = checked!=null && checked.isAfter(java.time.Instant.now().minusSeconds(3600)) && rs.getObject(4)==null
        val window = data?.let {
            runCatching { Json.decodeFromString<CalendarWindow>(
                keys.open(it,"calendar:$owner:${rs.getObject(1)}:snapshot")) }.getOrNull()
        }
        Json.encodeToString(CalendarStatus(true,rs.getBoolean(6),fresh && window!=null,checked?.toString(),rs.getLong(5),window))
    },owner).singleOrNull() ?: Json.encodeToString(CalendarStatus())
}

/**
 * Read only the presence of the owner's grant/selection when the provider is off.
 * Never decrypt retained credentials, publish a previous busy window, or infer that
 * an already selected calendar is empty. The SQL also works after the OAuth keys
 * have been removed from the deployment.
 */
internal fun disabledCalendarStatus(jdbc: JdbcTemplate, owner: UUID): CalendarStatus =
    jdbc.query("SELECT selection IS NOT NULL,revision FROM deal_calendar WHERE owner_id=?", { rs,_ ->
        CalendarStatus(connected=true,selected=rs.getBoolean(1),fresh=false,revision=rs.getLong(2))
    },owner).singleOrNull() ?: CalendarStatus()

private fun deleteCalendar(jdbc: JdbcTemplate, tx: TransactionTemplate, owner: UUID) {
    tx.executeWithoutResult {
        jdbc.update("DELETE FROM deal_calendar_attempt WHERE owner_id=?",owner)
        jdbc.update("DELETE FROM deal_calendar WHERE owner_id=?",owner)
    }
}

/** First-party owner status and local deletion remain available during an emergency stop. */
@RestController
@RequestMapping("/api/v1/settings/calendar")
internal class CalendarOwnerAccess(
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val env: Environment,
    private val users: CurrentUserProvider,
) {
    @Autowired(required=false)
    internal var calendars: CalendarConnection? = null

    private fun owner(allowLocalRead: Boolean = false): UUID =
        (SecurityContextHolder.getContext().authentication as? FirstPartySessionAuthenticationToken)
            ?.sessionPrincipal?.userId
            ?: if (allowLocalRead && calendars==null && env.matchesProfiles("local")) users.requireUserId()
            else throw ResponseStatusException(HttpStatus.FORBIDDEN)

    @GetMapping(produces=["application/json"])
    fun status(): ResponseEntity<String> {
        val owner = owner(allowLocalRead=true)
        val snapshot = calendars?.snapshot(owner) ?: Json.encodeToString(disabledCalendarStatus(jdbc,owner))
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(snapshot)
    }

    @DeleteMapping
    fun disconnect() = deleteCalendar(jdbc,tx,owner())
}

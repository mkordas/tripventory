package io.tripventory.deals

import com.sun.net.httpserver.HttpServer
import io.tripventory.calendar.*
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.application.AuthenticatedSessionPrincipal
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import io.tripventory.shared.deals.*
import io.tripventory.testing.SharedPostgisContainer
import kotlinx.serialization.json.*
import org.springframework.core.io.ClassPathResource
import org.springframework.mock.env.MockEnvironment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.server.ResponseStatusException
import java.net.InetSocketAddress
import java.util.UUID
import java.util.Base64
import kotlin.test.*
import kotlin.time.Instant

class CalendarConnectionTest {
    @Test fun freshSessionWithSelectedCalendarHoldsDatesWhileProviderIsDisabled() {
        val db = DriverManagerDataSource(SharedPostgisContainer.jdbcUrlFor("tripventory_calendar_off_test"),
            SharedPostgisContainer.username,SharedPostgisContainer.password)
        val jdbc = JdbcTemplate(db)
        jdbc.execute("CREATE TABLE app_user(id uuid PRIMARY KEY); CREATE TABLE auth_session(id uuid PRIMARY KEY)")
        ResourceDatabasePopulator(ClassPathResource("db/migration/V1291_3__calendar_access.sql"),
            ClassPathResource("db/migration/V1291_4__calendar_selection_revision.sql")).execute(db)
        val owner=UUID.randomUUID()
        val other=UUID.randomUUID()
        jdbc.update("INSERT INTO app_user VALUES (?),(?)",owner,other)
        // Retained ciphertext may be unreadable without the disabled service's keys.
        // Its mere presence is not permission to claim any date as available.
        jdbc.update("""INSERT INTO deal_calendar(owner_id,generation,scopes,refresh_secret,selection,snapshot,checked_at,revision)
            VALUES (?,?,?,?,?,?,now(),5)""",owner,UUID.randomUUID(),"TEST",byteArrayOf(1),byteArrayOf(2),byteArrayOf(3))
        val tx=TransactionTemplate(DataSourceTransactionManager(db))
        val env=MockEnvironment().withProperty("tripventory.calendar.enabled","false")
        val users=object : CurrentUserProvider {
            override fun requireUserId(): UUID = error("No fallback identity allowed on this profile")
        }
        fun session(user: UUID) {
            SecurityContextHolder.getContext().authentication=FirstPartySessionAuthenticationToken(
                AuthenticatedSessionPrincipal(user,UUID.randomUUID(),"https://example.invalid","TEST"))
        }
        fun disabled()=CalendarOwnerAccess(jdbc,tx,env,users)
        try {
            SecurityContextHolder.clearContext()
            assertFailsWith<ResponseStatusException> { disabled().status() }
            session(other)
            assertFalse(Json.decodeFromString<CalendarStatus>(disabled().status().body!!).connected)
            session(owner) // Actual new session, no cached client selection or enabled provider bean.
            val response=disabled().status()
            assertEquals("no-store",response.headers.cacheControl)
            val state=Json.decodeFromString<CalendarStatus>(response.body!!)
            assertTrue(state.connected && state.selected)
            assertFalse(state.fresh)
            assertNull(state.window)
            val now=Instant.parse("2027-01-01T10:00:00Z")
            val trip=Deal("TEST",listOf(DealLeg("KRK","FNC","W6","2027-02-06T08:00:00Z","2027-02-06T13:00:00Z","Europe/Warsaw","Atlantic/Madeira")),
                listOf(DealLeg("FNC","KRK","W6","2027-02-07T13:00:00Z","2027-02-07T18:00:00Z","Atlantic/Madeira","Europe/Warsaw")),
                23906,20428,"CANARIES_MADEIRA","PT",now.toString(),"2027-01-02T00:00:00Z","TEST")
            val profile=Availability(schedule=Schedule("Europe/Warsaw"))
            val filter=DealFilter(leave=Leave.NONE)
            val blocked=availabilityFor(listOf(trip),profile,Holidays(),calendar=state,now=now)!!
            val manual=availabilityFor(listOf(trip),profile,Holidays(),now=now)!!
            assertNull(blocked.evaluate(trip)!!.workMinutes)
            assertTrue(filter.select(listOf(trip),now,availability=blocked).isEmpty())
            assertEquals(listOf(trip),filter.select(listOf(trip),now,availability=manual))
            // Another owner cannot delete the retained grant; the actual owner can
            // erase it even while sync is stopped, restoring manual-only matching.
            session(other)
            disabled().disconnect()
            session(owner)
            assertTrue(Json.decodeFromString<CalendarStatus>(disabled().status().body!!).selected)
            disabled().disconnect()
            assertFalse(Json.decodeFromString<CalendarStatus>(disabled().status().body!!).connected)
        } finally { SecurityContextHolder.clearContext() }
    }

    @Test fun sessionReplayFailureRecoveryAndDisconnect() {
        val db = DriverManagerDataSource(SharedPostgisContainer.jdbcUrlFor("tripventory_calendar_test"),
            SharedPostgisContainer.username,SharedPostgisContainer.password)
        val jdbc = JdbcTemplate(db)
        jdbc.execute("CREATE TABLE app_user(id uuid PRIMARY KEY)")
        jdbc.execute("CREATE TABLE auth_session(id uuid PRIMARY KEY)")
        ResourceDatabasePopulator(ClassPathResource("db/migration/V1291_3__calendar_access.sql"),
            ClassPathResource("db/migration/V1291_4__calendar_selection_revision.sql")).execute(db)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val fail = java.util.concurrent.atomic.AtomicBoolean()
        val malformedToken = java.util.concurrent.atomic.AtomicBoolean()
        val requests = java.util.concurrent.atomic.AtomicInteger()
        server.createContext("/") { exchange ->
            requests.incrementAndGet()
            val request = exchange.requestBody.readBytes().decodeToString()
            val token = exchange.requestURI.path=="/token"
            val body = if (token && malformedToken.get()) """{"scope":[],"access_token":"SYNTH-ACCESS"}"""
            else if (token) """{"scope":"${CalendarGoogle.FREE}","refresh_token":"SYNTH-REFRESH","access_token":"SYNTH-ACCESS"}"""
            else {
                val query = Json.parseToJsonElement(request).jsonObject
                """{"timeMin":${query["timeMin"]},"timeMax":${query["timeMax"]},"calendars":{"primary":{"busy":[]}}}"""
            }
            val bytes = body.encodeToByteArray()
            if (!token && fail.get()) exchange.responseHeaders.add("Retry-After","600")
            exchange.sendResponseHeaders(if (!token && fail.get()) 429 else 200,bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val url="http://127.0.0.1:${server.address.port}"
            val transport=CalendarGoogle("TEST","SYNTH","https://example.invalid/calendar",url,url)
            fun key()=Base64.getEncoder().encodeToString(ByteArray(32).also(java.security.SecureRandom()::nextBytes))
            val encryption=key()
            val lookup=key()
            fun connect()=CalendarConnection(jdbc,TransactionTemplate(DataSourceTransactionManager(db)),
                "TEST","SYNTH","https://example.invalid/calendar",encryption,lookup,true,transport)
            val a=UUID.randomUUID()
            val b=UUID.randomUUID()
            val session=UUID.randomUUID()
            jdbc.update("INSERT INTO app_user VALUES (?),(?)",a,b)
            jdbc.update("INSERT INTO auth_session VALUES (?)",session)
            fun login(owner: UUID) {
                SecurityContextHolder.getContext().authentication=FirstPartySessionAuthenticationToken(
                    AuthenticatedSessionPrincipal(owner,session,"https://example.invalid","TEST"))
            }
            val api=connect()
            login(a)
            val state=api.begin(false,false).getValue("url").substringAfter("&state=").substringBefore('&')
            val callback=CalendarConnection.Callback(state,"SYNTH")
            login(b)
            assertFailsWith<ResponseStatusException> { api.finish(callback) }
            login(a)
            api.finish(callback)
            assertFailsWith<ResponseStatusException> { api.finish(callback) }
            val version=api.calendars().getValue("version").getValue("id")
            api.select(mapOf("primary" to Treatment.BLOCK),version)
            assertEquals("BLOCK",api.calendars().getValue("modes")["primary"])
            assertFailsWith<ResponseStatusException> { api.select(emptyMap(),version) }
            var selectionVersion=api.calendars().getValue("version").getValue("id")
            api.refresh()
            assertEquals(selectionVersion,api.calendars().getValue("version").getValue("id"))
            fun status()=Json.decodeFromString<CalendarStatus>(connect().status().body!!)
            val first=status()
            assertTrue(first.fresh && first.selected)
            login(b)
            assertFalse(status().connected)
            login(a)
            malformedToken.set(true)
            jdbc.update("UPDATE deal_calendar SET next_at=now()")
            api.due()
            assertFalse(status().fresh)
            assertEquals(first.window,status().window)
            assertEquals(502,jdbc.queryForObject("SELECT failure FROM deal_calendar",Int::class.java))
            val afterMalformed = requests.get()
            api.due() // A malformed 200 must not spin the scheduled job.
            assertEquals(afterMalformed,requests.get())
            malformedToken.set(false)
            fail.set(true)
            jdbc.update("UPDATE deal_calendar SET next_at=now()")
            api.due()
            assertFalse(status().fresh)
            assertEquals(first.window,status().window)
            assertTrue(jdbc.queryForObject("SELECT next_at > now()+interval '9 minutes' FROM deal_calendar",Boolean::class.java) == true)
            val afterRateLimit = requests.get()
            val retryAt = jdbc.queryForObject("SELECT next_at FROM deal_calendar",java.sql.Timestamp::class.java)
            for (modes in listOf(mapOf("primary" to Treatment.BLOCK), emptyMap(),
                    mapOf("primary" to Treatment.FLEXIBLE))) {
                api.select(modes,selectionVersion)
                selectionVersion=api.calendars().getValue("version").getValue("id")
                api.refresh()
                api.due()
                assertEquals(afterRateLimit,requests.get())
                assertEquals(retryAt,jdbc.queryForObject("SELECT next_at FROM deal_calendar",java.sql.Timestamp::class.java))
            }
            api.due()
            assertEquals(afterRateLimit,requests.get())
            fail.set(false)
            jdbc.update("UPDATE deal_calendar SET next_at=now()")
            api.due()
            assertTrue(status().fresh)
            // An unreadable encrypted snapshot is never a fresh empty calendar.
            jdbc.update("UPDATE deal_calendar SET snapshot=?",byteArrayOf(1))
            assertTrue(status().selected)
            assertFalse(status().fresh)
            assertNull(status().window)
            jdbc.update("UPDATE deal_calendar SET next_at=now()")
            api.due()
            assertTrue(status().fresh)
            // An unreadable grant stops this owner's future calls without spending quota.
            jdbc.update("UPDATE deal_calendar SET refresh_secret=?,next_at=now()",byteArrayOf(1))
            val beforeCorruptGrant = requests.get()
            api.due()
            assertEquals(beforeCorruptGrant,requests.get())
            assertEquals(403,jdbc.queryForObject("SELECT failure FROM deal_calendar",Int::class.java))
            assertFalse(status().fresh)
            assertTrue(jdbc.queryForObject("SELECT next_at IS NULL FROM deal_calendar",Boolean::class.java) == true)
            api.select(emptyMap(),selectionVersion)
            assertFalse(status().selected)
            api.disconnect()
            assertFalse(status().connected)
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM deal_calendar",Int::class.java))
        } finally {
            SecurityContextHolder.clearContext()
            server.stop(0)
        }
    }
}

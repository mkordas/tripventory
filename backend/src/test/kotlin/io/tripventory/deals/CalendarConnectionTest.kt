package io.tripventory.deals

import com.sun.net.httpserver.HttpServer
import io.tripventory.calendar.*
import io.tripventory.identity.application.AuthenticatedSessionPrincipal
import io.tripventory.identity.security.FirstPartySessionAuthenticationToken
import io.tripventory.shared.deals.*
import io.tripventory.testing.SharedPostgisContainer
import kotlinx.serialization.json.*
import org.springframework.core.io.ClassPathResource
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

class CalendarConnectionTest {
    @Test fun sessionReplayFailureRecoveryAndDisconnect() {
        val db = DriverManagerDataSource(SharedPostgisContainer.jdbcUrlFor("tripventory_calendar_test"),
            SharedPostgisContainer.username,SharedPostgisContainer.password)
        val jdbc = JdbcTemplate(db)
        jdbc.execute("CREATE TABLE app_user(id uuid PRIMARY KEY)")
        jdbc.execute("CREATE TABLE auth_session(id uuid PRIMARY KEY)")
        ResourceDatabasePopulator(ClassPathResource("db/migration/V1291_3__calendar_access.sql"),
            ClassPathResource("db/migration/V1291_4__calendar_selection_revision.sql")).execute(db)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        var fail = false
        server.createContext("/") { exchange ->
            val request = exchange.requestBody.readBytes().decodeToString()
            val token = exchange.requestURI.path=="/token"
            val body = if (token) """{"scope":"${CalendarGoogle.FREE}","refresh_token":"SYNTH-REFRESH","access_token":"SYNTH-ACCESS"}"""
            else {
                val query = Json.parseToJsonElement(request).jsonObject
                """{"timeMin":${query["timeMin"]},"timeMax":${query["timeMax"]},"calendars":{"primary":{"busy":[]}}}"""
            }
            val bytes = body.encodeToByteArray()
            exchange.sendResponseHeaders(if (!token && fail) 429 else 200,bytes.size.toLong())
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
            val selectionVersion=api.calendars().getValue("version").getValue("id")
            api.refresh()
            assertEquals(selectionVersion,api.calendars().getValue("version").getValue("id"))
            fun status()=Json.decodeFromString<CalendarStatus>(connect().status().body!!)
            val first=status()
            assertTrue(first.fresh && first.selected)
            login(b)
            assertFalse(status().connected)
            login(a)
            fail=true
            jdbc.update("UPDATE deal_calendar SET next_at=now()")
            api.due()
            assertFalse(status().fresh)
            assertEquals(first.window,status().window)
            fail=false
            jdbc.update("UPDATE deal_calendar SET next_at=now()")
            api.due()
            assertTrue(status().fresh)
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

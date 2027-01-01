package io.tripventory.deals

import com.sun.net.httpserver.HttpServer
import io.tripventory.calendar.*
import java.net.InetSocketAddress
import kotlin.test.*
import kotlin.time.Instant

class CalendarGoogleTest {
    @Test fun privateModeOnlyPostsChosenCalendarsAndRejectsPartialResults() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val start = Instant.parse("2027-01-01T00:00:00Z")
        val end = Instant.parse("2027-02-01T00:00:00Z")
        val requests = mutableListOf<String>()
        val valid = """{"timeMin":"$start","timeMax":"$end","calendars":{"primary":{"busy":[]},
            "other":{"busy":[{"start":"2027-01-02T09:00:00Z","end":"2027-01-02T11:00:00Z"}]}}}"""
        var response = valid
        var status = 200
        server.createContext("/") { exchange ->
            requests += exchange.requestMethod+" "+exchange.requestURI.path+" "+exchange.requestBody.readBytes().decodeToString()
            val bytes = response.encodeToByteArray()
            exchange.sendResponseHeaders(status,bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val api = CalendarGoogle("SYNTH","TEST","https://example.invalid/calendar","http://127.0.0.1:${server.address.port}")
            val scopes = setOf(CalendarGoogle.FREE)
            val auth = api.begin(scopes)
            assertFalse(auth.url.contains(auth.verifier))
            assertTrue(auth.url.contains("S256") && !auth.url.contains("calendarlist"))
            assertFailsWith<IllegalArgumentException> { api.calendars("TEST",scopes) }
            val chosen = mapOf("primary" to Treatment.BLOCK,"other" to Treatment.FLEXIBLE,"ignored" to Treatment.IGNORE)
            fun sync() = api.busy("TEST",chosen,start,end)
            assertTrue(sync().single().flexible)
            response = valid.replace("\"busy\":[]","\"errors\":[{}]")
            assertEquals(502,assertFailsWith<CalendarFailure> { sync() }.status)
            for (code in listOf(401,403,429,503)) {
                status=code
                assertEquals(code,assertFailsWith<CalendarFailure> { sync() }.status)
            }
            assertEquals(6,requests.size)
            assertTrue(requests.all { it.startsWith("POST /calendar/v3/freeBusy ") && !it.contains("ignored") })
        } finally { server.stop(0) }
    }
}

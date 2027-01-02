package io.tripventory.deals

import io.tripventory.deals.infrastructure.DealBudget
import io.tripventory.deals.infrastructure.DealFeed
import io.tripventory.deals.infrastructure.DealRadar
import io.tripventory.deals.infrastructure.DealConfirmation
import io.tripventory.deals.infrastructure.CheckedItinerary
import io.tripventory.deals.infrastructure.DealTestChannel
import io.tripventory.shared.deals.*
import io.tripventory.shared.countryprofile.TravellerSettingsDto
import io.tripventory.deals.infrastructure.LocalDealDemo
import org.springframework.boot.DefaultApplicationArguments
import io.tripventory.deals.infrastructure.DealIngress
import io.tripventory.testing.SharedPostgisContainer
import kotlinx.serialization.json.Json
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import org.springframework.mock.env.MockEnvironment
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.HexFormat
import java.util.concurrent.Executors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*

class DealIntegrationTest {
    @Test fun signedDeliveryAndConcurrentReservation() {
        val db = DriverManagerDataSource(SharedPostgisContainer.jdbcUrlFor("tripventory_deals_test"),
            SharedPostgisContainer.username, SharedPostgisContainer.password)
        JdbcTemplate(db).execute("CREATE TABLE app_user(id uuid PRIMARY KEY); CREATE TABLE auth_session(id uuid PRIMARY KEY)")
        ResourceDatabasePopulator(ClassPathResource("db/migration/V930__country_profile.sql"), ClassPathResource("db/migration/V1291_0_1__flight_deals.sql"), ClassPathResource("db/migration/V1291_1__deal_radar.sql"), ClassPathResource("db/migration/V1291_2__deal_jobs.sql"), ClassPathResource("db/migration/V1291_3__calendar_access.sql"), ClassPathResource("db/migration/V1291_4__calendar_selection_revision.sql")).execute(db)
        val jdbc = JdbcTemplate(db)
        val tx = TransactionTemplate(DataSourceTransactionManager(db))
        val env = MockEnvironment().apply { setActiveProfiles("local") }
        val secret = UUID.randomUUID().toString()
        val mvc = MockMvcBuilders.standaloneSetup(DealIngress(jdbc, env, tx, secret)).build()
        val now = Instant.now()
        val lead = Lead(UUID.randomUUID().toString(), now.toString(), "KRK","GDN",
            LocalDate.now().plusDays(10).toString(), null, "EUROPE", 6600,
            "REGULAR","https://www.kayak.pl/loty/")
        val body = Json.encodeToString(Batch(1,true,listOf(lead)))
        fun deliver(nonce: String, data: String = body, sign: String = data) = run {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
            val sig = HexFormat.of().formatHex(mac.doFinal("${now.epochSecond}\n$nonce\n$sign".toByteArray()))
            mvc.perform(post("/api/internal/deals/observations").contentType("application/json")
                .header("X-Deal-Time", now.epochSecond).header("X-Deal-Nonce",nonce)
                .header("X-Deal-Signature",sig).content(data)).andReturn().response
        }
        val nonce = UUID.randomUUID().toString()
        assertEquals(401, deliver(nonce, body, body + " ").status)
        assertEquals(400, deliver(nonce, "{").status)
        assertEquals(200, deliver(nonce).status)
        assertEquals(409, deliver(nonce).status)
        assertContains(deliver(UUID.randomUUID().toString()).contentAsString, "\"repeated\":1")
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM deal_price", Int::class.java))
        assertEquals("[]", DealFeed(jdbc, env).list())
        val radar = DealRadar(jdbc)
        fun command(c: RadarCommand) = tx.execute { radar.execute(c, true) }!!
        val initial = command(RadarCommand())
        val admin = io.tripventory.deals.infrastructure.DealAdmin(radar,env)
        val api = MockMvcBuilders.standaloneSetup(admin).build()
        val response = api.perform(post("/api/v1/admin/deals").contentType("application/json")
            .content("""{"action":"READ"}""")).andReturn().response
        assertEquals(200,response.status)
        assertContains(response.contentAsString,initial.rows.single().id)
        assertContains(initial.prompt, "\"test\":true")
        assertEquals(false,admin.access(null).body)
        val live = tx.execute { radar.execute(RadarCommand(), false) }!!
        assertTrue(live.rows.isEmpty() && live.hints.isEmpty() && live.remaining == null)
        assertFalse(initial.rows.single().match)
        val change = initial.policy.copy(paused = false, observeOnly = false,
            limits=initial.policy.limits + ("EUROPE" to Limit(6900,12900)))
        assertEquals(1,command(RadarCommand("PREVIEW",policy=change)).affected)
        val saved = command(RadarCommand("SAVE",policy=change))
        assertTrue(saved.rows.single().match)
        assertFailsWith<org.springframework.web.server.ResponseStatusException> {
            command(RadarCommand("SAVE",policy=change))
        }
        val checked = command(RadarCommand("VERIFY",id=saved.rows.single().id,revision=0))
        assertEquals("VERIFY",checked.rows.single().state)
        assertFailsWith<org.springframework.web.server.ResponseStatusException> {
            command(RadarCommand("PUBLISHED",id=saved.rows.single().id,revision=1))
        }
        assertEquals("[]", DealFeed(jdbc, env).list())
        val routeStart = Instant.parse(lead.departure + "T08:00:00Z")
        val leg = DealLeg("KRK","GDN","FR",routeStart.toString(),routeStart.plusSeconds(3600).toString(),
            "Europe/Warsaw","Europe/Warsaw")
        val itinerary = Deal("TEST",listOf(leg),regular=6600,region="EUROPE",country="PL",
            checked=now.toString(),expires=now.plusSeconds(3600).toString(),source="Ryanair",
            selfTransfer=false,bagKg=0,bookingUrl="https://www.ryanair.com/")
        val receipt = CheckedItinerary(UUID.fromString(saved.rows.single().id),itinerary,1,true,true,true,
            now.plusSeconds(3600),true,listOf("FR123"))
        val confirmation = DealConfirmation(jdbc,radar,java.time.Clock.systemUTC())
        fun confirm(value: CheckedItinerary) = tx.execute { confirmation.confirm(value,true) }!!
        assertFalse(confirm(receipt))
        for (provider in listOf("API.SH","Ryanair","Gemini Apps")) {
            jdbc.update("""INSERT INTO deal_grant(source,evidence,checked_at,until_at,retrieval,history,
                commercial,prices,links,ttl_seconds) VALUES (?,'https://example.invalid/',now(),now()+interval '1 hour',
                true,true,true,true,true,3600)""",provider)
        }
        assertFalse(confirm(receipt.copy(available=false)))
        assertFalse(confirm(receipt.copy(offer=itinerary.copy(bookingUrl="https://example.invalid/"))))
        assertTrue(confirm(receipt))
        val confirmed = Json.decodeFromString<List<Deal>>(DealFeed(jdbc,env).list()).single()
        assertEquals(6600,confirmed.regular)
        val lower = command(RadarCommand("SAVE",policy=saved.policy.copy(limits=initial.policy.limits)))
        assertEquals("[]", DealFeed(jdbc,env).list())
        assertFailsWith<org.springframework.web.server.ResponseStatusException> {
            command(RadarCommand("PUBLISHED",id=receipt.lead.toString(),revision=lower.rows.single().revision))
        }
        val blocked = command(RadarCommand("SAVE",policy=lower.policy.copy(
            limits=change.limits,disabled=setOf("API.SH"))))
        assertEquals("[]", DealFeed(jdbc,env).list())
        command(RadarCommand("SAVE",policy=blocked.policy.copy(disabled=emptySet())))
        val demo = LocalDealDemo(jdbc)
        repeat(2) { demo.run(DefaultApplicationArguments()) }
        val offers = Json.decodeFromString<List<io.tripventory.shared.deals.Deal>>(DealFeed(jdbc, env).list())
        assertEquals(4, offers.size)
        assertTrue(offers.all { Instant.parse(it.expires) <= Instant.now().plusSeconds(60) })
        assertEquals("[]", DealFeed(jdbc, MockEnvironment()).list())
        val user = UUID.randomUUID()
        val profile = TravellerSettingsDto(homeTimeZoneId="Europe/Warsaw",dealPreferences=DealPreferences(
            alerts=true,quietStart=0,quietEnd=0,filter=DealFilter(budget=6900)))
        jdbc.update("INSERT INTO user_traveller_settings(user_id,settings_json) VALUES (?,?)",user,Json.encodeToString(profile))
        val target = jdbc.queryForObject("SELECT id FROM deal_variant WHERE lead_id=?",UUID::class.java,receipt.lead)!!
        val channel = DealTestChannel(jdbc,radar)
        fun notifyTest(id: UUID, history: DealHistory) = tx.execute { channel.deliver(id,target,history) }!!
        assertFalse(notifyTest(UUID.randomUUID(),DealHistory()))
        assertFalse(notifyTest(user,DealHistory(hidden=setOf("GDN"))))
        jdbc.update("INSERT INTO app_user(id) VALUES (?)",user)
        jdbc.update("INSERT INTO deal_calendar(owner_id,generation,scopes,refresh_secret,selection,checked_at) VALUES (?,?,?,?,?,now())",
            user,UUID.randomUUID(),"TEST",byteArrayOf(1),byteArrayOf(1))
        assertFalse(notifyTest(user,DealHistory()))
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM deal_delivery",Int::class.java))
        jdbc.update("UPDATE deal_calendar SET selection=NULL WHERE owner_id=?",user)
        assertTrue(notifyTest(user,DealHistory()))
        assertFalse(notifyTest(user,DealHistory()))
        jdbc.update("DELETE FROM user_traveller_settings WHERE user_id=?",user)
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM deal_delivery",Int::class.java))
        jdbc.update("UPDATE deal_variant SET withdrawn=true")
        assertEquals("[]", DealFeed(jdbc, env).list())
        jdbc.update("UPDATE deal_lead SET test=false WHERE id=?",receipt.lead)
        jdbc.update("UPDATE deal_grant SET history=false WHERE source='Ryanair'")
        tx.execute { io.tripventory.deals.infrastructure.DealExpiry(jdbc).clean() }
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM deal_confirmation WHERE lead_id=?",Int::class.java,receipt.lead))
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM deal_variant WHERE lead_id=?",Int::class.java,receipt.lead))
        val start = OffsetDateTime.now().minusDays(1)
        jdbc.update("INSERT INTO deal_budget VALUES (?,?,1000,998,false,true)", start, start.plusDays(31))
        val budget = DealBudget(jdbc)
        assertFalse(budget.reserve(start, "unknown", 1, null))
        Executors.newFixedThreadPool(4).use { pool ->
            val results = (0..7).map { pool.submit<Boolean> {
                tx.execute { budget.reserve(start, "slot", 1, 2) }!!
            } }
            assertEquals(1, results.count { it.get() })
        }
        assertFalse(tx.execute { budget.reserve(start, "next", 2, 2) }!!)
        budget.settle("slot", 2)
        assertEquals(true, jdbc.queryForObject("SELECT paused FROM deal_budget", Boolean::class.java))
    }
}

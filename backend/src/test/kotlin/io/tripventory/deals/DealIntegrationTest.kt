package io.tripventory.deals

import io.tripventory.deals.infrastructure.DealBudget
import io.tripventory.deals.infrastructure.DealFeed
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
        ResourceDatabasePopulator(ClassPathResource("db/migration/V1291__flight_deals.sql")).execute(db)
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
        fun deliver(nonce: String, data: String = body, sign: String = data) = tx.execute {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
            val sig = HexFormat.of().formatHex(mac.doFinal("${now.epochSecond}\n$nonce\n$sign".toByteArray()))
            mvc.perform(post("/api/internal/deals/observations").contentType("application/json")
                .header("X-Deal-Time", now.epochSecond).header("X-Deal-Nonce",nonce)
                .header("X-Deal-Signature",sig).content(data)).andReturn().response
        }!!
        val nonce = UUID.randomUUID().toString()
        assertEquals(401, deliver(nonce, body, body + " ").status)
        assertEquals(400, deliver(nonce, "{").status)
        assertEquals(200, deliver(nonce).status)
        assertEquals(409, deliver(nonce).status)
        assertContains(deliver(UUID.randomUUID().toString()).contentAsString, "\"repeated\":1")
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM deal_price", Int::class.java))
        assertEquals("[]", DealFeed(jdbc, env).list())
        val demo = LocalDealDemo(jdbc)
        repeat(2) { demo.run(DefaultApplicationArguments()) }
        val offers = Json.decodeFromString<List<io.tripventory.shared.deals.Deal>>(DealFeed(jdbc, env).list())
        assertEquals(3, offers.size)
        assertTrue(offers.all { Instant.parse(it.expires) <= Instant.now().plusSeconds(60) })
        assertEquals("[]", DealFeed(jdbc, MockEnvironment()).list())
        jdbc.update("UPDATE deal_variant SET withdrawn=true")
        assertEquals("[]", DealFeed(jdbc, env).list())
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

package io.tripventory.roaming

import com.sun.net.httpserver.HttpServer
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.mock.env.MockEnvironment
import org.springframework.web.client.RestClient
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger

@Testcontainers(disabledWithoutDocker = true)
class CatalogueSyncIntegrationTest {
    @Test fun stagingSurvivesThrottlingAndReplicasShareOneBudget(@org.junit.jupiter.api.io.TempDir dir: java.nio.file.Path) {
        val db = SharedPostgisContainer
        val ds = DriverManagerDataSource(db.jdbcUrlFor("mobile_sync"), db.username, db.password)
        org.flywaydb.core.Flyway.configure().dataSource(ds).load().migrate()
        val jdbc = JdbcTemplate(ds)
        fun replica() = CatalogueSync(jdbc, DataSourceTransactionManager(ds), MockEnvironment())
        replica().poll()
        assertTrue(jdbc.queryForList("select * from mobile_catalogue_sync").isEmpty())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val count = AtomicInteger()
        server.createContext("/") { exchange ->
            exchange.use {
                val air = it.requestURI.path.contains("packages")
                val json = if (air) """{"meta":{"current_page":1,"last_page":1,"total":1,"per_page":100},
                    "data":[{"id":123,"coverage":[{"country_code":"BQ"}],"packages":[{"id":"TEST"}]}]}"""
                    else """[{"productId":"TEST","productCategory":"esim_realtime","sourceAvailable":true,"countries":["NL"]}]"""
                if (count.incrementAndGet() > 2) {
                    it.responseHeaders.add("Retry-After", "100000")
                    it.sendResponseHeaders(429, -1)
                } else {
                    val bytes = json.toByteArray()
                    it.sendResponseHeaders(200, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
            }
        }
        server.start()
        try {
            val client = RestClient.builder().requestFactory(
                org.springframework.http.client.ClientHttpRequestFactory { uri, method ->
                    org.springframework.http.client.SimpleClientHttpRequestFactory().createRequest(
                        URI.create("http://127.0.0.1:${server.address.port}" + uri.rawPath), method)
                }).build()
            fun run(p: Partner) = replica().runDue(p, 3, client) {
                when (p) {
                    Partner.AIRALO -> it.airalo("TEST", 1)
                    Partner.MOBIMATTER -> it.mobiMatter("TEST", "MERCHANT")
                }
            }
            Partner.entries.forEach { p ->
                List(3) { CompletableFuture.runAsync { run(p) } }.forEach { it.join() }
            }
            assertEquals(2, count.get())
            assertEquals(listOf("BQ","NL"), jdbc.queryForList("select hints from mobile_catalogue_stage order by partner", String::class.java))
            val config = MockEnvironment().withProperty("tripventory.mobile.airalo.staged", "true")
                .withProperty("tripventory.mobile.airalo.authorized", "true")
                .withProperty("tripventory.mobile.airalo.free", "3")
                .withProperty("tripventory.mobile.airalo.hints", "TEST=BQ")
            val gate = CatalogueSync(jdbc, DataSourceTransactionManager(ds), config)
            val approved = listOf(io.tripventory.shared.connect.MobileOffer("AIRALO", "TEST", setOf("SABA"),
                "https://airalo.example/test", 1, 3, null, 1000, "EUR", 2, 1, 2, 3, 4))
            assertEquals(approved, gate.permitted(approved))
            config.setProperty("tripventory.mobile.airalo.hints", "TEST=NL")
            assertTrue(gate.permitted(approved).isEmpty())
            val fx = io.tripventory.countryprofile.FrankfurterFxRateProvider(jdbc, tools.jackson.databind.ObjectMapper())
            val now = java.time.Instant.parse("2027-01-01T10:00:00Z")
            jdbc.update("""insert into fx_reference_rates_cache values
                ('EUR','PLN',4.30,'2027-01-01','TEST',?), ('PLN','USD',0.25,'2027-01-01','TEST',?)""",
                java.sql.Timestamp.from(now), java.sql.Timestamp.from(now))
            val prices = approved + approved.first().copy(currency = "USD")
            assertEquals(listOf(4300L, 4000L), fx.withCachedEstimates(prices, now).map { it.estimate?.minor })
            assertEquals(prices, fx.withCachedEstimates(prices, now.plusSeconds(43200)))
            val countries = io.tripventory.countryprofile.CountryProfileCatalogue()
            for (partner in Partner.entries) {
                val name = partner.name.lowercase()
                val code = if (partner == Partner.AIRALO) "BQ" else "NL"
                val area = if (partner == Partner.AIRALO) "SABA" else "NLD"
                val scope = "$partner.PL.WEB"
                val prefix = "tripventory.mobile.$name"
                config.setProperty("$prefix.hints", "TEST=$code")
                config.setProperty("$prefix.staged", "true")
                config.setProperty("$prefix.authorized", "true")
                config.setProperty("$prefix.free", "3")
                val target = "https://$name.example/TEST?sig=AB%2FC"
                val digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(target.toByteArray()))
                val expiry = "2099-01-01T00:00:00Z"
                val row = "$partner,TEST,PL,WEB,$area,TEST/$area/EXAMPLE,$target,3,7,true,1200,PLN,$expiry,$expiry,$expiry,$expiry"
                val file = dir.resolve("$name.csv").toString()
                val catalogue = MobileCatalogue(countries, file, "$scope=$name.example", "$scope=sig",
                    "$scope/TEST=$digest", "$scope/TEST", true, "", ApprovedOffers.rowPin(row.split(',')), sync = gate)
                val publication = MobilePublication(catalogue, file, true)
                val csv = ApprovedOffers.header + "\n" + row
                assertEquals("LOADED", publication.update("publish", csv))
                val controller = MobileOffersController(catalogue, fx)
                val visible = requireNotNull(controller.list("WEB", true).body)
                assertEquals(target, visible.single().url)
                val choice = io.tripventory.shared.connect.compareMobilePlans(
                    listOf(io.tripventory.shared.connect.DataRequest(area, 3, 1)), visible, now.epochSecond, false, false)
                assertEquals(listOf("$partner/TEST"), choice.assignments)
                // A verified stop is a valid rollback point even when the mounted SKU is later vetoed.
                assertEquals("STOPPED", publication.update("stop"))
                assertEquals("LOADED", publication.update("publish", csv))
                config.setProperty("$prefix.hints", "TEST=XX")
                assertTrue(controller.list("WEB", true).body!!.isEmpty())
                assertThrows(IllegalArgumentException::class.java) { publication.update("publish", csv) }
                assertEquals("STOPPED", publication.update("stop"))
                assertEquals("STOPPED", publication.update("rollback"))
                assertTrue(controller.list("WEB", true).body!!.isEmpty())
            }
            jdbc.update("update mobile_catalogue_sync set next_run = now()")
            Partner.entries.forEach { p ->
                run(p)
                val reservations = List(4) { CompletableFuture.supplyAsync { replica().reserve(p, 3) } }
                assertEquals(1, reservations.count { it.join() })
            }
            assertEquals(4, count.get())
            assertEquals(2, jdbc.queryForList("select * from mobile_catalogue_stage").size)
            assertEquals(2, jdbc.queryForList("select * from mobile_catalogue_sync where state='FAILED' and next_run > now() + interval '1 day'").size)
        } finally {
            server.stop(0)
        }
    }
}

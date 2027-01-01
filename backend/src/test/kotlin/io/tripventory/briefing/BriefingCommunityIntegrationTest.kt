package io.tripventory.briefing

import com.sun.net.httpserver.HttpServer
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.BriefingModerationActionDto
import io.tripventory.shared.api.FlightTerminalAlertPrefDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.UserLoungeVisitDto
import io.tripventory.shared.api.WifiSpeedReportRequestDto
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.InetSocketAddress
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@Transactional
class BriefingCommunityIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var catalogue: AirportBriefingCatalogueSource
    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_briefing_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    @Test
    fun `speedtest adapter makes 0 calls when disabled and parses redirect plus og image on local synthetic server`() {
        val hitCount = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val resultId = "12345678901234567890"
        server.createContext("/my-result/a/$resultId") { ex ->
            hitCount.incrementAndGet()
            ex.responseHeaders.add("Location", "http://127.0.0.1:$port/result/a/$resultId")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/result/a/$resultId") { ex ->
            hitCount.incrementAndGet()
            val html = """<html><head><meta property="og:image" content="http://127.0.0.1:$port/result/a/$resultId.png"/></head></html>""".toByteArray()
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        server.start()
        try {
            val adapter = SpeedtestImportAdapter(BriefingFeatureFlags(speedtestExternalImport = false))
            // Disabled by default: 0 network requests!
            val disabled = adapter.inspectSharedText("Check http://127.0.0.1:$port/my-result/a/$resultId", allowedHosts = setOf("127.0.0.1"), allowLoopbackForTest = true)
            assertEquals("DISABLED_BY_POLICY", disabled.status)
            assertEquals(0, disabled.requestsMade)
            assertEquals(0, hitCount.get())

            // Enabled against local synthetic server: follows redirect & extracts og:image matching String ID.
            val ok = adapter.inspectSharedText(
                sharedText = "My result http://127.0.0.1:$port/my-result/a/$resultId done",
                allowExternalOverride = true,
                allowedHosts = setOf("127.0.0.1"),
                allowLoopbackForTest = true,
            )
            assertEquals("FETCHED_CARD", ok.status)
            assertEquals(resultId, ok.resultId)
            assertEquals("http://127.0.0.1:$port/result/a/$resultId.png", ok.ogImageUrl)
            assertEquals(2, ok.requestsMade)

            // Disallowed host rejected with 0 requests.
            val blocked = adapter.inspectSharedText(
                sharedText = "http://evil.example/my-result/a/$resultId",
                allowExternalOverride = true,
                allowedHosts = setOf("127.0.0.1"),
                allowLoopbackForTest = true,
            )
            assertEquals("INVALID_URL", blocked.status)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `omitted Speedtest platform and explicit default share one atomic result identity`() {
        val user = UUID.randomUUID()
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), Clock.systemUTC(), catalogue)
        val req = WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", externalProvider = "Speedtest",
            externalResultId = "98765432109876543210")
        svc.submitWifiReport(user, req)
        assertThrows(ConflictException::class.java) { svc.submitWifiReport(user, req) }
        assertThrows(ConflictException::class.java) {
            svc.submitWifiReport(UUID.randomUUID(), req.copy(externalProvider = "speedtest", externalPlatform = "a"))
        }
        val suppressed = svc.getWifiAggregates("ALC").single()
        assertFalse(suppressed.publishable)
        assertNull(suppressed.reportCount)
        assertNull(suppressed.uniquePersons)
        assertNull(suppressed.updatedAt)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM wifi_speed_reports WHERE external_result_id = ?", Int::class.java, req.externalResultId))
    }

    @Test
    fun `community feedback ignores non-flown baggage and reduces wifi repeated submissions to one per person`() {
        val clock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC)
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), clock, catalogue)
        val repeater = UUID.randomUUID()
        assertThrows(IllegalArgumentException::class.java) {
            svc.submitWifiReport(repeater, WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", packetLossPct = 101.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            svc.submitWifiReport(repeater, WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", downloadMbps = -1.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            svc.submitWifiReport(repeater, WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", measuredAt = "2028-01-01T10:00:00Z"))
        }
        repeat(10) {
            svc.submitWifiReport(repeater, WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", downloadMbps = 1000.0, latencyDownMs = 123.0))
        }
        repeat(4) {
            svc.submitWifiReport(UUID.randomUUID(), WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", downloadMbps = 10.0))
        }
        val wifi = svc.getWifiAggregates("ALC").single()
        assertTrue(wifi.publishable)
        assertEquals(14, wifi.reportCount)
        assertEquals(5, wifi.uniquePersons)
        assertEquals(10.0, wifi.medianDownloadMbps)
        assertEquals(208.0, wifi.meanDownloadMbps)
        assertNull(wifi.medianLatencyDownMs) // Only one distinct traveller measured it.

        repeat(4) {
            svc.upsertBaggageReport(UUID.randomUUID(), BaggageCheckReportRequestDto("RZE", "FR", "2027-01-01", "FR${100 + it}", dimensionChecked = "YES"))
        }
        svc.upsertBaggageReport(UUID.randomUUID(), BaggageCheckReportRequestDto("RZE", "FR", "2027-01-01", "FR200", bagType = "NO_HAND_LUGGAGE", dimensionChecked = "YES"))
        svc.upsertBaggageReport(UUID.randomUUID(), BaggageCheckReportRequestDto("RZE", "FR", "2027-01-01", "FR201", bagType = "DID_NOT_FLY", dimensionChecked = "YES"))
        assertFalse(svc.getBaggageAggregates("RZE").single().publishable)
    }

    @Test
    fun `wifi identifiers are scoped to the evidence backed airport catalogue and legacy private keys never leak`() {
        val clock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC)
        val owner = UUID.randomUUID()
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(ownerUserIdsRaw = owner.toString()), clock, catalogue)
        val privateId = "unknown-private-network-person-example"
        assertThrows(IllegalArgumentException::class.java) {
            svc.submitWifiReport(owner, WifiSpeedReportRequestDto("ALC", privateId, downloadMbps = 1.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            svc.submitWifiReport(owner, WifiSpeedReportRequestDto("ALC", "mxp-public-free", downloadMbps = 1.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            svc.submitWifiReport(owner, WifiSpeedReportRequestDto("KRK", "alc-aena-free-wifi", downloadMbps = 1.0))
        }
        // Simulate existing rows from before the guard, including a pinned owner and >=5 reporters.
        repeat(5) { i ->
            jdbc.update("""
                INSERT INTO wifi_speed_reports(id, user_id, airport_iata, network_id, download_mbps,
                    is_owner_verified, measured_at) VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(), UUID.randomUUID(), if (i == 0) owner else UUID.randomUUID(), "ALC", privateId,
                2.0, i == 0, java.sql.Timestamp.from(clock.instant()))
        }
        svc.submitWifiReport(owner, WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", downloadMbps = 10.0))
        assertEquals(listOf("alc-aena-free-wifi"), svc.getWifiAggregates("ALC").map { it.networkId })
        assertNull(svc.getWifiAggregates("ALC").single().reportCount)
        assertEquals(10.0, svc.getWifiAggregates("ALC").single().ownerPinnedReport?.downloadMbps)
    }

    @Test
    fun `concurrent undo removes only one visit and cannot decrement another visit`() {
        val user = UUID.randomUUID()
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), Clock.systemUTC(), catalogue)
        val transactions = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
        lateinit var accessId: UUID
        lateinit var visitId: UUID
        transactions.executeWithoutResult {
            val access = svc.upsertLoungeAccess(user, UserLoungeAccessDto(program = "PRIORITY_PASS", alias = "Synthetic"))
            accessId = UUID.fromString(access.id!!)
            val visit = UserLoungeVisitDto(accessId = access.id!!, airportIata = "KRK", branchId = "one", visitedAt = "2027-01-01T10:00:00Z")
            visitId = UUID.fromString(svc.recordLoungeVisit(user, visit).id!!)
            svc.recordLoungeVisit(user, visit.copy(branchId = "two"))
        }
        val executor = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val contenderPid = AtomicInteger()
        try {
            lateinit var contender: Future<Boolean>
            transactions.executeWithoutResult {
                // Both requests target the same row. The second must wait on
                // the row lock before deleting; the first owns it throughout.
                jdbc.queryForObject("SELECT id FROM user_lounge_visits WHERE id = ? FOR UPDATE", UUID::class.java, visitId)
                contender = executor.submit<Boolean> {
                    try {
                        transactions.executeWithoutResult {
                            contenderPid.set(checkNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.javaObjectType)))
                            started.countDown()
                            svc.undoLoungeVisit(user, visitId)
                        }
                        false
                    } catch (_: io.tripventory.common.NotFoundException) {
                        true
                    }
                }
                assertTrue(started.await(10, TimeUnit.SECONDS), "Second transaction did not start")
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var blocked = false
                while (System.nanoTime() < deadline) {
                    if (jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean::class.javaObjectType, contenderPid.get()) == true) {
                        blocked = true
                        break
                    }
                    Thread.sleep(25)
                }
                assertTrue(blocked, "Second transaction did not reach the contested row")
                svc.undoLoungeVisit(user, visitId)
            }
            assertTrue(contender.get(10, TimeUnit.SECONDS), "The second undo must reject a deleted row")
            assertEquals(1, transactions.execute { svc.listLoungeAccess(user).single().visitsUsed })
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
            transactions.executeWithoutResult { svc.deleteLoungeAccess(user, accessId) }
        }
    }

    @Test
    fun `end-to-end lounge CRUD, baggage upsert and privacy gate, wifi owner pin, and moderation optimistic locking`() {
        val ownerId = UUID.randomUUID()
        val normalUser = UUID.randomUUID()
        val clock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC)
        val flags = BriefingFeatureFlags(ownerUserIdsRaw = ownerId.toString())
        val svc = BriefingCommunityService(jdbc, flags, clock, catalogue)

        // 1. Lounge Access CRUD & visit confirm/undo
        val created = svc.upsertLoungeAccess(normalUser, UserLoungeAccessDto(program = "PRIORITY_PASS", alias = "My PP", visitsLimit = 5))
        assertEquals(1, svc.listLoungeAccess(normalUser).size)
        val visit = svc.recordLoungeVisit(normalUser, UserLoungeVisitDto(accessId = created.id!!, airportIata = "KRK", branchId = "krk-t1-business-lounge", visitedAt = "2027-01-01T10:00:00Z"))
        assertEquals(1, svc.listLoungeAccess(normalUser).single().visitsUsed)
        svc.undoLoungeVisit(normalUser, UUID.fromString(visit.id!!))
        assertEquals(0, svc.listLoungeAccess(normalUser).single().visitsUsed)
        svc.deleteLoungeAccess(normalUser, UUID.fromString(created.id!!))
        assertTrue(svc.listLoungeAccess(normalUser).isEmpty())

        // 2. Alert prefs
        val savedPrefs = svc.saveAlertPrefs(normalUser, FlightTerminalAlertPrefDto(enabled = true, leadMinutesBeforeDeparture = 180, gateReminderBufferMinutes = 15))
        assertEquals(180, savedPrefs.leadMinutesBeforeDeparture)
        assertEquals(15, svc.getAlertPrefs(normalUser).gateReminderBufferMinutes)

        // 3. Baggage report upsert idempotency & <5 privacy gate vs 5+ publishable
        val u1 = UUID.randomUUID()
        val reportId = svc.upsertBaggageReport(u1, BaggageCheckReportRequestDto("KRK", "FR", "2027-01-01", "FR1234", dimensionChecked = "YES", weightChecked = "NO"))
        val sameId = svc.upsertBaggageReport(u1, BaggageCheckReportRequestDto("KRK", "FR", "2027-01-01", "FR1234", dimensionChecked = "NO", weightChecked = "NO"))
        assertEquals(reportId, sameId)
        val under5 = svc.getBaggageAggregates("KRK").single()
        assertFalse(under5.publishable)
        assertNull(under5.uniquePersons)
        assertNull(under5.uniqueDepartures)
        assertNull(under5.uniqueDays)
        assertNull(under5.dimensionYes)

        repeat(4) { i ->
            svc.upsertBaggageReport(UUID.randomUUID(), BaggageCheckReportRequestDto("KRK", "FR", "2027-01-01", "FR123$i", dimensionChecked = "YES", weightChecked = "NO"))
        }
        val over5 = svc.getBaggageAggregates("KRK").single()
        assertTrue(over5.publishable)
        assertEquals(4, over5.dimensionYes)
        assertEquals(1, over5.dimensionNo)

        // 4. Wi-Fi report with exact 64-bit Speedtest String ID dedup + Owner pinning
        svc.submitWifiReport(
            ownerId,
            WifiSpeedReportRequestDto(
                airportIata = "MXP",
                networkId = "mxp-public-free",
                downloadMbps = 16.5,
                uploadMbps = 17.3,
                pingIdleMs = 18.0,
                latencyDownMs = 329.0,
                latencyUpMs = 1002.0,
                jitterMs = 15.0,
                externalProvider = "speedtest",
                externalPlatform = "a",
                externalResultId = "99999999999999999999",
                measuredAt = "2026-12-28T10:00:00Z",
            ),
        )
        assertThrows(ConflictException::class.java) {
            svc.submitWifiReport(
                normalUser,
                WifiSpeedReportRequestDto(
                    airportIata = "MXP",
                    networkId = "mxp-public-free",
                    downloadMbps = 16.5,
                    externalProvider = "speedtest",
                    externalPlatform = "a",
                    externalResultId = "99999999999999999999",
                ),
            )
        }
        val wifiAgg = svc.getWifiAggregates("MXP").single()
        assertNotNull(wifiAgg.ownerPinnedReport)
        assertEquals(16.5, wifiAgg.ownerPinnedReport?.downloadMbps)
        assertNull(wifiAgg.reportCount)
        assertNull(wifiAgg.uniquePersons)
        // An old owner pin does not remain verified after that account is removed from configuration.
        assertNull(BriefingCommunityService(jdbc, BriefingFeatureFlags(), clock, catalogue).getWifiAggregates("MXP").single().ownerPinnedReport)
        assertFalse(wifiAgg.ownerPinnedReport!!.measurementExpired)

        // 5. Moderation: non-owner denied, owner succeeds with optimistic locking
        assertThrows(BriefingForbiddenException::class.java) {
            svc.listModerationQueue(normalUser)
        }
        val queue = svc.listModerationQueue(ownerId, "KRK")
        val target = queue.first { it.id == reportId.toString() }
        assertThrows(ConflictException::class.java) {
            svc.moderateItem(ownerId, "BAGGAGE_REPORT", reportId, BriefingModerationActionDto("RETRACT", expectedVersion = target.version + 99))
        }
        val retracted = svc.moderateItem(ownerId, "BAGGAGE_REPORT", reportId, BriefingModerationActionDto("RETRACT", expectedVersion = target.version, note = "synthetic test"))
        assertEquals("RETRACTED", retracted.status)
    }
}

package io.tripventory.briefing

import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.application.AirportCodeLineage
import org.junit.jupiter.api.BeforeEach
import com.sun.net.httpserver.HttpServer
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.UserTimelineLock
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
import org.junit.jupiter.api.Assertions.assertNotEquals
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
    @Autowired private lateinit var airports: AirportCatalogService
    @Autowired private lateinit var lineage: AirportCodeLineage
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var timelineLock: UserTimelineLock

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_briefing_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }

    @BeforeEach
    fun seedPhysicalAirportsForCommunityReports() {
        for ((iata, zone) in listOf("ALC" to "Europe/Madrid", "MXP" to "Europe/Rome", "RZE" to "Europe/Warsaw")) {
            val id = requireNotNull(catalogue.airportIdFor(iata))
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', ?, 'ACTIVE') ON CONFLICT (id) DO NOTHING", id, "Test airport $iata")
            jdbc.update("INSERT INTO airport_detail(geo_entity_id, current_iata_code, timezone_id) VALUES (?, ?, ?) ON CONFLICT (geo_entity_id) DO NOTHING", id, iata, zone)
            assertEquals(id, airports.requireByIataCode(iata).geoEntityId)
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
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC), catalogue, airports, lineage, timelineLock)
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
    fun `private WiFi receipts deduplicate and retract without moving between airports or accounts`() {
        val user = UUID.randomUUID(); val other = UUID.randomUUID()
        listOf(user,other).forEach { jdbc.update("INSERT INTO app_user(id) VALUES (?)",it) }
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC), catalogue, airports, lineage,timelineLock)
        val airportId = requireNotNull(jdbc.queryForObject("SELECT geo_entity_id FROM airport_detail WHERE current_iata_code='ALC'",UUID::class.java))
        val op = UUID.randomUUID().toString()
        val req = WifiSpeedReportRequestDto("ALC","alc-aena-free-wifi",downloadMbps=10.12, measuredAt="2027-01-02T10:00:00.123456Z",
            clientMutationId=op,expectedAirportId=airportId.toString(),manualOverride=true,loginNotes="private fixture")
        val id = svc.submitWifiReport(user,req)
        assertEquals(id,svc.submitWifiReport(user,req.copy(downloadMbps=10.121, measuredAt="2027-01-02T10:00:00.123456789Z")))
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM wifi_speed_reports WHERE user_id=? AND client_mutation_id=?",Int::class.java,user,op))
        assertThrows(ConflictException::class.java) { svc.submitWifiReport(user,req.copy(downloadMbps=11.0)) }
        assertThrows(ConflictException::class.java) { svc.submitWifiReport(user,req.copy(loginNotes="different private fixture")) }
        assertThrows(IllegalArgumentException::class.java) { svc.submitWifiReport(user,req.copy(clientMutationId=UUID.randomUUID().toString(),expectedAirportId=UUID.randomUUID().toString())) }
        val otherId = svc.submitWifiReport(other,req)
        assertNotEquals(id,otherId)
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.wifiReportReceipt(other,id) }
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.retractWifiReport(other,id) }
        svc.retractWifiReport(user,id); svc.retractWifiReport(user,id)
        assertTrue(svc.wifiReportReceipt(user,id).retracted)
        assertEquals(id,svc.submitWifiReport(user,req))
        assertTrue(svc.wifiReportReceipt(user,id).retracted)
        assertEquals(2,jdbc.queryForObject("SELECT version FROM wifi_speed_reports WHERE id=?",Int::class.java,id))
        assertEquals(listOf(id.toString()),svc.wifiReportReceipts(user,airportId,req.networkId,null).map { it.id })
        assertEquals(listOf(otherId.toString()),svc.wifiReportReceipts(other,airportId,req.networkId,null).map { it.id })
        assertTrue(svc.wifiReportReceipts(user,airportId,req.networkId,id).isEmpty())
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.wifiReportReceipts(other,airportId,req.networkId,id) }
        val olderId = svc.submitWifiReport(user, req.copy(clientMutationId = UUID.randomUUID().toString(), measuredAt = "2027-01-02T09:00:00Z"))
        val tiedId = svc.submitWifiReport(user, req.copy(clientMutationId = UUID.randomUUID().toString()))
        // PostgreSQL UUID ordering is unsigned byte order (canonical UUID string order).
        val tiedNewestFirst = listOf(id.toString(), tiedId.toString()).sortedDescending()
        assertEquals(tiedNewestFirst + olderId.toString(), svc.wifiReportReceipts(user, airportId, req.networkId, null).map { it.id })
        assertEquals(listOf(tiedNewestFirst.last(), olderId.toString()),
            svc.wifiReportReceipts(user, airportId, req.networkId, UUID.fromString(tiedNewestFirst.first())).map { it.id })
        assertEquals(listOf(olderId.toString()),
            svc.wifiReportReceipts(user, airportId, req.networkId, UUID.fromString(tiedNewestFirst.last())).map { it.id })
        assertEquals(listOf(otherId.toString()), svc.wifiReportReceipts(other, airportId, req.networkId, null).map { it.id })
        assertThrows(IllegalArgumentException::class.java) { svc.submitWifiReport(user,req.copy(clientMutationId=UUID.randomUUID().toString(),externalProvider="unverified",externalResultId="123")) }
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.submitWifiReport(UUID.randomUUID(),req) }
    }

    @Test
    fun `community feedback ignores non-flown baggage and reduces wifi repeated submissions to one per person`() {
        val clock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC)
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), clock, catalogue, airports, lineage, timelineLock)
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
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(ownerUserIdsRaw = owner.toString()), clock, catalogue, airports, lineage, timelineLock)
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
                INSERT INTO wifi_speed_reports(id, user_id, airport_iata, airport_id, network_id, download_mbps,
                    is_owner_verified, measured_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(), UUID.randomUUID(), if (i == 0) owner else UUID.randomUUID(), "ALC", airports.requireByIataCode("ALC").geoEntityId, privateId,
                2.0, i == 0, java.sql.Timestamp.from(clock.instant()))
        }
        val reportId = svc.submitWifiReport(owner, WifiSpeedReportRequestDto("ALC", "alc-aena-free-wifi", downloadMbps = 10.0,
            adsType = "FIXTURE-PRIVATE-AD", loginNotes = "FIXTURE-PRIVATE-LOGIN"))
        val public = svc.getWifiAggregates("ALC").single()
        assertEquals("alc-aena-free-wifi", public.networkId)
        assertNull(public.reportCount)
        assertEquals(10.0, public.ownerPinnedReport?.downloadMbps)
        assertNull(public.ownerPinnedReport?.adsType)
        val serialized = kotlinx.serialization.json.Json.encodeToString(io.tripventory.shared.api.WifiQualityAggregateDto.serializer(), public)
        assertFalse(serialized.contains("FIXTURE-PRIVATE"))
        assertFalse(serialized.contains(reportId.toString()))
        assertFalse(serialized.contains("loginNotes"))
        assertFalse(serialized.contains("reportId"))
    }

    @Test
    fun `concurrent undo removes only one visit and cannot decrement another visit`() {
        val user = UUID.randomUUID()
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC), catalogue, airports, lineage, timelineLock)
        val transactions = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
        lateinit var accessId: UUID
        lateinit var visitId: UUID
        transactions.executeWithoutResult {
            jdbc.update("INSERT INTO app_user(id) VALUES (?)", user)
            val access = svc.upsertLoungeAccess(user, UserLoungeAccessDto(program = "PRIORITY_PASS", alias = "Synthetic"))
            accessId = UUID.fromString(access.id!!)
            val visit = UserLoungeVisitDto(id = UUID.randomUUID().toString(), accessId = access.id!!, airportIata = "KRK", branchId = "one", visitedAt = "2027-01-01T10:00:00Z")
            visitId = UUID.fromString(svc.recordLoungeVisit(user, visit).id!!)
            svc.recordLoungeVisit(user, visit.copy(id = UUID.randomUUID().toString(), branchId = "two"))
        }
        val executor = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val contenderPid = AtomicInteger()
        try {
            lateinit var contender: Future<Boolean>
            transactions.executeWithoutResult {
                // Both requests must lock the same owner access before
                // transitioning the visit tombstone. The first owns it throughout.
                timelineLock.lock(user)
                jdbc.queryForObject("SELECT id FROM user_lounge_access WHERE id = ? FOR UPDATE", UUID::class.java, accessId)
                contender = executor.submit<Boolean> {
                    try {
                        transactions.executeWithoutResult {
                            contenderPid.set(checkNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.javaObjectType)))
                            started.countDown()
                            svc.undoLoungeVisit(user, visitId)
                        }
                        true
                    } catch (_: io.tripventory.common.NotFoundException) {
                        false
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
            assertTrue(contender.get(10, TimeUnit.SECONDS), "Repeated undo must return the same successful outcome")
            assertEquals(1, transactions.execute { svc.listLoungeAccess(user).single().visitsUsed })
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
            transactions.executeWithoutResult {
                jdbc.update("DELETE FROM user_lounge_visits WHERE user_id = ?", user)
                jdbc.update("DELETE FROM user_lounge_access WHERE user_id = ?", user)
                jdbc.update("DELETE FROM app_user WHERE id = ?", user)
            }
        }
    }

    @Test
    fun `reassigned IATA never transfers old baggage statistics or owner wifi pins to the new physical airport`() {
        val old = UUID.randomUUID()
        val replacement = UUID.randomUUID()
        val owner = UUID.randomUUID()
        val code = "QZZ"
        for ((id, iata) in listOf(old to code, replacement to null)) {
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Fixture airport', 'ACTIVE')", id)
            jdbc.update("INSERT INTO airport_detail(geo_entity_id, current_iata_code, timezone_id) VALUES (?, ?, 'UTC')", id, iata)
        }
        fun holding(id: UUID, from: String, to: String?) {
            jdbc.update("INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, valid_from, valid_to, source_code) VALUES (?, ?, 'IATA_LINEAGE', ?, ?, ?, 'fixture')",
                UUID.randomUUID(), id, code, java.sql.Date.valueOf(from), to?.let(java.sql.Date::valueOf))
        }
        holding(old, "2026-12-30", "2027-01-01")
        holding(replacement, "2027-01-02", null)
        fun source(id: UUID) = AirportBriefingCatalogueSource { path ->
            when {
                path.endsWith("manifest.json") -> """{"catalogueVersion":"fixture","airports":{"QZZ":{"airportId":"$id","shard":"fixture.json"}}}"""
                path.endsWith("fixture.json") -> """{"airports":{"QZZ":{"airportId":"$id","iata":"QZZ","wifiNetworks":[{"networkId":"fixture-public","evidenceIds":["source"]}],"evidence":[{"id":"source","url":"https://example.test/airport","publisher":"Fixture","locator":"fixture","verifiedOn":"2026-12-30","reviewDue":"2027-03-01"}]}}}"""
                else -> null
            }
        }
        val flags = BriefingFeatureFlags(ownerUserIdsRaw = owner.toString())
        val oldClock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC)
        val oldService = BriefingCommunityService(jdbc, flags, oldClock, source(old), airports, lineage, timelineLock)
        assertThrows(IllegalArgumentException::class.java) {
            oldService.upsertBaggageReport(owner, BaggageCheckReportRequestDto(code, "FR", "2026-12-29", "UNKNOWN"))
        }
        for (i in 0..4) {
            val user = if (i == 0) owner else UUID.randomUUID()
            oldService.upsertBaggageReport(user, BaggageCheckReportRequestDto(code, "FR", "2027-01-01", "TEST$i", dimensionChecked = "YES"))
            oldService.submitWifiReport(user, WifiSpeedReportRequestDto(code, "fixture-public", downloadMbps = 10.0))
        }
        assertTrue(oldService.getBaggageAggregates(code).single().publishable)
        assertTrue(oldService.getWifiAggregates(code).single().publishable)
        assertNotNull(oldService.getWifiAggregates(code).single().ownerPinnedReport)
        jdbc.update("UPDATE airport_detail SET current_iata_code = NULL WHERE geo_entity_id = ?", old)
        jdbc.update("UPDATE airport_detail SET current_iata_code = ? WHERE geo_entity_id = ?", code, replacement)
        val newClock = Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC)
        val staleManifest = BriefingCommunityService(jdbc, flags, newClock, source(old), airports, lineage, timelineLock)
        assertTrue(staleManifest.getWifiAggregates(code).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            staleManifest.submitWifiReport(owner, WifiSpeedReportRequestDto(code, "fixture-public", downloadMbps = 20.0))
        }
        val newService = BriefingCommunityService(jdbc, flags, newClock, source(replacement), airports, lineage, timelineLock)
        assertTrue(newService.getBaggageAggregates(code).isEmpty())
        assertTrue(newService.getWifiAggregates(code).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            newService.upsertBaggageReport(owner, BaggageCheckReportRequestDto(code, "FR", "2027-01-01", "OLD"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            newService.submitWifiReport(owner, WifiSpeedReportRequestDto(code, "fixture-public", measuredAt = "2027-01-01T12:00:00Z", downloadMbps = 20.0))
        }
        val newUser = UUID.randomUUID()
        newService.upsertBaggageReport(newUser, BaggageCheckReportRequestDto(code, "FR", "2027-01-02", "NEW", dimensionChecked = "NO"))
        newService.submitWifiReport(newUser, WifiSpeedReportRequestDto(code, "fixture-public", downloadMbps = 20.0))
        assertFalse(newService.getBaggageAggregates(code).single().publishable)
        val isolatedWifi = newService.getWifiAggregates(code).single()
        assertFalse(isolatedWifi.publishable)
        assertNull(isolatedWifi.ownerPinnedReport)
        assertTrue(newService.getBaggageAggregates(code, expectedAirportId = old).isEmpty())
        assertTrue(newService.getWifiAggregates(code, expectedAirportId = old).isEmpty())
        holding(old, "2027-01-02", "2027-01-03")
        assertTrue(newService.getBaggageAggregates(code).isEmpty())
        assertTrue(newService.getWifiAggregates(code).isEmpty())
    }

    @Test
    fun `lounge operations retain private history and stale edits cannot erase confirmed counts`() {
        val user = UUID.randomUUID()
        val outsider = UUID.randomUUID()
        listOf(user, outsider).forEach { jdbc.update("INSERT INTO app_user(id) VALUES (?)", it) }
        val clock = Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC)
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(), clock, catalogue, airports, lineage, timelineLock)
        val draft = UserLoungeAccessDto(id = UUID.randomUUID().toString(), program = "PRIORITY_PASS", alias = "Fixture", visitsLimit = 5)
        val created = svc.createLoungeAccess(user, draft)
        assertEquals(created, svc.createLoungeAccess(user, draft))
        assertThrows(ConflictException::class.java) { svc.createLoungeAccess(user, draft.copy(alias = "Different intent")) }
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.createLoungeAccess(outsider, draft) }
        val visit = UserLoungeVisitDto(id = UUID.randomUUID().toString(), accessId = created.id!!, airportIata = "KRK",
            branchId = "fixture-lounge", visitedAt = "2027-01-02T10:00:00.123456789Z")
        val receipt = svc.recordLoungeVisit(user, visit)
        assertEquals(receipt, svc.recordLoungeVisit(user, visit))
        assertNotNull(receipt.airportId)
        assertEquals(receipt, svc.recordLoungeVisit(user, visit.copy(airportId = UUID.randomUUID().toString())))
        assertEquals(1, svc.listLoungeAccess(user).single().visitsUsed)
        assertThrows(ConflictException::class.java) { svc.recordLoungeVisit(user, visit.copy(guestsCount = 1)) }
        assertThrows(ConflictException::class.java) { svc.updateLoungeAccess(user, created.copy(alias = "Stale edit", visitsUsed = 0)) }
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.recordLoungeVisit(outsider, visit) }
        val access = svc.listLoungeAccess(user).single()
        assertThrows(ConflictException::class.java) { svc.updateLoungeAccess(user, access.copy(visitsUsed = 0)) }
        val edited = svc.updateLoungeAccess(user, access.copy(alias = "Updated"))
        assertEquals(edited, svc.createLoungeAccess(user, draft))
        assertEquals(1, edited.visitsUsed)
        svc.deleteLoungeAccess(user, UUID.fromString(requireNotNull(created.id)))
        svc.deleteLoungeAccess(user, UUID.fromString(requireNotNull(created.id)))
        assertTrue(svc.listLoungeAccess(user).isEmpty())
        assertTrue(svc.listLoungeAccess(user, includeArchived = true).single().archived)
        assertTrue(svc.createLoungeAccess(user, draft).archived)
        assertThrows(ConflictException::class.java) { svc.createLoungeAccess(user, draft.copy(visitsLimit = 8)) }
        assertEquals(receipt, svc.recordLoungeVisit(user, visit))
        assertThrows(ConflictException::class.java) { svc.recordLoungeVisit(user, visit.copy(id = UUID.randomUUID().toString())) }
        assertEquals(1, svc.listLoungeVisits(user).size)
        assertTrue(svc.listLoungeVisits(outsider, includeUndone = true).isEmpty())
        svc.undoLoungeVisit(user, UUID.fromString(receipt.id!!))
        svc.undoLoungeVisit(user, UUID.fromString(requireNotNull(receipt.id)))
        assertTrue(svc.listLoungeVisits(user).isEmpty())
        assertTrue(svc.listLoungeVisits(user, includeUndone = true).single().undone)
        assertEquals(0, svc.listLoungeAccess(user, includeArchived = true).single().visitsUsed)
        assertTrue(svc.recordLoungeVisit(user, visit).undone)
        // The account row is the first writer lock; after hard erasure a stale
        // authenticated request cannot recreate private lounge records.
        jdbc.update("DELETE FROM user_lounge_visits WHERE user_id=?", user)
        jdbc.update("DELETE FROM user_lounge_access WHERE user_id=?", user)
        jdbc.update("DELETE FROM app_user WHERE id=?", user)
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.createLoungeAccess(user, draft) }
        assertTrue(svc.listLoungeAccess(user, includeArchived = true).isEmpty())
    }

    @Test
    fun `linked lounge visit verifies flight owner and physical branch and replays one receipt`() {
        val user = UUID.randomUUID()
        val other = UUID.randomUUID()
        listOf(user,other).forEach { jdbc.update("INSERT INTO app_user(id) VALUES (?)",it) }
        // The local reference seeder deliberately assigns KRK a synthetic UUID.
        // Use the physical MXP airport seeded from the briefing manifest for the
        // successful case, and keep KRK as an explicit mismatch rejection.
        val origin = airports.requireByIataCode("MXP").geoEntityId
        val destination = airports.requireByIataCode("KRK").geoEntityId
        assertEquals(catalogue.airportIdFor("MXP"), origin)
        assertNotEquals(catalogue.airportIdFor("KRK"), destination)
        assertNull(catalogue.briefingFor("KRK", destination))
        val flight = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id,user_id,activity_type,status) VALUES (?,?,'FLIGHT','PLANNED')",flight,user)
        jdbc.update("""
            INSERT INTO flight_activity(activity_id,user_id,activity_type,provider_code,provider_candidate_id,flight_number,
                origin_airport_id,destination_airport_id,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_departure_at,
                scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset,scheduled_arrival_at,flight_status,time_precision)
            VALUES (?,?,'FLIGHT','MANUAL',?,'FR100',?,?, '2027-01-02 12:00:00','Europe/Warsaw','+01:00','2027-01-02T11:00:00Z',
                '2027-01-02 14:00:00','Europe/Rome','+01:00','2027-01-02T13:00:00Z','PLANNED','EXACT_INSTANT')
            """.trimIndent(),flight,user,"fixture-$flight",destination,origin)
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(),
            Clock.fixed(Instant.parse("2027-01-02T10:00:00Z"), ZoneOffset.UTC), catalogue, airports, lineage, timelineLock)
        val card = svc.createLoungeAccess(user,UserLoungeAccessDto(program="PRIORITY_PASS",alias="Owned fixture"))
        val otherCard = svc.createLoungeAccess(other,UserLoungeAccessDto(program="PRIORITY_PASS",alias="Other fixture"))
        val krkBranch = "krk-t1-business-lounge"
        val krkAccess = requireNotNull(card.id)
        val mismatchedVisit = UserLoungeVisitDto(
            id=io.tripventory.shared.domain.briefing.linkedLoungeVisitId(krkAccess,flight.toString(),krkBranch),
            accessId=krkAccess,airportIata="KRK",branchId=krkBranch,flightSegmentKey=flight.toString(),
            visitedAt="2027-01-02T09:00:00Z")
        val mismatch = assertThrows(IllegalArgumentException::class.java) { svc.recordLoungeVisit(user,mismatchedVisit) }
        assertEquals("No currently verified matching lounge branch", mismatch.message)
        assertEquals(0,svc.listLoungeAccess(user).single().visitsUsed)
        // Now exercise the same real validation path on a canonical physical origin.
        jdbc.update("""UPDATE flight_activity SET origin_airport_id=?,destination_airport_id=?,
            scheduled_departure_zone='Europe/Rome',scheduled_arrival_zone='Europe/Warsaw'
            WHERE activity_id=?""".trimIndent(), origin,destination,flight)
        fun request(accessId:String,branch:String) = UserLoungeVisitDto(
            id=io.tripventory.shared.domain.briefing.linkedLoungeVisitId(accessId,flight.toString(),branch),
            accessId=accessId,airportIata="MXP",branchId=branch,flightSegmentKey=flight.toString(),visitedAt="2027-01-02T09:00:00Z")
        val branch = "mxp-t1-pergolesi-classic"
        val verified = requireNotNull(catalogue.briefingFor("MXP", origin))
            .currentVerifiedDetails(java.time.LocalDate.of(2027, 1, 2))
        assertTrue(verified.loungeProfiles.any { it.branchId == branch && it.airportId == origin.toString() })
        val visit = request(requireNotNull(card.id),branch)
        assertThrows(IllegalArgumentException::class.java) { svc.recordLoungeVisit(user,visit.copy(id=UUID.randomUUID().toString())) }
        assertThrows(IllegalArgumentException::class.java) { svc.recordLoungeVisit(user,request(requireNotNull(card.id),"wrong-branch")) }
        // A real verified branch at another physical airport must also fail.
        val rze = requireNotNull(catalogue.airportIdFor("RZE"))
        assertTrue(requireNotNull(catalogue.briefingFor("RZE", rze))
            .currentVerifiedDetails(java.time.LocalDate.of(2027, 1, 2)).loungeProfiles.any { it.branchId == "rze-business-lounge" })
        assertThrows(IllegalArgumentException::class.java) {
            svc.recordLoungeVisit(user,request(requireNotNull(card.id),"rze-business-lounge"))
        }
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.recordLoungeVisit(other,request(requireNotNull(otherCard.id),branch)) }
        val receipt = svc.recordLoungeVisit(user,visit)
        assertEquals(origin.toString(),receipt.airportId)
        assertEquals(receipt,svc.recordLoungeVisit(user,visit))
        assertEquals(1,svc.listLoungeAccess(user).single().visitsUsed)
        assertThrows(ConflictException::class.java) { svc.recordLoungeVisit(user,visit.copy(visitedAt="2027-01-02T09:01:00Z")) }
        svc.undoLoungeVisit(user,UUID.fromString(requireNotNull(receipt.id)))
        assertTrue(svc.recordLoungeVisit(user,visit).undone)
        assertEquals(0,svc.listLoungeAccess(user).single().visitsUsed)
        val secondCard = svc.createLoungeAccess(user,UserLoungeAccessDto(program="PRIORITY_PASS",alias="Another fixture"))
        jdbc.update("UPDATE flight_activity SET flight_status='CANCELLED' WHERE activity_id=?",flight)
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.recordLoungeVisit(user,request(requireNotNull(secondCard.id),branch)) }
        jdbc.update("UPDATE flight_activity SET flight_status='COMPLETED', actual_departure_local='2027-01-02 12:00:00', actual_departure_zone='Europe/Rome', actual_departure_offset='+01:00', actual_departure_at='2027-01-02T11:00:00Z', actual_arrival_local='2027-01-02 14:00:00', actual_arrival_zone='Europe/Warsaw', actual_arrival_offset='+01:00', actual_arrival_at='2027-01-02T13:00:00Z' WHERE activity_id=?",flight)
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.recordLoungeVisit(user,request(requireNotNull(secondCard.id),branch)) }
        val dateOnly = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id,user_id,activity_type,status) VALUES (?,?,'FLIGHT','COMPLETED')",dateOnly,user)
        jdbc.update("""
            INSERT INTO flight_activity(activity_id,user_id,activity_type,provider_code,provider_candidate_id,flight_number,
                origin_airport_id,destination_airport_id,time_precision,scheduled_departure_date,scheduled_arrival_date,flight_status)
            VALUES (?,?,'FLIGHT','MANUAL',?,'FR101',?,?,'DATE_ONLY','2027-01-01','2027-01-01','COMPLETED')
            """.trimIndent(),dateOnly,user,"fixture-$dateOnly",origin,destination)
        val dateReceipt = UserLoungeVisitDto(id=io.tripventory.shared.domain.briefing.linkedLoungeVisitId(
            requireNotNull(secondCard.id),dateOnly.toString(),branch), accessId=requireNotNull(secondCard.id),airportIata="MXP",
            branchId=branch,flightSegmentKey=dateOnly.toString(),visitedAt="2027-01-02T09:00:00Z")
        assertThrows(io.tripventory.common.NotFoundException::class.java) { svc.recordLoungeVisit(user,dateReceipt) }
    }

    @Test
    fun `two concurrent lounge creates with different operation IDs cannot duplicate the same card`() {
        val user = UUID.randomUUID()
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(),
            Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC), catalogue, airports, lineage, timelineLock)
        val tx = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
        tx.executeWithoutResult { jdbc.update("INSERT INTO app_user(id) VALUES (?)", user) }
        val executor = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val contenderPid = AtomicInteger()
        val draft = UserLoungeAccessDto(id = UUID.randomUUID().toString(), program = "PRIORITY_PASS", alias = "Two-tab fixture")
        try {
            lateinit var other: Future<Boolean>
            tx.executeWithoutResult {
                timelineLock.lock(user)
                other = executor.submit<Boolean> {
                    try {
                        tx.executeWithoutResult {
                            contenderPid.set(requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.javaObjectType)))
                            started.countDown()
                            svc.createLoungeAccess(user, draft.copy(id = UUID.randomUUID().toString()))
                        }
                        false
                    } catch (_: ConflictException) { true }
                }
                assertTrue(started.await(10, TimeUnit.SECONDS))
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var blocked = false
                while (System.nanoTime() < deadline) {
                    if (jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?)) > 0",
                            Boolean::class.javaObjectType, contenderPid.get()) == true) {
                        blocked = true
                        break
                    }
                    Thread.sleep(25)
                }
                assertTrue(blocked, "Second transaction must wait for the account admission lock")
                svc.createLoungeAccess(user, draft)
            }
            assertTrue(other.get(10, TimeUnit.SECONDS), "Second operation must be rejected")
            assertEquals(draft.id, tx.execute { svc.listLoungeAccess(user).single().id })
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
            tx.executeWithoutResult {
                jdbc.update("DELETE FROM user_lounge_access WHERE user_id = ?", user)
                jdbc.update("DELETE FROM app_user WHERE id = ?", user)
            }
        }
    }

    @Test
    fun `linked baggage reports use owned completed departures and suppress changed flights`() {
        val flags = BriefingFeatureFlags()
        val clock = Clock.fixed(Instant.parse("2027-01-02T18:00:00Z"),ZoneOffset.UTC)
        val community = BriefingCommunityService(jdbc,flags,clock,catalogue,airports,lineage,timelineLock)
        val service = LinkedBaggageReportService(jdbc,community,flags,timelineLock,clock)
        val origin=airports.requireByIataCode("ALC").geoEntityId
        val destination=airports.requireByIataCode("MXP").geoEntityId
        val users=List(5){UUID.randomUUID()}; val flights=List(5){UUID.randomUUID()}
        users.zip(flights).forEachIndexed{ i,(user,flight)->
            jdbc.update("INSERT INTO app_user(id) VALUES (?)",user)
            jdbc.update("INSERT INTO activity(id,user_id,activity_type,status) VALUES (?,?,'FLIGHT','COMPLETED')",flight,user)
            jdbc.update("""
                INSERT INTO flight_activity(activity_id,user_id,activity_type,provider_code,provider_candidate_id,flight_number,operating_carrier_code,
                    origin_airport_id,destination_airport_id,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_departure_at,
                    scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset,scheduled_arrival_at,flight_status,time_precision)
                VALUES (?,?,'FLIGHT','MANUAL',?,?,'FR',?,?, '2027-01-01 12:00:00','Europe/Madrid','+01:00','2027-01-01T11:00:00Z',
                    '2027-01-01 14:00:00','Europe/Rome','+01:00','2027-01-01T13:00:00Z','COMPLETED','EXACT_INSTANT')
                """.trimIndent(),flight,user,"fixture-$flight","FR${100+i}",origin,destination)
        }
        fun request(i:Int)=BaggageCheckReportRequestDto("ALC","FR","2027-01-01",flights[i].toString(),bagType="CABIN_BAG",stage="GATE",dimensionChecked="YES",weightChecked="NO",
            clientMutationId=UUID.randomUUID().toString(),expectedAirportId=origin.toString(),expectedFlightVersion=0)
        val req=request(0)
        assertThrows(io.tripventory.common.NotFoundException::class.java){service.submit(users[1],req)}
        assertThrows(IllegalArgumentException::class.java){service.submit(users[0],req.copy(operatingAirline="W6"))}
        assertThrows(IllegalArgumentException::class.java){service.submit(users[0],req.copy(localDepartureDate="2027-01-02"))}
        assertThrows(io.tripventory.common.NotFoundException::class.java){service.submit(users[0],req.copy(expectedFlightVersion=1))}
        jdbc.update("UPDATE flight_activity SET flight_status='CANCELLED' WHERE activity_id=?",flights[0])
        assertThrows(io.tripventory.common.NotFoundException::class.java){service.submit(users[0],req)}
        jdbc.update("UPDATE flight_activity SET flight_status='COMPLETED' WHERE activity_id=?",flights[0])
        val report=service.submit(users[0],req)
        assertEquals(report,service.submit(users[0],req))
        assertThrows(ConflictException::class.java){service.submit(users[0],req.copy(weightChecked="YES"))}
        assertThrows(ConflictException::class.java){service.submit(users[0],req.copy(clientMutationId=UUID.randomUUID().toString()))}
        assertTrue(service.own(users[1],flights[0]).isEmpty())
        assertThrows(io.tripventory.common.NotFoundException::class.java){service.retract(users[1],UUID.fromString(report.id))}
        for(i in 1 until 5)service.submit(users[i],request(i))
        val aggregate=community.getBaggageAggregates("ALC").single()
        assertTrue(aggregate.publishable);assertEquals(5,aggregate.uniquePersons);assertEquals(1,aggregate.uniqueDepartures)
        jdbc.update("UPDATE activity SET row_version=row_version+1 WHERE id=?",flights[1])
        assertFalse(community.getBaggageAggregates("ALC").single().publishable)
        service.retract(users[0],UUID.fromString(report.id));service.retract(users[0],UUID.fromString(report.id))
        assertTrue(service.submit(users[0],req).retracted)
        assertEquals(2,jdbc.queryForObject("SELECT version FROM baggage_check_reports WHERE id=?",Int::class.java,UUID.fromString(report.id)))
    }

    @Test
    fun `owner moderation cannot restore a travellers withdrawn contribution`() {
        val user=UUID.randomUUID();val owner=UUID.randomUUID(); val other=UUID.randomUUID()
        listOf(user,other).forEach{jdbc.update("INSERT INTO app_user(id) VALUES (?)",it)}
        val flags=BriefingFeatureFlags(ownerUserIdsRaw=owner.toString())
        val clock=Clock.fixed(Instant.parse("2027-01-02T18:00:00Z"),ZoneOffset.UTC)
        val svc=BriefingCommunityService(jdbc,flags,clock,catalogue,airports,lineage,timelineLock)
        val airport=airports.requireByIataCode("ALC").geoEntityId
        val request=WifiSpeedReportRequestDto("ALC","alc-aena-free-wifi",downloadMbps=10.0,manualOverride=true,
            measuredAt="2027-01-02T10:00:00Z",clientMutationId=UUID.randomUUID().toString(),expectedAirportId=airport.toString(),
            externalProvider="speedtest",externalPlatform="a",externalResultId="98765432123456789")
        val id=svc.submitWifiReport(user,request)
        val target=svc.listModerationQueue(owner).single{it.id==id.toString()}
        val removed=svc.moderateItem(owner,"WIFI_REPORT",id,BriefingModerationActionDto("RETRACT",target.version))
        assertTrue(svc.wifiReportReceipt(user,id).retracted)
        assertFalse(svc.wifiReportReceipt(user,id).withdrawnByUser)
        val duplicate=svc.submitWifiReport(other,request.copy(clientMutationId=UUID.randomUUID().toString()))
        assertNotEquals(id,duplicate)
        assertThrows(ConflictException::class.java){svc.moderateItem(owner,"WIFI_REPORT",id,BriefingModerationActionDto("RESTORE",removed.version))}
        svc.retractWifiReport(user,id);svc.retractWifiReport(user,id)
        val withdrawn=svc.listModerationQueue(owner).single{it.id==id.toString()}
        assertTrue(withdrawn.withdrawnByUser);assertEquals(removed.version+1,withdrawn.version)
        assertThrows(ConflictException::class.java){svc.moderateItem(owner,"WIFI_REPORT",id,BriefingModerationActionDto("RESTORE",withdrawn.version))}
        assertTrue(svc.wifiReportReceipt(user,id).withdrawnByUser)
    }

    @Test
    fun `lounge distinct nicknames survive lost client IDs and archive requires explicit versioned re-add`() {
        val user = UUID.randomUUID()
        val other = UUID.randomUUID()
        listOf(user, other).forEach { jdbc.update("INSERT INTO app_user(id) VALUES (?)", it) }
        val svc = BriefingCommunityService(jdbc, BriefingFeatureFlags(),
            Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC), catalogue, airports, lineage, timelineLock)
        fun newId() = UUID.randomUUID().toString()
        val draft = UserLoungeAccessDto(id = newId(), program = "PRIORITY_PASS", alias = " Fixture ", visitsLimit = 5)
        val card = svc.createLoungeAccess(user, draft)
        assertEquals("Fixture", card.alias)
        assertThrows(ConflictException::class.java) { svc.createLoungeAccess(user, draft.copy(id = newId())) }
        assertThrows(ConflictException::class.java) { svc.createLoungeAccess(user, draft.copy(id = newId(), alias = "fIXture", visitsLimit = 7)) }
        val otherCard = svc.createLoungeAccess(other, draft.copy(id = newId()))
        assertEquals("Fixture", otherCard.alias)
        val separate = svc.createLoungeAccess(user, draft.copy(id = newId(), alias = "Other card"))
        assertThrows(ConflictException::class.java) { svc.updateLoungeAccess(user, separate.copy(alias = "FIXTURE")) }
        val edited = svc.updateLoungeAccess(user, card.copy(alias = "Renamed"))
        // Old original create receipt still prevents a duplicate, even though its current nickname differs.
        assertThrows(ConflictException::class.java) { svc.createLoungeAccess(user, draft.copy(id = newId())) }
        svc.deleteLoungeAccess(user, UUID.fromString(edited.id!!))
        val archived = svc.listLoungeAccess(user, includeArchived = true).single { it.id == edited.id }
        assertTrue(archived.archived)
        assertTrue(svc.createLoungeAccess(user, draft).archived)
        assertThrows(ConflictException::class.java) { svc.createLoungeAccess(user, draft.copy(id = newId())) }
        assertThrows(ConflictException::class.java) {
            svc.createLoungeAccess(user, draft.copy(id = newId(), replacesArchivedId = archived.id,
                replacesArchivedVersion = requireNotNull(archived.version) - 1))
        }
        val explicit = draft.copy(id = newId(), alias = "Renamed", replacesArchivedId = archived.id, replacesArchivedVersion = archived.version)
        val replacement = svc.createLoungeAccess(user, explicit)
        assertEquals(replacement, svc.createLoungeAccess(user, explicit))
        assertTrue(svc.listLoungeAccess(user, includeArchived = true).single { it.id == archived.id }.replaced)
        assertThrows(ConflictException::class.java) { svc.createLoungeAccess(user, explicit.copy(id = newId(), alias = "New name")) }
        assertThrows(ConflictException::class.java) {
            svc.createLoungeAccess(other, explicit.copy(id = newId(), alias = "Different"))
        }
        assertEquals(2, svc.listLoungeAccess(user).size)
    }

    @Test
    fun `end-to-end lounge CRUD, baggage upsert and privacy gate, wifi owner pin, and moderation optimistic locking`() {
        val ownerId = UUID.randomUUID()
        val normalUser = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", normalUser)
        val clock = Clock.fixed(Instant.parse("2027-01-01T12:00:00Z"), ZoneOffset.UTC)
        val flags = BriefingFeatureFlags(ownerUserIdsRaw = ownerId.toString())
        val svc = BriefingCommunityService(jdbc, flags, clock, catalogue, airports, lineage, timelineLock)

        // 1. Lounge Access CRUD & visit confirm/undo
        val created = svc.upsertLoungeAccess(normalUser, UserLoungeAccessDto(program = "PRIORITY_PASS", alias = "My PP", visitsLimit = 5))
        assertEquals(1, svc.listLoungeAccess(normalUser).size)
        val visit = svc.recordLoungeVisit(normalUser, UserLoungeVisitDto(id = UUID.randomUUID().toString(), accessId = created.id!!, airportIata = "KRK", branchId = "krk-t1-business-lounge", visitedAt = "2027-01-01T10:00:00Z"))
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
        assertNull(BriefingCommunityService(jdbc, BriefingFeatureFlags(), clock, catalogue, airports, lineage, timelineLock).getWifiAggregates("MXP").single().ownerPinnedReport)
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

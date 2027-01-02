package io.tripventory.deals

import io.tripventory.deals.infrastructure.*
import io.tripventory.shared.deals.*
import io.tripventory.shared.countryprofile.TravellerSettingsDto
import io.tripventory.testing.SharedPostgisContainer
import kotlinx.serialization.json.*
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import org.springframework.mock.env.MockEnvironment
import org.springframework.transaction.support.TransactionTemplate
import java.time.*
import java.util.UUID
import kotlin.test.*

class BookingWorkerTest {
    private val now = Instant.parse("2026-12-31T12:00:00Z")
    private val clock = Clock.fixed(now,ZoneOffset.UTC)

    private class Inventory(private val now: Instant): InventoryPort {
        override val provider = "Fixture"
        override val testOnly = true
        override fun supports(query: TicketQuery) = true
        val attempts = mutableListOf<Boolean>()
        override fun lookup(query: TicketQuery): CheckedItinerary {
            if (query.carrier=="W6") {
                attempts.add(query.club)
                if (query.club && attempts.count { it }==1) error("Interrupted WDC response")
                val fare = Json.decodeFromString<Deal>("""{
                   "id":"TEST","outbound":[{"from":"KTW","to":"ATH","carrier":"W6",
                   "departure":"2027-08-19T05:00:00Z","arrival":"2027-08-19T08:00:00Z",
                   "fromZone":"Europe/Warsaw","toZone":"Europe/Athens"}],
                   "regular":${if (query.club) "null" else "8900"},"club":${if (query.club) "5500" else "null"},
                   "region":"EUROPE","country":"GR","source":"Fixture","checked":"$now",
                   "expires":"${now.plusSeconds(1800)}","bagKg":7,"selfTransfer":false,
                   "bookingUrl":"https://example.invalid/test"}""")
                return CheckedItinerary(query.lead,fare,1,true,true,true,now.plusSeconds(1200),true,listOf("W610"))
            }
            val flight = Json.decodeFromString<Deal>("""{
              "id":"TEST","outbound":[
              {"from":"KRK","to":"KWI","carrier":"J9","departure":"2027-08-19T05:00:00Z","arrival":"2027-08-19T10:00:00Z","fromZone":"Europe/Warsaw","toZone":"Asia/Kuwait"},
              {"from":"KWI","to":"CMB","carrier":"J9","departure":"2027-08-19T12:00:00Z","arrival":"2027-08-19T18:00:00Z","fromZone":"Asia/Kuwait","toZone":"Asia/Colombo"}],
              "inbound":[
              {"from":"CMB","to":"KWI","carrier":"J9","departure":"2027-09-05T05:00:00Z","arrival":"2027-09-05T11:00:00Z","fromZone":"Asia/Colombo","toZone":"Asia/Kuwait"},
              {"from":"KWI","to":"KRK","carrier":"J9","departure":"2027-09-05T13:00:00Z","arrival":"2027-09-05T18:00:00Z","fromZone":"Asia/Kuwait","toZone":"Europe/Warsaw"}],
              "regular":120000,"region":"SOUTH_ASIA","country":"LK","source":"Fixture","checked":"$now",
              "expires":"${now.plusSeconds(1800)}","bagKg":7,"selfTransfer":false,"bookingUrl":"https://example.invalid/test"}""")
            return CheckedItinerary(query.lead,flight,1,true,true,true,now.plusSeconds(1200),true,
                listOf("J910","J911","J912","J913"))
        }
    }

    @Test fun archivedDiscoveryToTestChannel() {
        val db = DriverManagerDataSource(SharedPostgisContainer.jdbcUrlFor("tripventory_booking_worker"),
            SharedPostgisContainer.username,SharedPostgisContainer.password)
        JdbcTemplate(db).execute("CREATE TABLE app_user(id uuid PRIMARY KEY); CREATE TABLE auth_session(id uuid PRIMARY KEY)")
        val migrations = listOf("V930__country_profile","V1291_0_1__flight_deals","V1291_1__deal_radar","V1291_2__deal_jobs",
            "V1291_3__calendar_access","V1291_4__calendar_selection_revision")
        ResourceDatabasePopulator(*migrations.map { ClassPathResource("db/migration/$it.sql") }.toTypedArray()).execute(db)
        val jdbc = JdbcTemplate(db)
        val tx = TransactionTemplate(DataSourceTransactionManager(db))
        jdbc.execute("""CREATE TABLE geo_entity(id int,lifecycle_status text);
            CREATE TABLE airport_detail(geo_entity_id int,current_iata_code text,country_geo_entity_id int,scheduled_service boolean);
            CREATE TABLE territorial_unit_detail(geo_entity_id int,iso_3166_1_alpha2 text);
            INSERT INTO geo_entity VALUES (1,'ACTIVE');
            INSERT INTO airport_detail VALUES (1,'CMB',2,true);
            INSERT INTO territorial_unit_detail VALUES (2,'LK')""")
        val radar = DealRadar(jdbc,clock)
        tx.execute { radar.execute(RadarCommand("SAVE",policy=radar.policy().copy(paused=false,observeOnly=false)),true) }
        val inventory = Inventory(now)
        val jobs = DealJobs(jdbc,tx,radar,DealConfirmation(jdbc,radar,clock),clock,listOf(inventory))
        val request = discovery(now).single { it.path=="google-flights/v1/deals" }
        assertEquals(setOf("from","gl","hl","currency"),request.params.keys)
        val data = Json.parseToJsonElement("""{"from":{"code":"KRK"},"currency":"PLN","deals":[
            {"destination":"Colombo","destination_airport":"CMB","airline_code":"J9",
            "price":1200,"start_date":"2027-08-19","end_date":"2027-09-05"},
            {"destination":"Colombo","price":900,"start_date":"2027-08-19"}]}""").jsonObject
        jdbc.update("INSERT INTO deal_budget VALUES (?, ?,1000,0,false,true)",
            now.atOffset(ZoneOffset.UTC),now.plusSeconds(86400).atOffset(ZoneOffset.UTC))
        jdbc.update("INSERT INTO deal_run(slot,period_start,reserved,actual) VALUES (?,?,1,0)",
            request.slot,now.atOffset(ZoneOffset.UTC))
        repeat(2) { jobs.ingest(request,request.readHints(data),now.plusSeconds(3600),true) }
        val feed = DealFeed(jdbc,MockEnvironment().apply { setActiveProfiles("local") },clock)
        jobs.drain(true)
        assertEquals("[]",feed.list())
        assertEquals("NO_RIGHTS",jdbc.queryForObject("SELECT reason FROM deal_job",String::class.java))
        for (provider in listOf("Google Flights","Fixture","API.SH")) jdbc.update(
            """INSERT INTO deal_grant(source,evidence,checked_at,until_at,retrieval,history,commercial,prices,links,ttl_seconds)
               VALUES (?,'https://example.invalid/','2026-12-30','2027-01-02',true,true,true,true,true,3600)""",provider)
        jdbc.update("UPDATE deal_job SET due=?",now.atOffset(ZoneOffset.UTC))
        jobs.drain(true)
        val offer = Json.decodeFromString<List<Deal>>(feed.list()).single()
        assertEquals(120000L,offer.regular)
        assertEquals(2,offer.stops)
        assertEquals("PUBLISHED",radar.execute(RadarCommand(),true).rows.single().state)
        val user = UUID.randomUUID()
        val profile = TravellerSettingsDto(homeTimeZoneId="Europe/Warsaw",dealPreferences=DealPreferences(
            alerts=true,quietStart=0,quietEnd=0,filter=DealFilter(budget=139900)))
        jdbc.update("INSERT INTO user_traveller_settings(user_id,settings_json) VALUES (?,?)",user,Json.encodeToString(profile))
        val id = jdbc.queryForObject("SELECT id FROM deal_variant",UUID::class.java)!!
        assertTrue(tx.execute { DealTestChannel(jdbc,radar,clock).deliver(user,id,DealHistory()) }!!)
        jdbc.update("""INSERT INTO deal_variant(id,lead_id,itinerary,verified_at,link_checked_until,rights_until,
            publish_until,provider) SELECT gen_random_uuid(),lead_id,
            itinerary||jsonb_build_object('id','00000000-'||i,'regular',454678),
            verified_at,link_checked_until,rights_until,publish_until,provider
            FROM deal_variant CROSS JOIN generate_series(1,501) i""")
        assertEquals(offer.id,feed.page().rows.single().id)
        jdbc.execute("""INSERT INTO geo_entity VALUES (3,'ACTIVE');
            INSERT INTO airport_detail VALUES (3,'ATH',4,true);
            INSERT INTO territorial_unit_detail VALUES (4,'GR')""")
        val kiwi = Scan("kiwi-test","kiwi/v1/deals",mapOf("origin" to "KTW"))
        jdbc.update("INSERT INTO deal_run(slot,period_start,reserved,actual) VALUES (?,?,1,0)",
            kiwi.slot,now.atOffset(ZoneOffset.UTC))
        jdbc.update("INSERT INTO deal_grant SELECT 'Kiwi',evidence,checked_at,until_at,retrieval,history,commercial,prices,links,media,ttl_seconds FROM deal_grant WHERE source='Fixture'")
        val hints = kiwi.readHints(Json.parseToJsonElement("""{"destinations":[{"source":{"airport":"KTW"},
            "destination":{"airport":"ATH"},"price":89,"currency":"PLN","date":"2027-08-19","airline_code":"W6"}]}""").jsonObject)
        repeat(2) { jobs.ingest(kiwi,hints,now.plusSeconds(3600),true) }
        jobs.drain(true)
        assertEquals(listOf(false,true),inventory.attempts)
        assertEquals(offer.id,feed.page().rows.single().id)
        jdbc.update("UPDATE deal_job SET due=? WHERE reason='RETRY'",now.atOffset(ZoneOffset.UTC))
        jobs.drain(true)
        assertEquals(listOf(false,true,true),inventory.attempts)
        val wizz = feed.page().rows.single { it.origin=="KTW" }
        assertNull(wizz.price(false))
        assertEquals(5500L,wizz.price(true))
        val variant = jdbc.queryForObject("SELECT id FROM deal_variant WHERE NOT withdrawn AND itinerary->>'club' IS NOT NULL AND itinerary->>'id'=?",
            UUID::class.java,wizz.id)!!
        fun wdcAlert(member: Boolean): Boolean {
            val recipient = UUID.randomUUID()
            val pref = profile.dealPreferences.copy(filter=DealFilter(wdc=member))
            jdbc.update("INSERT INTO user_traveller_settings(user_id,settings_json) VALUES (?,?)",
                recipient,Json.encodeToString(profile.copy(dealPreferences=pref)))
            return tx.execute { DealTestChannel(jdbc,radar,clock).deliver(recipient,variant,DealHistory()) }!!
        }
        assertFalse(wdcAlert(false))
        assertTrue(wdcAlert(true))
        val row = radar.execute(RadarCommand(query="ATH"),true).rows.single()
        tx.execute { radar.execute(RadarCommand("WITHDRAWN",id=row.id,revision=row.revision),true) }
        val increased = radar.policy().let { it.copy(limits=it.limits + ("EUROPE" to Limit(9900,12900))) }
        tx.execute { radar.execute(RadarCommand("SAVE",policy=increased),true) }
        assertFalse(wdcAlert(true))
        assertEquals(offer.id,feed.page().rows.single().id)
        fun slot(at: Instant) = DealScanner(jdbc,radar,DealBudget(jdbc),Clock.fixed(at,ZoneOffset.UTC),
            jobs,emptyList(),"",false).start(at.epochSecond/3600)
        for (at in listOf(now,now.plusSeconds(3600))) {
            assertEquals("NO_KEY",slot(at))
            assertEquals("DUPLICATE",slot(at))
        }
        assertEquals(0,jdbc.queryForObject("SELECT spent FROM deal_budget",Int::class.java))
        jdbc.update("UPDATE deal_grant SET prices=false WHERE source='API.SH'")
        assertEquals("[]",feed.list())
    }
}

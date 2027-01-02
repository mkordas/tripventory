package io.tripventory.countries

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryEvidenceReader
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.footprint.infrastructure.jdbc.footprintVisitDate
import io.tripventory.footprint.infrastructure.jdbc.footprintVisitEpochDaySql
import io.tripventory.visits.domain.recordedSpan
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.shared.domain.TravelMode
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.util.UUID

/**
 * Countries come from flights (a stay longer than the transit limit) and from road-trip stops that are not transit.
 * The local profile provides KRK (Poland), FRA (Germany) and CDG (France), and a city in each country.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class DerivedCountryVisitsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var evidenceReader: CountryEvidenceReader
    @Autowired private lateinit var footprint: UserFootprintService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var roadTrips: RoadTripService
    @Autowired private lateinit var visits: VisitEpisodeService

    private val userId: UUID = UUID.fromString("44444444-4444-4444-8444-444444444444")

    @BeforeEach
    fun resetUser() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", userId)
    }

    private fun fly(origin: String, destination: String, dep: String, arr: String, status: FlightStatus = FlightStatus.COMPLETED) {
        flights.create(userId, ManualFlightCommand(UUID.randomUUID(), "XX100", origin, destination, ManualFlightMoment(dep), ManualFlightMoment(arr), status))
    }

    private fun visited(iso2: String): Boolean =
        countries.progress(userId, "en").countries.single { it.isoAlpha2 == iso2 }.visited

    @Test
    @org.springframework.transaction.annotation.Transactional
    fun `dissolved countries stay in visit history but never return to collection through geonames`(
        @org.junit.jupiter.api.io.TempDir dir: java.nio.file.Path,
    ) {
        val retired = listOf(Triple("AN", "ANT", "Netherlands Antilles"), Triple("CS", "SCG", "Serbia and Montenegro"))
        val oldCodes = retired.map { it.first }.toSet()
        val ids = retired.associate { it.first to UUID.randomUUID() }
        val countryInfo = dir.resolve("countryInfo.txt")
        val countriesZip = dir.resolve("allCountries.zip")
        val namesZip = dir.resolve("alternateNamesV2.zip")
        java.nio.file.Files.writeString(countryInfo, retired.mapIndexed { index, (iso2, iso3, name) ->
            MutableList(19) { "" }.apply {
                this[0] = iso2
                this[1] = iso3
                this[4] = name
                this[16] = (9100129800L + index).toString()
            }.joinToString("\t")
        }.joinToString("\n"))
        fun writeArchive(zip: java.nio.file.Path, entry: String, rows: List<String>) {
            java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(zip)).use {
                it.putNextEntry(java.util.zip.ZipEntry(entry))
                it.write(rows.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8))
                it.closeEntry()
            }
        }
        // The importer deliberately accepts only the exact GeoNames data entry names.
        // Supply valid political feature and alternate-name records for both retired IDs.
        val controlGeoNamesId = 9100129950L
        val controlAlternateNameId = 9100129951L
        val controlCity = MutableList(19) { "" }.apply {
            this[0] = controlGeoNamesId.toString()
            this[1] = "Synthetic GeoNames Control"
            this[4] = "50.0"
            this[5] = "19.0"
            this[6] = "P"
            this[7] = "PPL"
            this[8] = "PL"
        }.joinToString("\t")
        writeArchive(countriesZip, "allCountries.txt", retired.mapIndexed { index, (iso2, _, name) ->
            MutableList(19) { "" }.apply {
                this[0] = (9100129800L + index).toString()
                this[1] = name
                this[4] = "0.0"
                this[5] = "0.0"
                this[6] = "A"
                this[7] = "PCLI"
                this[8] = iso2
            }.joinToString("\t")
        } + controlCity)
        writeArchive(namesZip, "alternateNamesV2.txt", retired.mapIndexed { index, (_, _, name) ->
            listOf((9100129900L + index).toString(), (9100129800L + index).toString(),
                "en", name, "1", "", "", "1", "", "").joinToString("\t")
        } + listOf(controlAlternateNameId.toString(), controlGeoNamesId.toString(), "en",
            "Synthetic GeoNames Alias", "1", "", "", "", "", "").joinToString("\t"))
        val importer = io.tripventory.geography.imports.GeoNamesImportService(jdbc)
        fun assertNoRetiredImport() {
            val result = importer.importFiles(countriesZip, namesZip, countryInfo)
            assertEquals(0, result.countriesImported)
            // A real positive control forces both archive readers to consume their data.
            assertEquals(1, result.populatedPlacesImported)
            assertEquals(1, result.languageNamesProcessed)
            assertEquals(1, jdbc.queryForObject(
                """SELECT count(*) FROM geo_entity_name n JOIN geo_entity_external_id e ON e.geo_entity_id = n.geo_entity_id
                   WHERE e.source_code = 'GEONAMES' AND e.external_id = ? AND n.source_code = 'GEONAMES_ALT'
                     AND n.source_external_id = ? AND n.name = 'Synthetic GeoNames Alias'""".trimIndent(),
                Int::class.java, controlGeoNamesId.toString(), controlAlternateNameId.toString(),
            ))
            for (index in retired.indices) {
                assertEquals(0, jdbc.queryForObject(
                    "SELECT count(*) FROM geo_entity_name WHERE source_code = 'GEONAMES_ALT' AND source_external_id = ?",
                    Int::class.java, (9100129900L + index).toString(),
                ))
            }
        }
        assertNoRetiredImport()
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM territorial_unit_detail WHERE iso_3166_1_alpha2 IN ('AN','CS')", Int::class.java))

        countries.setManualMarking(userId, true)
        val controlId = countryId("PL")
        val baseline = countries.progress(userId, "en").countries.map { it.geoEntityId }.toSet()
        assertTrue(controlId in baseline)
        val history = retired.mapIndexed { index, (iso2, iso3, name) ->
            val id = ids.getValue(iso2)
            jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', ?, 'ACTIVE')", id, name)
            jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3) VALUES (?, 'SOVEREIGN_STATE', ?, ?)", id, iso2, iso3)
            jdbc.update("INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id) VALUES (?, ?, 'GEONAMES', ?)", UUID.randomUUID(), id, (9100129800L + index).toString())
            for (category in listOf("ISO_3166_1_ENTITY", "UN_MEMBER_STATE")) {
                jdbc.update("INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code) VALUES (?, ?, 'TEST_FIXTURE')", id, category)
            }
            visits.create(userId, CreateVisitCommand(id, VisitDatePrecision.UNKNOWN))
        }
        // Replay the real migration on synthetic legacy rows, not a copy of its SQL.
        jdbc.execute(org.springframework.jdbc.core.ConnectionCallback<Unit> { connection ->
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(
                connection, org.springframework.core.io.ClassPathResource("db/migration/V1298_1__drop_dissolved_countries_from_counting.sql"),
            )
        })
        assertNoRetiredImport()
        for ((index, item) in retired.withIndex()) {
            val id = ids.getValue(item.first)
            assertEquals(id, jdbc.queryForObject("SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'GEONAMES' AND external_id = ?", UUID::class.java, (9100129800L + index).toString()))
            assertEquals("HISTORICAL", jdbc.queryForObject("SELECT lifecycle_status FROM geo_entity WHERE id = ?", String::class.java, id))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM geo_entity_country_category WHERE geo_entity_id = ?", Int::class.java, id))
        }
        val after = countries.progress(userId, "en").countries
        assertTrue(after.none { it.isoAlpha2 in oldCodes })
        assertEquals(baseline, after.map { it.geoEntityId }.toSet())
        assertTrue(countries.visitedCountryIds(userId).intersect(ids.values.toSet()).isEmpty())
        assertTrue(countries.countryMembers(ids.values.toSet()).isEmpty())
        val retained = visits.listWithNames(userId, "en").associateBy { it.episode.id }
        for (episode in history) {
            assertEquals(episode.geoEntityId, retained.getValue(episode.id).episode.geoEntityId)
        }
    }

    @Test
    fun `visit epoch day decoder preserves legacy nullable and exceptional dates`() {
        val rows = jdbc.query(
            """SELECT v.starts_on, v.ends_on, v.fast,
                      ${footprintVisitEpochDaySql("starts_on")} AS starts_epoch_day,
                      ${footprintVisitEpochDaySql("ends_on")} AS ends_epoch_day
                 FROM (VALUES
                     (DATE '1900-01-01', DATE '2200-12-31', TRUE),
                     (DATE '1969-12-31', DATE '1970-01-01', TRUE),
                     (DATE '2000-02-29', DATE '2024-02-29', TRUE),
                     (DATE '1899-12-31', DATE '2201-01-01', FALSE),
                     (DATE '0001-01-01 BC', DATE '1500-01-01', FALSE),
                     (DATE 'infinity', DATE '-infinity', FALSE),
                     (NULL::date, NULL::date, FALSE)
                 ) AS v(starts_on, ends_on, fast)""".trimIndent(),
            { rs, _ ->
                for ((column, epochColumn) in listOf("starts_on" to "starts_epoch_day", "ends_on" to "ends_epoch_day")) {
                    val legacy = runCatching { rs.getDate(column)?.toLocalDate() }
                    val fast = rs.getBoolean("fast")
                    assertEquals(fast, rs.getObject(epochColumn) != null)
                    if (fast) assertTrue(legacy.isSuccess)
                    for (useEpochDay in listOf(true, false)) {
                        val decoded = runCatching { rs.footprintVisitDate(column, epochColumn, useEpochDay) }
                        assertEquals(legacy.isSuccess, decoded.isSuccess)
                        if (legacy.isSuccess) assertEquals(legacy.getOrNull(), decoded.getOrNull())
                        else assertEquals(legacy.exceptionOrNull()!!::class, decoded.exceptionOrNull()!!::class)
                    }
                }
                true
            },
        )
        assertEquals(7, rows.size)
    }

    @Test
    fun `all visit precisions retain their stored fact fields with the epoch day read`() {
        val place = cityId("Paris")
        fun day(value: String?) = value?.let(LocalDate::parse)
        val ranges = mapOf(
            VisitDatePrecision.EXACT_DAY to ("2000-02-29" to "2000-02-29"),
            VisitDatePrecision.DATE_RANGE to ("2001-01-02" to "2001-01-05"),
            VisitDatePrecision.MONTH to ("2002-02-01" to "2002-02-28"),
            VisitDatePrecision.MONTH_RANGE to ("2003-01-01" to "2003-03-31"),
            VisitDatePrecision.YEAR to ("2004-01-01" to "2004-12-31"),
            VisitDatePrecision.YEAR_RANGE to ("2005-01-01" to "2006-12-31"),
            VisitDatePrecision.SEASON to ("2007-03-01" to "2007-05-31"),
            VisitDatePrecision.DECADE to ("1980-01-01" to "1989-12-31"),
            VisitDatePrecision.APPROXIMATE to ("2008-05-01" to "2008-06-01"),
            VisitDatePrecision.OPEN_ENDED to ("2009-01-01" to null),
            VisitDatePrecision.UNKNOWN to (null to null),
        )
        assertEquals(VisitDatePrecision.entries.toSet(), ranges.keys)
        val expected = ranges.map { (precision, dates) ->
            val start = day(dates.first)
            val end = day(dates.second)
            val visit = visits.create(userId, CreateVisitCommand(place, precision, start, end, UUID.randomUUID()))
            visit.id.toString() to Triple(precision, start, end)
        }.toMap()
        val actual = footprint.analyticsProjection(userId).facts.visits.associateBy { it.id }
        assertEquals(expected.keys, actual.keys)
        fun LocalDate.toKx() = kotlinx.datetime.LocalDate(year, monthValue, dayOfMonth)
        for ((id, item) in expected) {
            val (precision, start, end) = item
            val fact = actual.getValue(id)
            assertEquals(place.toString(), fact.entityId)
            assertEquals(precision.name, fact.precision)
            assertEquals(start?.toKx(), fact.occurredOn)
            assertEquals(end?.toKx(), fact.endsOn)
            assertEquals(recordedSpan(precision.name, start, end), fact.recordedSpan)
            assertEquals(
                precision in setOf(VisitDatePrecision.EXACT_DAY, VisitDatePrecision.MONTH, VisitDatePrecision.DATE_RANGE),
                fact.quarterKnown,
            )
            assertEquals("MANUAL_USER", fact.visitSource)
        }
    }

    @Test
    fun `country-only grouped read preserves actual source IDs dates and manual marking policy`() {
        val paris = cityId("Paris")
        val france = countryId("FR").toString()
        val germany = countryId("DE").toString()
        val day = LocalDate.of(2016, 3, 10)
        visits.create(userId, CreateVisitCommand(paris, VisitDatePrecision.EXACT_DAY, day, day, UUID.randomUUID()))
        visits.create(userId, CreateVisitCommand(paris, VisitDatePrecision.MONTH, LocalDate.of(2017, 4, 1),
            LocalDate.of(2017, 4, 30), UUID.randomUUID()))
        visits.create(userId, CreateVisitCommand(paris, VisitDatePrecision.UNKNOWN, stayGroupId = UUID.randomUUID()))
        roadTrips.createHistorical(userId, null, LocalDate.of(2018, 2, 1), LocalDate.of(2018, 2, 2),
            listOf(HistoricalCityStopInput(paris)), null, TravelMode.CAR)
        roadTrips.createHistorical(userId, null, null, null,
            listOf(HistoricalCityStopInput(paris)), null, TravelMode.TRAIN)
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        countries.updateIncludedCategories(userId, setOf("UN_MEMBER_STATE"), null, "en", allowManualCountryMarking = true)
        visits.create(userId, CreateVisitCommand(countryId("DE"), VisitDatePrecision.UNKNOWN))
        val (options, overview) = countries.overviewFlights(userId)
        val full = footprint.analyticsProjection(userId)
        for (manual in listOf(true, false)) {
            val policy = options.copy(allowManualCountryMarking = manual)
            val expected = evidenceReader.read(userId, policy, overview.landings, full)
            val grouped = evidenceReader.read(userId, policy, overview.landings)
            assertEquals(expected.toSet(), grouped.toSet())
            assertEquals(expected.size, grouped.size)
            val french = grouped.filter { it.entityId == france }
            assertEquals(3, french.count { it.source.factKind == EvidenceSourceKind.DIRECT_VISIT })
            assertEquals(2, french.count { it.source.factKind == EvidenceSourceKind.TRIP_STOP })
            assertEquals(5, french.map { it.source.id }.distinct().size)
            val german = grouped.filter { it.entityId == germany }
            assertEquals(if (manual) 1 else 0, german.count { it.source.factKind == EvidenceSourceKind.DIRECT_VISIT })
            assertEquals(1, german.count { it.source.factKind == EvidenceSourceKind.FLIGHT })
        }
    }

    @Test
    fun `manual marking only preserves all counting preferences and explicit empty still clears categories`() {
        val original = countries.progress(userId, "en")
        val originalCodes = original.categoryProgress.filter { it.included }.map { it.code }.toSet()
        try {
            val selected = setOf("UN_MEMBER_STATE", "UK_CONSTITUENT_COUNTRY")
            val before = countries.updateIncludedCategories(userId, selected, true, "en",
                countIntegralOverseasInSovereign = true, transitThresholdMinutes = 180, allowManualCountryMarking = false)
            assertFalse(before.allowManualCountryMarking)
            val after = countries.updateIncludedCategories(userId, null, null, "en", allowManualCountryMarking = true)
            assertTrue(after.allowManualCountryMarking)
            assertEquals(before.categoryProgress, after.categoryProgress)
            assertEquals(before.countWesternSaharaCityVisits, after.countWesternSaharaCityVisits)
            assertEquals(before.countIntegralOverseasInSovereign, after.countIntegralOverseasInSovereign)
            assertEquals(before.transitThresholdMinutes, after.transitThresholdMinutes)
            assertThrows(IllegalArgumentException::class.java) {
                countries.updateIncludedCategories(userId, null, null, "en")
            }
            val cleared = countries.updateIncludedCategories(userId, emptySet(), null, "en")
            assertTrue(cleared.categoryProgress.none { it.included })
            assertTrue(cleared.allowManualCountryMarking)
        } finally {
            countries.updateIncludedCategories(userId, originalCodes, original.countWesternSaharaCityVisits, "en",
                original.countIntegralOverseasInSovereign, original.transitThresholdMinutes, original.allowManualCountryMarking)
        }
    }

    @Test
    fun `narrow analytics country metadata matches Overview category and replacement selection`() {
        val candidates = jdbc.queryForList("SELECT geo_entity_id FROM territorial_unit_detail", UUID::class.java)
            .map { requireNotNull(it) { "territorial_unit_detail.geo_entity_id must not be null" } }.toSet()
        val original = countries.progress(userId, "en").categoryProgress.filter { it.included }.map { it.code }.toSet()
        try {
            val all = countries.progress(userId, "en").categoryProgress.map { it.code }.toSet()
            for (codes in listOf(emptySet(), setOf("UN_MEMBER_STATE"), original, all)) {
                countries.updateIncludedCategories(userId, codes, null, "en")
                val (options, flights) = countries.overviewFlights(userId)
                val rich = countries.overviewCountries(userId, null, options, flights.landings, candidates,
                    includeStoredVisits = false, readLifetimeLastVisit = false).countries
                val lean = countries.analyticsCountryMetadata(userId, options, flights.landings, candidates)
                assertEquals(rich.associate { it.geoEntityId to it.isoAlpha3 }, lean.associate { it.geoEntityId to it.isoAlpha3 })
            }
        } finally {
            countries.updateIncludedCategories(userId, original, null, "en")
        }
    }

    @Test
    fun `the last landing counts its country but the take-off country does not`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        assertTrue(visited("DE"))
        assertFalse(visited("PL"))
    }

    @Test
    fun `a connection shorter than the limit counts nothing and a stay of exactly the limit counts`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        fly("FRA", "CDG", "2020-05-01T15:40", "2020-05-01T17:10") // exactly 6 h in Frankfurt: a stay
        assertTrue(visited("DE"))
        assertTrue(visited("FR"))

        resetUser()
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        fly("FRA", "CDG", "2020-05-01T15:30", "2020-05-01T17:00") // 5 h 50 min: transit
        assertFalse(visited("DE"))
        assertTrue(visited("FR"))
    }

    @Test
    fun `the transit limit is configurable per user`() {
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        fly("FRA", "CDG", "2020-05-01T17:40", "2020-05-01T19:10") // 8 h
        assertTrue(visited("DE"))
        countries.updateIncludedCategories(userId, setOf("UN_MEMBER_STATE"), null, "en", transitThresholdMinutes = 720)
        assertFalse(visited("DE"))
        assertThrows(IllegalArgumentException::class.java) {
            countries.updateIncludedCategories(userId, setOf("UN_MEMBER_STATE"), null, "en", transitThresholdMinutes = 5)
        }
    }

    @Test
    fun `planned flights do not count until they happen`() {
        fly("KRK", "FRA", "2099-05-01T08:00", "2099-05-01T09:40", FlightStatus.PLANNED)
        assertFalse(visited("DE"))
    }

    @Test
    fun `a transit road-trip stop keeps its place on the trip but does not count its country`() {
        val frankfurt = cityId("Frankfurt")
        val paris = cityId("Paris")
        roadTrips.createHistorical(
            userId, "Through Germany", LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            listOf(HistoricalCityStopInput(frankfurt, transit = true), HistoricalCityStopInput(paris)), null, TravelMode.CAR
        )
        assertFalse(visited("DE"))
        assertTrue(visited("FR"))
        val trip = roadTrips.list(userId).single()
        assertEquals(listOf(true, false), trip.cityStops.map { it.transit })
    }

    @Test
    fun `a trip is first-time only for countries nothing earlier reached, whatever the source`() {
        val frankfurt = cityId("Frankfurt")
        val paris = cityId("Paris")
        fly("KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40") // Germany by air, a stay, so it counts
        roadTrips.createHistorical(
            userId, null, LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 2),
            listOf(HistoricalCityStopInput(frankfurt), HistoricalCityStopInput(paris)), null, TravelMode.CAR
        )
        val later = roadTrips.list(userId).single()
        assertEquals(listOf("France"), later.firstTimeCountries) // Germany was reached by the flight first

        roadTrips.createHistorical(
            userId, null, LocalDate.of(2018, 7, 1), LocalDate.of(2018, 7, 3),
            listOf(HistoricalCityStopInput(paris)), null, TravelMode.TRAIN
        )
        val trips = roadTrips.list(userId).associateBy { it.startsOn }
        assertEquals(listOf("France"), trips.getValue(LocalDate.of(2018, 7, 1)).firstTimeCountries)
        assertEquals(emptyList<String>(), trips.getValue(LocalDate.of(2021, 3, 1)).firstTimeCountries) // France now belongs to 2018
        assertEquals(emptyList<String>(), roadTrips.get(userId, trips.getValue(LocalDate.of(2021, 3, 1)).id, withFirstTime = true).firstTimeCountries)
        assertEquals(listOf("France"), roadTrips.get(userId, trips.getValue(LocalDate.of(2018, 7, 1)).id, withFirstTime = true).firstTimeCountries)
    }

    @Test
    fun `a transit stop never makes a trip first-time and an undated trip yields to a dated one`() {
        val frankfurt = cityId("Frankfurt")
        val paris = cityId("Paris")
        roadTrips.createHistorical(
            userId, null, null, null,
            listOf(HistoricalCityStopInput(paris)), null, TravelMode.CAR
        )
        roadTrips.createHistorical(
            userId, null, LocalDate.of(2022, 1, 1), LocalDate.of(2022, 1, 2),
            listOf(HistoricalCityStopInput(frankfurt, transit = true), HistoricalCityStopInput(paris)), null, TravelMode.CAR
        )
        val trips = roadTrips.list(userId)
        val dated = trips.single { it.startsOn != null }
        val undated = trips.single { it.startsOn == null }
        assertEquals(listOf("France"), dated.firstTimeCountries) // Germany was transit only
        assertEquals(emptyList<String>(), undated.firstTimeCountries)
    }

    @Test
    fun `a trip can be saved with only a start date and a start hour`() {
        val paris = cityId("Paris")
        val trip = roadTrips.createHistorical(
            userId, null, LocalDate.of(2023, 5, 4), null, listOf(HistoricalCityStopInput(paris)), null, TravelMode.TRAIN,
            startTime = java.time.LocalTime.of(8, 15), timeZoneId = "Europe/Paris"
        )
        assertEquals(LocalDate.of(2023, 5, 4), trip.startsOn)
        assertEquals(null, trip.endsOn)
        assertEquals(java.time.LocalTime.of(8, 15), trip.startTime)
        assertEquals(null, trip.endTime)
        // No complete interval, so it does not occupy the timeline: a second trip the same morning is fine.
        roadTrips.createHistorical(
            userId, null, LocalDate.of(2023, 5, 4), LocalDate.of(2023, 5, 4), listOf(HistoricalCityStopInput(paris)), null, TravelMode.CAR,
            startTime = java.time.LocalTime.of(7, 0), endTime = java.time.LocalTime.of(19, 0), timeZoneId = "Europe/Paris"
        )
    }

    @Test
    fun `marking a country by hand is refused until the profile mode is switched on`() {
        val germany = countryId("DE")
        assertThrows(ConflictException::class.java) {
            visits.create(userId, CreateVisitCommand(germany, VisitDatePrecision.UNKNOWN))
        }
        countries.updateIncludedCategories(userId, setOf("UN_MEMBER_STATE"), null, "en", allowManualCountryMarking = true)
        visits.create(userId, CreateVisitCommand(germany, VisitDatePrecision.UNKNOWN))
        assertTrue(visited("DE"))
    }

    private fun countryId(iso2: String): UUID =
        jdbc.queryForObject("SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?", UUID::class.java, iso2)
            ?: error("Missing country $iso2")

    private fun cityId(name: String): UUID =
        jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = ?", UUID::class.java, name)
            ?: error("Missing city $name")

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_derived_visits_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

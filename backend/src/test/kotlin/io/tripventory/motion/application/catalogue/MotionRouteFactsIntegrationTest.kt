package io.tripventory.motion.application.catalogue

import io.tripventory.backend.TripventoryApplication
import io.tripventory.motion.infrastructure.jdbc.JdbcPublicFactCanonicalLookup
import io.tripventory.motion.infrastructure.jdbc.geometryDigest
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.motion.MotionClaimScope
import io.tripventory.shared.domain.motion.MotionDistanceKind
import io.tripventory.shared.domain.motion.MotionDurationMeasure
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionTimeBasis
import io.tripventory.shared.explore.Geodesic
import io.tripventory.testing.SharedPostgisContainer
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.math.roundToLong
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
@Transactional
class MotionRouteFactsIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var lookup: JdbcPublicFactCanonicalLookup

    private val today = LocalDate.of(2026, 12, 20)
    private val clock = Clock.fixed(Instant.parse("2026-12-20T00:00:00Z"), ZoneOffset.UTC)

    private fun seedAirport(
        sourceIdent: String,
        icao: String?,
        iata: String?,
        nameEn: String,
        namePl: String,
        lat: Double,
        lon: Double,
        lifecycle: String = "ACTIVE",
        operationalTo: LocalDate? = null,
        withRunway: Boolean = false,
        withPolygonGeometry: Boolean = false,
    ): UUID {
        val cityId = UUID.randomUUID()
        val countryId = UUID.randomUUID()
        val airportId = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'TERRITORIAL_UNIT', 'Synthetic Country', 'ACTIVE')", countryId)
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', 'Synthetic City', 'ACTIVE')", cityId)
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', ?, ?)", airportId, nameEn, lifecycle)
        jdbc.update(
            "INSERT INTO geo_entity_name(id, geo_entity_id, language_tag, name, name_type, is_preferred_name) VALUES (?, ?, 'en', ?, 'CANONICAL', true)",
            UUID.randomUUID(), airportId, nameEn,
        )
        jdbc.update(
            "INSERT INTO geo_entity_name(id, geo_entity_id, language_tag, name, name_type, is_preferred_name) VALUES (?, ?, 'pl', ?, 'CANONICAL', true)",
            UUID.randomUUID(), airportId, namePl,
        )
        jdbc.update(
            """INSERT INTO airport_detail(geo_entity_id, entity_type, city_geo_entity_id, city_entity_type,
                   country_geo_entity_id, country_entity_type, current_iata_code, current_icao_code,
                   source_ident, latitude, longitude, operational_from, operational_to)
               VALUES (?, 'AIRPORT', ?, 'CITY', ?, 'TERRITORIAL_UNIT', ?, ?, ?, ?, ?, DATE '2020-01-01', ?)""",
            airportId, cityId, countryId, iata, icao, sourceIdent, lat, lon, operationalTo,
        )
        if (withPolygonGeometry) {
            jdbc.update(
                """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
                   VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'TEST')""",
                UUID.randomUUID(), airportId, lon, lat,
            )
        }
        if (withRunway) {
            jdbc.update(
                """INSERT INTO airport_runway(airport_id, runway_id, source_edition, length_meters, surface, closed,
                       le_designator, le_latitude, le_longitude, he_designator, he_latitude, he_longitude)
                   VALUES (?, 'syn-rwy-1', 'test-ed-1', 600.0, 'ASPH', false, '09', ?, ?, '27', ?, ?)""",
                airportId, lat, lon, lat + 0.001, lon + 0.005,
            )
        }
        return airportId
    }

    private fun routeRecord(
        originIdent: String,
        destIdent: String,
        originPin: String = "",
        destPin: String = "",
        distanceMeters: Long = Geodesic.distanceMeters(59.35, -2.90, 59.37, -2.89).roundToLong(),
    ): PublicFactRecord = PublicFactRecord(
        subject = "route:postgis-syn-01",
        attribute = "distance",
        kind = MotionFactKind.DISTANCE,
        valueType = PublicFactValueType.MEASURE,
        n = distanceMeters,
        of = null,
        unit = "m",
        scope = MotionFactScopeKind.CURRENT,
        label = "Synthetic PostGIS Route",
        labelKey = "motion.catalogue.routeExampleShort",
        methodKey = "motion.method.catalogue.routeGreatCircle",
        version = "catalogue-2026.12",
        sourceUrl = "https://example.org/routes/postgis-syn-01",
        sourceName = "Synthetic Source",
        asOf = today.minusDays(5),
        license = "CC0",
        credit = "Synthetic Source",
        timeSensitive = true,
        approval = PublicFactApproval.EDITORIAL_APPROVED,
        verification = PublicFactVerification.VERIFIED,
        rightsEvidenceUrl = "https://example.org/rights",
        methodology = "Synthetic endpoint review",
        reviewReference = "review-pg-1",
        rightsApproved = true,
        route = PublicRouteEvidence(
            originAirportIdent = originIdent,
            destinationAirportIdent = destIdent,
            distanceMethod = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE,
            sourceDate = today.minusDays(5),
            schedule = RouteScheduleValidity(
                status = RouteScheduleStatus.ACTIVE_SCHEDULED,
                timetableSourceDate = today.minusDays(5),
                validFrom = today.minusDays(30),
                validTo = today.plusDays(30),
                timetableSourceUrl = "https://example.org/tt",
                duration = MotionDurationMeasure(120L, MotionTimeBasis.SCHEDULED_BLOCK),
            ),
            qualification = RouteClaimQualification(
                claimScope = MotionClaimScope.SCOPED_DATASET,
                scopeId = "pg-syn-scope",
                currentCommercialRanking = true,
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
            originGeometrySha256 = originPin,
            destinationGeometrySha256 = destPin,
        ),
    )

    @Test fun `resolves active unambiguous airports with localized names, geometry pin and runways`() {
        val originId = seedAirport("XSY1", "XSY1", "XS1", "Alpha Airfield", "Lotnisko Alfa", 59.35, -2.90, withRunway = true, withPolygonGeometry = true)
        val destId = seedAirport("XSY2", "XSY2", "XS2", "Beta Airfield", "Lotnisko Beta", 59.37, -2.89, withPolygonGeometry = true)
        val originPin = geometryDigest(EntityGeometryDto(points = listOf(GeoPointDto(59.35, -2.90))))
        val destPin = geometryDigest(EntityGeometryDto(points = listOf(GeoPointDto(59.37, -2.89))))

        val record = routeRecord("XSY1", "XSY2", originPin = originPin, destPin = destPin)
        val resolver = MotionCatalogueFactResolver(listOf(record), lookup, clock)
        val pl = resolver.resolve(PublicFactRequest(setOf(record.subject), "pl"))

        assertTrue(pl.excluded.isEmpty())
        assertEquals(1, pl.snapshot.facts.size)
        val resolved = pl.routeEvidenceByFactId.values.single()
        assertEquals(originId.toString(), resolved.origin.entityId)
        assertEquals(destId.toString(), resolved.destination.entityId)
        assertEquals("Lotnisko Alfa", resolved.origin.label)
        assertEquals("Lotnisko Beta", resolved.destination.label)
        assertEquals(1, resolved.origin.runways.size)
        assertEquals("syn-rwy-1", resolved.origin.runways.single().runwayId)
        assertEquals(originPin, resolved.origin.geometrySha256)
        assertEquals(destPin, resolved.destination.geometrySha256)
    }

    @Test fun `detects ambiguous airport in PostGIS and blocks commercial ranking`() {
        seedAirport("XSA1", "XAMB", null, "First Amb", "Pierwsze Amb", 50.0, 19.0)
        seedAirport("XSA2", "XAMB", null, "Second Amb", "Drugie Amb", 50.1, 19.1)
        seedAirport("XSB1", "XSB1", null, "Clear Dest", "Czysty Cel", 50.5, 19.5)

        val record = routeRecord("XAMB", "XSB1")
        val ranking = MotionCatalogueFactResolver(listOf(record), lookup, clock).resolveRouteRanking(
            PublicRouteRankingRequest(
                subjects = setOf(record.subject),
                scopeId = "pg-syn-scope",
                scopedTitleKey = "motion.route.title.scopedShortest",
            ),
        )
        assertFalse(ranking.eligibleForCurrentCommercialRanking)
        assertTrue(PublicFactExclusion.AMBIGUOUS_AIRPORT in ranking.blockingReasons)
    }

    @Test fun `rejects mutated airport geometry when SHA-256 pin mismatches`() {
        val originId = seedAirport("XSP1", "XSP1", null, "Pin Origin", "Start Pin", 51.0, 18.0, withPolygonGeometry = true)
        seedAirport("XSP2", "XSP2", null, "Pin Dest", "Cel Pin", 51.2, 18.2, withPolygonGeometry = true)
        val originalPin = geometryDigest(EntityGeometryDto(points = listOf(GeoPointDto(51.0, 18.0))))
        jdbc.update(
            "UPDATE geo_entity_geometry SET geom = ST_SetSRID(ST_Point(18.05, 51.0), 4326) WHERE geo_entity_id = ?",
            originId,
        )
        val record = routeRecord(
            "XSP1",
            "XSP2",
            originPin = originalPin,
            distanceMeters = Geodesic.distanceMeters(51.0, 18.0, 51.2, 18.2).roundToLong(),
        )
        val res = MotionCatalogueFactResolver(listOf(record), lookup, clock).resolve(PublicFactRequest(setOf(record.subject)))
        assertTrue(res.snapshot.facts.isEmpty())
        assertEquals(listOf(PublicFactExclusion.CANONICAL_MISMATCH), res.excluded.map { it.reason })
    }

    @Test fun `rejects inactive or closed airport from current commercial ranking`() {
        seedAirport("XSI1", "XSI1", null, "Inactive Origin", "Nieaktywne", 52.0, 17.0, lifecycle = "CLOSED")
        seedAirport("XSI2", "XSI2", null, "Active Dest", "Aktywne", 52.1, 17.1)
        val inactiveRecord = routeRecord("XSI1", "XSI2")
        assertNull(lookup.find(inactiveRecord, "en"))

        seedAirport("XSC1", "XSC1", null, "Closed Origin", "Zamknięte", 53.0, 16.0, operationalTo = today.minusDays(1))
        val closedRecord = routeRecord("XSC1", "XSI2")
        assertNotNull(lookup.find(closedRecord, "en"))
        val closedRes = MotionCatalogueFactResolver(listOf(closedRecord), lookup, clock).resolve(PublicFactRequest(setOf(closedRecord.subject)))
        assertTrue(closedRes.snapshot.facts.isEmpty())
        assertEquals(listOf(PublicFactExclusion.EXPIRED_SCHEDULE), closedRes.excluded.map { it.reason })
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_motion_route_facts_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}

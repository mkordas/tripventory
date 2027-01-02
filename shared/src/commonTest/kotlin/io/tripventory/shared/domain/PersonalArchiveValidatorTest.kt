package io.tripventory.shared.domain

import io.tripventory.shared.api.ArchiveAccountSummaryDto
import io.tripventory.shared.api.ArchiveActivityRelationDto
import io.tripventory.shared.api.ArchiveCollectionDto
import io.tripventory.shared.api.ArchiveCountsDto
import io.tripventory.shared.api.ArchiveCountryCountingOptionsDto
import io.tripventory.shared.api.ArchiveFlightDto
import io.tripventory.shared.api.ArchiveFlightStayOverrideDto
import io.tripventory.shared.api.ArchiveMotionProjectDto
import io.tripventory.shared.api.ArchiveMotionRevisionDto
import io.tripventory.shared.api.ArchiveOverridesDto
import io.tripventory.shared.api.ArchiveProvenanceDto
import io.tripventory.shared.api.ArchiveRoadTripDto
import io.tripventory.shared.api.ArchiveTrackPointDto
import io.tripventory.shared.api.ArchiveVisitDto
import io.tripventory.shared.api.PersonalArchiveDto
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PersonalArchiveValidatorTest {
    private val json = Json { prettyPrint = true; explicitNulls = false }

    private fun sampleArchive(): PersonalArchiveDto = PersonalArchiveDto(
        schemaVersion = PersonalArchiveDto.CURRENT_SCHEMA_VERSION,
        exportedAt = "2026-05-01T10:00:00Z",
        account = ArchiveAccountSummaryDto(
            userId = "11111111-1111-4111-8111-111111111111",
            createdAt = "2025-01-01T00:00:00Z",
            counts = ArchiveCountsDto(
                flights = 2,
                trips = 1,
                trackPoints = 2,
                visits = 1,
                collections = 1,
                flightStayOverrides = 1
            )
        ),
        flights = listOf(
            ArchiveFlightDto(
                activityId = "a0000000-0000-4000-8000-000000000001",
                activityStatus = "COMPLETED",
                flightStatus = "COMPLETED",
                timePrecision = "EXACT_INSTANT",
                providerCode = "MANUAL",
                providerCandidateId = "manual:1",
                flightNumber = "LO381",
                originAirportId = "00000000-0000-4000-8000-000000000101",
                originAirportIata = "WAW",
                destinationAirportId = "00000000-0000-4000-8000-000000000102",
                destinationAirportIata = "FRA",
                scheduledDepartureAt = "2026-04-01T08:00:00Z",
                scheduledArrivalAt = "2026-04-01T10:00:00Z",
                createdAt = "2026-04-01T07:00:00Z"
            ),
            ArchiveFlightDto(
                activityId = "a0000000-0000-4000-8000-000000000002",
                activityStatus = "COMPLETED",
                flightStatus = "COMPLETED",
                timePrecision = "DATE_ONLY",
                providerCode = "MANUAL",
                providerCandidateId = "manual:2",
                originAirportId = "00000000-0000-4000-8000-000000000102",
                originAirportIata = "FRA",
                destinationAirportId = "00000000-0000-4000-8000-000000000101",
                destinationAirportIata = "WAW",
                scheduledDepartureDate = "2024-06-15",
                scheduledArrivalDate = "2024-06-15",
                createdAt = "2026-04-02T07:00:00Z"
            )
        ),
        trips = listOf(
            ArchiveRoadTripDto(
                tripId = "b0000000-0000-4000-8000-000000000001",
                activityId = "a0000000-0000-4000-8000-000000000003",
                activityStatus = "COMPLETED",
                tripStatus = "COMPLETED",
                title = "Alpine Drive & Pass",
                captureMode = "GPS_RECORDING",
                travelMode = "CAR",
                startedAt = "2026-04-10T08:00:00Z",
                endedAt = "2026-04-10T14:00:00Z",
                createdAt = "2026-04-10T08:00:00Z",
                trackPoints = listOf(
                    ArchiveTrackPointDto(0, "2026-04-10T08:00:00Z", 47.3769, 8.5417, 5.0, 408.0),
                    ArchiveTrackPointDto(1, "2026-04-10T09:00:00Z", 46.9480, 7.4474, 6.0, 540.0)
                )
            )
        ),
        visits = listOf(
            ArchiveVisitDto(
                visitId = "c0000000-0000-4000-8000-000000000001",
                activityId = "a0000000-0000-4000-8000-000000000004",
                activityStatus = "COMPLETED",
                geoEntityId = "00000000-0000-4000-8000-000000000201",
                entityName = "Zurich",
                entityType = "CITY",
                datePrecision = "EXACT_DAY",
                startsOn = "2026-04-10",
                endsOn = "2026-04-10",
                source = "MANUAL_USER",
                createdAt = "2026-04-10T15:00:00Z"
            )
        ),
        collections = listOf(
            ArchiveCollectionDto(
                collectionId = "d0000000-0000-4000-8000-000000000001",
                name = "Favorites",
                createdAt = "2026-04-10T16:00:00Z"
            )
        ),
        overrides = ArchiveOverridesDto(
            flightStayOverrides = listOf(
                ArchiveFlightStayOverrideDto(
                    activityId = "a0000000-0000-4000-8000-000000000001",
                    mode = "COUNT",
                    updatedAt = "2026-04-01T12:00:00Z"
                )
            ),
            countryCountingOptions = ArchiveCountryCountingOptionsDto(transitThresholdMinutes = 360)
        )
    )

    @Test
    fun roundTripJsonPassesWithZeroErrorsOrWarnings() {
        val raw = json.encodeToString(PersonalArchiveDto.serializer(), sampleArchive())
        val result = PersonalArchiveValidator.validateJson(raw)
        assertTrue(result.valid, "Expected valid archive, got errors=${result.errors}")
        assertTrue(result.warnings.isEmpty(), "Expected no warnings, got ${result.warnings}")
        assertEquals(2, result.summary?.flights)
        assertEquals(1, result.summary?.trips)
        assertEquals(2, result.summary?.trackPoints)
        assertEquals(1, result.summary?.visits)
    }

    @Test
    fun rejectsUnsupportedSchemaVersionAndFabricatedDateOnlyTimestamps() {
        val broken = sampleArchive().copy(
            schemaVersion = 99,
            flights = listOf(
                sampleArchive().flights[1].copy(scheduledDepartureAt = "2024-06-15T12:00:00Z")
            )
        )
        val result = PersonalArchiveValidator.validate(broken)
        assertFalse(result.valid)
        val codes = result.errors.map { it.code }.toSet()
        assertTrue("UNSUPPORTED_SCHEMA_VERSION" in codes)
        assertTrue("FABRICATED_CLOCK_TIME" in codes)
    }

    @Test
    fun rejectsInvalidCoordinatesAndSelfRelation() {
        val sample = sampleArchive()
        val broken = sample.copy(
            trips = listOf(
                sample.trips.first().copy(
                    trackPoints = listOf(ArchiveTrackPointDto(0, "2026-04-10T08:00:00Z", 120.0, 8.5, 5.0))
                )
            ),
            provenance = ArchiveProvenanceDto(
                activityRelations = listOf(
                    ArchiveActivityRelationDto(
                        relationId = "e0000000-0000-4000-8000-000000000001",
                        activityId = sample.flights.first().activityId,
                        relatedActivityId = sample.flights.first().activityId,
                        relationType = "EXPLICITLY_RELATED",
                        createdAt = "2026-04-10T10:00:00Z"
                    )
                )
            )
        )
        val result = PersonalArchiveValidator.validate(broken)
        assertFalse(result.valid)
        val codes = result.errors.map { it.code }.toSet()
        assertTrue("INVALID_COORDINATES" in codes)
        assertTrue("SELF_RELATION" in codes)
    }

    @Test
    fun motionProjectsNeedUniqueIdsCompleteRevisionsAndMatchingHashes() {
        // SHA-256 of "{}".
        val hash = "44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a"
        fun revision(number: Int) = ArchiveMotionRevisionDto(
            revision = number, createdAt = "2026-04-10T08:00:00Z", script = "{}", scriptHash = hash, facts = "{}", factsHash = hash,
            approvedFactsHash = "0".repeat(64), timeZonePolicy = "zone", rulesVersion = "rules", catalogueVersion = "catalogue-2026.12"
        )
        val project = ArchiveMotionProjectDto("project", "2026-04-10T08:00:00Z", "2026-04-10T08:00:00Z", listOf(revision(1), revision(2)))
        fun codes(vararg projects: ArchiveMotionProjectDto): Set<String> {
            val sample = sampleArchive()
            val counts = sample.account.counts.copy(motionProjects = projects.size)
            val archive = sample.copy(motionProjects = projects.toList(), account = sample.account.copy(counts = counts))
            return PersonalArchiveValidator.validateJson(PersonalArchiveValidator.encodeJson(archive)).errors.map { it.code }.toSet()
        }
        assertEquals(emptySet(), codes(project))
        assertEquals(setOf("INVALID_MOTION_PROJECT"), codes(project, project))
        assertEquals(setOf("INVALID_MOTION_REVISION"), codes(project.copy(revisions = emptyList())))
        assertEquals(setOf("INVALID_MOTION_REVISION"), codes(project.copy(revisions = listOf(revision(1), revision(3)))))
        assertEquals(setOf("MOTION_HASH_MISMATCH"), codes(project.copy(revisions = listOf(revision(1).copy(script = "{ }")))))
        assertEquals(setOf("MOTION_HASH_MISMATCH"), codes(project.copy(revisions = listOf(revision(1).copy(facts = "[]")))))
    }

    @Test
    fun airportBriefingArchivesPreserveOwnedCardHistoryAndValidateReferences() {
        val time = "2026-04-10T08:00:00Z"
        val archived = io.tripventory.shared.api.ArchiveLoungeAccessDto(
            io.tripventory.shared.api.UserLoungeAccessDto(id="old",program="PRIORITY_PASS",alias="Old",
                active=false,archived=true,version=3,replaced=true), time,time,time)
        val current = io.tripventory.shared.api.ArchiveLoungeAccessDto(
            io.tripventory.shared.api.UserLoungeAccessDto(id="new",program="PRIORITY_PASS",alias="New",version=1),
            time,time,replacesArchivedId="old",replacesArchivedVersion=3)
        val visit = io.tripventory.shared.api.ArchiveLoungeVisitDto(
            io.tripventory.shared.api.UserLoungeVisitDto(id="visit",accessId="old",airportIata="KRK",airportId="physical",
                branchId="lounge",visitedAt=time,undone=true),time,time)
        val data = io.tripventory.shared.api.ArchiveAirportBriefingDto(loungeAccess=listOf(archived,current),loungeVisits=listOf(visit))
        val sample = sampleArchive()
        fun result(section: io.tripventory.shared.api.ArchiveAirportBriefingDto): io.tripventory.shared.api.ArchiveValidationResultDto {
            val archive = sample.copy(airportBriefing=section,account=sample.account.copy(counts=sample.account.counts.copy(
                loungeAccess=section.loungeAccess.size,loungeVisits=section.loungeVisits.size)))
            return PersonalArchiveValidator.validateJson(PersonalArchiveValidator.encodeJson(archive))
        }
        assertTrue(result(data).valid)
        assertTrue(result(data).warnings.isEmpty())
        assertFalse(result(data.copy(loungeVisits=listOf(visit.copy(visit=visit.visit.copy(accessId="missing"))))).valid)
        assertFalse(result(data.copy(loungeAccess=listOf(archived,current.copy(replacesArchivedVersion=4)))).valid)
        assertFalse(result(data.copy(loungeAccess=listOf(archived,current,current))).valid)
        val cyclicOld = archived.copy(replacesArchivedId="new",replacesArchivedVersion=1)
        val cyclicNew = current.copy(access=current.access.copy(archived=true,active=false,replaced=true),archivedAt=time)
        assertFalse(result(data.copy(loungeAccess=listOf(cyclicOld,cyclicNew))).valid)
        assertFalse(result(data.copy(loungeVisits=listOf(visit.copy(undoneAt=null)))).valid)
    }

    @Test
    fun gpxFormatterEscapesXmlAndEmitsTrackPoints() {
        val gpx = PersonalArchiveGpx.toGpxXml(sampleArchive().trips.first())
        assertTrue(gpx.contains("<name>Alpine Drive &amp; Pass</name>"))
        assertTrue(gpx.contains("lat=\"47.3769\" lon=\"8.5417\""))
        assertTrue(gpx.contains("<ele>408.0</ele>"))
        assertTrue(gpx.contains("<time>2026-04-10T08:00:00Z</time>"))
    }
}

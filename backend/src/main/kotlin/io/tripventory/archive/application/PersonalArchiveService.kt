package io.tripventory.archive.application

import io.tripventory.archive.infrastructure.jdbc.JdbcPersonalArchiveRepository
import io.tripventory.common.UserTimelineLock
import io.tripventory.briefing.BriefingCommunityService
import io.tripventory.explore.infrastructure.jdbc.JdbcExploreRepository
import io.tripventory.memories.infrastructure.jdbc.JdbcPrivateMemoryRepository
import io.tripventory.shared.api.AccountErasureResponseDto
import io.tripventory.shared.api.ArchiveAccountSummaryDto
import io.tripventory.shared.api.ArchiveCountsDto
import io.tripventory.shared.api.ArchiveOverridesDto
import io.tripventory.shared.api.ArchiveProvenanceDto
import io.tripventory.shared.api.ArchiveValidationIssueDto
import io.tripventory.shared.api.ArchiveValidationResultDto
import io.tripventory.shared.api.PersonalArchiveDto
import io.tripventory.shared.domain.PersonalArchiveGpx
import io.tripventory.shared.domain.PersonalArchiveValidator
import io.tripventory.story.application.JourneyService
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Service
class PersonalArchiveService(
    private val repository: JdbcPersonalArchiveRepository,
    private val timelineLock: UserTimelineLock,
    private val explore: JdbcExploreRepository,
    private val memories: JdbcPrivateMemoryRepository,
    private val briefing: BriefingCommunityService,
    private val clock: Clock = Clock.systemUTC(),
    private val journeys: ObjectProvider<JourneyService>? = null
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun exportArchive(userId: UUID): PersonalArchiveDto {
        val createdAt = repository.loadAccountCreatedAt(userId)
        val flights = repository.loadFlights(userId)
        val trips = repository.loadRoadTrips(userId)
        val visits = repository.loadVisits(userId)
        val attractionAchievements = repository.loadAttractionAchievements(userId)
        val wantEpisodes = explore.episodes(userId)
        val collections = repository.loadUserCollections(userId)
        val flightStayOverrides = repository.loadFlightStayOverrides(userId)
        val countryPrefs = repository.loadCountryCategoryPreferences(userId)
        val countryOptions = repository.loadCountryCountingOptions(userId)
        val flightAudits = repository.loadFlightAuditEntries(userId)
        val activityRelations = repository.loadActivityRelations(userId)
        val importBatches = repository.loadImportBatches(userId)
        val savedJourneys = journeys?.getIfAvailable()?.list(userId).orEmpty()
        val travelContext = repository.loadTravelContext(userId)
        val motionProjects = repository.loadMotionProjects(userId)

        val exportedAt = clock.instant()
        val privateMemories = memories.read(userId, exportedAt)
        val airportBriefing = briefing.exportPersonalBriefing(userId)
        val counts = ArchiveCountsDto(
            flights = flights.size,
            trips = trips.size,
            trackPoints = trips.sumOf { it.trackPoints.size },
            visits = visits.size,
            collections = collections.size,
            flightStayOverrides = flightStayOverrides.size,
            countryCategoryPreferences = countryPrefs.size,
            flightAuditEntries = flightAudits.size,
            activityRelations = activityRelations.size,
            importBatches = importBatches.size,
            attractionAchievements = attractionAchievements.size,
            wantEpisodes = wantEpisodes.size,
            motionProjects = motionProjects.size,
            privateMemories = privateMemories.size,
            loungeAccess = airportBriefing?.loungeAccess?.size ?: 0,
            loungeVisits = airportBriefing?.loungeVisits?.size ?: 0,
            baggageReports = airportBriefing?.baggageReports?.size ?: 0,
            wifiReports = airportBriefing?.wifiReports?.size ?: 0
        )

        return PersonalArchiveDto(
            schemaVersion = PersonalArchiveDto.CURRENT_SCHEMA_VERSION,
            exportedAt = exportedAt.toString(),
            account = ArchiveAccountSummaryDto(
                userId = userId.toString(),
                createdAt = createdAt?.toString(),
                counts = counts
            ),
            flights = flights,
            trips = trips,
            visits = visits,
            attractionAchievements = attractionAchievements,
            wantEpisodes = wantEpisodes,
            journeys = savedJourneys,
            travelContext = travelContext,
            motionProjects = motionProjects,
            privateMemories = privateMemories,
            airportBriefing = airportBriefing,
            collections = collections,
            overrides = ArchiveOverridesDto(
                flightStayOverrides = flightStayOverrides,
                countryCategoryPreferences = countryPrefs,
                countryCountingOptions = countryOptions
            ),
            provenance = ArchiveProvenanceDto(
                flightAuditEntries = flightAudits,
                activityRelations = activityRelations,
                importBatches = importBatches
            )
        )
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun exportArchiveJson(userId: UUID): String =
        PersonalArchiveValidator.encodeJson(exportArchive(userId))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun exportArchiveZip(userId: UUID): ByteArray {
        val archive = exportArchive(userId)
        val encodedArchive = PersonalArchiveValidator.encodeJson(archive)
        val gpxFiles = archive.trips
            .filter { it.trackPoints.isNotEmpty() }
            .map { trip -> "gpx/trip-${trip.tripId}.gpx" to PersonalArchiveGpx.toGpxXml(trip) }

        val encodedManifest = PersonalArchiveValidator.encodeManifestJson(
            archive = archive,
            files = listOf("archive.json") + gpxFiles.map { it.first }
        )

        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zip ->
            zip.writeUtf8Entry("manifest.json", encodedManifest)
            zip.writeUtf8Entry("archive.json", encodedArchive)
            gpxFiles.forEach { (name, xml) -> zip.writeUtf8Entry(name, xml) }
        }
        return out.toByteArray()
    }

    fun validateArchiveJson(rawJson: String): ArchiveValidationResultDto =
        PersonalArchiveValidator.validateJson(rawJson)

    fun validateArchiveZip(zipBytes: ByteArray): ArchiveValidationResultDto {
        val archiveContent = try {
            var found: String? = null
            ZipInputStream(ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.name == "archive.json") {
                        found = zis.readBytes().toString(StandardCharsets.UTF_8)
                        break
                    }
                }
            }
            found
        } catch (ex: Exception) {
            return ArchiveValidationResultDto(
                valid = false,
                errors = listOf(ArchiveValidationIssueDto("INVALID_ZIP", "$", ex.message ?: "Could not read ZIP archive."))
            )
        }
        if (archiveContent == null) {
            return ArchiveValidationResultDto(
                valid = false,
                errors = listOf(ArchiveValidationIssueDto("MISSING_ARCHIVE_JSON", "$", "ZIP archive does not contain archive.json."))
            )
        }
        return PersonalArchiveValidator.validateJson(archiveContent)
    }

    /**
     * Synchronously hard-erases every record belonging to [userId], including OIDC identities and auth sessions.
     * Acquires [UserTimelineLock] first so concurrent activity writes cannot race with account erasure.
     */
    @Transactional
    fun eraseAccount(userId: UUID): AccountErasureResponseDto {
        if (repository.loadAccountCreatedAt(userId) != null) {
            timelineLock.lock(userId)
        }
        val deletedCounts = repository.eraseAllUserData(userId)
        return AccountErasureResponseDto(
            erasedAt = clock.instant().toString(),
            erasedUserId = userId.toString(),
            deletedCounts = deletedCounts
        )
    }

    private fun ZipOutputStream.writeUtf8Entry(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(StandardCharsets.UTF_8))
        closeEntry()
    }
}

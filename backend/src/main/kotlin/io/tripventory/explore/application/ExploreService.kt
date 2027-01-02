package io.tripventory.explore.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.explore.infrastructure.jdbc.ExploreOccurrence
import io.tripventory.explore.infrastructure.jdbc.JdbcExploreRepository
import io.tripventory.explore.infrastructure.jdbc.WantReceipt
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.ExploreHistoryDto
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantAppliedIntentDto
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.shared.api.WantMutationResultDto
import io.tripventory.shared.api.WantUndoContextDto
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.UUID

@Service
class ExploreService(
    private val repository: JdbcExploreRepository,
    private val footprint: UserFootprintService,
    private val snapshots: PlaceSnapshotService,
    private val timelineLock: UserTimelineLock,
    private val clock: Clock = Clock.systemUTC(),
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun state(userId: UUID): ExploreStateDto {
        val projection = project(userId)
        return ExploreStateDto(projection.edition, projection.revision(userId.toString()), projection.currentPlaces())
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun history(userId: UUID, revision: String, offset: Int, limit: Int, placeId: UUID? = null): ExploreHistoryDto {
        require(offset >= 0 && limit in 1..100) { "History requires a nonnegative offset and a limit from 1 to 100." }
        val projection = project(userId)
        if (projection.revision(userId.toString()) != revision) {
            throw ConflictException("Explore state changed. Refresh it before reading more history.")
        }
        val entries = projection.history(placeId?.toString()).drop(offset).take(limit + 1).toList()
        return ExploreHistoryDto(projection.edition, revision, entries.take(limit), (offset + limit).takeIf { entries.size > limit })
    }

    @Transactional
    fun mutate(
        userId: UUID,
        placeId: UUID,
        command: WantMutationDto,
        includeUndoContext: Boolean = false,
    ): WantMutationResultDto {
        val operationId = UUID.fromString(command.operationId)
        val digest = exploreDigest(sequenceOf(
            placeId.toString(), command.expectedIntentRevision, command.action.name,
            command.episodeId.orEmpty(), command.evidenceId.orEmpty(), command.clientOccurredAt.orEmpty(),
        ))
        validate(command)
        timelineLock.lock(userId)
        repository.receipt(userId, operationId)?.let {
            if (it.commandDigest != digest) throw ConflictException("Want operation ID was already used.")
            // The idempotency revision never changes. Reconstruct the transient undo context
            // only while this receipt still describes the current intent; never retain copied history.
            val current = if (includeUndoContext) project(userId, placeId.toString()) else null
            val canonical = current?.canonicalId(placeId.toString())
            val latest = current != null && canonical != null && current.intentRevision(canonical) == it.resultRevision
            val currentEpisodes = if (latest && canonical != null) current?.episodes?.get(canonical).orEmpty() else emptyList()
            val undo = if (latest && it.undoPlaceId == canonical &&
                (it.createdEpisodeId != null || it.previousEpisodeId != null)
            ) {
                val previous = it.previousEpisodeId?.let { id ->
                    currentEpisodes.firstOrNull { episode -> episode.episodeId == id && episode.closedAt != null }
                }
                if (it.previousEpisodeId == null || previous != null)
                    WantUndoContextDto(it.createdEpisodeId, previous?.copy(closedAt = null, closedTimeUncertain = false))
                else null
            } else null
            val applied = if (latest && canonical != null) {
                WantAppliedIntentDto(canonical, currentEpisodes.lastOrNull()?.takeIf { episode -> episode.closedAt == null })
            } else null
            val closed = if (latest) it.previousEpisodeId?.let { id ->
                currentEpisodes.firstOrNull { episode -> episode.episodeId == id && episode.closedAt != null }
            } else null
            return WantMutationResultDto(it.resultRevision, undo, applied, closed)
        }
        // A wish that waited offline, or comes from an old link, may hold a replaced id. Its receipt keeps the id that was sent.
        val requestedId = CuratedSightCatalogLoader.currentId(placeId).toString()
        val projection = project(userId, requestedId)
        val canonical = projection.canonicalId(requestedId)
        val canonicalId = UUID.fromString(canonical)
        val episodes = projection.episodes[canonical].orEmpty()
        if (command.action == WantAction.DELETE_HISTORY) {
            if (episodes.isEmpty()) throw NotFoundException("Want history was not found.")
        } else if (requestedId != canonical || canonical !in projection.activePlaces) {
            throw NotFoundException("Active Explore place was not found.")
        }
        if (command.expectedIntentRevision != projection.intentRevision(canonical)) {
            throw ConflictException("Want intent changed. Refresh Explore state before retrying.")
        }
        val uncertain = command.clientOccurredAt != null
        val now = clock.instant().truncatedTo(ChronoUnit.MICROS)
        val rawEpisodes = projection.rawEpisodesByPlace[canonical].orEmpty()
        val lastBoundary = rawEpisodes.maxOfOrNull { Instant.parse(it.closedAt ?: it.wantedAt) }
        val at = if (lastBoundary == null) now else maxOf(now, lastBoundary.plus(1, ChronoUnit.MICROS))
        val reversible = command.action == WantAction.SET || command.action == WantAction.CLEAR
        val previous = episodes.lastOrNull()?.takeIf { it.closedAt == null }
        val createdId = if (command.action == WantAction.SET) UUID.randomUUID() else null
        val changed = applyAction(userId, canonicalId, command, projection, episodes, at, uncertain, createdId)
        val revised = if (changed) {
            repository.advanceRevision(userId, canonicalId)
            val revisions = repository.revisions(userId)
            ExploreProjection(projection.edition, emptySet(),
                repository.canonicalPlaces(revisions.keys).mapValues { it.value.id }, emptyList(), revisions, emptyMap()).intentRevision(canonical)
        } else {
            projection.intentRevision(canonical)
        }
        repository.remember(userId, operationId, WantReceipt(
            digest, revised,
            undoPlaceId = canonical.takeIf { reversible },
            previousEpisodeId = previous?.episodeId?.takeIf { reversible && changed },
            createdEpisodeId = createdId?.toString()?.takeIf { changed },
        ))
        val undo = if (includeUndoContext && reversible && changed) {
            WantUndoContextDto(createdId?.toString(), previous)
        } else null
        val applied = if (includeUndoContext) {
            val currentId = if (!changed) previous?.episodeId else when (command.action) {
                WantAction.SET -> createdId?.toString()
                WantAction.CLEAR -> null
                WantAction.UNDO -> repository.receipt(userId, UUID.fromString(checkNotNull(command.episodeId)))?.previousEpisodeId
                else -> previous?.episodeId
            }
            WantAppliedIntentDto(canonical, currentId?.let { id ->
                checkNotNull(repository.episode(userId, id)).copy(geoEntityId = canonical)
            })
        } else null
        val closed = if (includeUndoContext && reversible && changed) previous?.episodeId?.let { id ->
            repository.episode(userId, id)?.takeIf { it.closedAt != null }?.copy(geoEntityId = canonical)
        } else null
        return WantMutationResultDto(revised, undo, applied, closed)
    }

    private fun validate(command: WantMutationDto) {
        val hasEpisode = command.episodeId != null
        val hasEvidence = command.evidenceId != null
        require(hasEpisode == (command.action in setOf(WantAction.DELETE_HISTORY, WantAction.UNDO)) && hasEvidence == (command.action == WantAction.LINK)) {
            "Want action has missing or unexpected fields."
        }
        command.episodeId?.let(UUID::fromString)
        command.evidenceId?.let(UUID::fromString)
        try {
            command.clientOccurredAt?.let(Instant::parse)
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Invalid client occurrence timestamp.")
        }
    }

    private fun applyAction(
        userId: UUID,
        placeId: UUID,
        command: WantMutationDto,
        projection: ExploreProjection,
        episodes: List<WantEpisodeDto>,
        at: Instant,
        uncertain: Boolean,
        createdId: UUID?,
    ): Boolean {
        val place = placeId.toString()
        val current = episodes.lastOrNull()?.takeIf { it.closedAt == null && place in projection.activePlaces }
        val facts = projection.evidence[place].orEmpty()
        when (command.action) {
            WantAction.SET -> {
                if (current != null && fulfilment(current, facts) == null) return false
                persistMergeBoundaries(userId, projection.rawEpisodesByPlace[place].orEmpty(), episodes)
                current?.let { repository.close(userId, it.episodeId, at, uncertain) }
                repository.create(userId, placeId, at, uncertain, checkNotNull(createdId))
            }
            WantAction.CLEAR -> {
                if (current == null) return false
                repository.close(userId, current.episodeId, at, uncertain)
            }
            WantAction.LINK, WantAction.UNLINK -> {
                val episode = current ?: throw NotFoundException("Open Want intent was not found.")
                val evidenceId = command.evidenceId
                if (evidenceId != null && facts.none { it.evidenceId == evidenceId && canLink(episode, it) }) {
                    throw NotFoundException("Qualifying fulfilment evidence was not found.")
                }
                if (episode.linkedEvidenceId == evidenceId) return false
                repository.link(userId, episode.episodeId, evidenceId)
            }
            WantAction.UNDO -> {
                val receipt = repository.receipt(userId, UUID.fromString(checkNotNull(command.episodeId)))
                    ?: throw NotFoundException("Original Want operation was not found.")
                if (receipt.undoPlaceId != place || receipt.resultRevision != projection.intentRevision(place)) {
                    throw ConflictException("The original Want operation is no longer the latest change.")
                }
                val created = receipt.createdEpisodeId
                val previous = receipt.previousEpisodeId
                if (created == null && previous == null) return false
                if (created != null && current?.episodeId != created ||
                    created == null && current != null ||
                    previous != null && episodes.none { it.episodeId == previous && it.closedAt != null }
                ) throw ConflictException("The original Want episode has changed.")
                // Remove only the episode created by the original SET, then reopen its predecessor.
                // No visit, footprint or TP is written; dates and evidence links are preserved.
                persistMergeBoundaries(userId, projection.rawEpisodesByPlace[place].orEmpty(), episodes)
                created?.let { repository.delete(userId, it) }
                previous?.let { repository.reopen(userId, it) }
            }
            WantAction.DELETE_HISTORY -> {
                val episode = episodes.firstOrNull { it.episodeId == command.episodeId }
                    ?: throw NotFoundException("Want history was not found.")
                if (episode.episodeId == current?.episodeId) {
                    throw ConflictException("Clear the current Want before deleting its history.")
                }
                persistMergeBoundaries(userId, projection.rawEpisodesByPlace[place].orEmpty(), episodes)
                repository.delete(userId, episode.episodeId)
            }
        }
        return true
    }

    private fun persistMergeBoundaries(userId: UUID, raw: List<WantEpisodeDto>, normalized: List<WantEpisodeDto>) {
        val prior = raw.associateBy { it.episodeId }
        for (episode in normalized) {
            val boundary = episode.closedAt ?: continue
            if (boundary != prior.getValue(episode.episodeId).closedAt) {
                repository.close(userId, episode.episodeId, Instant.parse(boundary), episode.closedTimeUncertain)
            }
        }
    }

    private fun project(userId: UUID, requestedPlace: String? = null): ExploreProjection {
        val snapshot = snapshots.snapshot()
        val catalogue = snapshot.places.filter { it.entityType == "ATTRACTION" || it.worldSetCodes.isNotEmpty() }
        val catalogueIds = catalogue.mapTo(hashSetOf()) { it.geoEntityId.toString() }
        val episodes = repository.episodes(userId)
        val revisions = repository.revisions(userId)
        val visited = footprint.footprint(userId).let { it.places + it.cities }
        val touched = visited.keys + episodes.map { it.geoEntityId } + revisions.keys + listOfNotNull(requestedPlace)
        val resolved = repository.canonicalPlaces(touched)
        val canon = resolved.mapValues { it.value.id }
        val active = resolved.values.filter { it.active && it.id in catalogueIds }.mapTo(hashSetOf()) { it.id }
        val historyIds = catalogueIds + episodes.map { canon[it.geoEntityId] ?: it.geoEntityId }
        val sources = visited.entries.filter { (canon[it.key] ?: it.key) in historyIds }
        val facts = sources.asSequence().flatMap { it.value.asSequence() }
        val visitIds = facts.filter { it.kind == BecauseKind.DIRECT_VISIT || it.kind == BecauseKind.PROPAGATED }
            .map { it.sourceId }.toSet()
        val stopIds = facts.filter { it.kind == BecauseKind.TRIP_STOP }.map { it.sourceId }.toSet()
        val visits = repository.visitOccurrences(userId, visitIds)
        val stops = repository.stopOccurrences(userId, stopIds)
        val evidence = sortedMapOf<String, MutableList<ExploreEvidenceDto>>()
        for ((id, paths) in sources) {
            val place = canon[id] ?: id
            for (path in paths) {
                val occurrence = occurrence(path, visits, stops) ?: continue
                evidence.getOrPut(place, ::mutableListOf).add(
                    ExploreEvidenceDto(place, occurrence.evidenceId, occurrence.kind, occurrence.precision, occurrence.startsOn, occurrence.endsOn),
                )
            }
        }
        return ExploreProjection(snapshot.version, active, canon, episodes, revisions, evidence.mapValues { (_, rows) ->
            rows.distinctBy { it.evidenceId }.sortedBy { it.evidenceId }
        })
    }

    private fun occurrence(path: Because, visits: Map<String, ExploreOccurrence>, stops: Map<String, ExploreOccurrence>) =
        when (path.kind) {
            BecauseKind.DIRECT_VISIT, BecauseKind.PROPAGATED -> visits[path.sourceId]
            BecauseKind.TRIP_STOP -> stops[path.sourceId]
            BecauseKind.ATTRACTION_ACHIEVEMENT -> {
                val day = path.occurredOn?.toString()
                ExploreOccurrence(path.sourceId, ExploreEvidenceKind.ATTRACTION_ACHIEVEMENT,
                    if (day == null) "UNKNOWN" else "EXACT_DAY", day, day)
            }
            BecauseKind.STAY_LANDING -> null
        }
}

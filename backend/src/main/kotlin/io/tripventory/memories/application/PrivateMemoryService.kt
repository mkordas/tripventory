package io.tripventory.memories.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.memories.infrastructure.jdbc.JdbcPrivateMemoryRepository
import io.tripventory.shared.api.PrivateMemoriesDto
import io.tripventory.shared.api.PrivateMemoryDto
import io.tripventory.shared.api.SavePrivateMemoryDto
import io.tripventory.shared.domain.PrivateMemoryPolicy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@Service
class PrivateMemoryService(
    private val repository: JdbcPrivateMemoryRepository,
    private val accountLock: UserTimelineLock,
    private val clock: Clock
) {
    fun list(userId: UUID) = PrivateMemoriesDto(userId.toString(), repository.read(userId, clock.instant()))

    fun get(userId: UUID, id: UUID): PrivateMemoryDto = find(userId, id, clock.instant())

    @Transactional
    fun save(userId: UUID, id: UUID, request: SavePrivateMemoryDto): PrivateMemoryDto {
        require(request.expectedVersion >= 0 && PrivateMemoryPolicy.validContent(request.content)) {
            "Invalid private memory"
        }
        accountLock.lock(userId)
        val now = clock.instant()
        val previous = if (request.expectedVersion == 0L) null else find(userId, id, now)
        if (previous != null && (previous.locked || previous.version != request.expectedVersion)) {
            throw ConflictException("Private memory is locked or has changed")
        }
        val release = when {
            request.unlockOn == null && request.unlockZone == null -> null
            previous != null && previous.unlockOn == request.unlockOn && previous.unlockZone == request.unlockZone ->
                Instant.parse(checkNotNull(previous.unlockAt))
            else -> releaseInstant(request.unlockOn, request.unlockZone, now)
        }
        if (!repository.save(userId, id, request, release)) throw ConflictException("Private memory has changed")
        return find(userId, id, now)
    }

    @Transactional
    fun delete(userId: UUID, id: UUID, expectedVersion: Long) {
        require(expectedVersion > 0) { "Invalid private memory version" }
        accountLock.lock(userId)
        val now = clock.instant()
        if (!repository.delete(userId, id, expectedVersion, now)) {
            find(userId, id, now) // Same not-found response for absent, deleted and foreign IDs.
            throw ConflictException("Private memory has changed")
        }
    }

    private fun find(userId: UUID, id: UUID, now: Instant) =
        repository.read(userId, now, id).singleOrNull() ?: throw NotFoundException("Private memory not found")
}

/** First valid local instant, including a midnight gap. Reject an entirely skipped calendar day. */
internal fun releaseInstant(day: String?, zone: String?, now: Instant): Instant {
    require(day != null && PrivateMemoryPolicy.validDay(day) && zone != null && zone in ZoneId.getAvailableZoneIds()) {
        "Invalid capsule date or time zone"
    }
    val date = LocalDate.parse(day)
    val start = date.atStartOfDay(ZoneId.of(zone))
    require(start.toLocalDate() == date && start.toInstant() > now) { "Choose a future capsule date" }
    return start.toInstant()
}

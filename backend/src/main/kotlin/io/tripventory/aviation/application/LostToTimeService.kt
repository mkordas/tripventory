package io.tripventory.aviation.application

import io.tripventory.shared.api.LostToTimeContactDto
import io.tripventory.shared.api.LostToTimeShelfDto
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

interface LostToTimeRepository {
    /** At most [limit] contacts, newest first, plus the total number of eligible contacts, from one read of the user's own flights. */
    fun contacts(userId: UUID, limit: Int): Pair<List<LostToTimeContactDto>, Int>
}

/** TV-347: the private shelf of flown endpoints at commercial airports that have since closed. Read-only; writes no visit, point or entity. */
@Service
class LostToTimeService(private val repository: LostToTimeRepository) {
    @Transactional(readOnly = true)
    fun shelf(userId: UUID): LostToTimeShelfDto {
        val (items, total) = repository.contacts(userId, LIMIT)
        return LostToTimeShelfDto(items, (total - items.size).coerceAtLeast(0))
    }

    companion object { const val LIMIT = 50 }
}

package io.tripventory.shared.offline.briefing

import io.tripventory.shared.api.AirportKnowledgeBatchItemDto
import io.tripventory.shared.api.AirportKnowledgeBatchResponseDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.WifiSpeedReportRequestDto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
data class CachedBriefingEntry(
    val iata: String,
    val airportId: String?,
    val catalogueVersion: String?,
    val language: String,
    val knowledge: AirportKnowledgeDto,
)

/** Stale-response guard key ensuring late results never overwrite a newer account, flight, language, or terminal. */
data class BriefingViewKey(
    val accountNamespace: String,
    val flightSegmentId: String?,
    val language: String,
    val terminal: String?,
    val revision: Long,
)

interface AirportBriefingLocalStore {
    suspend fun load(iata: String, language: String): CachedBriefingEntry?
    suspend fun save(entry: CachedBriefingEntry): Boolean
    suspend fun clearPrivateState(accountNamespace: String)
}

interface AirportBriefingRemoteSource {
    suspend fun fetchBatch(
        iataCodes: List<String>,
        language: String,
        includeDetails: Boolean,
        knownVersion: String?,
    ): AirportKnowledgeBatchResponseDto
}

sealed interface BriefingMutation {
    val clientMutationId: String
    data class BaggageReport(override val clientMutationId: String, val payload: BaggageCheckReportRequestDto) : BriefingMutation
    data class WifiReport(override val clientMutationId: String, val payload: WifiSpeedReportRequestDto) : BriefingMutation
    data class LoungeAccess(override val clientMutationId: String, val payload: UserLoungeAccessDto) : BriefingMutation
}

/**
 * Coordinates local-first Airport Briefing reads, bounded batch fetching, atomic cache swap,
 * stale-response rejection, and account-scoped logout cleanup without bloating `AirportSnapshotEntryDto`.
 */
class AirportBriefingSync(
    private val store: AirportBriefingLocalStore,
    private val remote: AirportBriefingRemoteSource,
) {
    private val mutex = Mutex()
    private val pendingOutbox = mutableListOf<BriefingMutation>()
    private val completedMutationIds = mutableSetOf<String>()

    /** Deduplicates [iataCodes] so a 20-flight list triggers at most one batch request. */
    suspend fun loadBatchLocalFirst(
        iataCodes: List<String>,
        language: String,
        includeDetails: Boolean = true,
    ): Map<String, AirportKnowledgeDto> = mutex.withLock {
        val unique = iataCodes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        val result = linkedMapOf<String, AirportKnowledgeDto>()
        val missing = mutableListOf<String>()
        var knownVersion: String? = null

        for (code in unique) {
            val cached = store.load(code, language)
            if (cached != null) {
                result[code] = cached.knowledge
                if (knownVersion == null) knownVersion = cached.catalogueVersion
            } else {
                missing.add(code)
            }
        }

        if (missing.isEmpty() && unique.isNotEmpty()) {
            return@withLock result
        }

        val toFetch = if (missing.isEmpty()) unique else missing
        val response = runCatching {
            remote.fetchBatch(toFetch, language, includeDetails, knownVersion)
        }.getOrNull() ?: return@withLock result

        for (item in response.items) {
            applyItemAtomically(item, language, response.catalogueVersion, result)
        }
        result
    }

    private suspend fun applyItemAtomically(
        item: AirportKnowledgeBatchItemDto,
        language: String,
        catalogueVersion: String?,
        out: MutableMap<String, AirportKnowledgeDto>,
    ) {
        val dto = item.knowledge ?: return
        if (item.status != "OK") return
        val existing = store.load(item.iata, language)
        // Refuse to overwrite a valid cached briefing with an empty response for the same airport.
        if (existing?.knowledge?.briefing != null && dto.briefing == null && dto.facts.isEmpty()) {
            out[item.iata] = existing.knowledge
            return
        }
        val entry = CachedBriefingEntry(
            iata = item.iata.uppercase(),
            airportId = dto.airportId ?: dto.briefing?.airportId,
            catalogueVersion = dto.catalogueVersion ?: catalogueVersion,
            language = language,
            knowledge = dto,
        )
        if (store.save(entry)) {
            out[item.iata.uppercase()] = dto
        } else if (existing != null) {
            out[item.iata.uppercase()] = existing.knowledge
        }
    }

    /** Returns true only if the completed response still belongs to the active UI view key. */
    fun shouldApplyResponse(requestKey: BriefingViewKey, activeKey: BriefingViewKey): Boolean =
        requestKey == activeKey

    /** Queues an offline mutation idempotently by [BriefingMutation.clientMutationId]. */
    suspend fun enqueue(mutation: BriefingMutation) = mutex.withLock {
        if (mutation.clientMutationId in completedMutationIds) return@withLock
        if (pendingOutbox.none { it.clientMutationId == mutation.clientMutationId }) {
            pendingOutbox.add(mutation)
        }
    }

    suspend fun flushOutbox(sender: suspend (BriefingMutation) -> Boolean): Int = mutex.withLock {
        var sent = 0
        val iter = pendingOutbox.iterator()
        while (iter.hasNext()) {
            val m = iter.next()
            if (m.clientMutationId in completedMutationIds) {
                iter.remove()
                continue
            }
            if (runCatching { sender(m) }.getOrDefault(false)) {
                completedMutationIds.add(m.clientMutationId)
                iter.remove()
                sent++
            }
        }
        sent
    }

    suspend fun pendingCount(): Int = mutex.withLock { pendingOutbox.size }

    /** Clears all private state & queued mutations on logout. Shared public catalogue remains usable. */
    suspend fun onLogout(accountNamespace: String) = mutex.withLock {
        pendingOutbox.clear()
        completedMutationIds.clear()
        store.clearPrivateState(accountNamespace)
    }
}

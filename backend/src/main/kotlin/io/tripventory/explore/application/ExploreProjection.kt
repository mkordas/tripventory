package io.tripventory.explore.application

import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.ExploreHistoryEntryDto
import io.tripventory.shared.api.ExplorePlaceStateDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.WantEpisodeDto
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.HexFormat

internal class ExploreProjection(
    val edition: String,
    val activePlaces: Set<String>,
    private val canonicalIds: Map<String, String>,
    private val rawEpisodes: List<WantEpisodeDto>,
    private val revisions: Map<String, Long>,
    val evidence: Map<String, List<ExploreEvidenceDto>>,
) {
    private val revisionsByPlace = revisions.entries.groupBy { canonicalId(it.key) }
    val rawEpisodesByPlace = rawEpisodes.groupBy { canonicalId(it.geoEntityId) }
    val episodes = rawEpisodesByPlace.mapValues { (placeId, rows) -> normalizeEpisodes(placeId, rows) }

    fun canonicalId(placeId: String): String = canonicalIds[placeId] ?: placeId

    fun intentRevision(placeId: String): String {
        val place = canonicalId(placeId)
        val rows = revisionsByPlace[place].orEmpty()
        if (rows.isEmpty()) return "0"
        return exploreDigest(sequenceOf(place) + rows.asSequence().sortedBy { it.key }.map { "${it.key}:${it.value}" })
    }

    fun revision(owner: String): String = exploreDigest(sequence {
        yield(owner)
        yield(edition)
        activePlaces.sorted().forEach { yield("active:$it") }
        revisions.forEach { (id, value) -> yield("revision:$id:${canonicalId(id)}:$value") }
        episodes.values.flatten().forEach { yield(it.toString()) }
        evidence.values.flatten().forEach { yield(it.toString()) }
    })

    fun currentPlaces(): List<ExplorePlaceStateDto> =
        (revisionsByPlace.keys + episodes.keys + evidence.keys).asSequence()
            .filter { it in activePlaces }
            .sorted().map(::currentPlace).toList()

    private fun currentPlace(placeId: String): ExplorePlaceStateDto {
        val facts = evidence[placeId].orEmpty()
        val intent = episodes[placeId]?.lastOrNull()?.takeIf { it.closedAt == null }
        val fulfilled = intent?.let { fulfilment(it, facts) }
        val hasOpenWant = intent != null && fulfilled == null
        val status = when {
            hasOpenWant && facts.isNotEmpty() -> ExplorePlaceStatus.GO_AGAIN
            hasOpenWant -> ExplorePlaceStatus.WANT
            facts.isNotEmpty() -> ExplorePlaceStatus.INKED
            else -> ExplorePlaceStatus.GHOST
        }
        return ExplorePlaceStateDto(placeId, status, intentRevision(placeId), facts.size, facts.take(2), intent, fulfilled)
    }

    fun history(placeId: String? = null): Sequence<ExploreHistoryEntryDto> = sequence {
        for (place in (evidence.keys + episodes.keys).filter { placeId == null || it == canonicalId(placeId) }.sorted()) {
            val facts = evidence[place].orEmpty()
            val index = FulfilmentIndex(facts)
            for (record in facts) yield(ExploreHistoryEntryDto(evidence = record))
            for (episode in episodes[place].orEmpty()) {
                yield(ExploreHistoryEntryDto(intent = episode, fulfilledBy = index.forEpisode(episode)))
            }
        }
    }
}

internal fun normalizeEpisodes(placeId: String, episodes: List<WantEpisodeDto>): List<WantEpisodeDto> {
    val ordered = episodes.sortedWith(compareBy({ Instant.parse(it.wantedAt) }, { it.episodeId }))
    return ordered.mapIndexed { index, episode ->
        val next = ordered.getOrNull(index + 1)
        if (next != null && (episode.closedAt == null || Instant.parse(episode.closedAt) > Instant.parse(next.wantedAt))) {
            episode.copy(geoEntityId = placeId, closedAt = next.wantedAt, closedTimeUncertain = next.wantedTimeUncertain)
        } else {
            episode.copy(geoEntityId = placeId)
        }
    }
}

internal fun fulfilment(episode: WantEpisodeDto, facts: List<ExploreEvidenceDto>): ExploreEvidenceDto? =
    FulfilmentIndex(facts).forEpisode(episode)

internal fun canLink(episode: WantEpisodeDto, evidence: ExploreEvidenceDto): Boolean {
    if (evidence.kind == ExploreEvidenceKind.ATTRACTION_ACHIEVEMENT) return false
    val first = evidence.startsOn?.let(LocalDate::parse) ?: return true
    val last = evidence.endsOn?.let(LocalDate::parse) ?: return true
    val after = civilDate(episode.wantedAt, ZoneOffset.MIN)
    val before = episode.closedAt?.let { civilDate(it, ZoneOffset.MAX) }
    return last >= after && (before == null || first <= before)
}

/** Date-only evidence cannot establish order within an intent boundary day. */
private fun civilDate(at: String, offset: ZoneOffset): LocalDate = Instant.parse(at).atOffset(offset).toLocalDate()

private class FulfilmentIndex(facts: List<ExploreEvidenceDto>) {
    private val byId = facts.filter { it.kind != ExploreEvidenceKind.ATTRACTION_ACHIEVEMENT }.associateBy { it.evidenceId }
    private val dated = byId.values.filter { it.startsOn != null && it.endsOn != null }
        .sortedWith(compareBy({ it.startsOn }, { it.endsOn }, { it.evidenceId }))

    fun forEpisode(episode: WantEpisodeDto): ExploreEvidenceDto? {
        episode.linkedEvidenceId?.let(byId::get)?.takeIf { canLink(episode, it) }?.let { return it }
        val after = civilDate(episode.wantedAt, ZoneOffset.MAX).toString()
        val before = episode.closedAt?.let { civilDate(it, ZoneOffset.MIN).toString() }
        val search = dated.binarySearch { if (checkNotNull(it.startsOn) <= after) -1 else 1 }
        for (index in (-search - 1) until dated.size) {
            val fact = dated[index]
            if (before == null) return fact
            if (checkNotNull(fact.startsOn) >= before) return null
            if (checkNotNull(fact.endsOn) < before) return fact
        }
        return null
    }
}

internal fun exploreDigest(parts: Sequence<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val length = ByteBuffer.allocate(Int.SIZE_BYTES)
    for (part in parts) {
        val bytes = part.toByteArray(Charsets.UTF_8)
        length.putInt(0, bytes.size)
        digest.update(length.array())
        digest.update(bytes)
    }
    return HexFormat.of().formatHex(digest.digest())
}

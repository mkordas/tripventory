package io.tripventory.compose.imports

import io.tripventory.compose.countryprofile.HomeChoice
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryHistoryEntryDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryHistoryResultDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.StageCountryHistoryResponseDto
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import io.tripventory.compose.CountryPreferencesOfflinePayload
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MEMORY = "COUNTRY_MEMORY"
internal const val MANUAL = "COUNTRY_MANUAL_MARKING"
internal val CountryHistoryProposalDto.local get() = id.startsWith("local:")

@Serializable
internal data class MemoryDate(val precision: String, val startsOn: String?, val endsOn: String?)

@Serializable
internal data class ReviewedMemory(
    val proposalId: String?,
    val countryId: String?,
    val mapKey: String?,
    val date: MemoryDate
)

@Serializable
internal data class MemoryAction(val action: String, val rows: List<ReviewedMemory>, val edit: MemoryDate? = null)

@Serializable
internal data class MemoryPayload(
    val countryMemory: MemoryAction? = null,
    val manualMarking: Boolean? = null,
    // Keep a local recovery copy until acknowledgement. Stripped before transmission.
    val deviceRows: List<CountryHistoryProposalDto> = emptyList()
)

internal fun CountryHistoryProposalDto.reviewed(): ReviewedMemory = ReviewedMemory(
    proposalId = id.takeUnless { local },
    countryId = country.id.takeUnless { it.startsWith("map:") },
    mapKey = country.id.takeIf { it.startsWith("map:") }?.removePrefix("map:"),
    date = MemoryDate(precision, startsOn, endsOn)
)

internal fun List<PendingMutation>.memoryPayloads() = filter { streamOf(it) == MutationStream.PREFS }
    .takeWhile { it.state == MutationState.PENDING }.mapNotNull { item ->
        when (item.mutationType) {
            MEMORY, MANUAL -> Json.decodeFromString<MemoryPayload>(item.payloadJson)
            "COUNTRY_PREFERENCES_UPDATE" -> Json.decodeFromString<CountryPreferencesOfflinePayload>(item.payloadJson)
                .countryPreferences.allowManualCountryMarking?.let { MemoryPayload(manualMarking = it) }
            else -> null
        }
    }

internal fun List<PendingMutation>.memoryBlocked() = any {
    streamOf(it) == MutationStream.PREFS && it.state == MutationState.CONFLICT
}

internal fun List<PendingMutation>.rejectedDrafts() = filter {
    it.mutationType == MEMORY && it.state == MutationState.CONFLICT
}.flatMap { Json.decodeFromString<MemoryPayload>(it.payloadJson).deviceRows }.filter { it.local }

/** Preserve device-only drafts and overlay ordered pending edits on a server read. */
internal fun mergeMemories(
    remote: List<CountryHistoryProposalDto>,
    saved: List<CountryHistoryProposalDto>,
    queued: List<MemoryPayload>
): List<CountryHistoryProposalDto> {
    val rows = (remote + saved.filter { it.local }).associateBy { it.id }.toMutableMap()
    queued.flatMap { it.deviceRows }.filter { it.local }.forEach { rows.remove(it.id) }
    queued.mapNotNull { it.countryMemory }.forEach { command ->
        for (reviewed in command.rows) {
            val row = reviewed.proposalId?.let(rows::get) ?: continue
            if (row.reviewed() != reviewed) continue
            val date = command.edit
            if (command.action == "EDIT" && date != null) {
                rows[row.id] = row.copy(precision = date.precision, startsOn = date.startsOn, endsOn = date.endsOn)
            } else if (command.action == "CONFIRM" || command.action == "DISMISS") rows.remove(row.id)
        }
    }
    return rows.values.toList()
}

internal data class LocalStage(
    val response: StageCountryHistoryResponseDto,
    val pending: List<CountryHistoryProposalDto>
)

/** Only exact public names/codes or an explicit candidate choice can stage a local visit. */
internal fun stageLocalMemories(
    entries: List<CountryHistoryEntryDto>,
    directory: List<HomeChoice>,
    progress: CountryProgressDto?,
    pending: List<CountryHistoryProposalDto>,
    nextId: () -> String
): LocalStage {
    val byKey = progress?.countries.orEmpty().associateBy { it.mapKey }
    val included = progress?.categoryProgress.orEmpty().filter { it.included }.map { it.code }.toSet()
    val options = directory.map { country ->
        val item = byKey[country.key]
        val id = item?.geoEntityId?.takeUnless { it.startsWith("offline:") } ?: "map:${country.key}"
        val aliases = (country.countryNames + country.iso + country.key.takeIf { it.length == 3 }.orEmpty())
            .filter { it.isNotBlank() }.map { it.lowercase() }
        CountryCandidateDto(id, country.name, country.iso.ifBlank { null }) to aliases
    }.ifEmpty {
        byKey.values.map { item ->
            CountryCandidateDto(item.geoEntityId, item.name, item.isoAlpha2) to
                listOfNotNull(item.name, item.isoAlpha2, item.isoAlpha3).map { it.lowercase() }
        }
    }
    val rows = pending.toMutableList()
    val results = entries.mapIndexed { index, entry ->
        val name = entry.name.orEmpty().trim().lowercase()
        val candidates = options.filter { (candidate, aliases) ->
            if (entry.countryId != null) candidate.id == entry.countryId
            else name.isNotEmpty() && aliases.any { it == name || it.startsWith("$name - ") }
        }.map { it.first }
        val country = candidates.singleOrNull()
        val item = byKey.values.firstOrNull { it.geoEntityId == country?.id }
        when {
            candidates.isEmpty() -> CountryHistoryResultDto(index, "UNMATCHED")
            country == null -> CountryHistoryResultDto(index, "AMBIGUOUS", candidates = candidates)
            item != null && included.isNotEmpty() && item.categoryCodes.isNotEmpty() && !item.counts(included) ->
                CountryHistoryResultDto(index, "OUTSIDE_LENS", country = country)
            rows.any { it.country.id == country.id && (entry.precision == "UNKNOWN" ||
                it.precision == entry.precision && it.startsOn == entry.startsOn && it.endsOn == entry.endsOn) } ->
                CountryHistoryResultDto(index, "DUPLICATE", country = country)
            else -> {
                val id = "local:" + nextId()
                rows += CountryHistoryProposalDto(id, country, entry.precision, entry.startsOn, entry.endsOn)
                CountryHistoryResultDto(index, "STAGED", id, country)
            }
        }
    }
    return LocalStage(StageCountryHistoryResponseDto(results), rows)
}

internal fun CountryProgressDto.withConfirmedMemories(rows: List<CountryHistoryProposalDto>): CountryProgressDto {
    val included = categoryProgress.filter { it.included }.mapTo(hashSetOf()) { it.code }
    val added = mutableSetOf<String>()
    val updated = countries.map { country ->
        val matches = rows.filter { it.country.id == country.geoEntityId || it.country.id == "map:${country.mapKey}" }
        if (matches.isEmpty()) country else {
            if (!country.visited) added += country.geoEntityId
            val latest = (matches.mapNotNull { it.endsOn } + listOfNotNull(country.lastVisitedOn)).maxOrNull()
            country.copy(visited = true, lastVisitedOn = latest)
        }
    }
    val newCountries = updated.filter { it.geoEntityId in added }
    return copy(countries = updated, visitedCount = visitedCount + newCountries.count { it.counts(included) },
        categoryProgress = categoryProgress.map { category ->
            category.copy(visitedCount = category.visitedCount + newCountries.count { category.code in it.categoryCodes })
        })
}

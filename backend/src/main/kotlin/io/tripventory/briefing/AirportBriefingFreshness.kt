package io.tripventory.briefing

import io.tripventory.shared.api.AirportBriefingDto
import io.tripventory.shared.api.BriefingEvidenceDto
import java.net.URI
import java.time.LocalDate

/** Current practical guidance must have dated, attributable evidence. Retain the source record for audit and other catalogue uses. */
internal fun AirportBriefingDto.currentVerifiedDetails(today: LocalDate): AirportBriefingDto {
    val byId = evidence.groupBy(BriefingEvidenceDto::id)
    fun parse(value: String): LocalDate? = runCatching { LocalDate.parse(value) }.getOrNull()
    fun interval(from: String?, to: String?): Boolean =
        (from == null || parse(from)?.let { it <= today } == true) &&
            (to == null || parse(to)?.let { today <= it } == true)
    fun current(item: BriefingEvidenceDto): Boolean {
        val url = runCatching { URI(item.url) }.getOrNull() ?: return false
        return url.scheme.equals("https", true) && !url.host.isNullOrBlank() && url.rawUserInfo == null &&
            parse(item.verifiedOn)?.let { it <= today } == true &&
            interval(item.validFrom, item.validTo) && parse(item.reviewDue ?: return false)?.let { today <= it } == true
    }
    fun backed(ids: List<String>): Boolean = ids.isNotEmpty() && ids.all { id ->
        byId[id]?.singleOrNull()?.let(::current) == true
    }
    return copy(
        claims = claims.filter {
            backed(it.evidenceIds) && interval(it.validFrom, it.validTo) &&
                (it.reviewDue?.let { due -> parse(due)?.let { today <= it } == true } ?: true)
        },
        securityRules = securityRules.filter { backed(it.evidenceIds) && interval(it.validFrom, it.validTo) },
        terminalTransfers = terminalTransfers.filter { backed(it.evidenceIds) },
        loungeProfiles = loungeProfiles.filter { backed(it.evidenceIds) },
        wifiNetworks = wifiNetworks.filter { backed(it.evidenceIds) },
    )
}

/** Legacy catalogue claims attest named fields, not every field on their subject. */
internal fun AirportBriefingDto.verifiedClaimFields(subjectId: String): Set<String> =
    claims.asSequence().filter { it.subjectId == subjectId }.flatMap { it.fields.asSequence() }.toSet()

internal fun AirportBriefingDto.verifiedClaimSources(subjectId: String, fields: Set<String>): List<String> =
    claims.asSequence().filter { it.subjectId == subjectId && it.fields.any(fields::contains) }
        .flatMap { it.evidenceIds.asSequence() }.distinct().toList()

package io.tripventory.compose

import io.tripventory.shared.api.FlightQualityIssueDto
import io.tripventory.shared.api.FlightQualityProposedCorrectionDto
import io.tripventory.shared.domain.FlightQualityDetailCode
import io.tripventory.shared.domain.FlightQualityProposalCode
import io.tripventory.shared.domain.FlightQualityRuleId

/** Pure localization and formatting helpers for TV-040 flight data quality inbox items. */
object FlightQualityInboxLogic {
    fun localizedRuleLabel(strings: UiStrings, ruleId: String): String = when (ruleId) {
        FlightQualityRuleId.MISSING_AIRPORT.name -> strings.text(UiTextAviation.QUALITY_INBOX_RULE_MISSING_AIRPORT)
        FlightQualityRuleId.IMPOSSIBLE_DURATION.name -> strings.text(UiTextAviation.QUALITY_INBOX_RULE_IMPOSSIBLE_DURATION)
        FlightQualityRuleId.AMBIGUOUS_ZONE.name -> strings.text(UiTextAviation.QUALITY_INBOX_RULE_AMBIGUOUS_ZONE)
        FlightQualityRuleId.UNCONFIRMED_IMPORT.name -> strings.text(UiTextAviation.QUALITY_INBOX_RULE_UNCONFIRMED_IMPORT)
        else -> ruleId
    }

    fun localizedDetail(strings: UiStrings, issue: FlightQualityIssueDto): String =
        localizedDetail(strings, issue.detailCode, issue.detailArgs)

    fun localizedDetail(strings: UiStrings, detailCode: String, args: List<String>): String = when (detailCode) {
            FlightQualityDetailCode.AIRPORT_MISSING_COORDINATES ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_AIRPORT_MISSING_COORDINATES, args.getOrElse(0) { "?" })
            FlightQualityDetailCode.AIRPORT_MISSING_IATA ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_AIRPORT_MISSING_IATA, args.getOrElse(0) { "?" })
            FlightQualityDetailCode.AIRPORT_DEPRECATED ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_AIRPORT_DEPRECATED, args.getOrElse(0) { "?" })
            FlightQualityDetailCode.CSV_UNKNOWN_AIRPORT ->
                strings.text(
                    UiTextAviation.QUALITY_INBOX_DETAIL_CSV_UNKNOWN_AIRPORT,
                    args.getOrElse(0) { "?" },
                    args.getOrElse(1) { "?" }
                )
            FlightQualityDetailCode.DURATION_TOO_SHORT ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_DURATION_TOO_SHORT, args.getOrElse(0) { "0" })
            FlightQualityDetailCode.DURATION_TOO_LONG ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_DURATION_TOO_LONG, args.getOrElse(0) { "0" })
            FlightQualityDetailCode.SPEED_IMPLAUSIBLE ->
                strings.text(
                    UiTextAviation.QUALITY_INBOX_DETAIL_SPEED_IMPLAUSIBLE,
                    args.getOrElse(0) { "0" },
                    args.getOrElse(1) { "0" },
                    args.getOrElse(2) { "0" }
                )
            FlightQualityDetailCode.CSV_INVALID_ROUTE_TIME ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_CSV_INVALID_ROUTE_TIME, args.getOrElse(0) { "?" })
            FlightQualityDetailCode.GENERIC_UTC_ZONE ->
                strings.text(
                    UiTextAviation.QUALITY_INBOX_DETAIL_GENERIC_UTC_ZONE,
                    args.getOrElse(0) { "UTC" },
                    args.getOrElse(1) { "?" }
                )
            FlightQualityDetailCode.ZONE_MISMATCH ->
                strings.text(
                    UiTextAviation.QUALITY_INBOX_DETAIL_ZONE_MISMATCH,
                    args.getOrElse(0) { "?" },
                    args.getOrElse(1) { "?" }
                )
            FlightQualityDetailCode.DST_OVERLAP ->
                strings.text(
                    UiTextAviation.QUALITY_INBOX_DETAIL_DST_OVERLAP,
                    args.getOrElse(0) { "?" },
                    args.getOrElse(1) { "?" }
                )
            FlightQualityDetailCode.CSV_INVALID_TIME_ZONE ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_CSV_INVALID_TIME_ZONE, args.getOrElse(0) { "?" })
            FlightQualityDetailCode.UNCONFIRMED_CSV_FLIGHT ->
                strings.text(UiTextAviation.QUALITY_INBOX_DETAIL_UNCONFIRMED_CSV_FLIGHT, args.getOrElse(0) { "?" })
            else -> detailCode
        }

    fun localizedProposal(strings: UiStrings, proposal: FlightQualityProposedCorrectionDto): String {
        val summary = when (proposal.summaryCode) {
            FlightQualityProposalCode.CONFIRM_AS_COMPLETED ->
                strings.text(UiTextAviation.QUALITY_INBOX_PROPOSAL_CONFIRM_COMPLETED)
            FlightQualityProposalCode.CONFIRM_AS_PLANNED ->
                strings.text(UiTextAviation.QUALITY_INBOX_PROPOSAL_CONFIRM_PLANNED)
            FlightQualityProposalCode.ALIGN_AIRPORT_TIME_ZONE ->
                strings.text(UiTextAviation.QUALITY_INBOX_PROPOSAL_ALIGN_ZONE)
            else -> proposal.summaryCode
        }
        return strings.text(UiTextAviation.QUALITY_INBOX_PROPOSED_LABEL, summary)
    }

    fun issueHeadline(strings: UiStrings, issue: FlightQualityIssueDto): String {
        val parts = buildList {
            issue.flightNumber?.takeIf(String::isNotBlank)?.let(::add)
            if (!issue.originIata.isNullOrBlank() || !issue.destinationIata.isNullOrBlank()) {
                add("${issue.originIata ?: "?"} → ${issue.destinationIata ?: "?"}")
            }
            issue.departureLocal?.takeIf(String::isNotBlank)?.let { add(strings.dateTime(it)) }
            if (isEmpty() && issue.csvRowNumber != null) {
                add("CSV #${issue.csvRowNumber}")
            }
        }
        return parts.joinToString(" · ").ifBlank { localizedRuleLabel(strings, issue.ruleId) }
    }
}

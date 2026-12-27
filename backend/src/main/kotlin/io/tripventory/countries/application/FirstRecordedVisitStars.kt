package io.tripventory.countries.application

import io.tripventory.shared.domain.analytics.AnalyticsEntityItem
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.shared.domain.footprint.EvidenceSourceKind

/**
 * First recorded visit stars (`TV-1139`): a trip stop or stay landing is starred when it sits in the
 * country's joint earliest supported interval under [TravelAnalytics] New. Undated evidence is not a
 * veto and cannot earn a dated star. Overlapping coarse records may share the star.
 */
internal object FirstRecordedVisitStars {
    data class CountryStars(val stopIds: Set<String>, val flightIds: Set<String>)

    fun byCountry(evidence: List<AnalyticsEvidence>): Map<String, CountryStars> =
        evidence.filter { it.kind == AnalyticsKind.COUNTRY }
            .groupBy { it.entityId }
            .mapNotNull { (countryId, items) ->
                stars(items)?.takeIf { it.stopIds.isNotEmpty() || it.flightIds.isNotEmpty() }?.let { countryId to it }
            }
            .toMap()

    private fun stars(evidence: List<AnalyticsEvidence>): CountryStars? {
        val dated = evidence.filter { it.span != null }
        if (dated.isEmpty()) return null
        val candidates = dated.filter { item ->
            dated.none { other -> other.span!!.end < item.span!!.start }
        }
        if (candidates.isEmpty()) return null
        val period = AnalyticsPeriod.Range(
            candidates.minOf { it.span!!.start },
            candidates.maxOf { it.span!!.end },
        )
        val newInJointInterval = TravelAnalytics.items(
            AnalyticsFacts(evidence = evidence),
            period,
            AnalyticsKind.COUNTRY,
            AnalyticsStatus.NEW,
        ).filterIsInstance<AnalyticsEntityItem>().any { it.entityId == evidence.first().entityId }
        if (!newInJointInterval) return null
        return CountryStars(
            stopIds = candidates.filter { it.source.factKind == EvidenceSourceKind.TRIP_STOP }.mapTo(linkedSetOf()) { it.source.id },
            flightIds = candidates.filter { it.source.factKind == EvidenceSourceKind.FLIGHT }.mapTo(linkedSetOf()) { it.source.id },
        )
    }
}

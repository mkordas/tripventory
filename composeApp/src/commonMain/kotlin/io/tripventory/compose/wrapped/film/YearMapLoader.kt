package io.tripventory.compose.wrapped.film

import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.globe.isoFlagEmoji
import io.tripventory.shared.api.TravelAnalyticsItemDto
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.shared.domain.wrapped.YearMapEvidence
import io.tripventory.shared.domain.wrapped.YearMapHistory
import io.tripventory.shared.domain.wrapped.YearMapPlanner
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * The countries of [year] under the same rules as the annual cards: the server's analytics decide what a visit is, which year it
 * belongs to and whether it was the first. Four lists are read, never one request for each country.
 */
internal suspend fun loadYearMap(api: TravelDataApi, year: Int, currentYear: Int): YearMapHistory = coroutineScope {
    val listed = async { api.countriesProgress().countries.associateBy { it.geoEntityId } }
    val inYear = async { countryRows(api, TravelAnalyticsPeriodRequest(year = year)) }
    val before = async { countryRows(api, TravelAnalyticsPeriodRequest(from = "1900-01-01", to = "${year - 1}-12-31")) }
    val lifetime = async { countryRows(api, TravelAnalyticsPeriodRequest()) }
    val countries = listed.await()
    fun List<TravelAnalyticsItemDto>.evidence() = map { row ->
        // A country that the map does not know would make the figures and the picture disagree, so there is no film then.
        val country = checkNotNull(countries[row.entityId]) { "Unlisted country" }
        YearMapEvidence(country.mapKey, row.status, country.flagEmoji ?: isoFlagEmoji(country.mapKey), row.firstDay, row.lastDay, row.stays ?: 0,
            coarse = row.staysAtLeast == true, undatedSource = row.unknownReason == "UNDATED_SOURCE",
            visits = row.visits.orEmpty().map { it.from })
    }
    val all = lifetime.await()
    val rows = inYear.await()
    // Coming home after each journey is no further visit. Without an answer the home country is treated like the others.
    val home = if (rows.none { (it.visits?.size ?: 0) > 1 }) null else cancellableRunCatching { api.getTravellerSettings() }.getOrNull()?.homeCountryKey
        ?.let { key -> listed.await().values.firstOrNull { it.mapKey.equals(key, true) || it.isoAlpha2.equals(key, true) }?.mapKey }
    YearMapPlanner.plan(
        year, rows.evidence(), before.await().evidence(), undated = all.filter { it.firstDay == null }.evidence(),
        ongoing = year >= currentYear, home = home,
    )
}

private const val PAGE = 100
private const val MOST_PAGES = 5

private suspend fun countryRows(api: TravelDataApi, period: TravelAnalyticsPeriodRequest): List<TravelAnalyticsItemDto> {
    val rows = ArrayList<TravelAnalyticsItemDto>()
    var cursor: String? = null
    repeat(MOST_PAGES) {
        val page = api.travelAnalyticsItems(period, "COUNTRY", "ALL", cursor, PAGE) ?: error("The countries could not be read")
        rows += page.items
        cursor = page.nextCursor ?: return rows
    }
    error("Too many countries")
}

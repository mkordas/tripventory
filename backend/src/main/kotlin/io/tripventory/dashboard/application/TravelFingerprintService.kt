package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryEvidenceReader
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.shared.api.TravelFingerprintCountryDto
import io.tripventory.shared.api.TravelFingerprintDto
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.shared.domain.fingerprint.DiscoveryOrder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * The all-time countries of the Overview, in order of discovery. It uses the same evidence, counting choices and
 * catalogue read as [OverviewStatsService], so the two can never disagree about a country.
 */
@Service
class TravelFingerprintService(
    private val countries: CountryCatalogService,
    private val countryEvidence: CountryEvidenceReader,
    private val analytics: TravelAnalyticsFactsLoader,
    achievements: AchievementManifest,
) {
    /** The steps of the existing territory ladder, so that a milestone here is one there too. */
    private val steps = achievements.families.single { it.id == "iso249" }.tiers.mapTo(hashSetOf()) { it.threshold }
    private val continents by lazy { ContinentCatalogLoader.loadResource() }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun read(userId: UUID, acceptLanguage: String?): TravelFingerprintDto {
        val (options, flights) = countries.overviewFlights(userId)
        val evidence = countryEvidence.read(userId, options, flights.landings)
        val rows = TravelAnalytics.countryOverview(AnalyticsFacts(evidence = evidence), AnalyticsPeriod.Lifetime)
        val visited = countries.overviewCountries(
            userId, acceptLanguage, options, flights.landings, rows.keys.mapTo(hashSetOf(), UUID::fromString),
            includeStoredVisits = false, readLifetimeLastVisit = false,
        ).countries.associateBy { it.geoEntityId.toString() }
        var territories = 0
        return TravelFingerprintDto(
            countries = DiscoveryOrder.of(evidence, visited.keys).map { found ->
                val country = visited.getValue(found.entityId)
                val row = rows.getValue(found.entityId)
                if (country.isoAlpha3 != null) territories++
                TravelFingerprintCountryDto(
                    geoEntityId = found.entityId, name = country.name, mapKey = country.mapKey,
                    isoAlpha2 = country.isoAlpha2, isoAlpha3 = country.isoAlpha3,
                    flagEmoji = country.flagEmoji, flagAssetKey = country.flagAssetKey,
                    continent = country.isoAlpha3?.let { continents.assignmentOf(it)?.productContinent?.name },
                    firstFrom = found.from?.toString(), firstUntil = found.until?.toString(),
                    orderCertain = found.orderCertain, earlierPossible = found.earlierPossible,
                    visits = row.stays, visitsAtLeast = row.staysAtLeast,
                    milestone = territories.takeIf { country.isoAlpha3 != null && it in steps },
                )
            },
            countingVersion = analytics.countingVersion(userId),
        )
    }
}

package io.tripventory.countries.application

import io.tripventory.common.UserTimelineLock
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.footprint.application.FootprintProjection
import io.tripventory.footprint.application.CollectionVisitedProjection
import io.tripventory.footprint.application.CountrySourceProjection
import io.tripventory.footprint.application.groupedCountryFacts
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import org.springframework.transaction.annotation.Isolation
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

 data class CountryCategoryProgress(
    val code: String,
    val nameKey: String,
    val descriptionKey: String,
    val totalCount: Int,
    val visitedCount: Int,
    val included: Boolean
)

data class CountryItem(
    val geoEntityId: UUID,
    val name: String,
    val isoAlpha2: String?,
    val isoAlpha3: String?,
    val mapKey: String,
    val flagEmoji: String?,
    val flagAssetKey: String?,
    val mapLatitude: Double?,
    val mapLongitude: Double?,
    val categoryCodes: List<String>,
    val visited: Boolean,
    val lastVisitedOn: String?,
    /** Switching any of these categories on removes this entry from the list (for example England etc. replace the United Kingdom). */
    val replacedByCategories: List<String> = emptyList(),
    /** Estimated international tourist arrivals per year (rounded catalogue estimate); null when unknown. */
    val annualVisitors: Long? = null,
    val population: Long? = null,
    val safetyLevel: Int? = null,
    /** ISO alpha-2 of the country this dependent territory belongs to; null for countries and when unknown. */
    val dependentOfIso: String? = null
) {
    /** Whether this entry is part of the list when [included] categories are switched on. */
    fun counts(included: Set<String>): Boolean = categoryCodes.any(included::contains) && replacedByCategories.none(included::contains)
}

data class CountryProgress(
    val visitedCount: Int,
    val categoryProgress: List<CountryCategoryProgress>,
    val countries: List<CountryItem>,
    val countWesternSaharaCityVisits: Boolean,
    val countIntegralOverseasInSovereign: Boolean = false,
    val transitThresholdMinutes: Int = DEFAULT_TRANSIT_THRESHOLD_MINUTES,
    val allowManualCountryMarking: Boolean = false
)

const val DEFAULT_TRANSIT_THRESHOLD_MINUTES = 360
const val MAX_AIRPORT_CONTACT_PAGE_SIZE = 100
private const val WESTERN_SAHARA_ISO = "EH"

/** A country the user reached for the first time on a road trip; [isoAlpha2] is null for a catalogue entry without one. */
data class FirstTimeCountry(val isoAlpha2: String?, val name: String)

/** One completed landing and whether the stay after it reaches the transit limit (so its country counts). */
data class FlightLanding(
    val flightId: UUID,
    val flightNumber: String,
    val originIata: String?,
    val destinationIata: String?,
    val countryId: UUID,
    val countryName: String,
    val countryIsoAlpha2: String?,
    val arrivedOn: String,
    /** Minutes between landing and the next flight leaving the same airport; null when no onward flight from it follows. */
    val stayMinutes: Long?,
    val counted: Boolean,
    /** COUNT or TRANSIT when the user overrode the rule for this landing, otherwise null. */
    val overrideMode: String? = null,
    /** The user's transit limit used for this decision, in minutes. */
    val transitThresholdMinutes: Int = DEFAULT_TRANSIT_THRESHOLD_MINUTES,
    /** The constituent unit the airport sits in (England, Saba, ...) when its ISO country is split; null otherwise. */
    val constituentId: UUID? = null,
    val constituentName: String? = null,
    /** The country's key in the localized territory names, so a client can show its name in the user's language. */
    val countryMapKey: String? = null
) {
    /** Every country entry this landing can count for: the ISO country and, when there is one, its constituent. */
    val countryEntityIds: Set<UUID> get() = setOfNotNull(countryId, constituentId)
}

fun interface VisitedCountryCounter {
    fun visitedCount(userId: UUID): Int
}

@Service
class CountryCatalogService(
    private val repository: CountryCatalogRepository,
    private val countryEvidence: CountryEvidenceReader,
    private val timelineLock: UserTimelineLock,
) : VisitedCountryCounter {
    private fun loadCountingOptions(userId: UUID): CountryCountingOptions = repository.findCountingOptions(userId) ?: CountryCountingOptions()

    /**
     * Every completed or diverted landing with its stay and whether it counts, using the same rule as the country count
     * (the country visit projection). Used to explain why a country counts and what a new flight changes.
     */
    @Transactional(readOnly = true)
    fun flightLandings(userId: UUID): List<FlightLanding> {
        val threshold = loadCountingOptions(userId).transitThresholdMinutes
        return repository.findFlightLandings(userId, threshold)
    }

    /** Project only the requested owned landing, keeping the complete onward-flight context. */
    @Transactional(readOnly = true)
    fun flightLanding(userId: UUID, flightId: UUID): FlightLanding? =
        repository.findFlightLanding(userId, flightId, loadCountingOptions(userId).transitThresholdMinutes)

    /** Whether the user may mark a country as visited by hand (profile setting, off by default). */
    fun setManualMarking(userId: UUID, enabled: Boolean) {
        repository.upsertCountingOptions(userId, loadCountingOptions(userId).copy(allowManualCountryMarking = enabled))
    }

    fun allowsManualCountryMarking(userId: UUID): Boolean = loadCountingOptions(userId).allowManualCountryMarking

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun visitedCount(userId: UUID): Int {
        val options = loadCountingOptions(userId)
        val landings = repository.findFlightLandings(userId, options.transitThresholdMinutes, includeIata = false)
        val ids = countryEvidence.read(userId, options, landings).map { UUID.fromString(it.entityId) }.toSet()
        return repository.findOverviewCountries(userId, options, LanguagePreferences.fromAcceptLanguage(null), landings,
            ids, includeStoredVisits = false, readLifetimeLastVisit = false).countries.size
    }

    /** The IDs of the countries the user has visited under the saved counting options (the cabinet's country input). */
    @Transactional(readOnly = true)
    fun visitedCountryIds(userId: UUID): Set<UUID> =
        progress(userId, null).countries.filter { it.visited }.mapTo(linkedSetOf()) { it.geoEntityId }

    /**
     * Canonical ISO-249 visited territorial unit IDs for fixed-edition Country Seals (TV-349).
     * Ignores personal lens toggles (`includedCategoryCodes`, `countIntegralOverseasInSovereign`,
     * `countWesternSaharaCityVisits`) while preserving transit exclusion, constituent replacement,
     * and the opt-in manual country marking rule.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun canonicalVisitedCountryIds(userId: UUID): Set<UUID> = canonicalVisitedCountryIds(userId, null)

    /** Read-only hypothetical non-flight projection, with the authoritative existing landing classification. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun canonicalVisitedCountryIds(userId: UUID, projection: FootprintProjection?): Set<UUID> =
        canonicalCountryEvidence(userId, projection).mapTo(linkedSetOf()) { UUID.fromString(it.entityId) }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun canonicalCountryEvidence(userId: UUID): List<AnalyticsEvidence> = canonicalCountryEvidence(userId, null)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun canonicalCountryEvidence(userId: UUID, projection: FootprintProjection?): List<AnalyticsEvidence> {
        val options = canonicalSealOptions(userId)
        val landings = repository.findFlightLandings(userId, options.transitThresholdMinutes, includeIata = false)
        return countryEvidence.read(userId, options, landings, projection)
    }

    /**
     * Collections already evaluated one path per visit/stop geography. Re-expand its exact
     * fact IDs with the same grouping as country analytics, and use the authoritative landing
     * classifier instead of the footprint's broader flight projection. No second graph/visit load.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun canonicalVisitedCountryIdsForCollection(userId: UUID, projection: CollectionVisitedProjection): Set<UUID> {
        val options = canonicalSealOptions(userId)
        val sources = CountrySourceProjection(projection.facts, projection.result, projection.facts.groupedCountryFacts())
        // Reuse the same classified owned snapshot: unknown diverted endpoints are
        // marked by the repository while reading each fact, rather than re-reading ID lists.
        val unknown = projection.facts.unknownArrivalFlightIds
        val landingCountries = if (unknown != null && projection.facts.transitThresholdMinutes == options.transitThresholdMinutes) {
            val airportIds = projection.facts.flights.asSequence()
                .filter { !it.contextOnly && it.id !in unknown && projection.result.landings[it.id] == LandingClass.STAY }
                .map { it.arrivalAirportId }.distinct().map(UUID::fromString).toSet()
            repository.findCollectionStayCountries(airportIds, options.countIntegralOverseasInSovereign)
        } else null
        if (landingCountries == null) {
            val landings = repository.findFlightLandings(userId, options.transitThresholdMinutes, includeIata = false)
            return countryEvidence.readSources(options, landings, sources, presenceOnly = true)
                .mapTo(linkedSetOf()) { UUID.fromString(it.entityId) }
        }
        val nonFlight = countryEvidence.readSources(options, emptyList(), sources, presenceOnly = true)
            .mapTo(linkedSetOf()) { UUID.fromString(it.entityId) }
        return nonFlight + landingCountries
    }

    private fun canonicalSealOptions(userId: UUID): CountryCountingOptions =
        loadCountingOptions(userId).copy(countWesternSaharaCityVisits = false, countIntegralOverseasInSovereign = false)

    /**
     * Returns the arrival airport's country entity ID when it belongs to the user's effective counting universe and is
     * not yet counted as visited (`UPCOMING_COUNTRY` precondition, TV-1060); otherwise null.
     */
    @Transactional(readOnly = true)
    fun unvisitedCountingCountryForAirport(userId: UUID, airportId: UUID): UUID? {
        val (constituentId, countryId) = repository.findAirportCountryCandidates(airportId)
        val candidates = listOfNotNull(constituentId, countryId)
        if (candidates.isEmpty()) return null
        val snapshot = progress(userId, null)
        val includedCodes = snapshot.categoryProgress.filter { it.included }.mapTo(mutableSetOf()) { it.code }
        if (includedCodes.isEmpty()) return null
        val countedById = snapshot.countries.filter { it.counts(includedCodes) }.associateBy { it.geoEntityId }
        val target = candidates.firstNotNullOfOrNull { countedById[it] } ?: return null
        return if (target.visited) null else target.geoEntityId
    }

    /** Category codes and visitor estimates for these country IDs, in one indexed lookup. */
    @Transactional(readOnly = true)
    fun countryMembers(ids: Set<UUID>): List<CountryMemberFact> = if (ids.isEmpty()) emptyList() else repository.findCountryMembers(ids)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun progress(userId: UUID, acceptLanguage: String?): CountryProgress {
        val options = loadCountingOptions(userId)
        val landings = repository.findFlightLandings(userId, options.transitThresholdMinutes, includeIata = false)
        return progress(userId, acceptLanguage, options, landings)
    }

    /** Share one landing projection between country progress and callers that also display landing details. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun progressWithLandings(userId: UUID, acceptLanguage: String?): Pair<CountryProgress, List<FlightLanding>> =
        progressWithEvidence(userId, acceptLanguage).let { it.first to it.second }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun progressWithEvidence(userId: UUID, acceptLanguage: String?): Triple<CountryProgress, List<FlightLanding>, List<AnalyticsEvidence>> {
        val options = loadCountingOptions(userId)
        val landings = repository.findFlightLandings(userId, options.transitThresholdMinutes)
        val evidence = countryEvidence.read(userId, options, landings)
        return Triple(progress(userId, acceptLanguage, options, landings, evidence), landings, evidence)
    }

    /**
     * Airport-only contacts (`TV-340`): units the user reached through eligible airport endpoints but has not collected under the
     * saved counting options. Collected = a visited country (counted stay, road trip or direct visit). Paged over units by name;
     * unresolved airports form their own group. Nothing is stored and no stop, visit or layover duration is inferred.
     */
    @Transactional(readOnly = true)
    fun airportContacts(userId: UUID, acceptLanguage: String?, page: Int, size: Int): AirportContactPage {
        require(page >= 0) { "The page must not be negative" }
        require(size in 1..MAX_AIRPORT_CONTACT_PAGE_SIZE) { "The page size must be between 1 and $MAX_AIRPORT_CONTACT_PAGE_SIZE" }
        val (progress, _) = progressWithLandings(userId, acceptLanguage)
        val collected = progress.countries.filter(CountryItem::visited).mapTo(mutableSetOf()) { it.geoEntityId }
        // Western Sahara is excluded from every count and list (AGENTS.md invariant 4), as in the catalogue read.
        val contacts = repository.findAirportContacts(userId, loadCountingOptions(userId).transitThresholdMinutes)
            .filter { it.unitIso != WESTERN_SAHARA_ISO }
        val grouped = AirportContactRules.group(contacts, collected)
        // Offsets are computed in Long and clamped, so a huge page yields an empty list instead of overflowing.
        val offset = minOf(page.toLong() * size, grouped.units.size.toLong()).toInt()
        return AirportContactPage(
            items = grouped.units.drop(offset).take(size),
            page = page,
            size = size,
            totalCount = grouped.units.size,
            unresolved = grouped.unresolved,
        )
    }

    fun overviewFlights(userId: UUID, includeMeasuredStays: Boolean = true): Pair<CountryCountingOptions, CountryFlightOverview> {
        val options = loadCountingOptions(userId)
        return options to repository.findFlightOverview(userId, options.transitThresholdMinutes, includeMeasuredStays)
    }

    /** Analytics uses canonical endpoint IDs/current airport metadata, not localized historical landing labels. */
    internal fun analyticsFlights(userId: UUID): Pair<CountryCountingOptions, CountryFlightOverview> {
        val options = loadCountingOptions(userId)
        return options to repository.findAnalyticsFlightOverview(userId, options.transitThresholdMinutes)
    }

    fun overviewCountries(
        userId: UUID, acceptLanguage: String?, options: CountryCountingOptions, landings: List<FlightLanding>,
        candidateIds: Set<UUID>, includeStoredVisits: Boolean, readLifetimeLastVisit: Boolean = true
    ): OverviewCountryCatalog = repository.findOverviewCountries(
        userId, options, LanguagePreferences.fromAcceptLanguage(acceptLanguage), landings, candidateIds, includeStoredVisits, readLifetimeLastVisit
    )

    fun analyticsCountryMetadata(
        userId: UUID, options: CountryCountingOptions, landings: List<FlightLanding>, candidateIds: Set<UUID>,
    ): List<AnalyticsCountryMetadata> = repository.findAnalyticsCountryMetadata(userId, options, landings, candidateIds)

    private fun progress(
        userId: UUID, acceptLanguage: String?, options: CountryCountingOptions, landings: List<FlightLanding>,
        evidence: List<AnalyticsEvidence> = countryEvidence.read(userId, options, landings),
    ): CountryProgress {
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        val defaultByCode = repository.findCategoryDefinitions()
        val preferences = repository.findCategoryPreferences(userId)
        val includedCodes = defaultByCode.filter { preferences[it.code] ?: it.defaultIncluded }.mapTo(mutableSetOf()) { it.code }
        val credit = evidence.groupBy { it.entityId }
        val countries = repository.findCountryCatalogueMetadata(userId, options, language).map { country ->
            val sources = credit[country.geoEntityId.toString()].orEmpty()
            country.copy(visited = sources.isNotEmpty(), lastVisitedOn = sources.filter { it.exactDays }
                .mapNotNull { it.span?.end }.maxOrNull()?.toString())
        }
        val categoryProgress = defaultByCode.map { category ->
            val members = countries.filter { category.code in it.categoryCodes }
            CountryCategoryProgress(
                code = category.code,
                nameKey = category.nameKey,
                descriptionKey = category.descriptionKey,
                totalCount = members.size,
                visitedCount = members.count(CountryItem::visited),
                included = preferences[category.code] ?: category.defaultIncluded
            )
        }
        val totalVisited = CountryCategoryRules.uniqueVisitedCount(countries, includedCodes)
        return CountryProgress(
            visitedCount = totalVisited,
            categoryProgress = categoryProgress,
            countries = countries,
            countWesternSaharaCityVisits = options.countWesternSaharaCityVisits,
            countIntegralOverseasInSovereign = options.countIntegralOverseasInSovereign,
            transitThresholdMinutes = options.transitThresholdMinutes,
            allowManualCountryMarking = options.allowManualCountryMarking
        )
    }

    /**
     * Countries whose first recorded visit is this road trip (`TV-1139`). Uses the shared [TravelAnalytics] New rule
     * over the same country facts as Overview: qualifying arrival/visit spans, a joint earliest interval when coarse
     * records overlap, and no veto from undated evidence alone. Wholly undated trips cannot earn a dated star.
     * The label is a first recorded visit, not proof of first-ever real-world travel.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun firstTimeCountriesByTrip(userId: UUID, acceptLanguage: String?): Map<UUID, List<FirstTimeCountry>> =
        firstRecordedVisitStars(userId, acceptLanguage).byTrip

    /**
     * The same first-recorded-visit rule as [firstTimeCountriesByTrip], keyed by the flight whose stay landing
     * sits in the country's joint earliest interval (`★` on the flight, matching a trip's `★`).
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun firstTimeCountriesByFlight(userId: UUID, acceptLanguage: String?): Map<UUID, List<FirstTimeCountry>> =
        firstRecordedVisitStars(userId, acceptLanguage).byFlight

    private fun firstRecordedVisitStars(userId: UUID, acceptLanguage: String?): FirstRecordedVisitStarsResult {
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        val includedCodes = includedCodesFor(userId).toSet()
        if (includedCodes.isEmpty()) return FirstRecordedVisitStarsResult(emptyMap(), emptyMap())
        val options = loadCountingOptions(userId)
        val landings = repository.findFlightLandings(userId, options.transitThresholdMinutes, includeIata = false)
        val evidence = countryEvidence.read(userId, options, landings)
        val counting = repository.findCountryCatalogueMetadata(userId, options, language)
            .filter { it.counts(includedCodes) }
            .associateBy { it.geoEntityId.toString() }
        val stars = FirstRecordedVisitStars.byCountry(evidence.filter { it.entityId in counting })
        if (stars.isEmpty()) return FirstRecordedVisitStarsResult(emptyMap(), emptyMap())
        val tripByStop = repository.findTripIdsByStopId(userId)
        val byTrip = mutableMapOf<UUID, MutableList<FirstTimeCountry>>()
        val byFlight = mutableMapOf<UUID, MutableList<FirstTimeCountry>>()
        stars.forEach { (countryId, countryStars) ->
            val country = counting.getValue(countryId)
            val mark = FirstTimeCountry(country.isoAlpha2, country.name)
            countryStars.stopIds.mapNotNull(tripByStop::get).distinct().forEach { tripId ->
                byTrip.getOrPut(tripId) { mutableListOf() }.add(mark)
            }
            countryStars.flightIds.forEach { flightId ->
                byFlight.getOrPut(UUID.fromString(flightId)) { mutableListOf() }.add(mark)
            }
        }
        return FirstRecordedVisitStarsResult(
            byTrip.mapValues { (_, countries) -> countries.distinctBy { it.isoAlpha2 to it.name } },
            byFlight.mapValues { (_, countries) -> countries.distinctBy { it.isoAlpha2 to it.name } },
        )
    }

    private data class FirstRecordedVisitStarsResult(
        val byTrip: Map<UUID, List<FirstTimeCountry>>,
        val byFlight: Map<UUID, List<FirstTimeCountry>>,
    )

    @Transactional
    fun updateIncludedCategories(
        userId: UUID,
        includedCategoryCodes: Set<String>?,
        countWesternSaharaCityVisits: Boolean?,
        acceptLanguage: String?,
        countIntegralOverseasInSovereign: Boolean? = null,
        transitThresholdMinutes: Int? = null,
        allowManualCountryMarking: Boolean? = null
    ): CountryProgress {
        require(includedCategoryCodes != null || (allowManualCountryMarking != null &&
            countWesternSaharaCityVisits == null && countIntegralOverseasInSovereign == null && transitThresholdMinutes == null)) {
            "A category selection is required unless changing manual country marking alone"
        }
        require(transitThresholdMinutes == null || transitThresholdMinutes in 30..1440) {
            "The transit limit must be between 30 minutes and 24 hours"
        }
        // A live write must compare both snapshots under the same counting rules.
        // Changing the transit threshold alone can reclassify historical landings.
        timelineLock.lockIfExists(userId)
        val knownCodes = repository.findCategoryCodes()
        val unknown = includedCategoryCodes.orEmpty() - knownCodes
        require(unknown.isEmpty()) { "Unknown country categories: ${unknown.sorted().joinToString()}" }
        if (countWesternSaharaCityVisits != null || countIntegralOverseasInSovereign != null || transitThresholdMinutes != null || allowManualCountryMarking != null) {
            val current = loadCountingOptions(userId)
            val nextWs = countWesternSaharaCityVisits ?: current.countWesternSaharaCityVisits
            val nextOverseas = countIntegralOverseasInSovereign ?: current.countIntegralOverseasInSovereign
            val nextTransit = transitThresholdMinutes ?: current.transitThresholdMinutes
            val nextManual = allowManualCountryMarking ?: current.allowManualCountryMarking
            repository.upsertCountingOptions(userId, CountryCountingOptions(nextWs, nextOverseas, nextTransit, nextManual))
        }
        if (includedCategoryCodes != null) {
            repository.upsertCategoryPreferences(userId, knownCodes.associateWith { it in includedCategoryCodes })
        }
        return progress(userId, acceptLanguage)
    }

    /** Codes of the categories the user has switched on, falling back to each category's default. */
    private fun includedCodesFor(userId: UUID): List<String> {
        val preferences = repository.findCategoryPreferences(userId)
        return repository.findCategoryDefinitions().filter { preferences[it.code] ?: it.defaultIncluded }.map { it.code }
    }
}

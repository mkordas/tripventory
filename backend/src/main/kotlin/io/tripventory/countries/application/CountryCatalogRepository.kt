package io.tripventory.countries.application

import io.tripventory.geography.api.LanguagePreferences
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Persistence port of the country catalogue; the parameterized SQL lives in `infrastructure/jdbc` (TV-205). */
interface CountryCatalogRepository {
    /** The user's saved counting options, or null when none were ever stored (defaults apply). */
    fun findCountingOptions(userId: UUID): CountryCountingOptions?
    fun findFlightLandings(userId: UUID, thresholdMinutes: Int, includeIata: Boolean = true): List<FlightLanding>
    fun findFlightLanding(userId: UUID, flightId: UUID, thresholdMinutes: Int): FlightLanding? =
        findFlightLandings(userId, thresholdMinutes).firstOrNull { it.flightId == flightId }
    /** Resolve country ancestry from distinct verified arrival airports supplied by the owned footprint.
     * Catalogue-only lookup: no account history rescan. Null means this optimization is not implemented.
     */
    fun findCollectionStayCountries(airportIds: Set<UUID>, countIntegralOverseasInSovereign: Boolean): Set<UUID>? = null
    fun findFlightOverview(userId: UUID, thresholdMinutes: Int, includeMeasuredStays: Boolean = true): CountryFlightOverview
    /** Exact same flight and landing facts; analytics consumes neither date-specific labels nor measured stay ends. */
    fun findAnalyticsFlightOverview(userId: UUID, thresholdMinutes: Int): CountryFlightOverview =
        findFlightOverview(userId, thresholdMinutes, includeMeasuredStays = false)
    /** Eligible endpoint contacts of landed flights (`TV-340`); one read, no history scan beyond the user's flights. */
    fun findAirportContacts(userId: UUID, thresholdMinutes: Int): List<AirportContactRead>
    /** Constituent and sovereign country entity IDs of one airport (`O(1)` indexed lookup). */
    fun findAirportCountryCandidates(airportId: UUID): Pair<UUID?, UUID?> = null to null
    /** Category codes and visitor estimate of the given country entities only, by ID (`O(touched)`, no user read). */
    fun findCountryMembers(ids: Set<UUID>): List<CountryMemberFact>
    fun findCategoryDefinitions(): List<CountryCategoryDefinition>
    fun findCategoryPreferences(userId: UUID): Map<String, Boolean>
    fun countVisitedCountries(userId: UUID, includedCodes: List<String>, options: CountryCountingOptions): Int
    fun findCountries(userId: UUID, options: CountryCountingOptions, language: LanguagePreferences, landings: List<FlightLanding>): List<CountryItem>
    /** Catalogue metadata only, no independent visit-date inference. */
    fun findCountryCatalogueMetadata(userId: UUID, options: CountryCountingOptions, language: LanguagePreferences): List<CountryItem> =
        findCountries(userId, options, language, emptyList())
    fun findOverviewCountries(
        userId: UUID, options: CountryCountingOptions, language: LanguagePreferences, landings: List<FlightLanding>,
        candidateIds: Set<UUID>, includeStoredVisits: Boolean, readLifetimeLastVisit: Boolean = true
    ): OverviewCountryCatalog
    /** Same category/replacement lens as Overview, but only metadata the analytics reducer uses. */
    fun findAnalyticsCountryMetadata(
        userId: UUID, options: CountryCountingOptions, landings: List<FlightLanding>, candidateIds: Set<UUID>,
    ): List<AnalyticsCountryMetadata> = findOverviewCountries(
        userId, options, LanguagePreferences.fromAcceptLanguage(null), landings, candidateIds,
        includeStoredVisits = false, readLifetimeLastVisit = false,
    ).countries.map { AnalyticsCountryMetadata(it.geoEntityId, it.isoAlpha3) }

    /** Completed non-transit stop IDs to their road-trip IDs, for first-recorded-visit stars (`TV-1139`). */
    fun findTripIdsByStopId(userId: UUID): Map<String, UUID>
    fun findCategoryCodes(): Set<String>
    fun upsertCountingOptions(userId: UUID, options: CountryCountingOptions)
    fun upsertCategoryPreferences(userId: UUID, includedByCode: Map<String, Boolean>)
}

data class AnalyticsCountryMetadata(val geoEntityId: UUID, val isoAlpha3: String?)

data class CountryCountingOptions(
    val countWesternSaharaCityVisits: Boolean = true,
    val countIntegralOverseasInSovereign: Boolean = false,
    val transitThresholdMinutes: Int = DEFAULT_TRANSIT_THRESHOLD_MINUTES,
    val allowManualCountryMarking: Boolean = false
)

data class CountryCategoryDefinition(
    val code: String,
    val nameKey: String,
    val descriptionKey: String,
    val defaultIncluded: Boolean
)

data class CountryFlightOverview(
    val landings: List<FlightLanding>,
    val flights: List<OverviewFlightRead>,
    val footprintAirportIds: Set<String>,
    val contacts: List<AirportContactRead> = emptyList(),
    val knownStayEnds: Map<UUID, LocalDate> = emptyMap(),
)

data class FlightAirportRead(
    val id: UUID,
    val iata: String,
    val latitude: Double?,
    val longitude: Double?,
)

data class OverviewFlightRead(
    val departure: Instant?,
    val arrival: Instant?,
    val departureDate: LocalDate,
    val origin: FlightAirportRead?,
    val destination: FlightAirportRead?,
    val carrier: String?,
    val scheduledDepartureDate: LocalDate,
    /** Explicit flight precision (`EXACT_INSTANT`, `DATE_ONLY`, `MONTH`, `YEAR`; TV-1141 -> TV-1136). */
    val timePrecision: String = "EXACT_INSTANT",
    /** Closed inclusive span for `MONTH`/`YEAR` flights; null for exact-day/timed flights. */
    val departureSpanStart: LocalDate? = null,
    val departureSpanEnd: LocalDate? = null,
    val flightId: UUID? = null,
    val flightNumber: String? = null,
    val diverted: Boolean = false,
    // Exact endpoint identity and recorded arrival local date; never use the device timezone.
    val originAirportId: UUID? = origin?.id,
    val destinationAirportId: UUID? = destination?.id,
    val arrivalDate: LocalDate? = null,
    /** False for independently known actual/scheduled endpoints; do not subtract a mixed pair. */
    val coherentDuration: Boolean = true,
)

data class OverviewCountryCatalog(val totalCount: Int, val countries: List<CountryItem>)

/** What an Achievement set needs to know about one country entity (`TV-330`). */
data class CountryMemberFact(val geoEntityId: UUID, val categoryCodes: List<String>, val annualVisitors: Long?, val isoAlpha3: String? = null)

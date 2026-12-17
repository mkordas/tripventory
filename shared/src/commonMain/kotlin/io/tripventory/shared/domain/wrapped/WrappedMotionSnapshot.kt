package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionPurpose
import kotlin.math.roundToLong

enum class WrappedReadCoverage { UNAVAILABLE, CACHED, SUPPLIED }

data class WrappedCountryDefinition(
    val categories: Set<String>,
    val countWesternSaharaCityVisits: Boolean,
    val countIntegralOverseasInSovereign: Boolean,
    val transitThresholdMinutes: Int,
    val allowManualCountryMarking: Boolean
) {
    internal fun identity(): String = listOf(
        categories.sorted().joinToString(","),
        countWesternSaharaCityVisits, countIntegralOverseasInSovereign,
        transitThresholdMinutes, allowManualCountryMarking
    ).joinToString("/")
}

/** Availability of the source reads, separate from the contents of their lists. */
data class WrappedMotionCoverage(
    val timedFlights: WrappedReadCoverage = WrappedReadCoverage.UNAVAILABLE,
    val countries: WrappedReadCoverage = WrappedReadCoverage.UNAVAILABLE,
    val countryDefinition: WrappedCountryDefinition? = null,
    val places: WrappedReadCoverage = WrappedReadCoverage.UNAVAILABLE,
    val trips: WrappedReadCoverage = WrappedReadCoverage.UNAVAILABLE,
)

/** Local-only approved country detail. No visit date, location point, route or source record id. */
data class WrappedMotionCountry(
    val mapKey: String, val name: String, val flagAssetKey: String?, val flagEmoji: String?,
)

/** Country detail is an explicit local preview capability, never part of the serialized fact snapshot or export request. */
data class WrappedMotionPreview(
    val snapshot: MotionFactSnapshot,
    val usesCachedReads: Boolean,
    val geography: List<WrappedMotionCountry> = emptyList(),
    /** Local catalogue titles (not user names or acquisition evidence); not serialized. */
    val collections: Map<String, WrappedSetProgress> = emptyMap(),
    val incomplete: Boolean = false,
)

object WrappedMotionSnapshot {
    /**
     * Builds anonymous local-preview facts using the existing departure-local Wrapped period.
     * The selected reporting year is scope metadata. No activity dates or place identity enter the snapshot.
     */
    fun build(
        input: WrappedInput, year: Int?, locale: String, catalogueVersion: String,
        showGeography: Boolean = false,
    ): WrappedMotionPreview = buildInternal(input, year, locale, catalogueVersion, showGeography, localPreview = true)

    /**
     * Authoritative export v1 retains its pinned fact definitions and never creates local presentation metadata.
     * In particular, an unknown denominator is not an exportable country-list fact.
     */
    fun buildExportFacts(input: WrappedInput, year: Int?, locale: String, catalogueVersion: String): MotionFactSnapshot =
        buildInternal(input, year, locale, catalogueVersion, showGeography = false, localPreview = false).snapshot

    private fun buildInternal(
        input: WrappedInput, year: Int?, locale: String, catalogueVersion: String,
        showGeography: Boolean, localPreview: Boolean,
    ): WrappedMotionPreview {
        require(catalogueVersion.startsWith("catalogue-") && MotionFactLimits.versionPattern.matches(catalogueVersion))
        val scope = if (year == null) lifetime else MotionFactScope(MotionFactScopeKind.YEAR, year)
        val provenance = MotionFactProvenance(MotionFactSource.DERIVED_READ_TIME, catalogueVersion)
        val coverage = input.motionCoverage
        val collections = LinkedHashMap<String, WrappedSetProgress>()
        val countriesKnown = coverage.countries != WrappedReadCoverage.UNAVAILABLE &&
            coverage.countryDefinition?.categories?.isNotEmpty() == true
        val periodCountries = if (countriesKnown) input.countries.filter { year == null || it.lastVisitedOn?.let { date ->
            runCatching { kotlinx.datetime.LocalDate.parse(date).year }.getOrNull() == year
        } == true } else emptyList()
        val geography = if (showGeography && countriesKnown) {
            periodCountries.asSequence().mapNotNull { country ->
                    val key = country.mapKey?.takeIf { it.matches(Regex("[A-Z0-9_-]{2,64}")) } ?: return@mapNotNull null
                    WrappedMotionCountry(key, country.name, country.flagAssetKey, country.flagEmoji)
                }.sortedBy { it.mapKey }.distinctBy { it.mapKey }.take(500).toList()
        } else emptyList()
        val flights = input.flights.filter { year == null || it.year == year }
        val passport = WrappedDeckBuilder.passport(input, flights, emptyMap(), year)?.let(numbersOnly::apply)

        fun fact(
            metric: String,
            kind: MotionFactKind,
            scope: MotionFactScope,
            value: MotionFactValue,
            subject: String = "",
            approximate: Boolean = false
        ): MotionFact {
            val precision = when {
                value == MotionFactValue.Unknown -> MotionFactPrecision.UNKNOWN
                approximate -> MotionFactPrecision.APPROXIMATE
                else -> MotionFactPrecision.EXACT
            }
            return MotionFact(
                id = MotionFactIds.derive("wrapped-v1", "${scope.kind}/${scope.year}/$metric/$subject"),
                kind = kind, scope = scope, precision = precision, value = value,
                methodKey = "motion.method.$metric", provenance = provenance, labelKey = "motion.fact.$metric"
            )
        }

        val values = buildList {
            val flightCount = passport?.figure("wrapped.line.flights") as? WrappedValue.Count
            val distance = passport?.figure("wrapped.line.distance") as? WrappedValue.Kilometres
            val flightsKnown = coverage.timedFlights != WrappedReadCoverage.UNAVAILABLE
            val knownCount = when {
                !flightsKnown -> null
                flights.isEmpty() -> 0L
                else -> flightCount?.value
            }
            val completeLocalCounts = input.videoFlightCountsByYear.takeIf { localPreview }
            if (completeLocalCounts != null) {
                val total = if (year == null) completeLocalCounts.values.sum() else completeLocalCounts[year] ?: 0L
                add(fact("recordedFlights", MotionFactKind.COUNT, scope, count(total)))
            } else {
                add(fact("timedFlightsLocal", MotionFactKind.COUNT, scope, count(knownCount)))
            }
            val kilometres = if (completeLocalCounts != null) {
                val years = completeLocalCounts.filter { (y, n) -> (year == null || y == year) && n > 0 }.keys
                val distances = years.map { input.videoFlightDistancesByYear[it] }
                if (distances.any { it == null || !it.isFinite() || it < 0 }) null
                else distances.filterNotNull().sum().takeIf { it.isFinite() && it <= MotionFactLimits.MAX_COUNT.toDouble() }?.roundToLong()
            } else when {
                !flightsKnown -> null
                flights.isEmpty() -> 0L
                flights.all(::hasUsableDistance) -> distance?.value
                else -> null
            }
            val measure = kilometres?.takeIf { it in 0..MotionFactLimits.MAX_COUNT }
                ?.let { MotionFactValue.Measure(it, "km") } ?: MotionFactValue.Unknown
            val distanceMetric = if (completeLocalCounts != null) "recordedFlightGreatCircle" else "timedFlightGreatCircle"
            add(fact(distanceMetric, MotionFactKind.DISTANCE, scope, measure,
                approximate = if (completeLocalCounts != null) kilometres != null && kilometres > 0 else flights.isNotEmpty()))
            // Count distinct explicit attraction visits and completed trips with known source coverage.
            // Annual attribution is by recorded start year, not an inferred first visit or award.
            if (localPreview && coverage.places != WrappedReadCoverage.UNAVAILABLE) {
                val places = input.places.filter { year == null || it.year == year }
                add(fact("recordedAttractions", MotionFactKind.COUNT, scope, count(places.map { it.id }.filter { it.isNotBlank() }.distinct().size.toLong())))
            }
            if (localPreview && coverage.trips != WrappedReadCoverage.UNAVAILABLE) {
                add(fact("completedTrips", MotionFactKind.COUNT, scope, count(input.trips.count { year == null || it.year == year }.toLong())))
            }
            // Last recorded visit is a narrower, explicitly labeled annual measure, not complete yearly visitation.
            // Count all eligible records, including those without usable geometry, independently of the names opt-in.
            if (localPreview && year != null && countriesKnown) {
                add(fact("recentCountries", MotionFactKind.COUNT, scope, count(periodCountries.size.toLong()), coverage.countryDefinition?.identity().orEmpty()))
            }
            if (year != null) return@buildList

            val definition = coverage.countryDefinition
            val countryProgress = if (countriesKnown && (input.countriesTotal ?: 0) > 0) {
                progress(input.countries.size, input.countriesTotal)
            } else {
                MotionFactValue.Unknown
            }
            // A missing denominator does not erase the known visited count. Keep the same topic
            // and count it without implying a completion percentage.
            if (localPreview && countriesKnown && input.countriesTotal == null) {
                add(fact("selectedCountryList", MotionFactKind.COUNT, lifetime, count(input.countries.size.toLong()), definition?.identity().orEmpty()))
            } else {
                add(fact("selectedCountryList", MotionFactKind.SET_PROGRESS, lifetime, countryProgress, definition?.identity().orEmpty()))
            }
            add(fact("currentResolvedTrophies", MotionFactKind.COUNT, current, count(input.trophies?.toLong())))
            input.setProgress
                .filter { it.familyId.isNotBlank() }
                .groupBy { it.familyId }.entries.sortedBy { it.key }
                .asSequence().mapNotNull { it.value.singleOrNull() }
                .take(MotionFactLimits.MAX_FACTS - size)
                .forEach { set ->
                    val value = if (set.collectedKnown) progress(set.collected, set.total) else MotionFactValue.Unknown
                    val collection = fact("currentWorldSet", MotionFactKind.SET_PROGRESS, current, value, set.familyId)
                    add(collection)
                    if (localPreview && value != MotionFactValue.Unknown) collections[collection.id] = set
                }
        }

        val snapshot = MotionFactSnapshot(
            purpose = MotionPurpose.PERSONAL_PRIVATE, locale = locale,
            privacy = if (showGeography) MotionPrivacyPolicy(MotionPrivacyPreset.PRIVATE_PREVIEW, showNames = true) else MotionPrivacyPolicy(),
            facts = values
        )
        require(MotionFactValidator.validate(snapshot).isEmpty()) { "Invalid Wrapped motion context" }
        return WrappedMotionPreview(
            snapshot,
            (localPreview && input.videoFlightCountsByYear != null) ||
                coverage.timedFlights == WrappedReadCoverage.CACHED ||
                coverage.places == WrappedReadCoverage.CACHED || coverage.trips == WrappedReadCoverage.CACHED ||
                coverage.countries == WrappedReadCoverage.CACHED,
            geography,
            collections,
            incomplete = (localPreview && input.videoFlightCountsByYear == null) ||
                values.any { it.value == MotionFactValue.Unknown } ||
                coverage.places == WrappedReadCoverage.UNAVAILABLE || coverage.trips == WrappedReadCoverage.UNAVAILABLE ||
                (year != null && (input.places.any { it.year == null } || input.trips.any { it.year == null })) ||
                (year == null && input.worldmarkSetsComplete != true) ||
                (!countriesKnown || (year == null && ((input.countriesTotal ?: 0) <= 0 ||
                    progress(input.countries.size, input.countriesTotal) == MotionFactValue.Unknown))) ||
                (year != null && countriesKnown && input.countries.any { country ->
                    country.lastVisitedOn?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() } == null
                }) ||
                (showGeography && (!countriesKnown || geography.size < periodCountries.size)),
        )
    }

    private val current = MotionFactScope(MotionFactScopeKind.CURRENT)
    private val lifetime = MotionFactScope(MotionFactScopeKind.LIFETIME)
    private val numbersOnly = WrappedRedaction(numbersOnly = true)

    private fun WrappedSlide.figure(key: String) = lines.firstOrNull {
        it.labelKey == key && it.kind == WrappedLineKind.FIGURE
    }?.value

    private fun hasUsableDistance(flight: WrappedFlight): Boolean {
        val km = flight.distanceKm ?: return false
        return km.isFinite() && km >= 0 && !flight.distanceHasAmbiguousEndpoints
    }

    private fun count(n: Long?) = n?.takeIf { it in 0..MotionFactLimits.MAX_COUNT }
        ?.let { MotionFactValue.Count(it) } ?: MotionFactValue.Unknown

    private fun progress(n: Int, of: Int?) = if (of != null && n in 0..of && of.toLong() <= MotionFactLimits.MAX_COUNT) {
        MotionFactValue.Count(n.toLong(), of.toLong())
    } else {
        MotionFactValue.Unknown
    }
}

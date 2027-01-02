package io.tripventory.compose.wrapped

import io.tripventory.compose.UiLanguage
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedCountry
import io.tripventory.shared.domain.wrapped.WrappedCountryDefinition
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedPlace
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.wrapped.WrappedScore
import io.tripventory.shared.domain.wrapped.WrappedSetProgress
import io.tripventory.shared.domain.wrapped.WrappedSight
import io.tripventory.shared.domain.wrapped.WrappedSpan
import io.tripventory.shared.domain.wrapped.WrappedTrip
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.ListSerializer

/** Every world set with its progress, whether or not a trophy is unlocked yet. Unresolved sets are unknown, so they are left out. */
internal fun achievementsToProgress(dto: AchievementsDto): List<WrappedSetProgress> = dto.families.filter { it.resolved }.mapNotNull { f ->
    val total = f.total ?: return@mapNotNull null
    WrappedSetProgress(
        f.familyId, f.titleKey, f.collected ?: 0, total,
        f.tiers.filter { it.unlocked }.maxByOrNull { it.tier.ordinal }?.tier,
        collectedKnown = f.collected != null
    )
}

private fun yearOf(date: String?): Int? = date?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2200 }
private fun monthOf(date: String?): Int? = date?.takeIf { it.length >= 7 }?.substring(5, 7)?.toIntOrNull()?.takeIf { it in 1..12 }

/** The whole interval a visit occupies: a month-precision visit spans its month, a year-precision one its year; unknown dates give null. */
internal fun visitSpan(precision: String, startsOn: String?, endsOn: String?): WrappedSpan? = when (precision) {
    "EXACT_DAY" -> WrappedSpan.of(startsOn)
    "DATE_RANGE" -> WrappedSpan.of(startsOn, endsOn)
    "MONTH" -> yearOf(startsOn)?.let { y -> monthOf(startsOn)?.let { m -> WrappedSpan.month(y, m) } }
    "YEAR" -> yearOf(startsOn)?.let(WrappedSpan::year)
    else -> null
}

/**
 * The parts of the Wrapped input that are not flights, read from what the app already cached on the device (visits, trips, top sights,
 * country progress) and from the achievements response. Anything not cached yet is simply empty, so those cards stay out of the deck.
 */
internal fun loadMoreInput(
    dto: AchievementsDto, readCache: OfflineReadCache, worldmark: WorldmarkPlaces? = null,
    language: UiLanguage = UiLanguages.fromTag("en"), localize: (String) -> String = { it }
): WrappedInput {
    val worldmarkOnly = worldmark != null
    val progress = readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
    val included = progress?.categoryProgress?.filter { it.included }?.map { it.code }?.toSet().orEmpty()
    // The cached list may be in another language; the territory key is not.
    val listed = progress?.countries?.filter { it.counts(included) }.orEmpty().map { country ->
        val name = TerritoryNames.nameFor(country.mapKey, language)
        if (name == country.mapKey) country else country.copy(name = name)
    }
    val countries = listed.filter { it.visited }.map {
        worldmark?.countries?.add(it)
        WrappedCountry(
            it.name, it.lastVisitedOn, it.mapLatitude, it.mapLongitude, it.annualVisitors, it.population, it.dependentOfIso != null,
            mapKey = it.mapKey, flagAssetKey = it.flagAssetKey, flagEmoji = it.flagEmoji,
        )
    }
    val cachedVisits = if (worldmarkOnly) null else readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()))
    val places = cachedVisits.orEmpty()
        .filter { it.inWrapped() }
        .map {
            val dated = it.precision != "UNKNOWN"
            val monthKnown = it.precision == "EXACT_DAY" || it.precision == "DATE_RANGE" || it.precision == "MONTH"
            WrappedPlace(
                it.geoEntityId, it.placeName, if (dated) yearOf(it.startsOn) else null, if (monthKnown) monthOf(it.startsOn) else null,
                it.latitude, it.longitude, it.elevationMeters, it.rarityTier?.let { t -> RarityTier.entries.firstOrNull { e -> e.name == t } },
                span = it.journeySpan()
            )
        }
    val sights = readCache.load(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(SightCatalogItemDto.serializer())).orEmpty().map { cached ->
        val it = cached.copy(countryName = cached.countryName?.let(localize))
        if (it.visited) worldmark?.sights?.add(it)
        WrappedSight(it.name, it.countryName, it.rank, it.visited, it.elevationMeters, it.latitude, it.longitude,
            it.rarityTier?.let { tier -> RarityTier.entries.firstOrNull { entry -> entry.name == tier } })
    }
    val cachedTrips = if (worldmarkOnly) null else readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()))
    val trips = cachedTrips.orEmpty()
        .filter { it.inWrapped() }
        .map {
            val days = runCatching { LocalDate.parse(it.endsOn!!).toEpochDays() - LocalDate.parse(it.startsOn!!).toEpochDays() + 1 }.getOrNull()?.takeIf { d -> d in 1..3650 }?.toInt()
            WrappedTrip(
                it.title.takeIf { _ -> it.customTitle }, it.travelMode, yearOf(it.startsOn), monthOf(it.startsOn), days, it.distanceKm,
                it.countriesVisited, it.firstTimeCountries.size, it.journeySpan()
            )
        }
    return WrappedInput(
        countries = countries, countriesTotal = listed.size.takeIf { it > 0 }, places = places, sights = sights, trips = trips,
        setProgress = achievementsToProgress(dto),
        worldmarkSetsComplete = dto.families.isNotEmpty() && dto.families.all { it.resolved && it.total != null && it.collected != null },
        trophies = dto.families.filter { it.resolved }.sumOf { f -> f.tiers.count { it.unlocked } }.takeIf { dto.families.any { it.resolved } },
        score = dto.totalTp.takeIf { it.total > 0 }?.let { WrappedScore(it.entityTp, it.trophyTp, it.total) },
        motionCoverage = WrappedMotionCoverage(
            countries = if (progress == null) WrappedReadCoverage.UNAVAILABLE else WrappedReadCoverage.CACHED,
            countryDefinition = progress?.let {
                WrappedCountryDefinition(included, it.countWesternSaharaCityVisits, it.countIntegralOverseasInSovereign,
                    it.transitThresholdMinutes, it.allowManualCountryMarking)
            },
            places = if (cachedVisits == null) WrappedReadCoverage.UNAVAILABLE else WrappedReadCoverage.CACHED,
            trips = if (cachedTrips == null) WrappedReadCoverage.UNAVAILABLE else WrappedReadCoverage.CACHED,
        )
    )
}

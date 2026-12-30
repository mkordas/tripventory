package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.api.TravelAnalyticsComparisonDto
import io.tripventory.shared.api.TravelAnalyticsContinentsDto
import io.tripventory.shared.api.TravelAnalyticsCoverageDto
import io.tripventory.shared.api.TravelAnalyticsDto
import io.tripventory.shared.api.TravelAnalyticsFlightsDto
import io.tripventory.shared.api.TravelAnalyticsKindDto
import io.tripventory.shared.api.TravelAnalyticsPeriodDto
import io.tripventory.shared.api.TravelAnalyticsRangeDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.analytics.AnalyticsDatePrecision
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsFlight
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.analytics.TravelAnalytics
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedAnnualSlidesTest {
    private val airports = listOf(
        WrappedAirport("WAW", "Warsaw Chopin", "Warsaw", "Poland", 52.17, 20.97, RarityTier.COMMON),
        WrappedAirport("FRA", "Frankfurt", "Frankfurt", "Germany", 50.03, 8.57, RarityTier.COMMON),
        WrappedAirport("HND", "Tokyo Haneda", "Tokyo", "Japan", 35.55, 139.78, RarityTier.UNCOMMON)
    )

    private val timedFlights = listOf(
        WrappedFlight(2025, 3, "WAW", "FRA", "LO381", "SP-LWA", "LO", "B738", RarityTier.COMMON, 890.0, span = WrappedSpan.of("2025-03-10")),
        WrappedFlight(2025, 6, "FRA", "HND", "LH716", "D-ABYA", "LH", "B748", RarityTier.RARE, 9350.0, span = WrappedSpan.of("2025-06-12")),
        WrappedFlight(2024, 5, "WAW", "FRA", "LO379", "SP-LWB", "LO", "B738", RarityTier.COMMON, 890.0, span = WrappedSpan.of("2024-05-04"))
    )

    private fun WrappedSlide.line(key: String) = lines.firstOrNull { it.labelKey == key }

    private fun sampleAnnualDto(
        year: Int = 2025,
        countries: Int = 9,
        newCountries: Int = 4,
        airportsCount: Int = 6,
        newAirports: Int = 3,
        newCities: Int = 2,
        newUnesco: Int = 1,
        newSights: Int = 0,
        newContinents: Int = 1,
        flights: Int = 5,
        dateOnly: Int = 2,
        monthOnly: Int = 1,
        yearOnly: Int = 1,
        distanceKm: Long = 12_400,
        distanceState: String = "COMPLETE",
        minutesInAir: Long = 840,
        minutesState: String = "PARTIAL",
        recordsStart: String? = "2024-05-04",
        comparison: TravelAnalyticsComparisonDto? = TravelAnalyticsComparisonDto(
            from = TravelAnalyticsRangeDto("2025-01-01", "2025-12-31"),
            to = TravelAnalyticsRangeDto("2024-01-01", "2024-12-31"),
            countries = 3,
            newCountries = 1,
            flights = 2,
            newAirports = 1,
            noEarlierRecords = false
        )
    ) = TravelAnalyticsDto(
        period = TravelAnalyticsPeriodDto("YEAR", "$year-01-01", "$year-12-31"),
        recordsStart = recordsStart,
        kinds = listOf(
            TravelAnalyticsKindDto("COUNTRY", countries, newCountries, countries - newCountries, 0, 0, 0),
            TravelAnalyticsKindDto("AIRPORT", airportsCount, newAirports, airportsCount - newAirports, 0, 0, 0),
            TravelAnalyticsKindDto("CITY", newCities + 1, newCities, 1, 0, 0, 0),
            TravelAnalyticsKindDto("UNESCO", newUnesco, newUnesco, 0, 0, 0, 0),
            TravelAnalyticsKindDto("SIGHT", 0, newSights, 0, 0, 0, 0)
        ),
        continents = TravelAnalyticsContinentsDto(2, newContinents),
        flights = TravelAnalyticsFlightsDto(
            count = flights,
            dateOnly = dateOnly,
            monthOnly = monthOnly,
            yearOnly = yearOnly,
            possible = 0,
            distanceKm = distanceKm,
            distanceCoverage = TravelAnalyticsCoverageDto(distanceState, if (distanceState == "COMPLETE") 0 else 1),
            minutesInAir = minutesInAir,
            minutesCoverage = TravelAnalyticsCoverageDto(minutesState, if (minutesState == "COMPLETE") 0 else 2),
            possibleDuplicates = 0
        ),
        comparison = comparison,
        byYear = emptyList()
    )

    @Test fun passportAndDiscoveriesMatchOverviewAnalytics() {
        fun ev(kind: AnalyticsKind, id: String, date: String) = AnalyticsEvidence(
            entityId = id,
            kind = kind,
            span = WrappedSpan.of(date)!!,
            exactDays = true,
            source = AnalyticsSource(kind, "src-$kind-$id-$date")
        )
        val summary = TravelAnalytics.summarize(
            facts = AnalyticsFacts(
                evidence = listOf(
                    ev(AnalyticsKind.COUNTRY, "pl", "2024-05-04"),
                    ev(AnalyticsKind.COUNTRY, "de", "2024-05-04"),
                    ev(AnalyticsKind.COUNTRY, "jp", "2025-06-12"),
                    ev(AnalyticsKind.AIRPORT, "WAW", "2024-05-04"),
                    ev(AnalyticsKind.AIRPORT, "FRA", "2024-05-04"),
                    ev(AnalyticsKind.AIRPORT, "HND", "2025-06-12"),
                    ev(AnalyticsKind.CITY, "tokyo", "2025-06-12")
                ),
                flights = listOf(
                    AnalyticsFlight("f0", WrappedSpan.of("2024-05-04")!!, AnalyticsDatePrecision.EXACT_INSTANT, "WAW", "FRA", 890.0, 110, "LO379", "WAW", "FRA"),
                    AnalyticsFlight("f1", WrappedSpan.of("2025-03-10")!!, AnalyticsDatePrecision.EXACT_INSTANT, "WAW", "FRA", 890.0, 110, "LO381", "WAW", "FRA"),
                    AnalyticsFlight("f2", WrappedSpan.of("2025-06-12")!!, AnalyticsDatePrecision.DATE_ONLY, "FRA", "HND", 9350.0, null, "LH716", "FRA", "HND")
                ),
                continentsOf = mapOf("pl" to setOf("EU"), "de" to setOf("EU"), "jp" to setOf("AS"))
            ),
            period = AnalyticsPeriod.Year(2025),
            compare = true,
            today = LocalDate(2026, 2, 1)
        )
        val country = summary.kinds.first { it.kind == AnalyticsKind.COUNTRY }
        val airport = summary.kinds.first { it.kind == AnalyticsKind.AIRPORT }
        val city = summary.kinds.first { it.kind == AnalyticsKind.CITY }
        val annual = WrappedAnnualInput(
            period = 2025,
            countries = country.inPeriod,
            newCountries = country.new,
            revisitedCountries = country.revisited,
            firstUnknownCountries = country.firstUnknown,
            airports = airport.inPeriod,
            flights = summary.flights.count,
            dateOnlyFlights = summary.flights.dateOnly,
            monthOnlyFlights = summary.flights.monthOnly,
            yearOnlyFlights = summary.flights.yearOnly,
            distanceKm = summary.flights.distanceKm,
            distanceCoverage = WrappedMetricCoverage(WrappedCoverageState.valueOf(summary.flights.distanceCoverage.state.name), summary.flights.distanceCoverage.missingCount),
            minutesInAir = summary.flights.minutesInAir,
            minutesCoverage = WrappedMetricCoverage(WrappedCoverageState.valueOf(summary.flights.minutesCoverage.state.name), summary.flights.minutesCoverage.missingCount),
            newAirports = airport.new,
            newCities = city.new,
            newContinents = summary.continents.new,
            comparison = summary.comparison?.let {
                WrappedAnnualComparison("${it.from.start}..${it.from.end}", "${it.to.start}..${it.to.end}", it.countries, it.newCountries, it.flights, it.newAirports, it.noEarlierRecords)
            },
            recordsStart = summary.recordsStart?.toString()
        )
        val deck = WrappedDeckBuilder.build(WrappedInput(timedFlights, airports, annualByYear = mapOf(2025 to annual)), 2025)
        val passport = deck.first { it.kind == WrappedSlideKind.YEAR_PASSPORT }
        assertEquals(WrappedValue.Count(country.inPeriod.toLong()), passport.line("wrapped.line.countries_visited")!!.value)
        assertEquals(WrappedValue.Counted(country.new.toLong(), "wrapped.note.new_count"), passport.line("wrapped.line.countries_visited")!!.notes.single().value)
        assertEquals(WrappedValue.Count(summary.flights.count.toLong()), passport.line("wrapped.line.flights")!!.value)
        assertEquals(WrappedValue.AtLeast(WrappedValue.Duration(110)), passport.line("wrapped.line.time_in_air")!!.value)
        assertNull(passport.line("wrapped.line.airport_countries"))
        assertFalse(passport.timedFlightSubset)

        val collector = deck.firstOrNull { it.kind == WrappedSlideKind.AIRPORT_COLLECTOR }
        assertNotNull(collector)
        assertNotNull(collector.line("wrapped.line.airport_countries"))

        val discoveries = deck.first { it.kind == WrappedSlideKind.YEAR_DISCOVERIES }
        assertEquals(WrappedValue.Count(country.new.toLong()), discoveries.line("wrapped.slide.year_discoveries.countries")!!.value)
        assertEquals(WrappedValue.Count(airport.new.toLong()), discoveries.line("wrapped.slide.year_discoveries.airports")!!.value)
        assertEquals(WrappedValue.Count(city.new.toLong()), discoveries.line("wrapped.slide.year_discoveries.cities")!!.value)
        assertNull(discoveries.line("wrapped.slide.year_discoveries.unesco"))
        assertNull(discoveries.line("wrapped.slide.year_discoveries.sights"))
        assertNull(discoveries.line("wrapped.slide.year_discoveries.records_start"), "records started in 2024, not 2025")
        assertTrue(discoveries.lines.filter { it.labelKey.startsWith("wrapped.slide.year_discoveries.") }.all {
            it.notes.single().value == WrappedValue.TextKey("wrapped.slide.year_discoveries.caption")
        })
    }

    @Test fun coarseOnlyYearBuildsPassportAndComparisonWithoutTimedSubsetFlag() {
        val annual = sampleAnnualDto(
            year = 2023,
            countries = 2,
            newCountries = 1,
            airportsCount = 3,
            newAirports = 2,
            flights = 3,
            dateOnly = 1,
            monthOnly = 1,
            yearOnly = 1,
            distanceKm = 4200,
            minutesInAir = 0,
            minutesState = "UNAVAILABLE",
            recordsStart = "2020-01-15",
            comparison = TravelAnalyticsComparisonDto(
                from = TravelAnalyticsRangeDto("2023-01-01", "2023-12-31"),
                to = TravelAnalyticsRangeDto("2022-01-01", "2022-12-31"),
                countries = 1,
                newCountries = 0,
                flights = 1,
                newAirports = 1,
                noEarlierRecords = false
            )
        ).toWrappedAnnualInput(2023)
        val deck = WrappedDeckBuilder.build(WrappedInput(flights = emptyList(), annualByYear = mapOf(2023 to annual)), 2023)
        val passport = deck.first { it.kind == WrappedSlideKind.YEAR_PASSPORT }
        assertEquals(WrappedValue.Count(3), passport.line("wrapped.line.flights")!!.value)
        assertNull(passport.line("wrapped.line.time_in_air"))
        assertNull(passport.line("wrapped.line.airport_countries"))
        assertFalse(passport.timedFlightSubset)

        val yoy = deck.first { it.kind == WrappedSlideKind.YEAR_VS_LAST }
        assertFalse(yoy.timedFlightSubset)
        assertEquals(WrappedValue.Text("+50%"), yoy.line("wrapped.line.yoy_flights")!!.value)
        assertEquals(WrappedValue.Counted(2, "wrapped.note.year_before"), yoy.line("wrapped.line.flights")!!.notes.single().value)
    }

    @Test fun firstRecordedYearOmitsComparisonAndNamesRecordsStart() {
        val annual = sampleAnnualDto(
            year = 2026,
            recordsStart = "2026-03-14",
            comparison = TravelAnalyticsComparisonDto(
                from = TravelAnalyticsRangeDto("2026-01-01", "2026-12-31"),
                to = TravelAnalyticsRangeDto("2025-01-01", "2025-12-31"),
                countries = 0,
                newCountries = 0,
                flights = 0,
                newAirports = 0,
                noEarlierRecords = true
            )
        ).toWrappedAnnualInput(2026)
        val deck = WrappedDeckBuilder.build(WrappedInput(annualByYear = mapOf(2026 to annual)), 2026)
        assertTrue(deck.none { it.kind == WrappedSlideKind.YEAR_VS_LAST })
        val discoveries = deck.first { it.kind == WrappedSlideKind.YEAR_DISCOVERIES }
        assertEquals(
            WrappedValue.Month(3, 2026),
            discoveries.line("wrapped.slide.year_discoveries.records_start")!!.value
        )
    }

    @Test fun lifetimeAndJourneyDecksAreUnchangedByAnnualInput() {
        val annual = sampleAnnualDto().toWrappedAnnualInput(2025)
        val baseInput = WrappedInput(
            flights = timedFlights,
            airports = airports,
            countriesVisited = 3,
            videoFlightCountsByYear = mapOf(2024 to 1L, 2025 to 2L),
            videoFlightDistancesByYear = mapOf(2024 to 890.0, 2025 to 10_240.0)
        )
        val withAnnual = baseInput.copy(annualByYear = mapOf(2025 to annual))
        assertEquals(WrappedDeckBuilder.build(baseInput), WrappedDeckBuilder.build(withAnnual))
        val range = WrappedRange(LocalDate(2025, 3, 1), LocalDate(2025, 6, 30))
        assertEquals(WrappedDeckBuilder.build(baseInput, range = range), WrappedDeckBuilder.build(withAnnual, range = range))
    }

    @Test fun redactionHidesNamesDatesAndFlightNumbersOnAnnualSlides() {
        val annual = sampleAnnualDto(year = 2025, recordsStart = "2025-03-01").toWrappedAnnualInput(2025)
        val deck = WrappedDeckBuilder.build(
            WrappedInput(timedFlights, airports, annualByYear = mapOf(2025 to annual)),
            year = 2025,
            redaction = WrappedRedaction(numbersOnly = true)
        )
        val passport = deck.first { it.kind == WrappedSlideKind.YEAR_PASSPORT }
        assertTrue(passport.lines.all { it.kind == WrappedLineKind.FIGURE })
        val longest = passport.line("wrapped.line.longest_flight")
        assertNotNull(longest)
        assertEquals(WrappedValue.Kilometres(9350), longest.value)
        assertEquals(WrappedLineKind.FIGURE, longest.kind)
        assertTrue(longest.notes.isEmpty())
        assertNull(passport.line("wrapped.line.rarest_airport"))
        assertNull(passport.line("wrapped.line.year"))
        val busiest = passport.line("wrapped.line.busiest_month")
        assertNotNull(busiest)
        assertEquals(WrappedValue.Counted(1, "wrapped.note.flights"), busiest.value)
        assertEquals(WrappedLineKind.FIGURE, busiest.kind)

        val discoveries = deck.first { it.kind == WrappedSlideKind.YEAR_DISCOVERIES }
        assertTrue(discoveries.lines.all { it.kind == WrappedLineKind.FIGURE })
        assertNull(discoveries.line("wrapped.slide.year_discoveries.records_start"))
        assertNull(discoveries.line("wrapped.line.year"))

        val yoy = deck.first { it.kind == WrappedSlideKind.YEAR_VS_LAST }
        assertTrue(yoy.lines.all { it.kind == WrappedLineKind.FIGURE })
    }
}

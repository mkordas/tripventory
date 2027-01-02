@file:OptIn(io.kotest.common.ExperimentalKotest::class)

package io.tripventory.shared.domain.analytics

import io.kotest.core.spec.style.FunSpec
import io.kotest.property.PropTestConfig
import io.kotest.property.checkAll
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TravelAnalyticsTest : FunSpec({
    test("a prior visit wins over a crossing and only independent sources make first visits uncertain") {
        val range = AnalyticsPeriod.Year(2024).range()
        val inside = countryEvidence("2024-01-03")
        val same = countryEvidence(WrappedSpan(LocalDate(2023, 12, 31), LocalDate(2024, 1, 2)))
        val other = countryEvidence(same.span!!, id = "independent")
        val earlier = countryEvidence("2023-02-01")
        fun status(vararg rows: AnalyticsEvidence) = TravelAnalytics.boundedEntityStatus(rows.toList(), range)
        assertEquals(AnalyticsStatus.NEW, status(same, inside))
        assertEquals(AnalyticsStatus.POSSIBLE, status(other))
        assertEquals(AnalyticsStatus.FIRST_UNKNOWN, status(inside, other))
        assertEquals(AnalyticsStatus.REVISITED, status(other, earlier, inside))
        assertEquals(AnalyticsStatus.REVISITED, status(inside, other, earlier))
    }

    test("lean country cards equal full item stays and independently selected exact dates across periods") {
        val evidence = listOf(
            countryEvidence("2023-12-30", id = "prior"),
            countryEvidence(WrappedSpan(LocalDate(2023, 12, 31), LocalDate(2024, 1, 2)), id = "crossing exact"),
            countryEvidence("2024-01-03", id = "contiguous"),
            countryEvidence("2024-01-03", id = "duplicate"),
            countryEvidence("2024-01-08", id = "gap"),
            countryEvidence(WrappedSpan.month(2024, 1), id = "coarse", exact = false),
            countryEvidence(null, id = "undated", exact = false),
            countryEvidence(null, entityId = "unknown", exact = false),
            countryEvidence(WrappedSpan.year(2024), entityId = "coarse only", exact = false),
            countryEvidence(WrappedSpan(LocalDate(2023, 12, 31), LocalDate(2024, 1, 2)), entityId = "cross only", exact = false),
            airportEvidence("airport", "2020-01-01"),
        )
        val facts = AnalyticsFacts(evidence = evidence)
        val periods = listOf(
            AnalyticsPeriod.Lifetime, AnalyticsPeriod.Year(2024), AnalyticsPeriod.Year(2023),
            AnalyticsPeriod.Month(2024, 1), AnalyticsPeriod.Through(2024), AnalyticsPeriod.Through(2019),
            AnalyticsPeriod.Range(LocalDate(2024, 1, 3), LocalDate(2024, 1, 8)),
        )
        for (period in periods) {
            val actual = TravelAnalytics.countryOverview(facts, period)
            val items = TravelAnalytics.items(facts, period, AnalyticsKind.COUNTRY, AnalyticsStatus.ALL)
                .map { it as AnalyticsEntityItem }.associateBy { it.entityId }
            assertEquals(items.keys, actual.keys, period.key)
            for ((id, item) in items) {
                val last = evidence.filter { it.entityId == id && it.kind == AnalyticsKind.COUNTRY && it.exactDays }
                    .mapNotNull { it.span }
                    .filter { span ->
                        when (period) {
                            AnalyticsPeriod.Lifetime -> true
                            is AnalyticsPeriod.Through -> span.end.year <= period.year
                            else -> checkNotNull(period.range()).let { span.start >= it.start && span.end <= it.end }
                        }
                    }.maxOfOrNull { it.end }
                assertEquals(TravelAnalytics.CountryOverview(item.stays, item.staysAtLeast, last), actual[id], period.key)
            }
        }
        assertEquals(TravelAnalytics.CountryOverview(2, true, LocalDate(2024, 1, 8)),
            TravelAnalytics.countryOverview(facts, AnalyticsPeriod.Lifetime)["country"])
        assertEquals(TravelAnalytics.CountryOverview(1, true, null),
            TravelAnalytics.countryOverview(facts, AnalyticsPeriod.Lifetime)["unknown"])
    }

    test("lean airport movement projection equals full items across exact coarse undated and circular facts") {
        val evidence = listOf(
            airportEvidence("A", "2024-01-01", "same-flight"),
            airportEvidence("A", "2024-01-01", "same-flight"),
            airportEvidence("A", "2023-12-31", "prior"),
            airportEvidence("B", "2024-01-10", "inside"),
            airportEvidence("B", "2024-01-10", "coarse").copy(span = WrappedSpan.month(2024, 1), exactDays = false),
            airportEvidence("C", "2024-01-01").copy(span = null, exactDays = false),
            airportEvidence("D", "2024-01-01").copy(
                span = WrappedSpan(LocalDate(2023, 12, 31), LocalDate(2024, 1, 1)), exactDays = false),
            countryEvidence("2020-01-01"),
        )
        val facts = AnalyticsFacts(evidence = evidence)
        for (period in listOf(AnalyticsPeriod.Lifetime, AnalyticsPeriod.Year(2024), AnalyticsPeriod.Month(2024, 1),
            AnalyticsPeriod.Through(2024), AnalyticsPeriod.Through(2019),
            AnalyticsPeriod.Range(LocalDate(2024, 1, 5), LocalDate(2024, 1, 15)))) {
            val full = TravelAnalytics.items(facts, period, AnalyticsKind.AIRPORT, AnalyticsStatus.ALL)
                .map { it as AnalyticsEntityItem }.associate { it.entityId to checkNotNull(it.movements) }
            assertEquals(full, TravelAnalytics.airportMovements(facts, period))
        }
    }

    test("incremental duplicate accumulator matches literal pair enumeration in mixed histories") {
        for (seed in 0..40) {
            val rows = (0..39).map { i ->
                val day = LocalDate(2024, 1, 1 + (i * (seed + 1)) % 7)
                val number = listOf(null, "LO1", " lo1 ", "LO2", "")[(i + seed) % 5]
                flight("f$i", day, number = number).copy(
                    originAirportId = "A" + (i % 2),
                    destinationAirportId = if (i % 13 == 0) null else "B" + (i % 3),
                )
            }
            val expected = rows.indices.sumOf { a -> (a + 1 until rows.size).count { b ->
                val x = rows[a]
                val y = rows[b]
                val nx = x.flightNumber?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
                val ny = y.flightNumber?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
                x.destinationAirportId != null && x.originAirportId == y.originAirportId &&
                    x.destinationAirportId == y.destinationAirportId && x.departureSpan.start == y.departureSpan.start &&
                    (nx == null || ny == null || nx == ny)
            } }
            assertEquals(expected, TravelAnalytics.summarize(
                AnalyticsFacts(flights = rows), AnalyticsPeriod.Lifetime, today = LocalDate(2025, 1, 1),
            ).flights.possibleDuplicates)
        }
    }

    test("singleton duplicate buckets promote once and preserve flight counts in every order") {
        val today = LocalDate(2025, 1, 1)
        val day = LocalDate(2024, 1, 1)
        val unique = (0 until 3000).map { index ->
            flight("unique-$index", day.plusDays(index), number = if (index % 2 == 0) null else "LO1")
        }
        fun summary(rows: List<AnalyticsFlight>, period: AnalyticsPeriod = AnalyticsPeriod.Lifetime) =
            TravelAnalytics.summarize(AnalyticsFacts(flights = rows), period, today = today).flights
        assertEquals(3000, summary(unique).count)
        assertEquals(0, summary(unique).possibleDuplicates)
        assertEquals(0, summary(unique.reversed() + flight("collision", day.plusDays(32768))).possibleDuplicates)
        assertEquals(1, summary(unique + flight("repeat", day)).possibleDuplicates)
        assertEquals(day, TravelAnalytics.summarize(AnalyticsFacts(flights = unique.reversed()),
            AnalyticsPeriod.Lifetime, today = today).recordsStart)

        val repeated = listOf(
            flight("a", day, number = " LO1 "),
            flight("b", day, number = "lo1"),
            flight("c", day, number = "LO2"),
            flight("d", day, number = null),
            flight("e", day, number = " "),
        )
        val excluded = listOf(
            flight("other-route", day).copy(originAirportId = "other"),
            flight("unknown-endpoint", day).copy(destinationAirportId = null),
            flight("coarse", day, precision = AnalyticsDatePrecision.MONTH, span = WrappedSpan.month(2024, 1)),
            flight("other-year", "2023-01-01"),
        )
        // 1 same-known pair + 6 known/unknown pairs + 1 unknown/unknown pair.
        for (shift in repeated.indices) {
            val rotated = repeated.drop(shift) + repeated.take(shift)
            for (ordered in listOf(rotated, rotated.reversed())) {
                val rows = ordered + excluded
                val lifetime = summary(rows)
                assertEquals(9, lifetime.count)
                assertEquals(8, lifetime.possibleDuplicates)
                val year = summary(rows, AnalyticsPeriod.Year(2024))
                assertEquals(8, year.count)
                assertEquals(8, year.possibleDuplicates)
                val flagged = TravelAnalytics.items(AnalyticsFacts(flights = rows), AnalyticsPeriod.Lifetime,
                    AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL).filterIsInstance<AnalyticsFlightItem>()
                    .filter { it.possibleDuplicate }.map { it.segmentId }.toSet()
                assertEquals(repeated.map { it.segmentId }.toSet(), flagged)
            }
        }
    }

    test("lifetime continents include undated countries and annual buckets include non-country evidence") {
        val events = listOf(
            countryEvidence(null, entityId = "undated"),
            countryEvidence(null, entityId = "repeat"),
            countryEvidence("2022-01-01", entityId = "repeat"),
            countryEvidence("2022-04-01", entityId = "repeat"),
            airportEvidence("airfield", "2017-01-01"),
        )
        val facts = AnalyticsFacts(evidence = events, continentsOf = mapOf(
            "undated" to setOf("EU", "AS"), "repeat" to setOf("AS"), "airfield" to setOf("AF"),
        ))
        val result = TravelAnalytics.summarize(facts, AnalyticsPeriod.Lifetime, today = LocalDate(2025, 6, 1))
        assertEquals(AnalyticsContinents(2, 0), result.continents)
        assertEquals(AnalyticsKindSummary(AnalyticsKind.COUNTRY, 2, 0, 0, 0, 0, 1), result.kind(AnalyticsKind.COUNTRY))
        assertEquals(listOf(AnalyticsYear(2017, 0, 0, 0), AnalyticsYear(2022, 1, 1, 0)), result.byYear)
    }

    test("annual buckets agree with year reads across ties, coarse overlaps and gaps") {
        val today = LocalDate(2025, 6, 1)
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence(WrappedSpan(LocalDate(2018, 12, 31), LocalDate(2019, 1, 2)), id = "crossing"),
                countryEvidence("2019-01-03", id = "inside"),
                countryEvidence("2019-01-03", id = "tie"),
                countryEvidence("2023-06-01", id = "repeat"),
                countryEvidence("2023-07-01", entityId = "second"),
                countryEvidence(null, entityId = "undated"),
            ),
            flights = listOf(flight("annual", "2021-01-01", AnalyticsDatePrecision.YEAR, span = WrappedSpan.year(2021))),
        )
        val annual = TravelAnalytics.summarize(facts, AnalyticsPeriod.Lifetime, today = today).byYear
        assertEquals(listOf(2018, 2019, 2021, 2023), annual.map { it.year })
        annual.forEach { row ->
            val single = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(row.year), today = today)
            val countries = single.kind(AnalyticsKind.COUNTRY)
            assertEquals(AnalyticsYear(row.year, countries.inPeriod, countries.new, single.flights.count), row)
        }
    }

    test("shared interval placement keeps inclusive bounds and unknown dates distinct") {
        val from = LocalDate(2026, 12, 1)
        val to = LocalDate(2026, 12, 31)
        assertEquals(Placement.INSIDE, classifyPeriodPlacement(from, to, from, to))
        assertEquals(Placement.INSIDE, classifyPeriodPlacement(to, to, from, to))
        assertEquals(Placement.CROSSING, classifyPeriodPlacement(from.plusDays(-1), from, from, to))
        assertEquals(Placement.CROSSING, classifyPeriodPlacement(to, to.plusDays(1), from, to))
        assertEquals(Placement.OUTSIDE, classifyPeriodPlacement(to.plusDays(1), to.plusDays(1), from, to))
        assertEquals(Placement.UNDATED, classifyPeriodPlacement(null, from, from, to))
        assertEquals(Placement.UNDATED, classifyPeriodPlacement(to, null, from, to))
    }

    test("a landing is new in every containing period and absent from 2023") {
        val facts = AnalyticsFacts(
            evidence = listOf(countryEvidence("2024-03-04")),
            continentsOf = mapOf("country" to setOf("EU")),
        )

        listOf(
            AnalyticsPeriod.Year(2024),
            AnalyticsPeriod.Month(2024, 3),
            AnalyticsPeriod.Range(LocalDate(2024, 3, 1), LocalDate(2024, 3, 31)),
        ).forEach { period ->
            val summary = TravelAnalytics.summarize(facts, period, today = LocalDate(2024, 6, 30))
            assertEquals(1, summary.kind(AnalyticsKind.COUNTRY).inPeriod)
            assertEquals(1, summary.kind(AnalyticsKind.COUNTRY).new)
            assertEquals(1, summary.continents.inPeriod)
            assertEquals(1, summary.continents.new)
        }
        val older = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2023), today = LocalDate(2024, 6, 30))
        assertEquals(0, older.kind(AnalyticsKind.COUNTRY).inPeriod)
    }

    test("an earlier visit makes a later country revisited") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence("2023-05-01"),
                countryEvidence("2024-03-04", id = "second"),
            ),
        )
        val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2024), today = LocalDate(2024, 6, 30))

        assertEquals(1, summary.kind(AnalyticsKind.COUNTRY).revisited)
    }

    test("undated evidence does not veto the first recorded dated visit") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence(null, id = "undated"),
                countryEvidence("2024-03-04"),
            ),
        )
        val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2024), today = LocalDate(2024, 6, 30))
        val item = TravelAnalytics.items(facts, AnalyticsPeriod.Year(2024), AnalyticsKind.COUNTRY, AnalyticsStatus.NEW)
            .single() as AnalyticsEntityItem

        assertEquals(1, summary.kind(AnalyticsKind.COUNTRY).new)
        assertEquals(AnalyticsUnknownReason.UNDATED_SOURCE, item.unknownReason)
    }

    test("an independent crossing visit makes the first visit unknown") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence(WrappedSpan(LocalDate(2024, 2, 20), LocalDate(2024, 3, 10)), id = "crossing"),
                countryEvidence("2024-03-15", id = "inside"),
            ),
        )
        val onlyCrossing = AnalyticsFacts(evidence = listOf(facts.evidence.first()))

        val crossingSummary = TravelAnalytics.summarize(onlyCrossing, AnalyticsPeriod.Month(2024, 3), today = LocalDate(2024, 6, 30))
        val bothSummary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Month(2024, 3), today = LocalDate(2024, 6, 30))

        assertEquals(1, crossingSummary.kind(AnalyticsKind.COUNTRY).possible)
        assertEquals(1, bothSummary.kind(AnalyticsKind.COUNTRY).firstUnknown)

        val endCrossing = AnalyticsFacts(
            evidence = listOf(
                countryEvidence("2024-03-04", id = "inside"),
                countryEvidence(
                    WrappedSpan(LocalDate(2024, 3, 20), LocalDate(2024, 4, 10)),
                    id = "end-crossing",
                ),
            ),
        )
        val endCrossingSummary = TravelAnalytics.summarize(
            endCrossing,
            AnalyticsPeriod.Month(2024, 3),
            today = LocalDate(2024, 6, 30),
        )
        assertEquals(1, endCrossingSummary.kind(AnalyticsKind.COUNTRY).new)
        assertEquals(0, endCrossingSummary.kind(AnalyticsKind.COUNTRY).firstUnknown)
    }

    test("a stop dated only by its trip crosses both years and a landing makes 2023 definite") {
        val span = WrappedSpan(LocalDate(2023, 12, 28), LocalDate(2024, 1, 3))
        val trip = AnalyticsFacts(evidence = listOf(countryEvidence(span, id = "trip")))
        val withLanding = AnalyticsFacts(
            evidence = listOf(
                trip.evidence.single(),
                countryEvidence("2023-12-28", id = "landing"),
            ),
        )

        listOf(AnalyticsPeriod.Year(2023), AnalyticsPeriod.Year(2024)).forEach { period ->
            val summary = TravelAnalytics.summarize(trip, period, today = LocalDate(2024, 6, 30))
            assertEquals(1, summary.kind(AnalyticsKind.COUNTRY).possible)
        }
        val range = TravelAnalytics.summarize(
            trip,
            AnalyticsPeriod.Range(LocalDate(2023, 12, 20), LocalDate(2024, 1, 10)),
            today = LocalDate(2024, 6, 30),
        )
        assertEquals(1, range.kind(AnalyticsKind.COUNTRY).inPeriod)
        val landing = TravelAnalytics.summarize(withLanding, AnalyticsPeriod.Year(2023), today = LocalDate(2024, 6, 30))
        assertEquals(1, landing.kind(AnalyticsKind.COUNTRY).inPeriod)
    }

    test("year precision is inside its year and possible in each month") {
        val span = WrappedSpan(LocalDate(2024, 1, 1), LocalDate(2024, 12, 31))
        val facts = AnalyticsFacts(evidence = listOf(countryEvidence(span, exact = false)))

        val year = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2024), today = LocalDate(2024, 6, 30))
        assertEquals(1, year.kind(AnalyticsKind.COUNTRY).inPeriod)
        (1..12).forEach { month ->
            val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Month(2024, month), today = LocalDate(2024, 6, 30))
            assertEquals(1, summary.kind(AnalyticsKind.COUNTRY).possible)
        }
    }

    test("flights and their endpoints belong to their local-date periods") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                airportEvidence("airport-1", "2023-12-31"),
                airportEvidence("airport-2", "2024-01-01"),
            ),
            flights = listOf(flight("segment-1", "2023-12-31")),
        )

        val departing = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2023), today = LocalDate(2024, 6, 30))
        val arriving = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2024), today = LocalDate(2024, 6, 30))

        assertEquals(1, departing.flights.count)
        assertEquals(1, departing.kind(AnalyticsKind.AIRPORT).inPeriod)
        assertEquals(1, arriving.kind(AnalyticsKind.AIRPORT).inPeriod)
    }

    test("coarse flights count in containing periods and stay possible in narrower ones") {
        val month = WrappedSpan.month(2024, 3)
        val year = WrappedSpan.year(2024)
        val facts = AnalyticsFacts(
            flights = listOf(
                flight("date-only", "2024-03-04", AnalyticsDatePrecision.DATE_ONLY),
                flight("month", month.start, AnalyticsDatePrecision.MONTH, span = month),
                flight("year", year.start, AnalyticsDatePrecision.YEAR, span = year),
            ),
        )

        val lifetime = TravelAnalytics.summarize(facts, AnalyticsPeriod.Lifetime, today = LocalDate(2024, 6, 30))
        val annual = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2024), today = LocalDate(2024, 6, 30))
        val march = TravelAnalytics.summarize(facts, AnalyticsPeriod.Month(2024, 3), today = LocalDate(2024, 6, 30))

        assertEquals(3, lifetime.flights.count)
        assertEquals(3, annual.flights.count)
        assertEquals(1, annual.flights.dateOnly)
        assertEquals(1, annual.flights.monthOnly)
        assertEquals(1, annual.flights.yearOnly)
        assertEquals(2, march.flights.count)
        assertEquals(1, march.flights.possible)
        assertEquals(AnalyticsCoverageState.UNAVAILABLE, march.flights.minutesCoverage.state)
        val mixed = TravelAnalytics.summarize(
            facts.copy(flights = facts.flights + flight("timed", "2024-03-15")),
            AnalyticsPeriod.Month(2024, 3),
            today = LocalDate(2024, 6, 30),
        )
        assertEquals(AnalyticsCoverageState.PARTIAL, mixed.flights.minutesCoverage.state)
        assertEquals(60L, mixed.flights.minutesInAir)
    }

    test("touching exact evidence and duplicated landings merge into one stay") {
        val consecutive = (0..5).map { day ->
            countryEvidence(LocalDate(2024, 3, 1).plusDays(day), id = "evidence-$day")
        }
        val facts = AnalyticsFacts(evidence = consecutive)
        val item = TravelAnalytics.items(
            facts,
            AnalyticsPeriod.Month(2024, 3),
            AnalyticsKind.COUNTRY,
            AnalyticsStatus.NEW,
        ).single() as AnalyticsEntityItem

        assertEquals(1, item.stays)
        assertFalse(item.staysAtLeast)

        val duplicated = AnalyticsFacts(
            evidence = listOf(
                countryEvidence("2024-03-01", id = "one"),
                countryEvidence("2024-03-01", id = "two"),
            ),
        )
        val duplicatedItem = TravelAnalytics.items(
            duplicated,
            AnalyticsPeriod.Month(2024, 3),
            AnalyticsKind.COUNTRY,
            AnalyticsStatus.NEW,
        ).single() as AnalyticsEntityItem
        assertEquals(1, duplicatedItem.stays)
    }

    test("separate exact stays count and a coarse stay is a lower bound") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence("2024-03-01"),
                countryEvidence("2024-07-01", id = "july"),
            ),
        )
        val exact = TravelAnalytics.items(
            facts,
            AnalyticsPeriod.Year(2024),
            AnalyticsKind.COUNTRY,
            AnalyticsStatus.NEW,
        ).single() as AnalyticsEntityItem

        val coarseFacts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence(WrappedSpan.month(2024, 3), exact = false),
            ),
        )
        val coarse = TravelAnalytics.items(
            coarseFacts,
            AnalyticsPeriod.Year(2024),
            AnalyticsKind.COUNTRY,
            AnalyticsStatus.NEW,
        ).single() as AnalyticsEntityItem

        assertEquals(2, exact.stays)
        assertEquals(1, coarse.stays)
        assertTrue(coarse.staysAtLeast)

        val longThenLater = AnalyticsFacts(
            evidence = listOf(
                countryEvidence(WrappedSpan(LocalDate(2024, 3, 1), LocalDate(2024, 3, 10)), id = "long"),
                countryEvidence("2024-03-20", id = "later"),
            ),
        )
        val longThenLaterItem = TravelAnalytics.items(
            longThenLater,
            AnalyticsPeriod.Month(2024, 3),
            AnalyticsKind.COUNTRY,
            AnalyticsStatus.NEW,
        ).single() as AnalyticsEntityItem
        assertEquals(2, longThenLaterItem.stays)
    }

    test("a further visit needs another country or a long gap in between") {
        fun visits(vararg evidence: AnalyticsEvidence) = TravelAnalytics.items(AnalyticsFacts(evidence = evidence.toList()), AnalyticsPeriod.Year(2024), AnalyticsKind.COUNTRY, AnalyticsStatus.ALL)
            .map { it as AnalyticsEntityItem }.associate { it.entityId to it.visits.map { v -> v.start.toString() } }
        fun at(country: String, day: String) = AnalyticsEvidence(country, AnalyticsKind.COUNTRY, WrappedSpan(LocalDate.parse(day), LocalDate.parse(day)), true, AnalyticsSource(AnalyticsKind.COUNTRY, "$country-$day"))
        fun month(country: String, month: Int) = AnalyticsEvidence(country, AnalyticsKind.COUNTRY, WrappedSpan.month(2024, month), false, AnalyticsSource(AnalyticsKind.COUNTRY, "$country-$month"))
        // A landing and a sight four days later belong to one journey.
        assertEquals(listOf("2024-03-01"), visits(at("ES", "2024-03-01"), at("ES", "2024-03-05"))["ES"])
        assertEquals(listOf("2024-03-01", "2024-03-05"), visits(at("ES", "2024-03-01"), at("PT", "2024-03-03"), at("ES", "2024-03-05"))["ES"])
        // On a shared day the order is not known.
        assertEquals(listOf("2024-03-01"), visits(at("FR", "2024-03-01"), at("ES", "2024-03-01"), at("ES", "2024-03-05"))["ES"])
        assertEquals(listOf("2024-01-10", "2024-12-20"), visits(at("ES", "2024-01-10"), at("ES", "2024-12-20"))["ES"])
        // Months: neighbours may be one stay, distant ones are not; a month never doubles a day inside or next to it.
        assertEquals(listOf("2024-01-01", "2024-12-01"), visits(month("ES", 1), month("ES", 12))["ES"])
        assertEquals(listOf("2024-04-01"), visits(month("AL", 4), month("AL", 5))["AL"])
        assertEquals(listOf("2024-04-28", "2024-09-01"), visits(at("AL", "2024-04-28"), month("AL", 5), month("AL", 9))["AL"])
        val year = AnalyticsEvidence("ES", AnalyticsKind.COUNTRY, WrappedSpan.year(2024), false, AnalyticsSource(AnalyticsKind.COUNTRY, "year"))
        assertEquals(emptyList(), visits(year, at("ES", "2024-01-10"), at("ES", "2024-12-20"))["ES"])
    }

    test("coarse observations cannot inflate the minimum number of stays") {
        val period = AnalyticsPeriod.Year(2024)
        val coarse = listOf(
            countryEvidence(WrappedSpan.month(2024, 3), id = "month", exact = false),
            countryEvidence(WrappedSpan.year(2024), id = "year", exact = false),
        )
        val exact = listOf(countryEvidence("2024-03-01", id = "march"), countryEvidence("2024-07-01", id = "july"))
        fun item(facts: List<AnalyticsEvidence>, selection: AnalyticsPeriod = period): AnalyticsEntityItem =
            TravelAnalytics.items(AnalyticsFacts(evidence = facts), selection, AnalyticsKind.COUNTRY,
                AnalyticsStatus.ALL).single() as AnalyticsEntityItem

        assertEquals(1, item(coarse).stays)
        assertTrue(item(coarse).staysAtLeast)
        assertEquals(2, item(coarse + exact).stays)
        assertTrue(item(coarse + exact).staysAtLeast)
        assertEquals(2, item(exact).stays)
        assertFalse(item(exact).staysAtLeast)
        val undated = item(listOf(countryEvidence(null, id = "undated")), AnalyticsPeriod.Lifetime)
        assertEquals(1, undated.stays)
        assertTrue(undated.staysAtLeast)
    }

    test("airport movements count one endpoint per segment") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                airportEvidence("airport", "2024-03-01", id = "landing"),
                airportEvidence("airport", "2024-03-02", id = "takeoff"),
            ),
        )
        val item = TravelAnalytics.items(
            facts,
            AnalyticsPeriod.Month(2024, 3),
            AnalyticsKind.AIRPORT,
            AnalyticsStatus.NEW,
        ).single() as AnalyticsEntityItem

        assertEquals(2, item.movements)
    }

    test("possible duplicate flights still both count") {
        val facts = AnalyticsFacts(
            flights = listOf(
                flight("segment-1", "2024-03-01", number = "LO123"),
                flight("segment-2", "2024-03-01", number = "LO123"),
            ),
        )
        val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Month(2024, 3), today = LocalDate(2024, 6, 30))
        val rows = TravelAnalytics.items(facts, AnalyticsPeriod.Month(2024, 3), AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL)

        assertEquals(2, summary.flights.count)
        assertEquals(1, summary.flights.possibleDuplicates)
        assertEquals(2, rows.size)
        assertEquals(AnalyticsKind.entries, summary.kinds.map { it.kind })
        assertTrue(rows.all { (it as AnalyticsFlightItem).possibleDuplicate })

        val coarse = AnalyticsFacts(
            flights = listOf(
                flight("coarse-1", "2024-03-01", AnalyticsDatePrecision.MONTH, number = "LO123", span = WrappedSpan.month(2024, 3)),
                flight("coarse-2", "2024-03-01", AnalyticsDatePrecision.MONTH, number = "LO123", span = WrappedSpan.month(2024, 3)),
            ),
        )
        val coarseSummary = TravelAnalytics.summarize(coarse, AnalyticsPeriod.Month(2024, 3), today = LocalDate(2024, 6, 30))
        assertEquals(0, coarseSummary.flights.possibleDuplicates)
    }

    test("duplicate candidates match missing numbers without matching different known numbers") {
        val flights = listOf(
            flight("a", "2024-03-01", number = "LO123"),
            flight("b", "2024-03-01", AnalyticsDatePrecision.DATE_ONLY, number = "lo123"),
            flight("c", "2024-03-01", number = "LO124"),
            flight("d", "2024-03-01", number = null),
            flight("e", "2024-03-01", number = " "),
            flight("other-route", "2024-03-01", number = null).copy(destinationAirportId = "other"),
            flight("other-day", "2024-03-02", number = "LO123"),
            flight("unknown-diversion-a","2024-03-01",number="LO123").copy(destinationAirportId=null,distanceKm=null,diverted=true),
            flight("unknown-diversion-b","2024-03-01",number="LO123").copy(destinationAirportId=null,distanceKm=null,diverted=true),
            flight("coarse", "2024-03-01", AnalyticsDatePrecision.MONTH, span = WrappedSpan.month(2024, 3)),
        )
        val facts = AnalyticsFacts(flights = flights)
        val period = AnalyticsPeriod.Month(2024, 3)
        val summary = TravelAnalytics.summarize(facts, period, today = LocalDate(2024, 6, 30))
        val rows = TravelAnalytics.items(facts, period, AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL)
            .map { it as AnalyticsFlightItem }
        // 1 equal known pair + 6 mixed known/unknown pairs + 1 unknown pair.
        assertEquals(8, summary.flights.possibleDuplicates)
        assertEquals(flights.size, summary.flights.count)
        assertEquals(setOf("a", "b", "c", "d", "e"), rows.filter { it.possibleDuplicate }.map { it.segmentId }.toSet())
        val knownOnly = AnalyticsFacts(flights = flights.take(3))
        assertEquals(1, TravelAnalytics.summarize(knownOnly, period, today = LocalDate(2024, 6, 30)).flights.possibleDuplicates)
        assertEquals(setOf("a", "b"),
            TravelAnalytics.items(knownOnly, period, AnalyticsItemKind.FLIGHT, AnalyticsStatus.ALL)
                .map { it as AnalyticsFlightItem }.filter { it.possibleDuplicate }.map { it.segmentId }.toSet())
    }

    test("records start is reported and 2023 starts the recorded history") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence(null, id = "undated"),
                countryEvidence("2023-03-04"),
            ),
        )
        val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2023), today = LocalDate(2024, 6, 30))

        assertEquals(LocalDate(2023, 3, 4), summary.recordsStart)
        assertEquals(1, summary.kind(AnalyticsKind.COUNTRY).new)
    }

    test("year and month comparisons use the matching earlier period") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence("2023-02-01", entityId = "country-2023", id = "2023-country"),
                airportEvidence("airport-2023", "2023-02-01"),
                airportEvidence("second-airport-2023", "2023-02-02"),
                countryEvidence("2024-02-01", entityId = "country-2024", id = "2024-country"),
                airportEvidence("airport-2024", "2024-02-01"),
            ),
            flights = listOf(
                flight("flight-2023", "2023-02-01"),
                flight("late-flight-2023", "2023-11-01"),
                flight("flight-2024", "2024-02-01"),
                flight("extra-flight-2024", "2024-03-01"),
                flight("future-flight-2024", "2024-08-01"),
            ),
        )

        val year = TravelAnalytics.summarize(
            facts,
            AnalyticsPeriod.Year(2024),
            compare = true,
            today = LocalDate(2024, 6, 30),
        )
        val month = TravelAnalytics.summarize(
            facts,
            AnalyticsPeriod.Month(2024, 2),
            compare = true,
            today = LocalDate(2024, 6, 30),
        )

        assertEquals(WrappedSpan(LocalDate(2024, 1, 1), LocalDate(2024, 6, 30)), year.comparison?.from?.let { WrappedSpan(it.start, it.end) })
        assertEquals(0, year.comparison?.countries)
        assertEquals(0, year.comparison?.newCountries)
        assertEquals(1, year.comparison?.flights)
        assertEquals(-1, year.comparison?.newAirports)
        assertEquals(LocalDate(2023, 2, 1), year.comparison?.earlierRecordsStart)
        assertEquals(AnalyticsYear(2023, countries = 1, newCountries = 1, flights = 2), year.comparison?.earlierFullYear)
        assertNull(month.comparison?.earlierFullYear)
        assertEquals(0, month.comparison?.countries)
        assertEquals(0, month.comparison?.flights)
        assertEquals(-1, month.comparison?.newAirports)
    }

    test("a full earlier year can exist even before the earlier matching dates have records") {
        val facts = AnalyticsFacts(flights = listOf(flight("late-earlier-flight", "2023-11-01")))
        val comparison = TravelAnalytics.summarize(
            facts, AnalyticsPeriod.Year(2024), compare = true, today = LocalDate(2024, 6, 30)
        ).comparison
        assertTrue(comparison?.noEarlierRecords == true)
        assertNull(comparison?.earlierRecordsStart)
        assertEquals(1, comparison?.earlierFullYear?.flights)
    }

    test("a comparison before the records start says no earlier records") {
        val facts = AnalyticsFacts(evidence = listOf(countryEvidence("2024-02-01")))

        val comparison = TravelAnalytics.summarize(
            facts,
            AnalyticsPeriod.Month(2024, 2),
            compare = true,
            today = LocalDate(2024, 6, 30),
        ).comparison

        assertTrue(comparison?.noEarlierRecords == true)
        assertEquals(0, comparison?.countries)
    }

    test("range and lifetime have no comparison and through reports undated evidence separately") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence("2019-02-01"),
                countryEvidence(null, id = "undated-for-dated-country"),
                countryEvidence(null, entityId = "undated-country", id = "undated-only"),
            ),
            continentsOf = mapOf("country" to setOf("EU"), "undated-country" to setOf("AS")),
        )

        val range = TravelAnalytics.summarize(
            facts,
            AnalyticsPeriod.Range(LocalDate(2024, 1, 1), LocalDate(2024, 12, 31)),
            compare = true,
            today = LocalDate(2024, 6, 30),
        )
        val lifetime = TravelAnalytics.summarize(facts, AnalyticsPeriod.Lifetime, compare = true, today = LocalDate(2024, 6, 30))
        val through = TravelAnalytics.summarize(facts, AnalyticsPeriod.Through(2019), today = LocalDate(2024, 6, 30))

        assertNull(range.comparison)
        assertNull(lifetime.comparison)
        assertEquals(1, through.kind(AnalyticsKind.COUNTRY).inPeriod)
        assertEquals(1, through.kind(AnalyticsKind.COUNTRY).undatedOnly)
        assertEquals(2, lifetime.continents.inPeriod)
        assertEquals(1, through.continents.inPeriod)
        val beforeRecords = TravelAnalytics.summarize(facts, AnalyticsPeriod.Through(2018), today = LocalDate(2024, 6, 30))
        assertEquals(0, beforeRecords.kind(AnalyticsKind.COUNTRY).inPeriod)
        assertEquals(1, beforeRecords.kind(AnalyticsKind.COUNTRY).undatedOnly)
        assertEquals(0, beforeRecords.continents.inPeriod)
    }

    test("a new country does not make an already visited continent new") {
        val facts = AnalyticsFacts(
            evidence = listOf(
                countryEvidence("2023-08-01", entityId = "poland", id = "earlier"),
                countryEvidence("2024-04-04", entityId = "germany", id = "new-country"),
                countryEvidence("2024-04-09", entityId = "turkey", id = "cross-continent-country"),
            ),
            continentsOf = mapOf("poland" to setOf("EU"), "germany" to setOf("EU"), "turkey" to setOf("EU", "AS")),
        )
        val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2024), today = LocalDate(2025, 1, 1))
        assertEquals(2, summary.kind(AnalyticsKind.COUNTRY).new)
        assertEquals(2, summary.continents.inPeriod)
        assertEquals(1, summary.continents.new)
    }

    test("count in period excludes possible entities for generated evidence") {
        checkAll<Int, Int>(500, PropTestConfig(seed = 2026122001)) { insideSeed, crossingSeed ->
            val facts = AnalyticsFacts(
                evidence = buildList {
                    repeat(insideSeed % 12 + 1) { index ->
                        add(countryEvidence("2024-03-0${index % 9 + 1}", id = "inside-$index"))
                    }
                    if (crossingSeed % 2 == 0) {
                        add(
                            countryEvidence(
                                WrappedSpan(LocalDate(2024, 2, 20), LocalDate(2024, 3, 10)),
                                id = "crossing",
                            ),
                        )
                    }
                },
            )
            val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Month(2024, 3), today = LocalDate(2024, 6, 30))
            val kind = summary.kind(AnalyticsKind.COUNTRY)

            assertEquals(kind.inPeriod, kind.new + kind.revisited + kind.firstUnknown)
            assertTrue(kind.possible <= 1)
        }
    }
})

private fun AnalyticsSummary.kind(kind: AnalyticsKind): AnalyticsKindSummary =
    kinds.single { it.kind == kind }

private fun countryEvidence(
    date: String?,
    entityId: String = "country",
    id: String = "source",
    exact: Boolean = true,
): AnalyticsEvidence = AnalyticsEvidence(
    entityId = entityId,
    kind = AnalyticsKind.COUNTRY,
    span = date?.let(WrappedSpan::of),
    exactDays = exact,
    source = AnalyticsSource(AnalyticsKind.COUNTRY, id),
)

private fun countryEvidence(
    span: WrappedSpan,
    entityId: String = "country",
    id: String = "source",
    exact: Boolean = true,
): AnalyticsEvidence = AnalyticsEvidence(
    entityId = entityId,
    kind = AnalyticsKind.COUNTRY,
    span = span,
    exactDays = exact,
    source = AnalyticsSource(AnalyticsKind.COUNTRY, id),
)

private fun countryEvidence(
    date: LocalDate,
    entityId: String = "country",
    id: String = "source",
    exact: Boolean = true,
): AnalyticsEvidence = countryEvidence(WrappedSpan.day(date), entityId, id, exact)

private fun airportEvidence(
    entityId: String,
    date: String,
    id: String = entityId,
): AnalyticsEvidence = AnalyticsEvidence(
    entityId = entityId,
    kind = AnalyticsKind.AIRPORT,
    span = WrappedSpan.of(date),
    exactDays = true,
    source = AnalyticsSource(AnalyticsKind.AIRPORT, id),
)

private fun flight(
    segmentId: String,
    date: String,
    precision: AnalyticsDatePrecision = AnalyticsDatePrecision.EXACT_INSTANT,
    number: String? = null,
    span: WrappedSpan? = null,
): AnalyticsFlight {
    val day = LocalDate.parse(date)
    return flight(segmentId, day, precision, number, span ?: WrappedSpan.day(day))
}

private fun flight(
    segmentId: String,
    date: LocalDate,
    precision: AnalyticsDatePrecision = AnalyticsDatePrecision.EXACT_INSTANT,
    number: String? = null,
    span: WrappedSpan = WrappedSpan.day(date),
): AnalyticsFlight = AnalyticsFlight(
    segmentId = segmentId,
    departureSpan = span,
    datePrecision = precision,
    originAirportId = "origin",
    destinationAirportId = "destination",
    distanceKm = 100.0,
    airMinutes = if (precision == AnalyticsDatePrecision.EXACT_INSTANT) 60 else null,
    flightNumber = number,
)

private fun LocalDate.plusDays(days: Int): LocalDate = plus(days, kotlinx.datetime.DateTimeUnit.DAY)

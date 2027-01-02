package io.tripventory.compose.explore

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.AlternativeReason
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceAlternativeDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.ExperienceVariantDto
import io.tripventory.shared.api.ExperienceVariantKind
import io.tripventory.shared.api.ExperienceVariantLabel
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.MonthRangeDto
import io.tripventory.shared.api.VisitTimeOfDay
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaceExperienceFormattingTest {
    private val en = UiStrings(UiLanguages.fromTag("en"))
    private val pl = UiStrings(UiLanguages.fromTag("pl"))

    @Test
    fun `formatMonthRanges handles single month, contiguous span, and year-wrap range`() {
        assertEquals(en.shortMonthName(5), formatMonthRanges(listOf(MonthRangeDto(5, 5)), en))
        assertEquals(
            "${en.shortMonthName(4)}–${en.shortMonthName(5)}, ${en.shortMonthName(9)}–${en.shortMonthName(10)}",
            formatMonthRanges(listOf(MonthRangeDto(4, 5), MonthRangeDto(9, 10)), en),
        )
        assertEquals(
            "${pl.shortMonthName(11)}–${pl.shortMonthName(2)}",
            formatMonthRanges(listOf(MonthRangeDto(11, 2)), pl),
        )
    }

    @Test
    fun `formatDurationRange uses one unit across each range`() {
        assertEquals("45 min", formatDurationRange(DurationRangeDto(45, 45), en))
        assertEquals("2 h", formatDurationRange(DurationRangeDto(120, 120), en))
        assertEquals("2–4 h", formatDurationRange(DurationRangeDto(120, 240), en))
        assertEquals("30–45 min", formatDurationRange(DurationRangeDto(30, 45), en))
        assertEquals("90–120 min", formatDurationRange(DurationRangeDto(90, 120), en))
        assertEquals("60–90 min", formatDurationRange(DurationRangeDto(60, 90), en))
        assertEquals("60–90 min", formatDurationRange(DurationRangeDto(60, 90), pl))
        assertEquals("75–90 min", formatDurationRange(DurationRangeDto(75, 90), en))
        assertEquals("3 h–6 days", formatDurationRange(DurationRangeDto(180, 8640), en))
        assertEquals("1–3 days", formatDurationRange(DurationRangeDto(1440, 4320), en))
        assertEquals("4 h–1 day", formatDurationRange(DurationRangeDto(240, 1440), en))
    }

    @Test
    fun `visibleExperienceFactors filters stale entries, prioritizes impact, and caps collapsed view at four`() {
        val factors = listOf(
            ExperienceFactorDto(ExperienceFactorCode.CLEANLINESS_AND_NOISE, FactorPolarity.DIMINISHES, FactorSeverity.LOW, verifiedOn = "2026-12-01"),
            ExperienceFactorDto(ExperienceFactorCode.RENOVATION_CLOSURE, FactorPolarity.DIMINISHES, FactorSeverity.CRITICAL, verifiedOn = "2020-01-01", stale = true),
            ExperienceFactorDto(ExperienceFactorCode.CROWD_PRESSURE, FactorPolarity.DIMINISHES, FactorSeverity.CRITICAL, verifiedOn = "2026-12-01"),
            ExperienceFactorDto(ExperienceFactorCode.VALUE_FOR_MONEY, FactorPolarity.ENHANCES, FactorSeverity.HIGH, verifiedOn = "2026-12-01"),
            ExperienceFactorDto(ExperienceFactorCode.RESERVATION_DEMAND, FactorPolarity.DIMINISHES, FactorSeverity.HIGH, verifiedOn = "2026-12-01"),
            ExperienceFactorDto(ExperienceFactorCode.GUIDE_POLICY, FactorPolarity.CONDITION, FactorSeverity.MODERATE, verifiedOn = "2026-12-01"),
        )
        val guide = ExperienceGuideDto(attractionId = "a1", factors = factors)

        val collapsed = visibleExperienceFactors(guide, expanded = false)
        assertEquals(4, collapsed.size)
        assertEquals(ExperienceFactorCode.CROWD_PRESSURE, collapsed[0].code)
        assertEquals(ExperienceFactorCode.RESERVATION_DEMAND, collapsed[1].code)
        assertEquals(ExperienceFactorCode.VALUE_FOR_MONEY, collapsed[2].code)
        assertEquals(ExperienceFactorCode.GUIDE_POLICY, collapsed[3].code)

        val expanded = visibleExperienceFactors(guide, expanded = true)
        assertEquals(5, expanded.size)
        assertTrue(expanded.none { it.code == ExperienceFactorCode.RENOVATION_CLOSURE })
    }

    @Test
    fun `all seven locales provide every experience enum and UI label`() {
        val keys = buildList {
            add(UiTextExperience.TITLE)
            add(UiTextExperience.SEASON_CHART)
            add(UiTextExperience.SEASON_UNRATED)
            add(UiTextExperience.DAYPART_CHART)
            add(UiTextExperience.LOCAL_NOTES)
            add(UiTextExperience.SEVERITY_PREFIX)
            add(UiTextExperience.FACT_YES)
            add(UiTextExperience.FACT_NO)
            add(UiTextExperience.FACT_PARTIAL)
            add(UiTextExperience.FACT_UNKNOWN)
            add(UiTextExperience.FACT_ABSENT)
            add(UiTextExperience.FACT_NOT_APPLICABLE)
            io.tripventory.shared.experience.TravelerInterestPreset.entries.forEach {
                add(UiTextExperience.interestKey(it))
                add(UiTextExperience.compactInterestKey(it))
            }
            ExperienceVariantKind.entries.forEach { add(UiTextExperience.variantKey(it)) }
            ExperienceVariantLabel.entries.forEach { add(UiTextExperience.variantLabelKey(it)) }
            add(UiTextExperience.PERSONAL_FIT_EMPTY)
            add(UiTextExperience.SCORE_INTRINSIC)
            add(UiTextExperience.SCORE_REALISTIC)
            add(UiTextExperience.SCORE_REALITY_SPLIT)
            add(UiTextExperience.SCORE_FRICTION_NOTE)
            add(UiTextExperience.BEST_MONTHS)
            add(UiTextExperience.AVOID_MONTHS)
            add(UiTextExperience.BEST_TIME)
            add(UiTextExperience.DURATION)
            add(UiTextExperience.DURATION_MINUTES)
            add(UiTextExperience.DURATION_HOURS)
            add(UiTextExperience.DURATION_HOURS_RANGE)
            add(UiTextExperience.DURATION_MINUTES_RANGE)
            add(UiTextExperience.DURATION_MIXED_RANGE)
            add(UiTextExperience.DURATION_DAY)
            add(UiTextExperience.DURATION_DAYS)
            add(UiTextExperience.DURATION_DAYS_RANGE)
            add(UiTextExperience.SEASON_UNRATED)
            add(UiTextExperience.RELIABILITY_LABEL)
            add(UiTextExperience.BEST_VIEWPOINT)
            add(UiTextExperience.PRO_TIP)
            add(UiTextExperience.KEY_FACTORS)
            add(UiTextExperience.SHOW_ALL_FACTORS)
            add(UiTextExperience.SHOW_FEWER_FACTORS)
            add(UiTextExperience.SOURCES_SHOW)
            add(UiTextExperience.SOURCES_HIDE)
            add(UiTextExperience.VERIFIED_ON)
            add(UiTextExperience.PREVIEW_BOOK_AHEAD)
            add(UiTextExperience.PREVIEW_CROWDED_PEAK)
            add(UiTextExperience.PREVIEW_BEST_NOW)
            VisitTimeOfDay.entries.forEach { add(UiTextExperience.timeOfDayKey(it)) }
            ExperienceReliability.entries.forEach { add(UiTextExperience.reliabilityKey(it)) }
            DetourWorthiness.entries.forEach { add(UiTextExperience.detourKey(it)) }
            FactorPolarity.entries.forEach { add(UiTextExperience.polarityKey(it)) }
            FactorSeverity.entries.forEach { add(UiTextExperience.severityKey(it)) }
            ExperienceFactorCode.entries.forEach { add(UiTextExperience.factorKey(it)) }
            add(UiTextExperience.SMART_ALTERNATIVES)
            AlternativeReason.entries.forEach { add(UiTextExperience.alternativeReasonKey(it)) }
        }
        UiLanguages.supported.forEach { locale ->
            val raw = UiStrings(locale).ownTranslations()
            keys.forEach { key ->
                val value = raw[key]
                assertTrue(!value.isNullOrBlank() && value != key, "Missing ${locale.code} translation for $key")
            }
        }
    }

    @Test
    fun `season chart shows every month and preserves unknown season evidence`() {
        val guide = ExperienceGuideDto("a", bestMonths = listOf(MonthRangeDto(11, 2)), avoidMonths = listOf(MonthRangeDto(7, 8)))
        val months = seasonChartMonths(guide)
        assertEquals(12, months.size)
        assertEquals(io.tripventory.shared.experience.SeasonTimingVerdict.PEAK_WINDOW, months[0])
        assertEquals(io.tripventory.shared.experience.SeasonTimingVerdict.UNKNOWN, months[2])
        assertEquals(io.tripventory.shared.experience.SeasonTimingVerdict.AVOID_WINDOW, months[6])
        assertEquals(6, months.count { it == io.tripventory.shared.experience.SeasonTimingVerdict.UNKNOWN })
        assertEquals(listOf(MonthRangeDto(11, 1), MonthRangeDto(5, 5)).sortedBy { it.startMonth }, monthRanges(listOf(1, 5, 11, 12)))
        assertTrue(seasonChartMonths(guide.copy(stale = true)).all { it == io.tripventory.shared.experience.SeasonTimingVerdict.UNKNOWN })
        assertEquals("09:00", formatLocalMinutes(540))
        assertEquals("24:00", formatLocalMinutes(1440))
        assertEquals("colosseo.it · full experience arena", sourceDisplayLabel("https://colosseo.it/en/tickets/full-experience-arena/"))
    }

    @Test
    fun `polarityMarker stays distinct across all polarities for non-color readability`() {
        val markers = FactorPolarity.entries.map(::polarityMarker).toSet()
        assertEquals(3, markers.size)
    }

    @Test
    fun `spectrum preserves a single row at compact widths until accessible reflow`() {
        for (inner in listOf(272f, 302f, 324f)) {
            assertEquals(12, spectrumColumns(inner / 1.3f))
            assertEquals(6, spectrumColumns(inner / 2f))
        }
        assertEquals(12, spectrumColumns(840f / 2f))
    }

    @Test
    fun `freshExperienceAlternatives excludes stale entries and resolves display title`() {
        val fresh = ExperienceAlternativeDto(
            targetAttractionId = "e2a21283-f9b7-26e7-864c-b426d39a2a7e",
            targetName = "Eiffel Tower",
            reason = AlternativeReason.EASIER_BOOKING,
            note = "Same-day tickets available",
            verifiedOn = "2026-12-01",
            stale = false,
        )
        val stale = ExperienceAlternativeDto(
            targetAttractionId = "stale-id",
            targetName = null,
            reason = AlternativeReason.LOWER_CROWDS,
            verifiedOn = "2020-01-01",
            stale = true,
        )
        val unnamed = fresh.copy(targetAttractionId = "unnamed-id", targetName = null)
        val blank = fresh.copy(targetAttractionId = "blank-id", targetName = "   ")
        val guide = ExperienceGuideDto(attractionId = "a1", alternatives = listOf(fresh, stale, unnamed, blank))
        val visible = freshExperienceAlternatives(guide)
        assertEquals(listOf(fresh), visible)
        assertEquals("Eiffel Tower", alternativeChipTitle(fresh))
        assertEquals("Eiffel Tower", alternativeChipTitle(fresh.copy(targetName = " Eiffel Tower ")))
        assertNull(alternativeChipTitle(stale))
        assertNull(alternativeChipTitle(unnamed))
        assertNull(alternativeChipTitle(blank))
        assertTrue(freshExperienceAlternatives(ExperienceGuideDto(attractionId = "a2")).isEmpty())
        val onlyUnnamed = ExperienceGuideDto(attractionId = "a3", alternatives = listOf(unnamed, blank))
        assertFalse(onlyUnnamed.copy(alternatives = freshExperienceAlternatives(onlyUnnamed)).hasFreshContent)
    }

    @Test
    fun `interactive month chart has touch sized columns and duration scale covers full range`() {
        assertEquals(12, interactiveMonthColumns(624f))
        assertEquals(6, interactiveMonthColumns(312f))
        assertEquals(4, interactiveMonthColumns(272f))
        assertEquals(2, interactiveMonthColumns(130f))
        assertEquals(360L, durationScaleMaximum(90))
        assertEquals(480L, durationScaleMaximum(361))
        assertEquals(720L, durationScaleMaximum(720))
        assertEquals(8640L, durationScaleMaximum(8640))
    }

    @Test
    fun `free access and movement are distinct from admission price`() {
        assertEquals(ExperienceGlyphs.Currency, ExperienceGlyphs.factor(ExperienceFactorCode.FREE_ENTRY))
        for (code in listOf(ExperienceFactorCode.PARTIAL_STEP_FREE_ACCESS, ExperienceFactorCode.STEP_FREE_ACCESS,
            ExperienceFactorCode.FREE_SHUTTLE, ExperienceFactorCode.FREE_ROAM, ExperienceFactorCode.CAR_FREE_ZONE)) {
            assertTrue(ExperienceGlyphs.factor(code) != ExperienceGlyphs.Currency)
        }
    }

    @Test
    fun `only explicit dayparts select a solar phase`() {
        assertEquals(null, phaseIndex(VisitTimeOfDay.OPENING))
        assertEquals(null, phaseIndex(VisitTimeOfDay.ANY))
        assertEquals((0..5).toList(), VisitTimeOfDay.entries.mapNotNull(::phaseIndex))
        assertEquals(0.18f, daypartWayfinderPosition(VisitTimeOfDay.OPENING))
        assertEquals(0.50f, daypartWayfinderPosition(VisitTimeOfDay.MIDDAY))
        assertEquals(null, daypartWayfinderPosition(VisitTimeOfDay.ANY))
        assertTrue(kotlin.math.abs(checkNotNull(daypartWayfinderPosition(VisitTimeOfDay.DAWN)) + checkNotNull(daypartWayfinderPosition(VisitTimeOfDay.NIGHT)) - 1f) < 0.001f)
        assertTrue(kotlin.math.abs(checkNotNull(daypartWayfinderPosition(VisitTimeOfDay.OPENING)) + checkNotNull(daypartWayfinderPosition(VisitTimeOfDay.GOLDEN_HOUR)) - 1f) < 0.001f)
        assertTrue(kotlin.math.abs(checkNotNull(daypartWayfinderPosition(VisitTimeOfDay.MORNING)) + checkNotNull(daypartWayfinderPosition(VisitTimeOfDay.AFTERNOON)) - 1f) < 0.001f)
        val positions = listOf(
            VisitTimeOfDay.DAWN, VisitTimeOfDay.OPENING, VisitTimeOfDay.MORNING,
            VisitTimeOfDay.MIDDAY, VisitTimeOfDay.AFTERNOON, VisitTimeOfDay.GOLDEN_HOUR, VisitTimeOfDay.NIGHT,
        ).map { checkNotNull(daypartWayfinderPosition(it)) }
        assertTrue(positions.all { it in 0f..1f })
        assertTrue(positions.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun `specific variant titles are localized and fall back to their broad kind`() {
        val variant = ExperienceVariantDto(
            variantId = "arena",
            kind = ExperienceVariantKind.SPECIAL_ACCESS,
            verifiedOn = "2026-12-21",
            label = ExperienceVariantLabel.ARENA_ACCESS,
        )
        assertEquals("Arena access", experienceVariantTitle(variant, en))
        assertEquals("Wejście na arenę", experienceVariantTitle(variant, pl))
        assertEquals("Additional areas", experienceVariantTitle(variant.copy(label = null), en))
    }

    @Test
    fun `factual conditions show verified states instead of arbitrary severity`() {
        val timed = ExperienceFactorDto(
            ExperienceFactorCode.TIMED_ENTRY_REQUIRED, FactorPolarity.CONDITION, FactorSeverity.HIGH,
            verifiedOn = "2026-12-21", factState = FactorFactState.PRESENT,
        )
        assertEquals(ExperienceFactorReadout("Timed entry required", "Yes", false), experienceFactorReadout(timed, en))
        assertEquals("No", experienceFactorReadout(timed.copy(factState = FactorFactState.ABSENT), en).value)
        assertEquals("Not applicable", experienceFactorReadout(timed.copy(factState = FactorFactState.NOT_APPLICABLE), en).value)
        assertEquals("Not confirmed", experienceFactorReadout(timed.copy(factState = null), en).value)
        assertEquals("Tak", experienceFactorReadout(timed, pl).value)

        val partial = timed.copy(code = ExperienceFactorCode.PARTIAL_STEP_FREE_ACCESS, severity = FactorSeverity.MODERATE)
        assertEquals(ExperienceFactorReadout("Step-free access", "Some areas only", false), experienceFactorReadout(partial, en))
        assertEquals("Tylko w części obiektu", experienceFactorReadout(partial, pl).value)
        assertEquals("Yes", experienceFactorReadout(partial.copy(code = ExperienceFactorCode.STEP_FREE_ACCESS), en).value)
        // Absence of the partial-access assertion does not prove complete access.
        assertEquals("Partially step-free access", experienceFactorReadout(partial.copy(factState = FactorFactState.ABSENT), en).title)
        assertEquals("Not confirmed", experienceFactorReadout(partial.copy(code = ExperienceFactorCode.STEP_FREE_ACCESS, factState = null), en).value)
        assertEquals(ExperienceFactorReadout("Wheelchair access", "Not confirmed", false), experienceFactorReadout(partial.copy(code = ExperienceFactorCode.WHEELCHAIR_MOBILITY, factState = null), en))

        val crowd = timed.copy(code = ExperienceFactorCode.MIDDAY_CROWDS, polarity = FactorPolarity.DIMINISHES)
        assertTrue(experienceFactorReadout(crowd, en).showImpact)
        assertEquals("High", experienceFactorReadout(crowd, en).value)
        assertFalse(experienceFactorReadout(crowd.copy(factState = FactorFactState.ABSENT), en).showImpact)

        val measured = timed.copy(
            code = ExperienceFactorCode.TIME_LIMIT_INSIDE,
            measurement = io.tripventory.shared.api.ExperienceMeasurementDto(
                io.tripventory.shared.api.ExperienceMeasureUnit.MINUTES, 75, 75,
            ),
        )
        assertFalse(experienceFactorReadout(measured, en).showImpact)
        assertEquals("75 min", experienceFactorReadout(measured, en).value)
    }

    @Test
    fun `fit controls use a compact two-column phone grid and fall back at large text scale`() {
        assertEquals(2, experienceInterestColumns(272f))
        assertEquals(2, experienceInterestColumns(302f))
        assertEquals(1, experienceInterestColumns(272f / 2f))
        assertEquals(3, experienceInterestColumns(600f))
    }

    @Test
    fun `resolveAdmissionPriceTier reads exact USD prices, rejects non-USD, and formats USD cleanly`() {
        val freeGuide = ExperienceGuideDto(
            attractionId = "free",
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.FREE_ENTRY,
                    polarity = FactorPolarity.ENHANCES,
                    severity = FactorSeverity.LOW,
                    verifiedOn = "2026-12-21",
                    factState = io.tripventory.shared.api.FactorFactState.PRESENT,
                ),
            ),
        )
        val free = resolveAdmissionPriceTier(freeGuide, en)
        assertEquals(AdmissionPriceTier.FREE, free?.tier)
        assertEquals("$0", free?.exactLabel)
        assertEquals(0.0, free?.minUsd)
        assertEquals(0.0, free?.maxUsd)

        val treviGuide = ExperienceGuideDto(
            attractionId = "trevi",
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.ADMISSION_PRICE,
                    polarity = FactorPolarity.CONDITION,
                    severity = FactorSeverity.LOW,
                    verifiedOn = "2026-12-21",
                    factState = io.tripventory.shared.api.FactorFactState.PRESENT,
                    measurement = io.tripventory.shared.api.ExperienceMeasurementDto(
                        unit = io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR,
                        minimum = 220,
                        maximum = 220,
                        currency = "USD",
                        currencyScale = 2,
                    ),
                ),
            ),
        )
        val trevi = resolveAdmissionPriceTier(treviGuide, en)
        assertEquals(AdmissionPriceTier.UNDER_10, trevi?.tier)
        assertEquals("$2.20", trevi?.exactLabel)

        val colosseumVariants = ExperienceGuideDto(
            attractionId = "colosseum",
            variants = listOf(
                io.tripventory.shared.api.ExperienceVariantDto(
                    variantId = "standard",
                    kind = io.tripventory.shared.api.ExperienceVariantKind.STANDARD_ENTRY,
                    verifiedOn = "2026-12-21",
                    factors = listOf(
                        ExperienceFactorDto(
                            code = ExperienceFactorCode.ADMISSION_PRICE,
                            polarity = FactorPolarity.CONDITION,
                            severity = FactorSeverity.LOW,
                            verifiedOn = "2026-12-21",
                            measurement = io.tripventory.shared.api.ExperienceMeasurementDto(
                                io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, 1950, 1950, "USD", 2,
                            ),
                        ),
                    ),
                ),
                io.tripventory.shared.api.ExperienceVariantDto(
                    variantId = "arena",
                    kind = io.tripventory.shared.api.ExperienceVariantKind.SPECIAL_ACCESS,
                    verifiedOn = "2026-12-21",
                    factors = listOf(
                        ExperienceFactorDto(
                            code = ExperienceFactorCode.ADMISSION_PRICE,
                            polarity = FactorPolarity.CONDITION,
                            severity = FactorSeverity.LOW,
                            verifiedOn = "2026-12-21",
                            measurement = io.tripventory.shared.api.ExperienceMeasurementDto(
                                io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, 2600, 2600, "USD", 2,
                            ),
                        ),
                    ),
                ),
            ),
        )
        val colosseum = resolveAdmissionPriceTier(colosseumVariants, en)
        assertEquals(AdmissionPriceTier.TEN_TO_30, colosseum?.tier)
        assertEquals("$19.50–$26", colosseum?.exactLabel)

        val expensiveGuide = ExperienceGuideDto(
            attractionId = "exp",
            factors = listOf(
                ExperienceFactorDto(
                    code = ExperienceFactorCode.ADMISSION_PRICE,
                    polarity = FactorPolarity.CONDITION,
                    severity = FactorSeverity.LOW,
                    verifiedOn = "2026-12-21",
                    measurement = io.tripventory.shared.api.ExperienceMeasurementDto(
                        io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, 4500, 4500, "USD", 2,
                    ),
                ),
            ),
        )
        val expensive = resolveAdmissionPriceTier(expensiveGuide, en)
        assertEquals(AdmissionPriceTier.OVER_30, expensive?.tier)
        assertEquals("$45", expensive?.exactLabel)

        for (nonUsd in listOf("EUR", "ZZZ")) {
            val rejected = ExperienceGuideDto(
                attractionId = "non-usd-$nonUsd",
                factors = listOf(
                    ExperienceFactorDto(
                        code = ExperienceFactorCode.ADMISSION_PRICE,
                        polarity = FactorPolarity.CONDITION,
                        severity = FactorSeverity.LOW,
                        verifiedOn = "2026-12-21",
                        measurement = io.tripventory.shared.api.ExperienceMeasurementDto(
                            io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, 1000, 1000, nonUsd, 2,
                        ),
                    ),
                ),
            )
            assertEquals(null, resolveAdmissionPriceTier(rejected, en))
        }

        val scaleStops = listOf(0.0, 2.2, 19.5, 26.0, 45.0).map(::usdScaleFraction)
        assertTrue(scaleStops.all { it in 0f..1f })
        assertTrue(scaleStops.zipWithNext().all { (a, b) -> a < b })

        assertEquals(
            "$19.50",
            formatExperienceMeasurement(
                io.tripventory.shared.api.ExperienceMeasurementDto(
                    io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, 1950, 1950, "USD", 2,
                ),
                en,
            ),
        )
        assertEquals(
            "$26",
            formatExperienceMeasurement(
                io.tripventory.shared.api.ExperienceMeasurementDto(
                    io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, 2600, 2600, "USD", 2,
                ),
                en,
            ),
        )
    }

    @Test
    fun `experience factor glyphs match whole tokens without substring false positives`() {
        assertEquals(io.tripventory.compose.StatIcons.Timer, ExperienceGlyphs.factor(ExperienceFactorCode.QUIET_HOUR_WINDOW))
        assertEquals(ExperienceGlyphs.Currency, ExperienceGlyphs.factor(ExperienceFactorCode.ADMISSION_CHARGE_WINDOW))
        assertEquals(ExperienceGlyphs.Cloud, ExperienceGlyphs.factor(ExperienceFactorCode.WIND_RISK))
        assertEquals(io.tripventory.compose.StatIcons.Info, ExperienceGlyphs.factor(ExperienceFactorCode.AUDIOGUIDE_INCLUDED))
        assertEquals(io.tripventory.compose.StatIcons.Info, ExperienceGlyphs.factor(ExperienceFactorCode.AUDIOGUIDE_LANGUAGES))
        assertTrue(ExperienceGlyphs.factor(ExperienceFactorCode.AUDIOGUIDE_INCLUDED) != ExperienceGlyphs.Lock)
        assertTrue(ExperienceGlyphs.factor(ExperienceFactorCode.AUDIOGUIDE_LANGUAGES) != ExperienceGlyphs.Lock)
    }
}

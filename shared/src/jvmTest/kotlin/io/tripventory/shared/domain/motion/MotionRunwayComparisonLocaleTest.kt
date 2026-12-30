package io.tripventory.shared.domain.motion

import io.tripventory.shared.resources.Utf8Properties
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Validates shipped seven-locale comparison keys and end-to-end formatting (TV-1249). */
class MotionRunwayComparisonLocaleTest {
    private val i18nDir = File("../composeApp/src/commonMain/composeResources/files/i18n").canonicalFile.also {
        check(it.isDirectory) { "i18n directory not found at ${it.path}; run from the shared module" }
    }

    private val locales = listOf("en", "pl", "de", "es", "fr", "it", "pt")

    @Test
    fun allSevenLocalesContainRequiredComparisonLabelsAndFormatCleanly() {
        val comparison = assertIs<MotionRunwayComparisonOutcome.Valid>(
            MotionRunwayComparisonEngine.compare(
                MotionRunwayComparisonInput(
                    comparisonId = "cmp-syn-locale",
                    runway = MotionRunwayMeasure("SYN-AP-A", "rwy-09-27", "synthetic-1", 3_700.0, MotionVerificationStatus.SYNTHETIC_FIXTURE),
                    distance = MotionDistanceMeasure(
                        routeId = "SYN-RT-1",
                        originAirportId = "SYN-AP-A",
                        destinationAirportId = "SYN-AP-B",
                        sourceEdition = "synthetic-1",
                        distanceMeters = 400.0,
                        kind = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE,
                        verification = MotionVerificationStatus.SYNTHETIC_FIXTURE,
                        duration = MotionDurationMeasure(seconds = 95L, basis = MotionTimeBasis.ACTUAL_AIRBORNE),
                    ),
                ),
            ),
        ).comparison

        val scheduledTrack = assertIs<MotionRunwayComparisonOutcome.Valid>(
            MotionRunwayComparisonEngine.compare(
                comparison.input.copy(
                    distance = comparison.input.distance.copy(
                        kind = MotionDistanceKind.OBSERVED_TRACK_LENGTH,
                        duration = MotionDurationMeasure(seconds = 180L, basis = MotionTimeBasis.SCHEDULED_BLOCK),
                    ),
                ),
            ),
        ).comparison

        locales.forEach { locale ->
            val labels = Utf8Properties.parseStrict(File(i18nDir, "$locale.properties").readText())
            MotionRunwayComparisonEngine.requiredLabelKeys.forEach { key ->
                val value = labels[key]
                assertTrue(!value.isNullOrBlank(), "missing or blank $key in $locale.properties")
            }
            assertTrue("{0}" in labels.getValue(MotionRunwayComparisonEngine.RATIO_FORMAT_KEY), "missing {0} in $locale")

            val actual = assertNotNull(MotionRunwayComparisonEngine.format(comparison, MotionLengthUnit.METERS, locale, labels))
            val scheduled = assertNotNull(MotionRunwayComparisonEngine.format(scheduledTrack, MotionLengthUnit.METERS, locale, labels))

            val expectedRatio = if (locale == "en") "9.25×" else "9,25×"
            assertEquals(expectedRatio, actual.ratioValue, "ratio mismatch for $locale")
            assertEquals("1:35", actual.durationValue)
            assertEquals("3:00", scheduled.durationValue)
            assertNotEquals(actual.distanceLabel, scheduled.distanceLabel, "endpoint vs observed track label collision in $locale")
            assertNotEquals(actual.timeBasisLabel, scheduled.timeBasisLabel, "actual vs scheduled label collision in $locale")

            // Missing required key fails closed rather than rendering half-filled output.
            assertNull(
                MotionRunwayComparisonEngine.format(
                    comparison,
                    MotionLengthUnit.METERS,
                    locale,
                    labels - MotionRunwayComparisonEngine.RATIO_FORMAT_KEY,
                ),
            )
        }
    }
}

package io.tripventory.shared.livemoments

import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class LiveMomentPolicyTest {

    private val baseTime = Instant.parse("2026-12-24T12:00:00Z")
    private val localDate = LocalDate(2026, 12, 24)
    private val allConsents = LiveConsentKind.entries.toSet()

    private val producerKinds = mapOf(
        LiveOrigin.LIVE_HERE_NOW to setOf(LiveMomentKind.AT_ATTRACTION, LiveMomentKind.ARRIVED_CITY, LiveMomentKind.NEW_COUNTRY, LiveMomentKind.COLLECTION_MILESTONE),
        LiveOrigin.AUTO_VISIT_CONFIRMED to setOf(LiveMomentKind.AT_ATTRACTION, LiveMomentKind.ARRIVED_CITY, LiveMomentKind.NEW_COUNTRY, LiveMomentKind.COLLECTION_MILESTONE),
        LiveOrigin.LIVE_FLIGHT_STATE to setOf(LiveMomentKind.LANDED, LiveMomentKind.UPCOMING_COUNTRY, LiveMomentKind.NEW_COUNTRY, LiveMomentKind.COLLECTION_MILESTONE),
        LiveOrigin.LIVE_LANDING_DETECTED to setOf(LiveMomentKind.LANDED, LiveMomentKind.NEW_COUNTRY, LiveMomentKind.COLLECTION_MILESTONE),
    )
    private val validPairs = producerKinds.flatMap { (origin, kinds) -> kinds.map { kind -> origin to kind } }

    private fun validConfidenceFor(origin: LiveOrigin): LiveConfidence = when (origin) {
        LiveOrigin.AUTO_VISIT_CONFIRMED -> LiveConfidence.AUTO
        LiveOrigin.LIVE_LANDING_DETECTED -> LiveConfidence.HIGH
        LiveOrigin.LIVE_HERE_NOW, LiveOrigin.LIVE_FLIGHT_STATE -> LiveConfidence.USER_CONFIRMED
        else -> LiveConfidence.USER_CONFIRMED
    }

    private fun eventFor(
        kind: LiveMomentKind,
        origin: LiveOrigin,
        occurredAt: Instant = baseTime - 1.minutes,
        observedAt: Instant = baseTime,
        processedAt: Instant = baseTime + 10.seconds,
        confidence: LiveConfidence = validConfidenceFor(origin),
        placeId: String? = "place-pt-lisbon",
        sourceRef: String? = when (kind) {
            LiveMomentKind.COLLECTION_MILESTONE -> "COUNTRIES:50"
            else -> "seg-001"
        },
        date: LocalDate = localDate,
    ): LiveEvent = LiveEvent(
        kind = kind,
        origin = origin,
        placeId = placeId,
        sourceRef = sourceRef,
        occurredAt = occurredAt,
        observedAt = observedAt,
        processedAt = processedAt,
        confidence = confidence,
        localDate = date,
    )

    private fun expectedKey(kind: LiveMomentKind, event: LiveEvent): String = when (kind) {
        LiveMomentKind.AT_ATTRACTION -> "AT_ATTRACTION:${event.placeId}:${event.localDate}"
        LiveMomentKind.ARRIVED_CITY -> "ARRIVED_CITY:${event.placeId}:${event.localDate}"
        LiveMomentKind.LANDED -> "LANDED:${event.sourceRef}"
        LiveMomentKind.UPCOMING_COUNTRY -> "UPCOMING_COUNTRY:${event.sourceRef}"
        LiveMomentKind.NEW_COUNTRY -> "NEW_COUNTRY:${event.placeId}"
        LiveMomentKind.COLLECTION_MILESTONE -> "MILESTONE:${event.sourceRef}"
    }

    @Test
    fun consentKindMappingMatchesContract() {
        assertEquals(LiveConsentKind.PLACES, consentKindOf(LiveMomentKind.AT_ATTRACTION))
        assertEquals(LiveConsentKind.PLACES, consentKindOf(LiveMomentKind.ARRIVED_CITY))
        assertEquals(LiveConsentKind.FLIGHTS, consentKindOf(LiveMomentKind.LANDED))
        assertEquals(LiveConsentKind.UPCOMING, consentKindOf(LiveMomentKind.UPCOMING_COUNTRY))
        assertEquals(LiveConsentKind.COLLECTIBLES, consentKindOf(LiveMomentKind.NEW_COUNTRY))
        assertEquals(LiveConsentKind.COLLECTIBLES, consentKindOf(LiveMomentKind.COLLECTION_MILESTONE))
    }

    @Test
    fun liveOriginWindowsMatchContract() {
        assertEquals(30.minutes, LiveMomentPolicy.maxOccurrenceAge(LiveOrigin.LIVE_HERE_NOW))
        assertEquals(1.hours, LiveMomentPolicy.maxOccurrenceAge(LiveOrigin.LIVE_FLIGHT_STATE))
        assertEquals(1.hours, LiveMomentPolicy.maxOccurrenceAge(LiveOrigin.LIVE_LANDING_DETECTED))
        assertEquals(2.hours, LiveMomentPolicy.maxOccurrenceAge(LiveOrigin.AUTO_VISIT_CONFIRMED))

        val nonLive = LiveOrigin.entries.filterNot { it.isLive }
        assertEquals(
            setOf(
                LiveOrigin.IMPORT,
                LiveOrigin.EDIT,
                LiveOrigin.RECALCULATION,
                LiveOrigin.MIGRATION,
                LiveOrigin.RESTORE,
                LiveOrigin.BACKFILL,
                LiveOrigin.SYNC_REPLAY,
            ),
            nonLive.toSet(),
        )
        nonLive.forEach { origin ->
            assertNull(LiveMomentPolicy.maxOccurrenceAge(origin), "Expected null window for $origin")
        }
    }

    @Test
    fun everyLiveOriginAndKindAtOccurrenceWindowBoundaries() {
        val state = LiveMomentState(consentedKinds = allConsents)
        val liveOrigins = listOf(
            LiveOrigin.LIVE_HERE_NOW to 30.minutes,
            LiveOrigin.LIVE_FLIGHT_STATE to 1.hours,
            LiveOrigin.LIVE_LANDING_DETECTED to 1.hours,
            LiveOrigin.AUTO_VISIT_CONFIRMED to 2.hours,
        )

        for ((origin, window) in liveOrigins) {
            for (kind in producerKinds.getValue(origin)) {
                // Exactly on the limit: eligible.
                val atLimit = eventFor(
                    kind = kind,
                    origin = origin,
                    occurredAt = baseTime - window,
                    observedAt = baseTime,
                    processedAt = baseTime,
                )
                val eligible = assertIs<LiveMomentDecision.Eligible>(
                    LiveMomentPolicy.decide(atLimit, state),
                    "Expected $origin/$kind at exact window $window to be eligible",
                )
                assertEquals(expectedKey(kind, atLimit), eligible.dedupKey)

                // 1 s beyond the limit: STALE_OCCURRENCE.
                val beyondLimit = atLimit.copy(occurredAt = baseTime - window - 1.seconds)
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.STALE_OCCURRENCE),
                    LiveMomentPolicy.decide(beyondLimit, state),
                    "Expected $origin/$kind at $window + 1s to be STALE_OCCURRENCE",
                )

                // 1 ns beyond the limit: STALE_OCCURRENCE.
                val beyondNano = atLimit.copy(occurredAt = baseTime - window - 1.nanoseconds)
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.STALE_OCCURRENCE),
                    LiveMomentPolicy.decide(beyondNano, state),
                    "Expected $origin/$kind at $window + 1ns to be STALE_OCCURRENCE",
                )
            }
        }
    }

    @Test
    fun everyOriginAndKindAtClockSkewAndProcessingDelayBoundaries() {
        val state = LiveMomentState(consentedKinds = allConsents)
        val liveOrigins = LiveOrigin.entries.filter { it.isLive }

        for (origin in liveOrigins) {
            for (kind in producerKinds.getValue(origin)) {
                // Clock skew: observedAt == processedAt + 2 min -> eligible.
                val atSkewLimit = eventFor(
                    kind = kind,
                    origin = origin,
                    occurredAt = baseTime,
                    observedAt = baseTime + 2.minutes,
                    processedAt = baseTime,
                )
                assertIs<LiveMomentDecision.Eligible>(
                    LiveMomentPolicy.decide(atSkewLimit, state),
                    "Expected $origin/$kind at +2m clock skew to be eligible",
                )

                // Clock skew: observedAt == processedAt + 2 min + 1 s -> CLOCK_SKEW.
                val beyondSkew = atSkewLimit.copy(observedAt = baseTime + 2.minutes + 1.seconds)
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.CLOCK_SKEW),
                    LiveMomentPolicy.decide(beyondSkew, state),
                    "Expected $origin/$kind at +2m1s clock skew to be CLOCK_SKEW",
                )

                // Future occurrence: occurredAt == observedAt + 1 s -> CLOCK_SKEW.
                val futureOccurrence = eventFor(
                    kind = kind,
                    origin = origin,
                    occurredAt = baseTime + 1.seconds,
                    observedAt = baseTime,
                    processedAt = baseTime,
                )
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.CLOCK_SKEW),
                    LiveMomentPolicy.decide(futureOccurrence, state),
                    "Expected $origin/$kind with occurredAt > observedAt to be CLOCK_SKEW",
                )

                // Processing delay: processedAt == observedAt + 15 min -> eligible.
                val atDelayLimit = eventFor(
                    kind = kind,
                    origin = origin,
                    occurredAt = baseTime,
                    observedAt = baseTime,
                    processedAt = baseTime + 15.minutes,
                )
                assertIs<LiveMomentDecision.Eligible>(
                    LiveMomentPolicy.decide(atDelayLimit, state),
                    "Expected $origin/$kind at +15m processing delay to be eligible",
                )

                // Processing delay: processedAt == observedAt + 15 min + 1 s -> SYNC_REPLAY.
                val beyondDelay = atDelayLimit.copy(processedAt = baseTime + 15.minutes + 1.seconds)
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.SYNC_REPLAY),
                    LiveMomentPolicy.decide(beyondDelay, state),
                    "Expected $origin/$kind at +15m1s processing delay to be SYNC_REPLAY",
                )
            }
        }
    }

    @Test
    fun everyNonLiveOriginAndKindIsNotLiveOriginEvenWithFreshTimestamps() {
        val nonLiveOrigins = LiveOrigin.entries.filterNot { it.isLive }
        val state = LiveMomentState(consentedKinds = allConsents)

        for (origin in nonLiveOrigins) {
            for (kind in LiveMomentKind.entries) {
                val freshEvent = eventFor(
                    kind = kind,
                    origin = origin,
                    occurredAt = baseTime,
                    observedAt = baseTime,
                    processedAt = baseTime,
                    confidence = LiveConfidence.HIGH,
                )
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN),
                    LiveMomentPolicy.decide(freshEvent, state),
                    "Expected $origin/$kind to be NOT_LIVE_ORIGIN",
                )

                // Non-live origin wins even with missing identifiers and no consent.
                val sparseEvent = freshEvent.copy(placeId = null, sourceRef = null)
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN),
                    LiveMomentPolicy.decide(sparseEvent, LiveMomentState()),
                )
            }
        }
    }

    @Test
    fun allOriginKindPairsMatchNormativeProducerMatrixBeforeOtherRules() {
        val consent = LiveMomentState(consentedKinds = allConsents)
        for (origin in LiveOrigin.entries) {
            for (kind in LiveMomentKind.entries) {
                val validPair = kind in producerKinds[origin].orEmpty()
                val event = eventFor(kind, origin)
                if (validPair) {
                    assertIs<LiveMomentDecision.Eligible>(LiveMomentPolicy.decide(event, consent))
                } else {
                    assertEquals(LiveMomentDecision.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN), LiveMomentPolicy.decide(event, consent))
                    val otherwiseInvalid = event.copy(placeId = null, sourceRef = null,
                        occurredAt = baseTime + 1.hours, confidence = LiveConfidence.UNKNOWN)
                    assertEquals(LiveMomentDecision.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN), LiveMomentPolicy.decide(otherwiseInvalid, LiveMomentState()))
                }
            }
        }
        assertEquals(15, validPairs.size)
    }

    @Test
    fun confidenceMatrixIsFailClosed() {
        val state = LiveMomentState(consentedKinds = allConsents)
        val expectedEligible = mapOf(
            LiveOrigin.AUTO_VISIT_CONFIRMED to setOf(LiveConfidence.AUTO),
            LiveOrigin.LIVE_LANDING_DETECTED to setOf(LiveConfidence.HIGH),
            LiveOrigin.LIVE_HERE_NOW to setOf(LiveConfidence.USER_CONFIRMED, LiveConfidence.HIGH),
            LiveOrigin.LIVE_FLIGHT_STATE to setOf(LiveConfidence.USER_CONFIRMED, LiveConfidence.HIGH),
        )

        for ((origin, allowed) in expectedEligible) {
            for (confidence in LiveConfidence.entries) {
                val event = eventFor(LiveMomentKind.NEW_COUNTRY, origin, confidence = confidence)
                val decision = LiveMomentPolicy.decide(event, state)
                if (confidence in allowed) {
                    assertIs<LiveMomentDecision.Eligible>(
                        decision,
                        "Expected $origin with $confidence to be eligible",
                    )
                } else {
                    assertEquals(
                        LiveMomentDecision.Suppressed(SuppressionReason.LOW_CONFIDENCE),
                        decision,
                        "Expected $origin with $confidence to be LOW_CONFIDENCE",
                    )
                }
            }
        }
    }

    @Test
    fun consentMatrixAndDefaultFailClosedState() {
        for ((origin, kind) in validPairs) {
            val event = eventFor(kind, origin)
            // Default empty state fails closed.
            assertEquals(
                LiveMomentDecision.Suppressed(SuppressionReason.NO_CONSENT),
                LiveMomentPolicy.decide(event, LiveMomentState()),
            )

            // Only the mapped consent kind authorizes the moment; NOTIFICATION_DETAIL never does.
            val required = consentKindOf(kind)
            for (consent in LiveConsentKind.entries) {
                val decision = LiveMomentPolicy.decide(
                    event,
                    LiveMomentState(consentedKinds = setOf(consent)),
                )
                if (consent == required) {
                    assertIs<LiveMomentDecision.Eligible>(decision)
                } else {
                    assertEquals(
                        LiveMomentDecision.Suppressed(SuppressionReason.NO_CONSENT),
                        decision,
                        "Expected $kind with only $consent to be NO_CONSENT",
                    )
                }
            }
        }
    }

    @Test
    fun dedupKeysAndPermanentKeyClassification() {
        val cases = listOf(
            eventFor(LiveMomentKind.AT_ATTRACTION, LiveOrigin.LIVE_HERE_NOW, placeId = "attr-acropolis") to
                ("AT_ATTRACTION:attr-acropolis:2026-12-24" to false),
            eventFor(LiveMomentKind.ARRIVED_CITY, LiveOrigin.LIVE_HERE_NOW, placeId = "city-lisbon") to
                ("ARRIVED_CITY:city-lisbon:2026-12-24" to false),
            eventFor(LiveMomentKind.LANDED, LiveOrigin.LIVE_FLIGHT_STATE, sourceRef = "seg-lis-01") to
                ("LANDED:seg-lis-01" to false),
            eventFor(LiveMomentKind.UPCOMING_COUNTRY, LiveOrigin.LIVE_FLIGHT_STATE, sourceRef = "seg-jpn-02") to
                ("UPCOMING_COUNTRY:seg-jpn-02" to false),
            eventFor(LiveMomentKind.NEW_COUNTRY, LiveOrigin.LIVE_HERE_NOW, placeId = "country-pt") to
                ("NEW_COUNTRY:country-pt" to true),
            eventFor(LiveMomentKind.COLLECTION_MILESTONE, LiveOrigin.LIVE_HERE_NOW, sourceRef = "COUNTRIES:50") to
                ("MILESTONE:COUNTRIES:50" to true),
            eventFor(LiveMomentKind.COLLECTION_MILESTONE, LiveOrigin.LIVE_HERE_NOW, sourceRef = "SET:nordic") to
                ("MILESTONE:SET:nordic" to true),
        )

        for ((event, expected) in cases) {
            val (expectedDedupKey, expectedPermanent) = expected
            val key = LiveMomentPolicy.dedupKey(event)
            assertEquals(expectedDedupKey, key)
            assertEquals(expectedPermanent, event.kind.isPermanent)
            assertEquals(expectedPermanent, LiveMomentPolicy.isPermanentKey(key))

            // Duplicate check blocks even when consent is granted (and on permanent keys across dates).
            val dupState = LiveMomentState(announcedDedupKeys = setOf(key), consentedKinds = allConsents)
            assertEquals(
                LiveMomentDecision.Suppressed(SuppressionReason.DUPLICATE),
                LiveMomentPolicy.decide(event, dupState),
            )
            if (expectedPermanent) {
                val nextDay = event.copy(localDate = LocalDate(2026, 12, 25))
                assertEquals(
                    LiveMomentDecision.Suppressed(SuppressionReason.DUPLICATE),
                    LiveMomentPolicy.decide(nextDay, dupState),
                )
            }
        }

        // Per-day place moments become eligible again on the next local date.
        val attractionToday = eventFor(LiveMomentKind.AT_ATTRACTION, LiveOrigin.LIVE_HERE_NOW, placeId = "attr-1")
        val attractionTomorrow = attractionToday.copy(localDate = LocalDate(2026, 12, 25))
        val todayState = LiveMomentState(
            announcedDedupKeys = setOf(LiveMomentPolicy.dedupKey(attractionToday)),
            consentedKinds = allConsents,
        )
        assertIs<LiveMomentDecision.Eligible>(LiveMomentPolicy.decide(attractionTomorrow, todayState))
    }

    @Test
    fun rulesExecuteInExactContractOrder() {
        val dupKey = "AT_ATTRACTION:place-pt-lisbon:2026-12-24"
        val noConsentDupState = LiveMomentState(announcedDedupKeys = setOf(dupKey), consentedKinds = emptySet())

        // 1 beats 2,3,4,5,6,7.
        assertEquals(
            SuppressionReason.NOT_LIVE_ORIGIN,
            (LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.EDIT,
                    occurredAt = baseTime - 5.hours,
                    observedAt = baseTime + 10.minutes,
                    processedAt = baseTime,
                    confidence = LiveConfidence.UNKNOWN,
                ),
                noConsentDupState,
            ) as LiveMomentDecision.Suppressed).reason,
        )

        // 2 beats 3,4,5,6,7.
        assertEquals(
            SuppressionReason.CLOCK_SKEW,
            (LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.LIVE_HERE_NOW,
                    occurredAt = baseTime - 5.hours,
                    observedAt = baseTime + 3.minutes,
                    processedAt = baseTime,
                    confidence = LiveConfidence.UNKNOWN,
                ),
                noConsentDupState,
            ) as LiveMomentDecision.Suppressed).reason,
        )

        // 3 beats 4,5,6,7.
        assertEquals(
            SuppressionReason.STALE_OCCURRENCE,
            (LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.LIVE_HERE_NOW,
                    occurredAt = baseTime - 31.minutes,
                    observedAt = baseTime,
                    processedAt = baseTime + 20.minutes,
                    confidence = LiveConfidence.UNKNOWN,
                ),
                noConsentDupState,
            ) as LiveMomentDecision.Suppressed).reason,
        )

        // 4 beats 5,6,7.
        assertEquals(
            SuppressionReason.SYNC_REPLAY,
            (LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.LIVE_HERE_NOW,
                    occurredAt = baseTime - 1.minutes,
                    observedAt = baseTime,
                    processedAt = baseTime + 16.minutes,
                    confidence = LiveConfidence.UNKNOWN,
                ),
                noConsentDupState,
            ) as LiveMomentDecision.Suppressed).reason,
        )

        // 5 beats 6,7.
        assertEquals(
            SuppressionReason.LOW_CONFIDENCE,
            (LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.LIVE_HERE_NOW,
                    confidence = LiveConfidence.SUGGEST,
                ),
                noConsentDupState,
            ) as LiveMomentDecision.Suppressed).reason,
        )

        // 6 beats 7.
        assertEquals(
            SuppressionReason.DUPLICATE,
            (LiveMomentPolicy.decide(
                eventFor(LiveMomentKind.AT_ATTRACTION, LiveOrigin.LIVE_HERE_NOW),
                noConsentDupState,
            ) as LiveMomentDecision.Suppressed).reason,
        )

        // 7 alone.
        assertEquals(
            SuppressionReason.NO_CONSENT,
            (LiveMomentPolicy.decide(
                eventFor(LiveMomentKind.AT_ATTRACTION, LiveOrigin.LIVE_HERE_NOW),
                LiveMomentState(),
            ) as LiveMomentDecision.Suppressed).reason,
        )
    }

    @Test
    fun adversarialIdentifierAndMilestoneValidation() {
        val badIds = listOf(
            null,
            "",
            "   ",
            " id",
            "id ",
            "a:b",
            "id\u00A0x",
            "id\n1",
            "id\u0000",
            "id\u007F",
            "id\u200B",
            "\uFEFFid",
            "id\u202E",
        )
        for (bad in badIds) {
            assertFailsWith<IllegalArgumentException>("Expected AT_ATTRACTION to reject '$bad'") {
                LiveMomentPolicy.dedupKey(eventFor(LiveMomentKind.AT_ATTRACTION, LiveOrigin.LIVE_HERE_NOW, placeId = bad))
            }
            assertFailsWith<IllegalArgumentException>("Expected ARRIVED_CITY to reject '$bad'") {
                LiveMomentPolicy.dedupKey(eventFor(LiveMomentKind.ARRIVED_CITY, LiveOrigin.LIVE_HERE_NOW, placeId = bad))
            }
            assertFailsWith<IllegalArgumentException>("Expected LANDED to reject '$bad'") {
                LiveMomentPolicy.dedupKey(eventFor(LiveMomentKind.LANDED, LiveOrigin.LIVE_FLIGHT_STATE, sourceRef = bad))
            }
            assertFailsWith<IllegalArgumentException>("Expected UPCOMING_COUNTRY to reject '$bad'") {
                LiveMomentPolicy.dedupKey(eventFor(LiveMomentKind.UPCOMING_COUNTRY, LiveOrigin.LIVE_FLIGHT_STATE, sourceRef = bad))
            }
            assertFailsWith<IllegalArgumentException>("Expected NEW_COUNTRY to reject '$bad'") {
                LiveMomentPolicy.dedupKey(eventFor(LiveMomentKind.NEW_COUNTRY, LiveOrigin.LIVE_HERE_NOW, placeId = bad))
            }
        }

        val badMilestones = listOf(
            null,
            "",
            "COUNTRIES:",
            "COUNTRIES:0",
            "COUNTRIES:050",
            "COUNTRIES:-10",
            "COUNTRIES:+10",
            "COUNTRIES:10.0",
            "COUNTRIES:abc",
            "COUNTRIES:99999999999999",
            "SET:",
            "SET: ",
            "SET::",
            "SET:a:b",
            "SET:COUNTRIES:50",
            "SET:id\u200B",
            "OTHER:50",
            "MILESTONE:COUNTRIES:50",
            "MILESTONE:SET:nordic",
        )
        for (bad in badMilestones) {
            assertFailsWith<IllegalArgumentException>("Expected COLLECTION_MILESTONE to reject '$bad'") {
                LiveMomentPolicy.dedupKey(
                    eventFor(LiveMomentKind.COLLECTION_MILESTONE, LiveOrigin.LIVE_HERE_NOW, sourceRef = bad),
                )
            }
        }

        // Malformed permanent-looking keys are not treated as canonical permanent keys.
        assertFalse(LiveMomentPolicy.isPermanentKey("NEW_COUNTRY:"))
        assertFalse(LiveMomentPolicy.isPermanentKey("NEW_COUNTRY:a:b"))
        assertFalse(LiveMomentPolicy.isPermanentKey("NEW_COUNTRY:id\u200B"))
        assertFalse(LiveMomentPolicy.isPermanentKey("MILESTONE:"))
        assertFalse(LiveMomentPolicy.isPermanentKey("MILESTONE:OTHER:1"))
        assertFalse(LiveMomentPolicy.isPermanentKey("MILESTONE:COUNTRIES:0"))
        assertFalse(LiveMomentPolicy.isPermanentKey("MILESTONE:SET:a:b"))
        assertTrue(LiveMomentPolicy.isPermanentKey("NEW_COUNTRY:country-pt"))
        assertTrue(LiveMomentPolicy.isPermanentKey("MILESTONE:COUNTRIES:193"))
        assertTrue(LiveMomentPolicy.isPermanentKey("MILESTONE:SET:nordic"))
    }

    @Test
    fun subSecondBoundariesNotificationDetailWithWrongConsentAndExtremeInstants() {
        val state = LiveMomentState(consentedKinds = allConsents)

        // +1 ns beyond clock skew, future occurrence, and processing delay.
        assertEquals(
            LiveMomentDecision.Suppressed(SuppressionReason.CLOCK_SKEW),
            LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.LIVE_HERE_NOW,
                    occurredAt = baseTime,
                    observedAt = baseTime + 2.minutes + 1.nanoseconds,
                    processedAt = baseTime,
                ),
                state,
            ),
        )
        assertEquals(
            LiveMomentDecision.Suppressed(SuppressionReason.CLOCK_SKEW),
            LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.LIVE_HERE_NOW,
                    occurredAt = baseTime + 1.nanoseconds,
                    observedAt = baseTime,
                    processedAt = baseTime + 20.minutes,
                ),
                state,
            ),
        )
        assertEquals(
            LiveMomentDecision.Suppressed(SuppressionReason.SYNC_REPLAY),
            LiveMomentPolicy.decide(
                eventFor(
                    LiveMomentKind.AT_ATTRACTION,
                    LiveOrigin.LIVE_HERE_NOW,
                    occurredAt = baseTime,
                    observedAt = baseTime,
                    processedAt = baseTime + 15.minutes + 1.nanoseconds,
                ),
                state,
            ),
        )

        // NOTIFICATION_DETAIL paired with an unrelated consent never authorizes.
        assertEquals(
            LiveMomentDecision.Suppressed(SuppressionReason.NO_CONSENT),
            LiveMomentPolicy.decide(
                eventFor(LiveMomentKind.AT_ATTRACTION, LiveOrigin.LIVE_HERE_NOW),
                LiveMomentState(consentedKinds = setOf(LiveConsentKind.FLIGHTS, LiveConsentKind.NOTIFICATION_DETAIL)),
            ),
        )

        // Extreme Instant values fail closed without overflow.
        val extremePairs = listOf(
            Triple(Instant.DISTANT_PAST, Instant.DISTANT_FUTURE, baseTime) to SuppressionReason.CLOCK_SKEW,
            Triple(Instant.DISTANT_FUTURE, Instant.DISTANT_PAST, Instant.DISTANT_PAST) to SuppressionReason.CLOCK_SKEW,
            Triple(Instant.DISTANT_PAST, baseTime, baseTime) to SuppressionReason.STALE_OCCURRENCE,
            Triple(Instant.DISTANT_PAST, Instant.DISTANT_PAST, Instant.DISTANT_FUTURE) to SuppressionReason.SYNC_REPLAY,
        )
        for ((times, expectedReason) in extremePairs) {
            val (occ, obs, proc) = times
            assertEquals(
                LiveMomentDecision.Suppressed(expectedReason),
                LiveMomentPolicy.decide(
                    eventFor(
                        LiveMomentKind.AT_ATTRACTION,
                        LiveOrigin.LIVE_HERE_NOW,
                        occurredAt = occ,
                        observedAt = obs,
                        processedAt = proc,
                    ),
                    state,
                ),
            )
        }
    }

    @Test
    fun propertyDelayedReplayAndNonLiveOriginsNeverPass() = runTest {
        val state = LiveMomentState(consentedKinds = allConsents)
        val nonLiveOrigins = LiveOrigin.entries.filterNot { it.isLive }

        checkAll(
            iterations = 500,
            PropTestConfig(seed = 202612241050L),
            Arb.element(LiveOrigin.entries),
            Arb.element(LiveMomentKind.entries),
            Arb.element(LiveConfidence.entries),
            Arb.long(0L..7_200L),
            Arb.long((15 * 60 * 1_000_000_000L + 1L)..(86_400L * 1_000_000_000L)),
        ) { origin, kind, confidence, ageSeconds, delayNanos ->
            val event = eventFor(
                kind = kind,
                origin = origin,
                occurredAt = baseTime - ageSeconds.seconds,
                observedAt = baseTime,
                processedAt = baseTime + delayNanos.nanoseconds,
                confidence = confidence,
            )
            val decision = LiveMomentPolicy.decide(event, state)
            assertIs<LiveMomentDecision.Suppressed>(
                decision,
                "Expected delayed event ($origin/$kind/age=${ageSeconds}s/delay=${delayNanos}ns) to be suppressed",
            )
        }

        checkAll(
            iterations = 500,
            PropTestConfig(seed = 202612241051L),
            Arb.element(nonLiveOrigins),
            Arb.element(LiveMomentKind.entries),
            Arb.element(LiveConfidence.entries),
            Arb.long(-3_600L..3_600L),
            Arb.long(-3_600L..3_600L),
        ) { origin, kind, confidence, occOffsetSeconds, procOffsetSeconds ->
            val event = eventFor(
                kind = kind,
                origin = origin,
                occurredAt = baseTime + occOffsetSeconds.seconds,
                observedAt = baseTime,
                processedAt = baseTime + procOffsetSeconds.seconds,
                confidence = confidence,
            )
            assertEquals(
                LiveMomentDecision.Suppressed(SuppressionReason.NOT_LIVE_ORIGIN),
                LiveMomentPolicy.decide(event, state),
            )
        }
    }

    @Test
    fun propertyClockSkewAndStaleOccurrenceNeverPass() = runTest {
        val state = LiveMomentState(consentedKinds = allConsents)
        checkAll(
            iterations = 500,
            PropTestConfig(seed = 202612241052L),
            Arb.element(validPairs),
            Arb.long((2 * 60 + 1).toLong()..86_400L),
        ) { pair, aheadSeconds ->
            val (origin, kind) = pair
            val event = eventFor(
                kind = kind,
                origin = origin,
                occurredAt = baseTime,
                observedAt = baseTime + aheadSeconds.seconds,
                processedAt = baseTime,
            )
            assertEquals(
                LiveMomentDecision.Suppressed(SuppressionReason.CLOCK_SKEW),
                LiveMomentPolicy.decide(event, state),
            )
        }

        checkAll(
            iterations = 500,
            PropTestConfig(seed = 202612241053L),
            Arb.element(validPairs),
            Arb.long(1L..86_400L),
        ) { pair, extraSeconds ->
            val (origin, kind) = pair
            val maxAge: Duration = LiveMomentPolicy.maxOccurrenceAge(origin)!!
            val event = eventFor(
                kind = kind,
                origin = origin,
                occurredAt = baseTime - maxAge - extraSeconds.seconds,
                observedAt = baseTime,
                processedAt = baseTime,
            )
            assertEquals(
                LiveMomentDecision.Suppressed(SuppressionReason.STALE_OCCURRENCE),
                LiveMomentPolicy.decide(event, state),
            )
        }
    }
}

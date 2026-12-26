package io.tripventory.privacy

import io.tripventory.privacy.application.liveCollectibleEvents
import io.tripventory.privacy.domain.LiveMomentPayload
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.shared.livemoments.LiveConfidence
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveOrigin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class LiveCollectibleTest {
    private val source = LiveMomentRecordEvent(
        userId = UUID(1, 1),
        kind = LiveMomentKind.AT_ATTRACTION,
        origin = LiveOrigin.LIVE_HERE_NOW,
        placeEntityId = UUID(2, 1),
        sourceRef = UUID(3, 1).toString(),
        occurredAt = Instant.EPOCH,
        observedAt = Instant.EPOCH,
        confidence = LiveConfidence.USER_CONFIRMED,
        localDate = Instant.EPOCH.atZone(ZoneOffset.UTC).toLocalDate(),
        zoneId = ZoneOffset.UTC,
        payload = LiveMomentPayload(cityEntityId = UUID(4, 1)),
    )

    private fun countries(n: Int) = (1..n).mapTo(linkedSetOf()) { UUID(5, it.toLong()).toString() }

    @Test
    fun `country 44 uses the effective denominator and drops the source place payload`() {
        val country = UUID(5, 44)
        for (size in listOf(193, 205)) {
            val event = liveCollectibleEvents(
                source, countries(43), countries(44), size, emptySet(), emptySet(),
                setOf(country.toString(), UUID(5, 200).toString()),
            ).single()
            assertEquals(LiveMomentKind.NEW_COUNTRY, event.kind)
            assertEquals(country, event.placeEntityId)
            assertEquals(LiveMomentPayload(countryEntityId = country, ordinal = 44, denominator = size), event.payload)
            assertEquals(source.sourceRef, event.sourceRef)
        }
    }

    @Test
    fun `threshold is crossed once even when it also completes the universe`() {
        for (threshold in listOf(10, 25, 50, 75, 100, 150, 193)) {
            for (size in setOf(193, threshold)) {
                val events = liveCollectibleEvents(
                    source, countries(threshold - 1), countries(threshold), size, emptySet(), emptySet(), countries(threshold),
                )
                assertEquals(2, events.size)
                val milestone = events.single { it.kind == LiveMomentKind.COLLECTION_MILESTONE }
                assertEquals("COUNTRIES:$threshold", milestone.milestoneRef)
                assertEquals(LiveMomentPayload(count = threshold), milestone.payload)
                assertEquals(null, milestone.placeEntityId)
            }
        }
        assertTrue(liveCollectibleEvents(source, countries(50), countries(50), 193, emptySet(), emptySet(), emptySet()).isEmpty())
    }

    @Test
    fun `every newly completed set survives the reveal limit and retains the source for retraction`() {
        val sets = (1L..103L).mapTo(linkedSetOf()) { UUID(6, it).toString() }
        val prior = setOf(sets.first())
        val events = liveCollectibleEvents(source, emptySet(), emptySet(), 193, prior, sets, emptySet())
        assertEquals(102, events.size)
        assertEquals((sets - prior).map { "SET:$it" }.toSet(), events.map { it.milestoneRef }.toSet())
        events.forEach {
            assertEquals(source.sourceRef, it.sourceRef)
            assertEquals("SET:${it.payload.collectionId}", it.milestoneRef)
        }
    }

    @Test
    fun `imports and every nonlive origin stay silent even with a country and set at a threshold`() {
        for (origin in LiveOrigin.entries.filterNot { it.isLive }) {
            val events = liveCollectibleEvents(
                source.copy(origin = origin), countries(49), countries(50), 193,
                emptySet(), setOf(UUID(6, 1).toString()), countries(50),
            )
            assertTrue(events.isEmpty(), origin.name)
        }
    }
}

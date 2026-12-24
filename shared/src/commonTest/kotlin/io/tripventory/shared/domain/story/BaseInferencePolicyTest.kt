package io.tripventory.shared.domain.story

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BaseInferencePolicyTest {

    private fun obs(
        journeyId: String,
        id: String,
        label: String,
        year: Int?,
        source: String = "EXPLICIT",
        type: String = "TERRITORIAL_UNIT",
        countryId: String = id,
        countryLabel: String = label
    ) = TripStartObservation(
        journeyId = journeyId,
        geoEntityId = id,
        label = label,
        entityType = type,
        countryGeoEntityId = countryId,
        countryLabel = countryLabel,
        year = year,
        originSource = source
    )

    @Test
    fun `infers clear leader across multiple trips and ignores duplicate legs of same journey`() {
        val inferred = BaseInferencePolicy.inferBases(
            listOf(
                obs("j1", "pl", "Poland", 1994),
                obs("j1", "it", "Italy", 1994), // duplicate journeyId ignored
                obs("j2", "pl", "Poland", 2002),
                obs("j3", "de", "Germany", 2005)
            )
        )
        assertEquals(1, inferred.size)
        assertEquals("pl", inferred.single().geoEntityId)
        assertEquals(2, inferred.single().tripCount)
        assertTrue(inferred.single().reason.contains("Poland"))
    }

    @Test
    fun `tie or single trip stays unknown`() {
        assertTrue(BaseInferencePolicy.inferBases(listOf(obs("j1", "pl", "Poland", 2000))).isEmpty())
        assertTrue(
            BaseInferencePolicy.inferBases(
                listOf(obs("j1", "pl", "Poland", 2000), obs("j2", "gb", "United Kingdom", 2001))
            ).isEmpty()
        )
    }

    @Test
    fun `never counts saved or inferred base origins to prevent self-confirming loops`() {
        val inferred = BaseInferencePolicy.inferBases(
            listOf(
                obs("j1", "pl", "Poland", 2000, source = "INFERRED_BASE"),
                obs("j2", "pl", "Poland", 2001, source = "SAVED_BASE"),
                obs("j3", "pl", "Poland", 2002, source = "EXPLICIT")
            )
        )
        assertTrue(inferred.isEmpty())
    }

    @Test
    fun `detects move between periods giving two distinct bases`() {
        val inferred = BaseInferencePolicy.inferBases(
            listOf(
                obs("j1", "pl", "Poland", 2000),
                obs("j2", "pl", "Poland", 2002),
                obs("j3", "pl", "Poland", 2004),
                obs("j4", "gb", "United Kingdom", 2010),
                obs("j5", "gb", "United Kingdom", 2012),
                obs("j6", "gb", "United Kingdom", 2015)
            )
        )
        assertEquals(2, inferred.size)
        assertEquals("pl", inferred[0].geoEntityId)
        assertEquals(2000..2004, inferred[0].periodStartYear!!..inferred[0].periodEndYear!!)
        assertEquals("gb", inferred[1].geoEntityId)
        assertEquals(2010..2015, inferred[1].periodStartYear!!..inferred[1].periodEndYear!!)
    }

    @Test
    fun `uses city when trips consistently start in one city, otherwise country`() {
        val cityWinner = BaseInferencePolicy.inferBases(
            listOf(
                obs("j1", "waw", "Warsaw", 2018, type = "CITY", countryId = "pl", countryLabel = "Poland"),
                obs("j2", "waw", "Warsaw", 2019, type = "CITY", countryId = "pl", countryLabel = "Poland"),
                obs("j3", "waw", "Warsaw", 2020, type = "CITY", countryId = "pl", countryLabel = "Poland")
            )
        )
        assertEquals("CITY", cityWinner.single().entityType)
        assertEquals("waw", cityWinner.single().geoEntityId)

        val countryWinner = BaseInferencePolicy.inferBases(
            listOf(
                obs("j1", "waw", "Warsaw", 2018, type = "CITY", countryId = "pl", countryLabel = "Poland"),
                obs("j2", "krk", "Krakow", 2019, type = "CITY", countryId = "pl", countryLabel = "Poland"),
                obs("j3", "gdn", "Gdansk", 2020, type = "CITY", countryId = "pl", countryLabel = "Poland")
            )
        )
        assertEquals("TERRITORIAL_UNIT", countryWinner.single().entityType)
        assertEquals("pl", countryWinner.single().geoEntityId)
    }

    @Test
    fun `rejected guess stays suppressed until materially new evidence arrives`() {
        val twoTrips = listOf(obs("j1", "pl", "Poland", 2000), obs("j2", "pl", "Poland", 2002))
        val rejected = listOf(RejectedBaseGuess("pl", 2000, 2002, tripCountAtRejection = 2))
        assertTrue(BaseInferencePolicy.inferBases(twoTrips, rejected).isEmpty())

        val threeTrips = twoTrips + obs("j3", "pl", "Poland", 2004)
        val rejectedOld = listOf(RejectedBaseGuess("pl", 2000, 2004, tripCountAtRejection = 2))
        assertEquals(1, BaseInferencePolicy.inferBases(threeTrips, rejectedOld).size)
    }

    @Test
    fun `origin precedence honors explicit, narrative, historical saved, current saved, inferred, then unknown`() {
        val historical = SavedTravelBase("pl", "Poland", "TERRITORIAL_UNIT", isCurrent = false, startYear = 1990, endYear = 2005)
        val current = SavedTravelBase("gb", "United Kingdom", "TERRITORIAL_UNIT", isCurrent = true, startYear = 2006)
        val inferred = listOf(InferredBaseResult("de", "Germany", "TERRITORIAL_UNIT", periodStartYear = 1980, periodEndYear = 1989, tripCount = 3, reason = "Most start in Germany"))

        assertEquals(OriginResolutionSource.EXPLICIT, BaseInferencePolicy.resolveOrigin("fr", "France", "es", "Spain", 2000, listOf(historical, current), inferred).source)
        assertEquals(OriginResolutionSource.NARRATIVE, BaseInferencePolicy.resolveOrigin(null, null, "es", "Spain", 2000, listOf(historical, current), inferred).source)
        assertEquals("pl", BaseInferencePolicy.resolveOrigin(null, null, null, null, 2000, listOf(historical, current), inferred).geoEntityId)
        assertEquals("gb", BaseInferencePolicy.resolveOrigin(null, null, null, null, 2020, listOf(historical, current), inferred).geoEntityId)
        // Conflicting current base (starts 2006) must NOT override 1985 inferred base
        assertEquals("de", BaseInferencePolicy.resolveOrigin(null, null, null, null, 1985, listOf(current), inferred).geoEntityId)
        assertNull(BaseInferencePolicy.resolveOrigin(null, null, null, null, 1970, listOf(current), inferred).geoEntityId)
    }
}
